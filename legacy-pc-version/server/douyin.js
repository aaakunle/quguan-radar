'use strict';

/**
 * 抖音网页端自动化：扫码登录 + 粉丝列表抓取
 *
 * 设计要点：
 * - 用本机 Chrome/Edge 的 persistent context，登录态（cookie）保存在 data/chrome-profile，重启不丢
 * - 扫码：截取登录弹窗里的二维码图片，返回 dataURL 给 App 显示
 * - 抓粉：不自己构造签名请求，而是驱动真实页面滚动，监听页面自己发出的 follower/list 接口响应
 *         （抖音的 a_bogus 签名由页面 JS 生成，自动化点击/滚动才是稳定做法）
 * - 抓粉结果以接口返回为准，DOM 提取作为兜底/补全
 */

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright-core');

const DATA_DIR = process.env.DOUYIN_DATA_DIR || path.join(__dirname, '..', 'data');
const PROFILE_DIR = path.join(DATA_DIR, 'chrome-profile');
const HOME = 'https://www.douyin.com';
const HEADLESS = process.env.DOUYIN_HEADLESS === '1';

let ctx = null;
let launching = null;
let lastActivity = Date.now();

const loginState = {
  status: 'idle', // idle | waiting | scanned | confirmed | expired | error
  qrDataUrl: null,
  message: '',
  updatedAt: 0,
  user: null
};

function touch() {
  lastActivity = Date.now();
}

function setLogin(patch) {
  Object.assign(loginState, patch, { updatedAt: Date.now() });
  return loginState;
}

function browserCandidates() {
  const list = [{ channel: 'chrome' }, { channel: 'msedge' }];
  const exts = [];
  if (process.env.CHROME_PATH) exts.push(process.env.CHROME_PATH);
  if (process.platform === 'win32') {
    exts.push(
      'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
      'C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe',
      path.join(process.env.LOCALAPPDATA || '', 'Google\\Chrome\\Application\\chrome.exe'),
      'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
      'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe'
    );
  } else if (process.platform === 'darwin') {
    exts.push('/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', '/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge');
  } else {
    exts.push('/usr/bin/google-chrome', '/usr/bin/chromium', '/usr/bin/chromium-browser');
  }
  for (const p of exts) {
    try {
      if (p && fs.existsSync(p)) list.push({ executablePath: p });
    } catch (_) {}
  }
  list.push({}); // playwright 自带的 chromium（若已 install）
  return list;
}

async function ensureContext() {
  if (ctx) {
    touch();
    return ctx;
  }
  if (launching) return launching;
  launching = (async () => {
    fs.mkdirSync(PROFILE_DIR, { recursive: true });
    const errors = [];
    for (const opt of browserCandidates()) {
      try {
        const context = await chromium.launchPersistentContext(PROFILE_DIR, {
          headless: HEADLESS,
          viewport: { width: 1366, height: 900 },
          locale: 'zh-CN',
          timezoneId: 'Asia/Shanghai',
          acceptDownloads: false,
          ignoreDefaultArgs: ['--enable-automation'],
          args: ['--disable-blink-features=AutomationControlled', '--no-first-run', '--no-default-browser-check', '--disable-features=Translate'],
          ...opt
        });
        context.setDefaultTimeout(20000);
        context.on('close', () => {
          if (ctx === context) ctx = null;
        });
        await context
          .addInitScript(() => {
            try {
              Object.defineProperty(navigator, 'webdriver', { get: () => undefined });
            } catch (_) {}
          })
          .catch(() => {});
        ctx = context;
        touch();
        return context;
      } catch (e) {
        errors.push(`${opt.channel || opt.executablePath || 'chromium'}: ${String(e.message).split('\n')[0]}`);
      }
    }
    throw new Error('无法启动本机浏览器（请安装 Chrome 或 Edge）。' + errors.join(' | '));
  })();
  try {
    return await launching;
  } finally {
    launching = null;
  }
}

async function getPage(context) {
  const pages = context.pages().filter((p) => !p.isClosed());
  return pages.find((p) => /douyin\.com/.test(p.url())) || pages[0] || (await context.newPage());
}

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

async function cookieLoggedIn(context) {
  try {
    const cookies = await context.cookies(HOME);
    const has = (name) => cookies.some((c) => c.name === name && c.value && c.value.length > 4);
    return has('sessionid') && (has('uid_tt') || has('sid_guard') || has('passport_csrf_token'));
  } catch (_) {
    return false;
  }
}

/* ------------------------------------------------------------------ */
/* 登录                                                                */
/* ------------------------------------------------------------------ */

async function readUserInfo(page) {
  // 访问 /user/self，从最终 URL 拿 sec_uid，从 DOM 拿昵称/头像
  let secUid = '';
  let nickname = '';
  let avatarUrl = '';
  let uniqueId = '';

  try {
    await page.goto(`${HOME}/user/self`, { waitUntil: 'domcontentloaded', timeout: 25000 });
    await sleep(2500);
    const m = page.url().match(/\/user\/([A-Za-z0-9_\-.]+)/);
    if (m) secUid = m[1];
    const dom = await page.evaluate(() => {
      const text = (el) => (el && el.innerText ? el.innerText.trim() : '');
      let nickname = '';
      const nameSels = ['[data-e2e="user-name"]', 'h1', '[class*="nickname"]', '[class*="user-name"]'];
      for (const s of nameSels) {
        const el = document.querySelector(s);
        if (el && text(el)) {
          nickname = text(el).split('\n')[0];
          break;
        }
      }
      let avatarUrl = '';
      const avatarEl =
        document.querySelector('[data-e2e="user-avatar"] img') ||
        document.querySelector('img[src*="aweme-avatar"], img[src*="douyinpic"]');
      if (avatarEl) avatarUrl = avatarEl.currentSrc || avatarEl.src || '';
      const bodyText = document.body ? document.body.innerText : '';
      const idMatch = bodyText.match(/抖音号[:：]\s*([A-Za-z0-9_.\-]+)/);
      return { nickname, avatarUrl, uniqueId: idMatch ? idMatch[1] : '' };
    });
    nickname = dom.nickname || '';
    avatarUrl = dom.avatarUrl || '';
    uniqueId = dom.uniqueId || '';
  } catch (_) {}

  return { secUid, nickname, avatarUrl, uniqueId, uid: '' };
}

async function findQrElement(page) {
  // 抖音网页端登录弹窗里的二维码结构（2026-12 实测）：
  //   #douyin_login_comp_scan_code_qrcode > img[aria-label="二维码"][src^="data:image/png;base64,..."]
  // 选择器按精确度排序，并且要遍历所有匹配元素（不能用 first()，前面可能有不相关的小图）
  const selectors = [
    '#douyin_login_comp_scan_code_qrcode img',
    'img[aria-label="二维码"]',
    '[id*="qrcode"] img',
    '[id*="qrcode"] canvas',
    '[class*="qrcode"] img',
    '[class*="qrcode"] canvas',
    'img[src^="data:image/png"]',
    'img[src^="data:image"]'
  ];

  for (const frame of page.frames()) {
    for (const sel of selectors) {
      let count = 0;
      try {
        count = await frame.locator(sel).count();
      } catch (_) {
        count = 0;
      }
      if (!count) continue;

      const max = Math.min(count, 12);
      for (let i = 0; i < max; i++) {
        const loc = frame.locator(sel).nth(i);
        try {
          const box = await loc.boundingBox();
          if (!box || box.width < 90 || box.height < 90) continue;
          if (box.width > 520 || box.height > 520) continue;
          if (box.width / box.height > 1.25 || box.height / box.width > 1.25) continue;

          // 优先直接取 dataURL 源图（更清晰、无水印遮挡）
          const src = await loc.getAttribute('src').catch(() => null);
          if (src && src.startsWith('data:image/') && src.length > 800) return src;

          const buf = await loc.screenshot({ type: 'png' });
          if (buf && buf.length > 500) return 'data:image/png;base64,' + buf.toString('base64');
        } catch (_) {}
      }
    }
  }
  return null;
}

async function openLoginModal(page) {
  // 点击右上角"登录"按钮（多个候选文案/结构）
  const clicked = await page.evaluate(() => {
    const isVisible = (el) => !!(el.offsetWidth || el.offsetHeight || el.getClientRects().length);
    const nodes = [...document.querySelectorAll('button, a, div[role="button"], div, span')];
    const hit = nodes.find((el) => {
      const t = (el.textContent || '').trim();
      if (t !== '登录' && t !== '立即登录' && t !== '登录/注册') return false;
      if (!isVisible(el)) return false;
      const r = el.getBoundingClientRect();
      return r.width > 0 && r.width < 200 && r.height > 0 && r.height < 80;
    });
    if (hit) {
      hit.click();
      return true;
    }
    return false;
  });
  return clicked;
}

async function pageText(page) {
  try {
    return await page.evaluate(() => (document.body ? document.body.innerText.slice(0, 4000) : ''));
  } catch (_) {
    return '';
  }
}

/**
 * 开始扫码登录：打开首页 → 点登录 → 截二维码
 */
async function startLogin() {
  const context = await ensureContext();
  if (await cookieLoggedIn(context)) {
    const page = await getPage(context);
    const user = await readUserInfo(page);
    if (user.secUid) {
      setLogin({ status: 'confirmed', user, qrDataUrl: null, message: '已登录' });
      return getLoginState();
    }
  }

  setLogin({ status: 'waiting', qrDataUrl: null, message: '正在打开抖音登录页…' });

  const page = await getPage(context);
  await page.goto(HOME, { waitUntil: 'domcontentloaded', timeout: 30000 }).catch(() => {});
  await sleep(2500);

  // 若已经登录（cookie 有效），直接确认
  if (await cookieLoggedIn(context)) {
    const user = await readUserInfo(page);
    if (user.secUid) {
      setLogin({ status: 'confirmed', user, qrDataUrl: null, message: '已登录' });
      return getLoginState();
    }
  }

  // 打开登录弹窗
  const clicked = await openLoginModal(page);
  if (!clicked) {
    // 再等等，可能页面还在渲染
    await sleep(1500);
    await openLoginModal(page);
  }

  // 等二维码出现（最长 90 秒；期间若弹出安全验证，提示用户在弹出的浏览器窗口里手动完成）
  let qr = null;
  let sawVerify = false;
  let lastClick = 0;
  const waitStart = Date.now();
  while (Date.now() - waitStart < 90000) {
    await sleep(800);
    if (await cookieLoggedIn(context)) break;

    qr = await findQrElement(page);
    if (qr) break;

    const txt = await pageText(page);
    const verifying = /请完成下列验证|验证后继续|拖动滑块|按住左边按钮|安全验证/.test(txt);
    if (verifying) {
      if (!sawVerify) {
        sawVerify = true;
        setLogin({
          status: 'waiting',
          qrDataUrl: null,
          message: '抖音弹出安全验证，请在浏览器窗口中拖动滑块完成，之后会自动显示二维码'
        });
      }
      continue;
    }

    if (sawVerify) {
      // 验证通过后，登录框可能没有自动弹出：重新点一次登录
      if (Date.now() - lastClick > 2500) {
        await openLoginModal(page).catch(() => {});
        lastClick = Date.now();
      }
      continue;
    }

    // 既无二维码也无验证：最多等 25 秒后走兜底
    if (Date.now() - waitStart > 25000) break;
  }

  if (await cookieLoggedIn(context)) {
    const user = await readUserInfo(page);
    if (user.secUid) {
      setLogin({ status: 'confirmed', user, qrDataUrl: null, message: '登录成功' });
      return getLoginState();
    }
  }

  if (qr) {
    setLogin({ status: 'waiting', qrDataUrl: qr, message: '请用抖音 App 扫码登录' });
    return getLoginState();
  }

  // 兜底：整页截图（仅在未检测到安全验证时展示，便于排查页面状态）
  let full = null;
  const txt = await pageText(page);
  const expired = /二维码.*(失效|过期)|已过期/.test(txt);
  const verifyingNow = /请完成下列验证|验证后继续|拖动滑块|按住左边按钮/.test(txt);
  if (!expired && !verifyingNow && !sawVerify) {
    try {
      const buf = await page.screenshot({ type: 'png' });
      full = 'data:image/png;base64,' + buf.toString('base64');
    } catch (_) {}
  }

  if (verifyingNow || sawVerify) {
    setLogin({
      status: 'error',
      qrDataUrl: null,
      message: '未完成安全验证，请在弹出的浏览器窗口中拖动滑块后再点「刷新二维码」'
    });
  } else if (expired) {
    setLogin({ status: 'expired', qrDataUrl: null, message: '二维码已过期，请刷新' });
  } else {
    setLogin({
      status: 'waiting',
      qrDataUrl: full,
      message: '未自动定位到二维码，已显示页面截图；如画面中有二维码可直接扫描，否则请点刷新'
    });
  }
  return getLoginState();
}

/**
 * 轮询登录状态（前端每 1.5s 调一次）
 */
async function pollLogin() {
  if (loginState.status === 'confirmed' && loginState.user) return getLoginState();
  if (!ctx) return { status: 'idle', qrDataUrl: null, message: '' };
  touch();

  const context = ctx;
  if (await cookieLoggedIn(context)) {
    const page = await getPage(context);
    const user = await readUserInfo(page);
    if (user.secUid) {
      setLogin({ status: 'confirmed', user, qrDataUrl: null, message: '登录成功' });
      return getLoginState();
    }
    setLogin({ status: 'error', message: '已检测到登录 Cookie，但读取账号信息失败，请点击同步重试' });
    return getLoginState();
  }

  const page = await getPage(context);
  const txt = await pageText(page);
  if (/二维码.*(失效|过期)|已过期/.test(txt)) {
    if (loginState.status !== 'expired') setLogin({ status: 'expired', message: '二维码已过期，请刷新' });
    return getLoginState();
  }
  if (/已扫码|扫码成功|扫描成功|请在手机上确认/.test(txt)) {
    if (loginState.status !== 'scanned') setLogin({ status: 'scanned', message: '已扫码，请在手机上确认登录' });
    return getLoginState();
  }
  return getLoginState();
}

function getLoginState() {
  return {
    status: loginState.status,
    qrDataUrl: loginState.qrDataUrl,
    message: loginState.message,
    updatedAt: loginState.updatedAt,
    user: loginState.user
  };
}

async function logout() {
  try {
    if (ctx) {
      await ctx.clearCookies().catch(() => {});
      await closeBrowser();
    }
  } catch (_) {}
  setLogin({ status: 'idle', qrDataUrl: null, message: '', user: null });
  return getLoginState();
}

/** 进程重启后，检查持久化 profile 是否仍处于登录状态 */
async function probeLogin() {
  try {
    const context = await ensureContext();
    if (await cookieLoggedIn(context)) {
      const page = await getPage(context);
      const user = await readUserInfo(page);
      if (user.secUid) {
        setLogin({ status: 'confirmed', user, qrDataUrl: null, message: '已登录' });
        return getLoginState();
      }
    }
  } catch (_) {}
  return getLoginState();
}

/* ------------------------------------------------------------------ */
/* 解析工具                                                            */
/* ------------------------------------------------------------------ */

function pickUrl(x) {
  if (!x) return '';
  if (typeof x === 'string') {
    if (x.startsWith('//')) return 'https:' + x;
    return x.replace(/^http:/, 'https:');
  }
  if (Array.isArray(x)) return pickUrl(x[0]);
  const list = x.url_list || x.urlList;
  if (Array.isArray(list) && list.length) return pickUrl(list[0]);
  if (typeof x.url === 'string') return pickUrl(x.url);
  return '';
}

function normalizeUser(u) {
  if (!u || typeof u !== 'object') return null;
  const secUid = u.sec_uid || u.secUid || u.sec_user_id || '';
  const uid = u.uid != null ? String(u.uid) : u.user_id != null ? String(u.user_id) : '';
  if (!secUid && !uid) return null;
  const nickname = u.nickname || u.nick_name || u.nickName || u.name || '';
  const uniqueId = u.unique_id || u.uniqueId || u.short_id || u.shortId || '';
  const avatarUrl = pickUrl(u.avatar_thumb || u.avatar_medium || u.avatar_larger || u.avatar_168x168 || u.avatarUrl || u.avatar || u.avatar_thumb_url || '');
  return {
    secUid,
    uid,
    nickname: String(nickname || ''),
    uniqueId: String(uniqueId || ''),
    avatarUrl,
    signature: String(u.signature || u.desc || '')
  };
}

function findUserArray(json, depth = 0) {
  if (!json || typeof json !== 'object' || depth > 3) return null;
  if (Array.isArray(json)) {
    if (json.length && json[0] && typeof json[0] === 'object' && (json[0].sec_uid || json[0].uid || json[0].nickname)) return json;
    return null;
  }
  const prefer = ['followers', 'follower_list', 'follow_list', 'users', 'user_list', 'list', 'data', 'items', 'result'];
  for (const k of prefer) {
    if (json[k] == null) continue;
    const r = findUserArray(json[k], depth + 1);
    if (r) return r;
  }
  for (const v of Object.values(json)) {
    if (Array.isArray(v) && v.length && v[0] && typeof v[0] === 'object') {
      if (v[0].sec_uid || (v[0].uid && v[0].nickname)) return v;
    }
  }
  return null;
}

function isFollowerListUrl(url) {
  if (!/douyin\.com/.test(url)) return false;
  if (/following/.test(url)) return false;
  if (/follower\/list/.test(url)) return true;
  if (/fans\/list/.test(url)) return true;
  return false;
}

/* ------------------------------------------------------------------ */
/* 抓粉丝                                                              */
/* ------------------------------------------------------------------ */

/**
 * 抓取当前账号的粉丝列表
 * @param {{ onProgress?: (p:{count:number, scroll:number, total:number|null}) => void, maxScrolls?: number }} opts
 */
async function fetchFans(opts = {}) {
  const { onProgress, maxScrolls = 320 } = opts;
  const context = await ensureContext();

  if (!(await cookieLoggedIn(context))) {
    const err = new Error('登录已失效，请先扫码登录');
    err.code = 'NOT_LOGGED_IN';
    throw err;
  }

  const page = await getPage(context);
  const collected = new Map();
  let total = null;
  let hasMore = true;
  let apiHits = 0;
  let apiCount = 0;

  const onResponse = async (res) => {
    try {
      const url = res.url();
      if (!isFollowerListUrl(url)) return;
      const ct = (res.headers()['content-type'] || '').toLowerCase();
      if (!ct.includes('json')) return;
      apiHits++;
      const json = await res.json().catch(() => null);
      if (!json) return;
      const arr = findUserArray(json);
      if (json.total != null && total == null) total = Number(json.total) || null;
      if (json.has_more != null) hasMore = !!json.has_more;
      if (!arr) return;
      for (const raw of arr) {
        const u = normalizeUser(raw);
        if (!u) continue;
        const k = u.secUid ? `sec:${u.secUid}` : `uid:${u.uid}`;
        if (!collected.has(k)) {
          collected.set(k, u);
          apiCount++;
        }
      }
      onProgress && onProgress({ count: collected.size, scroll: 0, total });
    } catch (_) {}
  };

  page.on('response', onResponse);

  try {
    // 进入个人主页
    if (!new RegExp(`^${HOME.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}/user/`).test(page.url())) {
      await page.goto(`${HOME}/user/self`, { waitUntil: 'domcontentloaded', timeout: 30000 });
      await sleep(2500);
    }

    // 点击"粉丝" tab
    let tabOpened = false;
    const tabSelectors = ['[data-e2e="user-tab-fans"]', '[role="tab"]:has-text("粉丝")', 'div:has-text("粉丝")'];
    for (const s of tabSelectors) {
      try {
        const loc = page.locator(s).first();
        if ((await loc.count()) && (await loc.isVisible().catch(() => false))) {
          await loc.click({ timeout: 3000 }).catch(() => {});
          tabOpened = true;
          break;
        }
      } catch (_) {}
    }
    if (!tabOpened) {
      // 通过 URL 参数直达
      const u = page.url().split('?')[0] + '?showTab=fans';
      await page.goto(u, { waitUntil: 'domcontentloaded', timeout: 25000 }).catch(() => {});
    }
    await sleep(2200);

    if (await cookieLoggedIn(context) === false) {
      const err = new Error('登录已失效，请重新扫码登录');
      err.code = 'NOT_LOGGED_IN';
      throw err;
    }

    let lastCount = 0;
    let stableRounds = 0;
    let verifyNotice = '';

    for (let i = 0; i < maxScrolls; i++) {
      // 每 5 轮检查一次是否弹出了安全验证（需要在浏览器窗口里手动完成）
      if (i % 5 === 0) {
        const t = await pageText(page).catch(() => '');
        verifyNotice = /请完成下列验证|验证后继续|拖动滑块|按住左边按钮/.test(t)
          ? '检测到安全验证，请在浏览器窗口中完成验证，通过后会自动继续抓取…'
          : '';
      }
      onProgress && onProgress({ count: collected.size, scroll: i + 1, total, notice: verifyNotice });

      // 双保险滚动：鼠标滚轮 + 底部元素 scrollIntoView + window.scrollBy
      await page.mouse.move(680, 520).catch(() => {});
      await page.mouse.wheel(0, 1600).catch(() => {});
      await page
        .evaluate(() => {
          const items = document.querySelectorAll('a[href*="/user/"], [data-e2e*="user"]');
          if (items.length) {
            try {
              items[items.length - 1].scrollIntoView({ block: 'end' });
            } catch (_) {}
          }
          window.scrollBy(0, 1200);
        })
        .catch(() => {});

      await sleep(700 + Math.floor(Math.random() * 400));

      if (!hasMore && apiHits > 0) break;
      if (collected.size === lastCount) {
        stableRounds++;
        if (stableRounds >= 5) break;
      } else {
        stableRounds = 0;
      }
      lastCount = collected.size;
      if (total && collected.size >= total) break;
    }

    // 等最后一批响应落地
    await sleep(1800);

    // DOM 兜底 / 补全昵称
    let domItems = [];
    try {
      domItems = await page.evaluate(() => {
        const out = [];
        document.querySelectorAll('a[href*="/user/"]').forEach((a) => {
          const href = a.getAttribute('href') || '';
          const m = href.match(/\/user\/([A-Za-z0-9_\-.]+)/);
          if (!m) return;
          const secUid = m[1];
          if (!/^MS4wLjAB/.test(secUid)) return;
          const txt = (a.innerText || '').trim();
          const lines = txt
            .split(/\n+/)
            .map((s) => s.trim())
            .filter(Boolean);
          const uniqueLine = lines.find((l) => /抖音号/.test(l)) || '';
          out.push({
            secUid,
            nickname: lines[0] || '',
            uniqueId: uniqueLine.replace(/抖音号[:：]?\s*/, ''),
            avatarUrl: (a.querySelector('img') && (a.querySelector('img').src || a.querySelector('img').getAttribute('data-src'))) || ''
          });
        });
        return out;
      });
    } catch (_) {}

    const domMap = new Map(domItems.map((d) => [d.secUid, d]));

    if (collected.size === 0) {
      // 接口一条没拿到，完全用 DOM 结果
      for (const d of domItems) {
        if (!collected.has(`sec:${d.secUid}`)) {
          collected.set(`sec:${d.secUid}`, { secUid: d.secUid, uid: '', nickname: d.nickname, uniqueId: d.uniqueId, avatarUrl: d.avatarUrl || '', signature: '' });
        }
      }
    } else {
      for (const u of collected.values()) {
        const d = domMap.get(u.secUid);
        if (!d) continue;
        if (!u.nickname) u.nickname = d.nickname;
        if (!u.uniqueId) u.uniqueId = d.uniqueId;
        if (!u.avatarUrl) u.avatarUrl = d.avatarUrl;
      }
    }

    return {
      fans: [...collected.values()],
      total,
      apiCount,
      domCount: domItems.length,
      strategy: apiCount > 0 ? 'api' : domItems.length > 0 ? 'dom' : 'none'
    };
  } finally {
    page.off('response', onResponse);
  }
}

async function closeBrowser() {
  const c = ctx;
  ctx = null;
  if (c) {
    await c.close().catch(() => {});
  }
}

// 空闲 5 分钟自动关闭浏览器释放内存（登录态已持久化在 profile 里）
setInterval(() => {
  if (!ctx) return;
  if (loginState.status === 'waiting' || loginState.status === 'scanned') return;
  if (Date.now() - lastActivity > 5 * 60 * 1000) {
    closeBrowser().catch(() => {});
  }
}, 30000).unref?.();

module.exports = {
  startLogin,
  pollLogin,
  getLoginState,
  logout,
  probeLogin,
  fetchFans,
  closeBrowser,
  readUserInfo,
  ensureContext,
  cookieLoggedIn,
  getPage,
  setLogin
};
