'use strict';

/**
 * 通过 Chrome DevTools Protocol 在 App 的 WebView 里执行一段 JS（排查用）
 * 前提：App 已开启 WebView 调试，并已执行 adb forward tcp:9333 localabstract:webview_devtools_remote_<pid>
 * 用法：node cdp-eval.js <表达式文件.js>  或  node cdp-eval.js -e "js表达式"
 */

const fs = require('fs');
const http = require('http');

function getJson(url) {
  return new Promise((resolve, reject) => {
    http.get(url, (res) => {
      let data = '';
      res.on('data', (c) => (data += c));
      res.on('end', () => {
        try { resolve(JSON.parse(data)); } catch (e) { reject(e); }
      });
    }).on('error', reject);
  });
}

(async () => {
  const port = process.env.CDP_PORT || 9333;
  const targets = await getJson(`http://127.0.0.1:${port}/json`);
  const page = targets.find((t) => t.type === 'page' && /douyin\.com/.test(t.url || '')) || targets.find((t) => t.type === 'page');
  if (!page) throw new Error('没有找到可调试的页面');
  console.log('[target]', page.title, '|', page.url);

  let expr;
  if (process.argv[2] === '-e') expr = process.argv[3];
  else expr = fs.readFileSync(process.argv[2], 'utf8');

  const ws = new WebSocket(page.webSocketDebuggerUrl);
  let seq = 0;
  const pending = new Map();
  await new Promise((resolve, reject) => {
    ws.onopen = resolve;
    ws.onerror = (e) => reject(new Error('ws error'));
    ws.onmessage = (ev) => {
      const m = JSON.parse(ev.data);
      if (m.id && pending.has(m.id)) {
        pending.get(m.id)(m);
        pending.delete(m.id);
      }
    };
  });

  const send = (method, params) => new Promise((resolve) => {
    const id = ++seq;
    pending.set(id, resolve);
    ws.send(JSON.stringify({ id, method, params }));
  });

  const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
  const res = r.result || {};
  if (res.exceptionDetails) {
    console.error('JS 异常:', JSON.stringify(res.exceptionDetails).slice(0, 500));
  }
  let v = res.result ? res.result.value : undefined;
  if (typeof v === 'string') {
    try { v = JSON.parse(v); } catch (e) {}
  }
  console.log(typeof v === 'string' ? v : JSON.stringify(v, null, 1));
  ws.close();
  process.exit(0);
})().catch((e) => {
  console.error('cdp-eval 失败:', e.message);
  process.exit(1);
});
