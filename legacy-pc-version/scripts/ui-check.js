'use strict';

/**
 * 界面自检脚本：
 * 用本机 Chrome 打开手机视口，依次截图各页面，并在演示模式下走一遍
 * 「退出登录 → 扫码 → 自动登录 → 同步 → 查看取关」全流程，收集控制台错误。
 *
 * 用法：先启动服务（npm run demo），再执行 node scripts/ui-check.js
 */

const { chromium } = require('playwright-core');
const path = require('path');
const fs = require('fs');

const BASE = process.env.BASE_URL || 'http://localhost:3000';
const OUT = path.join(__dirname, '..', 'preview');

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

async function main() {
  fs.mkdirSync(OUT, { recursive: true });
  const browser = await chromium.launch({ channel: 'chrome', headless: true });

  // ---------- 1. 生成 PWA 图标 PNG ----------
  {
    const svg = fs.readFileSync(path.join(__dirname, '..', 'app', 'icons', 'icon.svg'), 'utf8');
    const c = await browser.newContext({ viewport: { width: 512, height: 512 }, deviceScaleFactor: 1 });
    const p = await c.newPage();
    await p.setContent(`<body style="margin:0;background:transparent">${svg}</body>`);
    await p.screenshot({ path: path.join(__dirname, '..', 'app', 'icons', 'icon-512.png'), clip: { x: 0, y: 0, width: 512, height: 512 }, omitBackground: true });
    await p.setViewportSize({ width: 192, height: 192 });
    await p.screenshot({ path: path.join(__dirname, '..', 'app', 'icons', 'icon-192.png'), clip: { x: 0, y: 0, width: 192, height: 192 }, omitBackground: true });
    await c.close();
    console.log('[icon] 已生成 icon-192.png / icon-512.png');
  }

  // ---------- 2. 手机视口走查 ----------
  const ctx = await browser.newContext({
    viewport: { width: 390, height: 844 },
    deviceScaleFactor: 2,
    isMobile: true,
    hasTouch: true,
    locale: 'zh-CN'
  });
  const page = await ctx.newPage();

  const errors = [];
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push('[console] ' + m.text());
  });
  page.on('pageerror', (e) => errors.push('[pageerror] ' + e.message));

  await page.goto(BASE, { waitUntil: 'networkidle' });
  await sleep(900);

  const bad = [];
  const shot = async (name) => {
    await page.screenshot({ path: path.join(OUT, name) });
    console.log('[shot]', name);
  };

  // 首页
  await shot('01-home.png');
  const homeText = await page.locator('#home-body').innerText();
  if (!/立即同步粉丝|抓取第一份/.test(homeText)) bad.push('首页未显示同步按钮：' + homeText.slice(0, 80));

  // 同步（演示模式约 2s 完成）
  await page.locator('[data-act="sync"]').first().click();
  await sleep(700);
  await shot('02-syncing.png');
  await page.waitForFunction(() => {
    const t = document.querySelector('#sync-slot');
    return t && !!t.querySelector('[data-act="sync"]');
  }, null, { timeout: 20000 });
  await sleep(600);
  await shot('03-after-sync.png');

  // 取关页
  await page.locator('.tab[data-go="unfollow"]').click();
  await sleep(800);
  await shot('04-unfollow.png');
  const rowCount = await page.locator('#unfollow-list .row').count();
  console.log('[check] 取关列表行数:', rowCount);
  if (rowCount === 0) bad.push('取关列表为空');

  // 星标 + 已读
  if (rowCount > 0) {
    const first = page.locator('#unfollow-list .row').first();
    await first.locator('[data-act="star"]').click();
    await sleep(500);
    await page.locator('#unfollow-list .row').first().locator('[data-act="ack"]').click();
    await sleep(600);
    await shot('05-unfollow-starred.png');
    // 切到未读
    await page.locator('#unfollow-seg [data-filter="unread"]').click();
    await sleep(600);
    await shot('06-unfollow-unread.png');
    await page.locator('#unfollow-seg [data-filter="all"]').click();
    await sleep(400);
    // 搜索
    await page.fill('#unfollow-q', 'zzzz-not-exist');
    await sleep(700);
    const emptyVisible = await page.locator('#unfollow-list .empty').count();
    if (!emptyVisible) bad.push('搜索无结果时未显示空状态');
    await shot('07-unfollow-empty.png');
    await page.fill('#unfollow-q', '');
    await sleep(700);
  }

  // 粉丝页
  await page.locator('.tab[data-go="fans"]').click();
  await sleep(900);
  await shot('08-fans.png');
  const fanRows = await page.locator('#fans-list .row').count();
  console.log('[check] 粉丝列表行数:', fanRows);
  if (fanRows === 0) bad.push('粉丝列表为空');

  // 我的页
  await page.locator('.tab[data-go="me"]').click();
  await sleep(700);
  await shot('09-me.png');

  // 退出 → 未登录态 → 扫码弹层 → 自动登录（演示）
  await page.locator('#view-me [data-act="logout"]').click();
  await sleep(300);
  await shot('10-confirm.png');
  await page.locator('#confirm-ok').click();
  await sleep(900);
  await page.locator('.tab[data-go="home"]').click();
  await sleep(600);
  await shot('11-guest.png');

  await page.locator('#view-home [data-act="login"]').first().click();
  await sleep(600);
  await shot('12-qr-waiting.png');
  await sleep(2600);
  await shot('13-qr-scanned.png');
  await page.waitForFunction(() => document.querySelector('#qr-mask').hidden === true, null, { timeout: 15000 });
  await sleep(900);
  await shot('14-logged-in-again.png');

  if (errors.length) {
    console.log('\n[console errors]');
    errors.forEach((e) => console.log('  ' + e));
  } else {
    console.log('\n[ok] 无控制台错误');
  }
  if (bad.length) {
    console.log('\n[FAIL]');
    bad.forEach((b) => console.log('  - ' + b));
  } else {
    console.log('[ok] 关键 UI 断言全部通过');
  }

  await browser.close();
  process.exit(bad.length || errors.length ? 1 : 0);
}

main().catch((e) => {
  console.error('[ui-check] 异常:', e);
  process.exit(1);
});
