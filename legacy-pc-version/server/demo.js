'use strict';

/**
 * 演示模式（--demo 或 DOUYIN_DEMO=1）
 * 不访问抖音，用本地合成的粉丝数据跑通完整流程：
 * 扫码 → 登录成功 → 同步 → 快照对比 → 取关/新粉列表
 */

const store = require('./store');

const SELF = { secUid: 'DEMO_SELF', nickname: '抖音用户_演示', uniqueId: 'demo_2026', avatarUrl: '', uid: '' };

const A = ['小', '阿', '大', '老', '爱吃的', '熬夜的', '努力的', '冲浪的', '早睡的', '会飞的', '一只', '快乐', '佛系', '元气', '暴躁'];
const B = ['柠檬', '猫', '鱼', '月亮', '西瓜', '橙子', '奶茶', '蜗牛', '星星', '海风', '栗子', '土豆', '小熊', '汽水', '云朵', '橘子', '鹿', '鲸鱼', '桃子', '蘑菇'];
const C = ['', '', '', '酱', '君', '呀', '不酸', '爱睡觉', '真香', '要暴富', '长胖了', '在发光', '冲冲冲'];

const usedNames = new Set();
let seq = 0;

function randN(n) {
  return Math.floor(Math.random() * n);
}

function makeFan(i, tag) {
  let name = '';
  for (let t = 0; t < 30; t++) {
    name = A[(i * 7 + t * 3 + randN(5)) % A.length] + B[(i * 3 + t * 5 + randN(7)) % B.length] + C[(i + t * 3) % C.length];
    if (!usedNames.has(name)) break;
  }
  usedNames.add(name);
  seq += 1;
  const id = `${tag || 'u'}${String(seq).padStart(4, '0')}`;
  return {
    secUid: 'DEMO' + id.toUpperCase(),
    uid: String(900000 + seq),
    nickname: name,
    uniqueId: `dy_${id}`,
    avatarUrl: '',
    signature: ''
  };
}

function genFans(count, tag) {
  const out = [];
  for (let i = 0; i < count; i++) out.push(makeFan(i, tag));
  return out;
}

function daysAgo(d, h = 0) {
  return new Date(Date.now() - d * 86400000 - h * 3600000).toISOString();
}

function shuffle(arr) {
  const a = arr.slice();
  for (let i = a.length - 1; i > 0; i--) {
    const j = randN(i + 1);
    [a[i], a[j]] = [a[j], a[i]];
  }
  return a;
}

/** 首次进入演示模式：生成三份历史快照，让首页一打开就有取关记录 */
function seedInitial() {
  if (store.load().snapshots.length > 0) return false;
  usedNames.clear();
  seq = 0;

  const first = genFans(186, 'a'); // 7 天前
  store.saveSnapshot(first, { takenAt: daysAgo(7), source: 'demo' });

  // 3 天前：少了 3 个，多了 2 个
  const second = first.slice();
  for (let i = 0; i < 3; i++) second.splice(randN(second.length), 1);
  for (let i = 0; i < 2; i++) second.push(makeFan(900 + i, 'b'));
  store.saveSnapshot(second, { takenAt: daysAgo(3), source: 'demo' });

  // 18 小时前：又少了 4 个，多了 3 个
  const third = second.slice();
  for (let i = 0; i < 4; i++) third.splice(randN(third.length), 1);
  for (let i = 0; i < 3; i++) third.push(makeFan(980 + i, 'c'));
  store.saveSnapshot(third, { takenAt: daysAgo(0, 18), source: 'demo' });

  // 最早几条标星，方便演示筛选
  const st = store.load();
  st.changes.filter((c) => c.type === 'unfollow').slice(0, 2).forEach((c) => (c.star = true));
  st.user = SELF;
  st.loginAt = daysAgo(3);
  st.lastSyncAt = daysAgo(0, 18);
  store.save(true);
  return true;
}

/** 模拟一次新同步：随机掉粉 + 新增，写入新快照并返回对比结果 */
function nextSync() {
  const latest = store.latestSnapshot();
  if (!latest) {
    seedInitial();
    return { fans: store.latestSnapshot().fans, dropped: 0, added: 0 };
  }
  const pool = latest.fans.map((f) => ({ ...f }));
  const dropN = Math.min(pool.length, 1 + randN(3)); // 1-3 位取关
  const dropIdx = new Set(shuffle(pool.map((_, i) => i)).slice(0, dropN));
  const next = pool.filter((_, i) => !dropIdx.has(i));
  const addN = randN(3); // 0-2 位新粉
  for (let i = 0; i < addN; i++) next.push(makeFan(1000 + seq + i, 'n'));

  // 注意：这里只返回新列表，由调用方统一写入快照（避免重复保存）
  return { fans: next, dropped: dropN, added: addN };
}

/* ------------------------- 演示用二维码图形 ------------------------- */

function demoQrDataUrl(seed = Date.now()) {
  const N = 25;
  const cell = 8;
  const size = N * cell;
  let s = seed % 2147483647;
  const rnd = () => {
    s = (s * 16807) % 2147483647;
    return s / 2147483647;
  };
  let rects = '';
  for (let y = 0; y < N; y++) {
    for (let x = 0; x < N; x++) {
      const finder = (x < 7 && y < 7) || (x >= N - 7 && y < 7) || (x < 7 && y >= N - 7);
      let on;
      if (finder) {
        const lx = x < 7 ? x : x - (N - 7);
        const ly = y < 7 ? y : y - (N - 7);
        const ring = lx === 0 || lx === 6 || ly === 0 || ly === 6;
        const core = lx >= 2 && lx <= 4 && ly >= 2 && ly <= 4;
        on = ring || core;
      } else if (x > 9 && x < 15 && y > 9 && y < 15) {
        on = false;
      } else {
        on = rnd() > 0.52;
      }
      if (on) rects += `<rect x="${x * cell}" y="${y * cell}" width="${cell}" height="${cell}" rx="1.6"/>`;
    }
  }
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}" viewBox="0 0 ${size} ${size}">` +
    `<rect width="100%" height="100%" fill="#ffffff"/>` +
    `<g fill="#101014">${rects}</g>` +
    `<rect x="${10 * cell}" y="${10 * cell}" width="${5 * cell}" height="${5 * cell}" rx="10" fill="#FE2C55"/>` +
    `<text x="${size / 2}" y="${size / 2 + 9}" font-family="Arial" font-size="20" font-weight="700" fill="#fff" text-anchor="middle">演</text>` +
    `</svg>`;
  return 'data:image/svg+xml;base64,' + Buffer.from(svg, 'utf8').toString('base64');
}

/* --------------------------- 演示登录状态机 --------------------------- */

const state = { status: 'idle', qrDataUrl: null, message: '', t0: 0, user: null };

function startLogin() {
  state.status = 'waiting';
  state.t0 = Date.now();
  state.qrDataUrl = demoQrDataUrl(Date.now());
  state.message = '演示模式：请"假装"用抖音扫码';
  return snapshot();
}

function pollLogin() {
  // 演示模式没有真实 cookie：以本地持久化的 user 为准
  if (state.status === 'idle') {
    const u = store.load().user;
    if (u) {
      state.status = 'confirmed';
      state.user = u;
      state.message = '已登录（演示）';
    }
  }
  if (state.status === 'waiting' || state.status === 'scanned') {
    const dt = Date.now() - state.t0;
    if (dt > 4200) {
      state.status = 'confirmed';
      state.user = SELF;
      state.message = '登录成功（演示）';
      state.qrDataUrl = null;
      const st = store.load();
      st.user = SELF;
      st.loginAt = new Date().toISOString();
      store.save(true);
    } else if (dt > 1800) {
      state.status = 'scanned';
      state.message = '已扫码，请在手机上确认（演示）';
    }
  }
  return snapshot();
}

function snapshot() {
  return { status: state.status, qrDataUrl: state.qrDataUrl, message: state.message, updatedAt: Date.now(), user: state.user };
}

function logout() {
  state.status = 'idle';
  state.qrDataUrl = null;
  state.user = null;
  state.message = '';
  const st = store.load();
  st.user = null;
  st.loginAt = null;
  store.save(true);
  return snapshot();
}

module.exports = { SELF, seedInitial, nextSync, startLogin, pollLogin, logout, demoQrDataUrl };
