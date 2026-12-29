'use strict';
/* 临时调试脚本：打开抖音登录弹窗，dump 二维码区域的完整 DOM 结构 */
const { chromium } = require('playwright-core');
const path = require('path');
const fs = require('fs');

(async () => {
  const dir = path.join(__dirname, '..', 'data-debug-profile');
  fs.mkdirSync(dir, { recursive: true });
  const ctx = await chromium.launchPersistentContext(dir, {
    channel: 'chrome',
    headless: false,
    viewport: { width: 1366, height: 900 },
    locale: 'zh-CN',
    args: ['--disable-blink-features=AutomationControlled', '--no-first-run'],
    ignoreDefaultArgs: ['--enable-automation']
  });
  const page = ctx.pages()[0] || (await ctx.newPage());
  await page.goto('https://www.douyin.com', { waitUntil: 'domcontentloaded', timeout: 40000 });
  await page.waitForTimeout(4000);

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
  console.log('clicked login:', clicked);
  await page.waitForTimeout(10000);

  const detail = await page.evaluate(() => {
    const root =
      document.querySelector('#douyin_login_comp_scan_code_container') ||
      document.querySelector('#animate_qrcode_container') ||
      document.querySelector('[id*="qrcode"]');
    if (!root) return { error: 'no root' };
    const walk = [];
    const visit = (el, depth) => {
      const r = el.getBoundingClientRect();
      const cs = getComputedStyle(el);
      const cn = el.className && el.className.baseVal !== undefined ? el.className.baseVal : el.className;
      walk.push({
        d: depth,
        tag: el.tagName,
        id: el.id,
        cls: String(cn || '').slice(0, 70),
        w: Math.round(r.width),
        h: Math.round(r.height),
        bg: cs.backgroundImage.slice(0, 60),
        src: el.getAttribute && el.getAttribute('src') ? String(el.getAttribute('src')).slice(0, 60) : undefined
      });
      if (depth < 7) [...el.children].forEach((c) => visit(c, depth + 1));
    };
    visit(root, 0);
    return { rootHtml: root.outerHTML.replace(/\s+/g, ' ').slice(0, 1500), walk: walk.slice(0, 45) };
  });
  console.log('DETAIL:', JSON.stringify(detail, null, 1));

  await page.screenshot({ path: path.join(__dirname, '..', 'preview', 'live-debug.png') });
  await ctx.close();
})().catch((e) => {
  console.error('debug err', e.message);
  process.exit(1);
});
