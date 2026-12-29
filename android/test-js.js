'use strict';

/**
 * 对 android/assets/js/*.js 注入脚本做桌面端单测（用 Chrome 无头 + 本地 mock 页面）
 * 用法：node test-js.js
 */

const fs = require('fs');
const path = require('path');

// playwright-core 装在归档的旧版目录里（legacy-pc-version/node_modules）；优先当前解析，找不到再从那里加载
let chromium;
try {
  chromium = require('playwright-core').chromium;
} catch (e) {
  chromium = require(path.join(__dirname, '..', 'legacy-pc-version', 'node_modules', 'playwright-core')).chromium;
}

const JS_DIR = path.join(__dirname, 'assets', 'js');
const read = (n) => fs.readFileSync(path.join(JS_DIR, n), 'utf8');

const results = [];
function ok(cond, msg) {
  results.push({ cond: !!cond, msg });
  console.log((cond ? '  ✓ ' : '  ✗ ') + msg);
}

const FAKE_QR = 'data:image/png;base64,' + 'A'.repeat(900);

(async () => {
  const browser = await chromium.launch({ channel: 'chrome', headless: true });
  const ctx = await browser.newContext({ viewport: { width: 1366, height: 800 } });
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));

  /* ---------- 1. hook.js：XHR / fetch 拦截 follower/list（含 store_page.sink_risk_uids） ---------- */
  await page.route('**/list/**', (route) => {
    const url = route.request().url();
    if (/following/.test(url)) {
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ followers: [{ uid: 99, sec_uid: 'MS4wLjABAAAA_99', nickname: '关注的人' }] }) });
      return;
    }
    const pageNo = url.includes('page=2') ? 2 : 1;
    // 模拟真实响应：store_page 是「JSON 字符串」，里面 sink_risk_uids 含一个超过 JS 安全整数的 19 位 uid
    const sink1 = '{"sink_risk_uids":[90001,7720947055468643365]}';
    const sink2 = '{"sink_risk_uids":[90002,1]}'; // 90002 新增隐藏；1 已是公开粉丝（应为公开优先，不改成隐藏）
    const body = pageNo === 1
      ? '{"status_code":0,"has_more":1,"total":5,"store_page":' + JSON.stringify(sink1) + ',"followers":['
        + '{"uid":"1","sec_uid":"MS4wLjABAAAA_1","nickname":"用户一","unique_id":"u1","avatar_thumb":{"url_list":["https://x/1.jpg"]}},'
        + '{"uid":"2","sec_uid":"MS4wLjABAAAA_2","nickname":"用户二","short_id":"22"},'
        + '{"uid":"3","sec_uid":"MS4wLjABAAAA_3","nickname":"用户三","unique_id":"u3"}'
        + ']}'
      : '{"status_code":0,"has_more":0,"total":7,"mix_count":999,"real_fans_count":999,"store_page":' + JSON.stringify(sink2) + ',"followers":['
        + '{"uid":"4","sec_uid":"MS4wLjABAAAA_4","nickname":"用户四","unique_id":"u4"}]}';
    route.fulfill({ status: 200, contentType: 'application/json', body });
  });

  // 隐藏账号资料接口 mock：90001 成功、7720947055468643365 成功（无头像）、90002 无资料
  await page.route('**/profile/other/**', (route) => {
    const uid = new URL(route.request().url()).searchParams.get('user_id');
    let body;
    if (uid === '90001') body = { status_code: 0, user: { uid: '90001', sec_uid: 'MS4wLjABAAAA_H1', nickname: '隐藏甲', unique_id: 'hide_a', follow_status: 2, avatar_thumb: { url_list: ['https://x/h1.jpg'] } } };
    else if (uid === '1') body = { status_code: 0, user: { uid: '1', sec_uid: 'MS4wLjABAAAA_1', nickname: '用户一改名', unique_id: 'u1_new', avatar_thumb: { url_list: ['https://x/1new.jpg'] } } };
    else if (uid === '2') body = { status_code: 0, user: { uid: '2', sec_uid: 'MS4wLjABAAAA_2', nickname: '用户二改名', unique_id: '0', short_id: '22', avatar_thumb: { url_list: ['https://x/2new.jpg'] } } };
    else if (uid === '7720947055468643365') body = { status_code: 0, user: { uid: uid, sec_uid: 'MS4wLjABAAAA_BIG', nickname: '隐藏大号', unique_id: 'hide_big', avatar_thumb: { url_list: [] } } };
    else body = { status_code: 0, user: null };
    route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) });
  });

  // 本地 mock 页面（同源，避免跨域）
  await page.route('https://mock.local/**', (route) => {
    if (route.request().resourceType() === 'document') {
      route.fulfill({ status: 200, contentType: 'text/html', body: '<html><body></body></html>' });
    } else {
      route.fallback();
    }
  });
  await page.goto('https://mock.local/');
  await page.addScriptTag({ content: read('hook.js') });

  // 触发 XHR（第一页）
  await page.evaluate(() => {
    window.__out = {};
    const x = new XMLHttpRequest();
    x.open('GET', 'https://mock.local/aweme/v1/web/user/follower/list/?page=1');
    x.onload = () => { window.__out.xhr1 = true; };
    x.send();
  });
  await page.waitForFunction(() => window.__out && window.__out.xhr1);
  await page.waitForTimeout(150);

  let snap = JSON.parse(await page.evaluate(() => window.__qg.snapshot()));
  ok(Object.keys(snap.fans).length === 5, '第一页：3 位公开 + 2 位 sink_risk 隐藏 = 5');
  ok(snap.fans.find((f) => f.secUid === 'MS4wLjABAAAA_1').nickname === '用户一', '昵称解析正确');
  ok(snap.fans.find((f) => f.secUid === 'MS4wLjABAAAA_2').uniqueId === '22', 'short_id 作为抖音号兜底');
  ok(snap.fans.find((f) => f.uid === '1').hidden === false, 'followers 里的粉丝 hidden=false');
  ok(snap.fans.some((f) => f.uid === '7720947055468643365' && f.hidden === true), 'sink_risk_uids 大 uid 按原文保留（无精度丢失）且 hidden=true');
  ok(snap.fans.some((f) => f.uid === '90001' && f.hidden === true && !f.nickname), 'sink_risk 隐藏粉丝没有昵称、只有 uid');
  ok(snap.count === 5 && snap.hidden === 2, 'count=5（公开+隐藏）hidden=2');
  ok(snap.hasMore === true, 'has_more=1 → hasMore true');
  ok(snap.total === 5, 'total 解析正确');
  ok(snap.ended === false, 'has_more=1 → ended false');

  // 触发 fetch（第二页）
  await page.evaluate(() => window.fetch('https://mock.local/aweme/v1/web/user/follower/list/?page=2'));
  await page.waitForTimeout(250);
  snap = JSON.parse(await page.evaluate(() => window.__qg.snapshot()));
  ok(Object.keys(snap.fans).length === 7 && snap.count === 7, 'fetch hook 捕获第二页（公开+隐藏去重后共 7 位）');
  ok(snap.hidden === 3, 'hidden=3（90001、7720947055468643365、90002）');
  ok(snap.fans.find((f) => f.uid === '1').hidden === false && snap.fans.find((f) => f.uid === '1').nickname === '用户一', '同一 uid 同时出现在 sink 与 followers 时保持公开信息（不算隐藏）');
  ok(snap.hasMore === false && snap.ended === true, 'has_more=0 → hasMore false 且 ended=true（列表到底）');
  ok(snap.total === 7, '第 2 页 mix_count/real_fans_count 不被当作 total（仍以 total=7 为准）');

  // 重复同一条不重复计数
  await page.evaluate(() => {
    const x = new XMLHttpRequest();
    x.open('GET', 'https://mock.local/aweme/v1/web/user/follower/list/?page=1');
    x.send();
  });
  await page.waitForTimeout(250);
  snap = JSON.parse(await page.evaluate(() => window.__qg.snapshot()));
  ok(Object.keys(snap.fans).length === 7 && snap.count === 7 && snap.hidden === 3, '重复页不重复计数（count=7, hidden=3）');

  // following/list 不得被误捕获
  await page.evaluate(() => window.fetch('https://mock.local/aweme/v1/web/user/following/list/?page=1'));
  await page.waitForTimeout(200);
  snap = JSON.parse(await page.evaluate(() => window.__qg.snapshot()));
  ok(!snap.fans.find((f) => f.nickname === '关注的人'), 'following/list 不被误当作粉丝');

  /* ---------- 1b. resolve_hidden.js：按 uid 补全隐藏账号资料 ---------- */
  await page.addScriptTag({ content: read('resolve_hidden.js') });
  // 上次快照已知的隐藏账号资料先合并（90003 不再请求）
  await page.evaluate(() => {
    window.__qg.__toFan({ uid: '90003' }, true);
    window.__qg.__recount();
    window.__qg.resolveHidden(JSON.stringify([{ uid: '90003', nickname: '已知号', uniqueId: 'known_u', secUid: 'MS4wLjABAAAA_K', avatar: 'https://x/k.jpg' }]));
  });
  await page.waitForFunction(() => window.__qg.rhState && window.__qg.rhState().finished === true, { timeout: 20000 });
  let rh = await page.evaluate(() => JSON.stringify(window.__qg.rhState()));
  await page.evaluate(() => window.__qg.resolveHidden('[]'));
  await page.waitForFunction(() => window.__qg.rhState && window.__qg.rhState().finished === true, { timeout: 20000 });
  snap = JSON.parse(await page.evaluate(() => window.__qg.snapshot()));
  const h1 = snap.fans.find((f) => f.uid === '90001');
  const hb = snap.fans.find((f) => f.uid === '7720947055468643365');
  const h2 = snap.fans.find((f) => f.uid === '90002');
  const h3 = snap.fans.find((f) => f.uid === '90003');
  ok(h1 && h1.nickname === '隐藏甲' && h1.uniqueId === 'hide_a' && h1.avatar === 'https://x/h1.jpg' && h1.secUid === 'MS4wLjABAAAA_H1' && h1.resolved === true, 'uid 补全成功：昵称/抖音号/头像/sec_uid/resolved');
  ok(hb && hb.nickname === '隐藏大号' && hb.uniqueId === 'hide_big' && hb.avatar === '' && hb.resolved === true, '19 位大 uid 同样可补全（无头像时 avatar 为空、保留兜底头像）');
  ok(snap.fans.find((f) => f.uid === '1').avatar === 'https://x/1.jpg', '公开粉丝头像 URL 解析（avatar_thumb.url_list[0]）');
  ok(h2 && h2.nickname === '' && !h2.resolved, '接口无资料（已注销/封禁等）→ 保持未补全，不写入假数据');
  ok(h3 && h3.nickname === '已知号' && h3.uniqueId === 'known_u' && h3.avatar === 'https://x/k.jpg' && h3.resolved === true, '上次快照已知资料直接合并（不重复请求）');
  ok(Object.keys(snap.fans).length === 8 && snap.hidden === 4 && h1.hidden === true, '补全不改变数量（8 位、隐藏 4）与 hidden 标记');
  ok(rh.indexOf('total') >= 0, 'rhState 可读（用于进度轮询）');

  /* ---------- 1c. refresh_profiles.js：按 UID 批量刷新昵称/抖音号/头像 ---------- */
  await page.addScriptTag({ content: read('refresh_profiles.js') });
  const rfs = await page.evaluate(() => window.__rf.start(JSON.stringify([{ uid: '1' }, { uid: '2' }, { uid: '90001' }, { uid: '777' }])));
  ok(rfs === 'started', 'refresh_profiles start 返回 started');
  await page.waitForFunction(() => window.__rf.state && JSON.parse(window.__rf.state()).finished === true, { timeout: 20000 });
  const rfSt = JSON.parse(await page.evaluate(() => window.__rf.state()));
  const rfOut = JSON.parse(await page.evaluate(() => window.__rf.result()));
  ok(rfSt.total === 4 && rfSt.done === 4 && rfSt.ok === 3 && rfSt.fail === 1, '刷新进度：4 个 uid 中 3 成功 1 失败（无资料计数 fail）');
  ok(rfOut['1'] && rfOut['1'].nickname === '用户一改名' && rfOut['1'].uniqueId === 'u1_new' && rfOut['1'].avatar === 'https://x/1new.jpg' && rfOut['1'].secUid === 'MS4wLjABAAAA_1', 'uid=1 刷新：昵称/抖音号/头像/sec_uid');
  ok(rfOut['2'] && rfOut['2'].nickname === '用户二改名' && rfOut['2'].uniqueId === '22', 'unique_id=0 时用 short_id 兜底（uid=2 → 22）');
  ok(rfOut['90001'] && rfOut['90001'].nickname === '隐藏甲', '隐藏账号同样可刷新');
  ok(rfOut['777'] === undefined, '接口无资料（777）不出现在结果中');
  ok((await page.evaluate(() => window.__rf.start([]))) === 'empty' && JSON.parse(await page.evaluate(() => window.__rf.state())).finished === true, '空名单立即 finished');

  /* ---------- 2. login_probe.js：从页面找二维码 ---------- */
  await page.setContent(`
    <div id="douyin_login_comp_scan_code_qrcode">
      <img id="qr" aria-label="二维码" width="180" height="180">
      <span><img src="data:image/svg+xml;base64,AAAA" width="40" height="40"></span>
    </div>`);
  await page.evaluate((q) => { document.getElementById('qr').src = q; }, FAKE_QR);
  let probe = JSON.parse(await page.evaluate(read('login_probe.js')));
  ok(probe.qr === FAKE_QR, 'login_probe 定位到二维码 dataURL');
  ok(probe.expired === false && probe.verify === false, '无过期/验证时标志为 false');

  // 验证码文案
  await page.evaluate(() => { document.body.innerHTML = '<div>请完成下列验证后继续</div>'; });
  probe = JSON.parse(await page.evaluate(read('login_probe.js')));
  ok(probe.verify === true && !probe.qr, '识别滑块验证提示');

  // 过期文案
  await page.evaluate(() => { document.body.innerHTML = '<div>二维码已过期</div>'; });
  probe = JSON.parse(await page.evaluate(read('login_probe.js')));
  ok(probe.expired === true, '识别二维码已过期');

  /* ---------- 3. read_user.js ---------- */
  await page.setContent(`
    <h1>我的昵称</h1>
    <div>抖音号：dy_12345</div>
    <div>粉丝 186</div>`);
  await page.evaluate(() => { history.replaceState(null, '', '/user/MS4wLjABAAAA_SELF'); });
  const ru = JSON.parse(await page.evaluate(read('read_user.js')));
  // 注意：page.evaluate 内 location.href 为真实的 example.com + /user/... 路径
  ok(ru.secUid === 'MS4wLjABAAAA_SELF', 'read_user 解析 secUid：' + ru.secUid);
  ok(ru.nickname === '我的昵称', 'read_user 解析昵称：' + ru.nickname);
  ok(ru.uniqueId === 'dy_12345', 'read_user 解析抖音号：' + ru.uniqueId);

  /* ---------- 4. click_login.js / click_fans_tab.js ---------- */
  await page.setContent(`
    <button id="btn-login" style="width:80px;height:36px">登录</button>
    <div id="fans-stat" data-e2e="user-info-fans" style="width:95px;height:24px">粉丝 286</div>
    <div id="other-fans" style="width:60px;height:24px">粉丝</div>
    <script>
      window.__clicked = [];
      document.getElementById('btn-login').addEventListener('click', () => window.__clicked.push('login'));
      document.getElementById('fans-stat').addEventListener('click', () => window.__clicked.push('fans'));
      document.getElementById('other-fans').addEventListener('click', () => window.__clicked.push('wrong'));
    </script>`);
  const c1 = await page.evaluate(read('click_login.js'));
  const c2 = await page.evaluate(read('click_fans_tab.js'));
  const clicked = await page.evaluate(() => window.__clicked);
  ok(c1 === '1' && clicked.includes('login'), 'click_login 点中「登录」按钮');
  ok(c2 === '1' && clicked.includes('fans') && !clicked.includes('wrong'), 'click_fans_tab 点中 [data-e2e="user-info-fans"]（不点无 e2e 的「粉丝」文本）');

  /* ---------- 5. dom_fans.js ---------- */
  await page.setContent(`
    <a href="/user/MS4wLjABAAAA_A?from=x"><span>甲粉丝</span><span>抖音号：dy_a</span></a>
    <a href="/user/MS4wLjABAAAA_B"><span>乙粉丝</span><span>抖音号：dy_b</span></a>
    <a href="/user/MS4wLjABAAAA_A"><span>甲粉丝(重复)</span></a>
    <a href="/user/OTHER123"><span>非目标</span></a>
    <a href="/video/123"><span>视频</span></a>`);
  const dom = JSON.parse(await page.evaluate(read('dom_fans.js')));
  ok(dom.length === 2, 'DOM 兜底提取 2 位（去重 + 过滤非 MS4wLjAB 链接）');
  ok(dom[0].secUid === 'MS4wLjABAAAA_A' && dom[0].nickname === '甲粉丝' && dom[0].uniqueId === 'dy_a', 'DOM 兜底字段解析正确');

  /* ---------- 6. viewport.js / scroll.js / verify.js ---------- */
  await page.setContent('<meta name="viewport" content="width=device-width"><div style="height:5000px">x</div>');
  await page.evaluate(read('viewport.js'));
  const vp = await page.evaluate(() => document.querySelector('meta[name=viewport]').content);
  ok(vp.includes('width=1366'), 'viewport.js 将视口改为 1366 宽：' + vp.slice(0, 30));
  const sy = await page.evaluate(read('scroll.js'));
  await page.waitForTimeout(120);
  const scrolled = await page.evaluate(() => window.scrollY);
  ok(sy === '1' && scrolled > 0, 'scroll.js 无弹窗时滚动整页（scrollY=' + scrolled + '）');

  // 粉丝列表弹窗存在时，应滚动弹窗容器
  await page.setContent(`
    <div style="height:3000px">page</div>
    <div data-e2e="user-fans-container" id="fbox" style="height:100px;overflow-y:auto"><div style="height:2000px">list</div></div>`);
  const sy2 = await page.evaluate(read('scroll.js'));
  const boxTop = await page.evaluate(() => document.getElementById('fbox').scrollTop);
  ok(sy2 === 'box' && boxTop > 0, 'scroll.js 优先滚动粉丝弹窗容器 [data-e2e="user-fans-container"]（scrollTop=' + Math.round(boxTop) + '）');
  await page.setContent('<div>正常页面</div>');
  ok((await page.evaluate(read('verify.js'))) === '0', 'verify.js 正常页返回 0');
  await page.setContent('<div>请完成下列验证后继续</div>');
  ok((await page.evaluate(read('verify.js'))) === '1', 'verify.js 验证页返回 1');

  ok(errors.length === 0, '无页面 JS 报错' + (errors.length ? '：' + errors.join(' | ') : ''));

  await browser.close();
  const failed = results.filter((r) => !r.cond);
  console.log(failed.length ? `\n✗ ${failed.length} 项失败` : '\n✓ 全部通过');
  process.exit(failed.length ? 1 : 0);
})().catch((e) => {
  console.error('test-js 异常:', e);
  process.exit(1);
});
