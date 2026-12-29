'use strict';

/**
 * CDP 实验脚本：在 App 的 WebView 页面里执行点击，同时监听网络请求与页面变化（排查用）
 * 用法：node cdp-watch.js [要执行的JS文件] [等待秒数]
 */

const fs = require('fs');
const http = require('http');

function getJson(url) {
  return new Promise((resolve, reject) => {
    http.get(url, (res) => {
      let d = '';
      res.on('data', (c) => (d += c));
      res.on('end', () => { try { resolve(JSON.parse(d)); } catch (e) { reject(e); } });
    }).on('error', reject);
  });
}

(async () => {
  const port = process.env.CDP_PORT || 9333;
  const targets = await getJson(`http://127.0.0.1:${port}/json`);
  const page = targets.find((t) => t.type === 'page' && /douyin\.com/.test(t.url || '')) || targets.find((t) => t.type === 'page');
  console.log('[target]', page.title, '|', page.url);

  const ws = new WebSocket(page.webSocketDebuggerUrl);
  let seq = 0;
  const pending = new Map();
  const reqs = [];
  const bodies = {};

  ws.onmessage = (ev) => {
    const m = JSON.parse(ev.data);
    if (m.id && pending.has(m.id)) {
      pending.get(m.id)(m);
      pending.delete(m.id);
      return;
    }
    if (m.method === 'Network.requestWillBeSent') {
      const u = m.params.request.url;
      if (/follow|fans|relation|list/i.test(u)) {
        reqs.push({ id: m.params.requestId, method: m.params.request.method, url: u.replace(/^https?:\/\/[^/]+/, '').slice(0, 220) });
      }
    }
  };
  await new Promise((res, rej) => {
    ws.onopen = res;
    ws.onerror = () => rej(new Error('ws error'));
  });
  const send = (method, params) => new Promise((resolve) => {
    const id = ++seq;
    pending.set(id, resolve);
    ws.send(JSON.stringify({ id, method, params }));
  });

  await send('Network.enable', {});
  await send('Runtime.enable', {});

  const expr = fs.readFileSync(process.argv[2], 'utf8');
  const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
  console.log('[click]', JSON.stringify(r.result && r.result.result ? r.result.result.value : r));

  const waitSec = Number(process.argv[3] || 9);
  await new Promise((res) => setTimeout(res, waitSec * 1000));

  console.log('\n[network] follow/fans 相关请求:');
  reqs.forEach((q) => console.log('  ', q.method, q.url));

  // 取几个响应的前 600 字
  for (const q of reqs.slice(0, 6)) {
    const b = await send('Network.getResponseBody', { requestId: q.id });
    const body = b.result && b.result.body ? b.result.body : '';
    if (body) console.log('\n[body]', q.url.slice(0, 90), '\n   ', body.replace(/\s+/g, ' ').slice(0, 600));
  }

  const after = await send('Runtime.evaluate', {
    expression: `(function(){
      var t = (document.body ? document.body.innerText : '').replace(/\\s+/g, ' ');
      var links = document.querySelectorAll('a[href*="/user/MS4wLjAB"]');
      var dlg = document.querySelectorAll('[role="dialog"], [class*="modal"], [class*="Modal"], [class*="dialog"], [class*="Dialog"]');
      return JSON.stringify({ href: location.href, links: links.length, dialogs: dlg.length, tail: t.slice(-500) });
    })()`,
    returnByValue: true
  });
  console.log('\n[after]', after.result && after.result.result ? after.result.result.value : JSON.stringify(after.result));

  ws.close();
  process.exit(0);
})().catch((e) => {
  console.error('cdp-watch 失败:', e.message);
  process.exit(1);
});
