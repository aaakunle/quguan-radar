'use strict';

/**
 * 模拟器/真机 UI 小工具（uiautomator 文本查找 + 点击 + 截图）
 * 用法：
 *   node ui.js text                     列出当前界面可见文本及坐标
 *   node ui.js tap "文本" [--exact]     点击包含该文本的控件中心（默认第一个）
 *   node ui.js tapn "文本" 2            点击第 2 个匹配项（从 1 开始）
 *   node ui.js wait "文本" [秒]         等待文本出现
 *   node ui.js shot <输出路径>          截图
 *   node ui.js key <KEYCODE数字>        按键（如 4=返回）
 */

const { execFileSync } = require('child_process');
const fs = require('fs');
const path = require('path');

const ADB = process.env.ADB || 'C:/Users/XWZ10/AppData/Local/Android/Sdk/platform-tools/adb.exe';
const SERIAL = process.env.SERIAL || 'emulator-5554';

const adb = (args, opts = {}) => execFileSync(ADB, ['-s', SERIAL, ...args], { maxBuffer: 128 * 1024 * 1024, ...opts });
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function dumpXml() {
  try {
    adb(['shell', 'uiautomator dump /sdcard/qg_ui.xml >/dev/null 2>&1; true']);
    return adb(['exec-out', 'cat', '/sdcard/qg_ui.xml'], { encoding: 'utf8' });
  } catch (e) { return ''; }
}

function nodes() {
  const xml = dumpXml();
  const out = [];
  const re = /<node\b[^>]*>/g;
  let m;
  while ((m = re.exec(xml))) {
    const tag = m[0];
    const t = (tag.match(/text="([^"]*)"/) || [])[1] || '';
    const d = (tag.match(/content-desc="([^"]*)"/) || [])[1] || '';
    const b = (tag.match(/bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/) || []).slice(1).map(Number);
    if ((t || d) && b.length === 4) out.push({ text: t, desc: d, x1: b[0], y1: b[1], x2: b[2], y2: b[3] });
  }
  return out;
}

(async () => {
  const cmd = process.argv[2] || 'text';
  const arg = process.argv[3] || '';
  if (cmd === 'text') {
    nodes().forEach((n, i) => console.log(`${i}: "${n.text}" ${n.desc ? '(desc:' + n.desc + ')' : ''} [${n.x1},${n.y1}][${n.x2},${n.y2}]`));
  } else if (cmd === 'tap' || cmd === 'tapn') {
    const exact = process.argv.includes('--exact');
    const idx = cmd === 'tapn' ? Math.max(1, Number(process.argv[4] || 1)) : 1;
    const list = nodes().filter((n) => exact ? (n.text === arg || n.desc === arg) : (n.text.includes(arg) || n.desc.includes(arg)));
    if (!list.length) { console.log('NOT FOUND: ' + arg); process.exit(2); }
    const n = list[Math.min(idx, list.length) - 1];
    const x = Math.round((n.x1 + n.x2) / 2), y = Math.round((n.y1 + n.y2) / 2);
    adb(['shell', `input tap ${x} ${y}`]);
    console.log(`tap "${n.text || n.desc}" @ ${x},${y}`);
  } else if (cmd === 'wait') {
    const limit = Number(process.argv[4] || 15);
    const t0 = Date.now();
    while (Date.now() - t0 < limit * 1000) {
      if (nodes().some((n) => n.text.includes(arg) || n.desc.includes(arg))) { console.log('found: ' + arg + ' (' + Math.round((Date.now() - t0) / 1000) + 's)'); process.exit(0); }
      await sleep(900);
    }
    console.log('TIMEOUT waiting: ' + arg); process.exit(3);
  } else if (cmd === 'shot') {
    const file = path.resolve(arg);
    fs.mkdirSync(path.dirname(file), { recursive: true });
    const buf = adb(['exec-out', 'screencap -p']);
    fs.writeFileSync(file, buf);
    console.log('saved ' + file);
  } else if (cmd === 'key') {
    adb(['shell', 'input keyevent ' + arg]);
    console.log('key ' + arg);
  } else {
    console.log('unknown cmd');
  }
})().catch((e) => { console.error('ui.js error:', e.message); process.exit(1); });
