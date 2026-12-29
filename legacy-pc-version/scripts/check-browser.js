/**
 * 安装后自检：确认本机有可用的 Chrome / Edge（Playwright 会直接驱动它，无需额外下载浏览器）
 */
const fs = require('fs');
const path = require('path');
const os = require('os');

const candidates = [
  process.env.CHROME_PATH,
  'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
  'C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe',
  path.join(os.homedir(), 'AppData\\Local\\Google\\Chrome\\Application\\chrome.exe'),
  'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
  'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe',
  '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
  '/usr/bin/google-chrome',
  '/usr/bin/chromium-browser',
  '/usr/bin/chromium'
].filter(Boolean);

const found = candidates.find((p) => {
  try {
    return fs.existsSync(p);
  } catch {
    return false;
  }
});

if (found) {
  console.log('[check-browser] 找到系统浏览器:', found);
} else {
  console.log('[check-browser] 未找到本机 Chrome/Edge。请先安装 Chrome 或 Edge（推荐），或执行 npm i playwright && npx playwright install chromium 下载内置浏览器。');
}
