'use strict';

const express = require('express');
const path = require('path');
const os = require('os');
const fs = require('fs');

const store = require('./store');
const douyin = require('./douyin');
const demo = require('./demo');

const DEMO = process.argv.includes('--demo') || process.env.DOUYIN_DEMO === '1';
const PORT = Number(process.env.PORT || 3000);
const HOST = process.env.HOST || '0.0.0.0';
const APP_DIR = path.join(__dirname, '..', 'app');

const app = express();
app.disable('x-powered-by');
app.use(express.json({ limit: '1mb' }));

/* ------------------------------------------------------------------ */
/* 启动初始化                                                          */
/* ------------------------------------------------------------------ */

store.setMode(DEMO ? 'demo' : 'live');

// 运行模式切换（演示 ↔ 真实）时清掉另一种模式产生的数据，避免合成数据混进真实记录
const CUR_MODE = DEMO ? 'demo' : 'live';
const prevMode = store.load().mode;
if (prevMode && prevMode !== CUR_MODE) {
  store.clearAll(false);
  console.log(`[init] 运行模式切换（${prevMode} → ${CUR_MODE}），已清空旧模式数据`);
}
store.setMode(CUR_MODE);
if (DEMO) demo.seedInitial();
store.save(true);

let loginStarting = false;
let loginStartError = null;

/* ------------------------------------------------------------------ */
/* 同步任务                                                            */
/* ------------------------------------------------------------------ */

let task = {
  running: false,
  phase: 'idle', // idle | starting | grabbing | diffing | done | error
  message: '',
  current: 0,
  total: null,
  startedAt: null,
  finishedAt: null,
  error: null,
  result: null
};

function resetTask() {
  task = {
    running: true,
    phase: 'starting',
    message: '准备中…',
    current: 0,
    total: null,
    startedAt: new Date().toISOString(),
    finishedAt: null,
    error: null,
    result: null
  };
}

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

async function runSyncLive() {
  resetTask();
  task.phase = 'grabbing';
  task.message = '正在打开抖音，定位粉丝列表…';
  try {
    const r = await douyin.fetchFans({
      onProgress: (p) => {
        task.current = p.count;
        task.total = p.total;
        task.message = p.notice || `已抓取 ${p.count} 位粉丝${p.total ? ` / 共 ${p.total}` : ''}…`;
      }
    });

    task.phase = 'diffing';
    task.message = '正在与上一次快照对比…';
    await sleep(150);

    if (!r.fans.length) {
      throw new Error('未抓取到任何粉丝，请确认账号有粉丝、页面显示正常后重试');
    }

    const prev = store.latestSnapshot();
    const incompleteByTotal = r.total != null && r.fans.length < r.total - Math.max(3, r.total * 0.02);
    const suspiciousDrop = prev && r.fans.length < prev.count && prev.count - r.fans.length > Math.max(20, prev.count * 0.2);
    if (incompleteByTotal || suspiciousDrop) {
      const detail = r.total != null ? `页面显示共 ${r.total} 位，实际只抓到 ${r.fans.length} 位` : `上次 ${prev.count} 位，本次 ${r.fans.length} 位`;
      throw new Error(`抓取可能不完整（${detail}）。为避免误报取关，本次结果已放弃，请重试`);
    }

    const saved = store.saveSnapshot(r.fans, { source: 'sync' });
    task.result = {
      count: saved.snapshot.count,
      unfollowed: saved.unfollowed.length,
      followed: saved.followed.length,
      hasBaseline: saved.hasBaseline,
      strategy: r.strategy,
      partial: incompleteByTotal
    };
    task.phase = 'done';
    task.message = saved.hasBaseline
      ? `同步完成：共 ${saved.snapshot.count} 位粉丝，本次取关 ${saved.unfollowed.length} 位，新粉 ${saved.followed.length} 位`
      : `首次同步完成：共 ${saved.snapshot.count} 位粉丝，已建立基线`;
  } catch (e) {
    task.phase = 'error';
    task.error = e.message || '同步失败';
    task.message = task.error;
    if (e.code === 'NOT_LOGGED_IN') {
      store.setUser(null);
      douyin.setLogin({ status: 'idle', qrDataUrl: null, message: '' });
    }
    const st = store.load();
    st.lastError = task.error;
    store.save();
  } finally {
    task.running = false;
    task.finishedAt = new Date().toISOString();
  }
}

async function runSyncDemo() {
  resetTask();
  task.phase = 'grabbing';
  const totalSteps = 9;
  for (let i = 1; i <= totalSteps; i++) {
    task.current = i * 21;
    task.total = 189;
    task.message = `正在获取粉丝列表（演示）… ${Math.min(100, Math.round((i / totalSteps) * 100))}%`;
    await sleep(160);
  }
  task.phase = 'diffing';
  task.message = '正在与上一次快照对比…';
  await sleep(420);

  try {
    const prev = store.latestSnapshot();
    const r = demo.nextSync();
    const saved = store.saveSnapshot(r.fans, { source: 'demo' });
    task.result = {
      count: saved.snapshot.count,
      unfollowed: saved.unfollowed.length,
      followed: saved.followed.length,
      hasBaseline: saved.hasBaseline,
      strategy: 'demo'
    };
    task.phase = 'done';
    task.message = `同步完成（演示）：共 ${saved.snapshot.count} 位粉丝，本次取关 ${saved.unfollowed.length} 位，新粉 ${saved.followed.length} 位${prev ? '' : '（首次基线）'}`;
  } catch (e) {
    task.phase = 'error';
    task.error = e.message;
    task.message = e.message;
  } finally {
    task.running = false;
    task.finishedAt = new Date().toISOString();
  }
}

/* ------------------------------------------------------------------ */
/* 登录状态                                                            */
/* ------------------------------------------------------------------ */

function applyLoginUser(user) {
  const st = store.load();
  if (!user || !user.secUid) return;
  const changed = !st.user || st.user.secUid !== user.secUid;
  st.user = {
    secUid: user.secUid,
    nickname: user.nickname || (st.user && st.user.nickname) || '',
    uniqueId: user.uniqueId || (st.user && st.user.uniqueId) || '',
    avatarUrl: user.avatarUrl || (st.user && st.user.avatarUrl) || ''
  };
  if (changed || !st.loginAt) st.loginAt = new Date().toISOString();
  store.save();
}

async function getLoginPayload() {
  if (DEMO) return demo.pollLogin();

  const st = douyin.getLoginState();

  if (loginStarting) {
    // 启动过程中可能已经进入"等待扫码 / 等待完成安全验证"阶段，要把提示透传出去
    if (st.status === 'waiting' && (st.qrDataUrl || st.message)) {
      return { status: 'waiting', qrDataUrl: st.qrDataUrl || null, message: st.message, updatedAt: st.updatedAt, user: null };
    }
    if (st.status === 'expired') {
      return { status: 'expired', qrDataUrl: null, message: st.message, updatedAt: st.updatedAt, user: null };
    }
    return { status: 'starting', qrDataUrl: null, message: '正在启动浏览器，打开抖音登录页…', user: null };
  }

  if (st.status === 'waiting' || st.status === 'scanned' || st.status === 'expired') {
    const p = await douyin.pollLogin();
    if (p.status === 'confirmed' && p.user) {
      applyLoginUser(p.user);
      return p;
    }
    return p;
  }

  if (st.status === 'confirmed' && st.user) {
    applyLoginUser(st.user);
    return st;
  }

  if (st.status === 'error') return st;

  // 持久化登录态（cookie 保存在 chrome-profile 中）
  const saved = store.load().user;
  if (saved) {
    return { status: 'confirmed', qrDataUrl: null, message: '已登录', updatedAt: Date.now(), user: saved };
  }
  return { status: 'idle', qrDataUrl: null, message: '', updatedAt: 0, user: null };
}

/* ------------------------------------------------------------------ */
/* API                                                                 */
/* ------------------------------------------------------------------ */

const api = express.Router();
api.use((req, res, next) => {
  res.set('Cache-Control', 'no-store');
  next();
});

api.get('/status', async (req, res) => {
  const st = store.load();
  const login = await getLoginPayload();
  const stats = store.stats();
  const recent = store
    .listChanges({ type: 'unfollow', filter: 'unread', limit: 4 })
    .items.map((c) => ({ id: c.id, nickname: c.nickname, uniqueId: c.uniqueId, avatarUrl: c.avatarUrl, detectedAt: c.detectedAt, star: c.star }));

  res.json({
    ok: true,
    mode: DEMO ? 'demo' : 'live',
    login: { status: login.status, user: login.user || st.user || null, loginAt: st.loginAt, message: login.message },
    stats,
    lastError: st.lastError,
    recentUnfollowed: recent,
    task: task,
    serverTime: new Date().toISOString()
  });
});

api.post('/auth/qr', async (req, res) => {
  try {
    if (DEMO) {
      return res.json({ ok: true, ...demo.startLogin() });
    }

    // 已登录则无需重新扫码
    if (store.load().user && !douyin.getLoginState().qrDataUrl) {
      const st = await getLoginPayload();
      if (st.status === 'confirmed' && !req.body?.force) {
        return res.json({ ok: true, status: 'confirmed', message: '已登录', user: st.user });
      }
    }

    if (loginStarting) {
      return res.json({ ok: true, status: 'starting', message: '正在启动浏览器…' });
    }

    // 已有等待中的二维码：直接复用，避免重复导航页面
    const cur = douyin.getLoginState();
    if (cur.status === 'waiting' && cur.qrDataUrl && !req.body?.force) {
      return res.json({ ok: true, status: 'waiting', qrDataUrl: cur.qrDataUrl, message: cur.message });
    }

    loginStarting = true;
    loginStartError = null;

    // 后台启动，立即返回；前端轮询 GET /api/auth/qr
    const run = async () => {
      try {
        const r = await douyin.startLogin();
        if (r.status === 'confirmed' && r.user) applyLoginUser(r.user);
      } catch (e) {
        loginStartError = e.message || '启动登录失败';
        douyin.setLogin({ status: 'error', qrDataUrl: null, message: loginStartError });
      } finally {
        loginStarting = false;
      }
    };
    run();

    res.json({ ok: true, status: 'starting', message: '正在启动浏览器，打开抖音登录页…' });
  } catch (e) {
    loginStarting = false;
    res.status(500).json({ ok: false, error: e.message });
  }
});

api.get('/auth/qr', async (req, res) => {
  try {
    if (DEMO) return res.json({ ok: true, ...demo.pollLogin() });
    const p = await getLoginPayload();
    res.json({ ok: true, ...p });
  } catch (e) {
    res.status(500).json({ ok: false, error: e.message, status: 'error' });
  }
});

api.post('/auth/logout', async (req, res) => {
  if (DEMO) {
    const s = demo.logout();
    return res.json({ ok: true, ...s });
  }
  await douyin.logout();
  store.setUser(null);
  res.json({ ok: true, status: 'idle', message: '已退出登录' });
});

api.post('/sync', async (req, res) => {
  if (task.running) {
    return res.json({ ok: true, started: false, task });
  }

  if (DEMO) {
    runSyncDemo();
    return res.json({ ok: true, started: true, task });
  }

  if (!store.load().user) {
    return res.status(400).json({ ok: false, error: '请先扫码登录抖音账号', code: 'NOT_LOGGED_IN' });
  }

  runSyncLive();
  res.json({ ok: true, started: true, task });
});

api.get('/sync/status', (req, res) => {
  res.json({ ok: true, task });
});

api.get('/changes', (req, res) => {
  const { type = 'unfollow', filter = 'all', q = '', limit = '400' } = req.query;
  const r = store.listChanges({ type, filter, query: q, limit: Number(limit) || 400 });
  res.json({ ok: true, type, total: r.total, items: r.items });
});

api.post('/changes/ack-all', (req, res) => {
  const n = store.ackAll(req.body?.type || 'unfollow');
  res.json({ ok: true, updated: n });
});

api.post('/changes/:id/ack', (req, res) => {
  const c = store.updateChange(req.params.id, { ack: req.body?.ack !== false });
  if (!c) return res.status(404).json({ ok: false, error: '记录不存在' });
  res.json({ ok: true, item: c });
});

api.post('/changes/:id/star', (req, res) => {
  const c = store.updateChange(req.params.id, { star: !!req.body?.star });
  if (!c) return res.status(404).json({ ok: false, error: '记录不存在' });
  res.json({ ok: true, item: c });
});

api.get('/fans', (req, res) => {
  const snap = store.latestSnapshot();
  if (!snap) return res.json({ ok: true, total: 0, items: [], takenAt: null });
  const q = String(req.query.q || '').trim().toLowerCase();
  const st = store.load();
  const newKeys = new Set(
    st.changes
      .filter((c) => c.type === 'follow' && c.snapshotId === snap.id)
      .map((c) => c.key)
  );
  let items = snap.fans.map((f) => ({
    secUid: f.secUid,
    nickname: f.nickname,
    uniqueId: f.uniqueId,
    avatarUrl: f.avatarUrl,
    signature: f.signature || '',
    isNew: newKeys.has(store.keyOf(f))
  }));
  if (q) {
    items = items.filter((f) => (f.nickname || '').toLowerCase().includes(q) || (f.uniqueId || '').toLowerCase().includes(q));
  }
  items.sort((a, b) => Number(b.isNew) - Number(a.isNew));
  res.json({ ok: true, total: items.length, items: items.slice(0, 2000), takenAt: snap.takenAt, snapshotCount: snap.count });
});

api.get('/export', (req, res) => {
  const what = String(req.query.what || 'unfollow');
  let csv = '';
  let name = '';
  if (what === 'fans') {
    csv = store.exportFansCsv();
    name = 'fans';
  } else {
    const type = what === 'follow' ? 'follow' : 'unfollow';
    csv = store.exportChangesCsv(type);
    name = type;
  }
  const d = new Date();
  const p = (n) => String(n).padStart(2, '0');
  const stamp = `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}_${p(d.getHours())}${p(d.getMinutes())}`;
  res.setHeader('Content-Type', 'text/csv; charset=utf-8');
  res.setHeader('Content-Disposition', `attachment; filename="douyin_${name}_${stamp}.csv"`);
  res.send(csv);
});

api.post('/reset', (req, res) => {
  store.clearAll(true);
  if (DEMO) demo.seedInitial();
  res.json({ ok: true });
});

api.use((req, res) => res.status(404).json({ ok: false, error: 'Not Found' }));

app.use('/api', api);

/* ------------------------------------------------------------------ */
/* 静态资源                                                            */
/* ------------------------------------------------------------------ */

app.use(express.static(APP_DIR, { extensions: ['html'], setHeaders: (res, file) => {
  if (/sw\.js$/.test(file)) res.setHeader('Cache-Control', 'no-cache');
} }));

app.get('*', (req, res, next) => {
  if (req.path.startsWith('/api/')) return next();
  res.sendFile(path.join(APP_DIR, 'index.html'));
});

// 错误兜底
app.use((err, req, res, next) => {
  console.error('[server error]', err);
  if (res.headersSent) return next(err);
  res.status(500).json({ ok: false, error: err.message || '服务器内部错误' });
});

/* ------------------------------------------------------------------ */
/* 启动                                                                */
/* ------------------------------------------------------------------ */

function lanIps() {
  const out = [];
  try {
    const nets = os.networkInterfaces();
    for (const name of Object.keys(nets)) {
      for (const ni of nets[name] || []) {
        if (ni.family === 'IPv4' && !ni.internal) out.push(ni.address);
      }
    }
  } catch (_) {}
  return out;
}

const server = app.listen(PORT, HOST, () => {
  const ips = lanIps();
  console.log('');
  console.log('  ┌──────────────────────────────────────────────┐');
  console.log('  │        抖音取关追踪器  已启动                │');
  console.log('  └──────────────────────────────────────────────┘');
  console.log(`  模式：${DEMO ? '演示模式（合成数据，不访问抖音）' : '真实模式（本机 Chrome 扫码登录）'}`);
  console.log(`  电脑访问：http://localhost:${PORT}`);
  ips.forEach((ip) => console.log(`  手机访问：http://${ip}:${PORT}   （需与电脑同一 Wi-Fi）`));
  if (!DEMO && !fs.existsSync(path.join(APP_DIR, 'index.html'))) {
    console.log('  ⚠ 未找到前端页面 app/index.html');
  }
  console.log('');
  if (DEMO) console.log('  提示：演示模式数据是合成的，加 --demo 启动即此模式；直接 npm start 为真实模式。\n');
});

function shutdown() {
  try {
    store.save(true);
  } catch (_) {}
  douyin.closeBrowser().finally(() => {
    server.close(() => process.exit(0));
    setTimeout(() => process.exit(0), 800);
  });
}
process.on('SIGINT', shutdown);
process.on('SIGTERM', shutdown);
