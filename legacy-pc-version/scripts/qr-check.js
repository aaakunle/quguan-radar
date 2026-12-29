'use strict';
/* 桌面 Chrome 对照测试：同一网络下抖音登录二维码能否生成（判断是 IP 风控还是 WebView 问题） */
const { chromium } = require('playwright-core');
const path = require('path');
const fs = require('fs');

(async () => {
  const dir = path.join(__dirname, '..', 'data-qrcheck-profile');
  fs.mkdirSync(dir, { recursive: true });
  const ctx = await chromium.launchPersistentContext(dir, {
    channel: 'chrome', headless: false,
    viewport: { width: 1366, height: 900 }, locale: 'zh-CN',
    args: ['--disable-blink-features=AutomationControlled', '--no-first-run'],
    ignoreDefaultArgs: ['--enable-automation']
  });
  const page = ctx.pages()[0] || (await ctx.newPage());
  await page.goto('https://www.douyin.com/', { waitUntil: 'domcontentloaded', timeout: 40000 });
  await page.waitForTimeout(3000);

  const clicked = await page.evaluate(() => {
    const els = [...document.querySelectorAll('button,a,div[role="button"],div,span')];
    const hit = els.find((el) => {
      const t = (el.textContent || '').trim();
      if (t !== '登录' && t !== '立即登录' && t !== '登录/注册') return false;
      const r = el.getBoundingClientRect();
      return r.width > 0 && r.width < 220 && r.height > 0 && r.height < 80;
    });
    if (hit) { hit.click(); return true; }
    return false;
  });
  console.log('clicked 登录:', clicked);

  for (let i = 0; i < 9; i++) {
    await page.waitForTimeout(2000);
    const st = await page.evaluate(() => {
      const img = document.querySelector('#douyin_login_comp_scan_code_qrcode img, img[aria-label="二维码"]');
      const r = img ? img.getBoundingClientRect() : null;
      const body = (document.body ? document.body.innerText : '').slice(0, 1500);
      return {
        hasImg: !!img, w: r ? Math.round(r.width) : 0,
        srcLen: img ? (img.getAttribute('src') || '').length : 0,
        verify: /请完成下列验证|验证后继续|拖动滑块/.test(body)
      };
    });
    console.log('t+' + (i * 2 + 2) + 's', JSON.stringify(st));
    if (st.srcLen > 800 || st.verify) break;
  }
  await page.screenshot({ path: path.join(__dirname, '..', 'preview', 'qr-check-desktop.png') });
  await ctx.close();
})().catch((e) => { console.error('err', e.message); process.exit(1); });
