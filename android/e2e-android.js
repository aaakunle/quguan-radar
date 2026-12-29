'use strict';

/**
 * 模拟器端到端走查：用 adb + uiautomator 在真实 Android 设备/模拟器上操作 App 并截图
 * 用法：node e2e-android.js [demo|webview|all]
 * 环境变量：ADB（adb 路径）、SERIAL（默认 emulator-5554）
 */
const { execFileSync } = require('child_process');
const fs = require('fs');
const path = require('path');

const OUT = path.join(__dirname, '..', 'preview');
const ADB = process.env.ADB || path.join(process.env.LOCALAPPDATA || '', 'Android', 'Sdk', 'platform-tools', 'adb.exe');
const SERIAL = process.env.SERIAL || 'emulator-5554';
const PKG = 'com.quguan.radar';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function adb(args, opts = {}) {
  return execFileSync(ADB, ['-s', SERIAL, ...args], {
    encoding: opts.binary ? 'buffer' : 'utf8',
    maxBuffer: 128 * 1024 * 1024
  });
}
const shell = (cmd) => adb(['shell', cmd]);

function shot(name) {
  const buf = adb(['exec-out', 'screencap', '-p'], { binary: true });
  fs.writeFileSync(path.join(OUT, name), buf);
  console.log('  [shot]', name);
}

function dumpNodes() {
  for (let i = 0; i < 3; i++) {
    try {
      // 该模拟器上 uiautomator dump 写完文件后会段错误（退出码 139），所以要忽略退出码
      try {
        shell('uiautomator dump /sdcard/qg_ui.xml >/dev/null 2>&1; true');
      } catch (e) {}
      const xml = adb(['exec-out', 'cat', '/sdcard/qg_ui.xml']);
      if (!xml || xml.indexOf('<hierarchy') < 0) continue;
      const nodes = [];
      const re = /<node[^>]*?text="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/g;
      let m;
      while ((m = re.exec(xml))) nodes.push({ text: m[1], x1: +m[2], y1: +m[3], x2: +m[4], y2: +m[5] });
      const re2 = /<node[^>]*?content-desc="([^"]+)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/g;
      while ((m = re2.exec(xml))) nodes.push({ text: m[1], x1: +m[2], y1: +m[3], x2: +m[4], y2: +m[5] });
      return nodes;
    } catch (e) {
      // uiautomator 偶尔在动画中失败，稍后重试
    }
  }
  return [];
}

async function tapText(text, opts = {}) {
  const { exact = false, index = 0, wait = 550, contains = true } = opts;
  const all = dumpNodes();
  const match = all.filter((n) => (exact ? n.text === text : contains ? n.text.includes(text) : false));
  if (!match.length) {
    console.log(`  [miss] 找不到文本 "${text}"（当前节点文本：${all.map((n) => n.text).filter(Boolean).slice(0, 12).join(' | ')}）`);
    return false;
  }
  const n = match[Math.min(index, match.length - 1)];
  const x = Math.round((n.x1 + n.x2) / 2);
  const y = Math.round((n.y1 + n.y2) / 2);
  shell(`input tap ${x} ${y}`);
  console.log(`  [tap] "${n.text}" @ ${x},${y}`);
  await sleep(wait);
  return true;
}

function hasText(text) {
  return dumpNodes().some((n) => n.text.includes(text));
}

/** 轮询等待 App 内二维码面板出现（App 顶栏状态文字变为「请用抖音 App 扫码登录」） */
async function waitQr(maxSec, label) {
  const t0 = Date.now();
  while (Date.now() - t0 < maxSec * 1000) {
    await sleep(2500);
    const ok = hasText('请用抖音 App 扫码登录');
    console.log(`  [${label}] t+${Math.round((Date.now() - t0) / 1000)}s ${ok ? '✔ 二维码已显示' : '…'}`);
    if (ok) return true;
  }
  return false;
}

function launch() {
  shell(`am force-stop ${PKG}`);
  shell(`am start -n ${PKG}/.MainActivity`);
}

async function main() {
  const mode = process.argv[2] || 'all';
  fs.mkdirSync(OUT, { recursive: true });

  shell(`pm clear ${PKG}`);
  launch();
  await sleep(2500);
  shot('android-01-home-guest.png');

  if (mode === 'all' || mode === 'webview') {
    /* ---------- 真实登录流程：打开内嵌抖音网页版 ---------- */
    console.log('\n[webview] 打开扫码登录（真实访问抖音）');
    await tapText('扫码登录抖音', { exact: true, wait: 4500 });
    shot('android-web-01-opening.png');

    const ok1 = await waitQr(100, '首次取码');
    shot('android-web-02-login.png');

    if (ok1) {
      // 保存二维码到相册（验证 MediaStore 路径）
      await tapText('保存到相册', { exact: true, wait: 1200 });
      shot('android-web-03b-saved.png');
      try {
        console.log('  Pictures:', shell('ls -la "/sdcard/Pictures/取关雷达" 2>&1 | tail -2').trim());
      } catch (e) {}

      // 刷新二维码（验证重新取码）
      await tapText('刷新二维码', { exact: true, wait: 1500 });
      const ok2 = await waitQr(100, '刷新后取码');
      shot('android-web-03c-refreshed.png');
      console.log('  刷新后：' + (ok2 ? '✔ 二维码已重新出现' : '✗ 未检测到二维码'));
    }

    // 取消，返回首页
    shell('input keyevent 4');
    await sleep(1200);
    shot('android-web-04-after-back.png');
  }

  if (mode === 'all' || mode === 'demo') {
    /* ---------- 演示数据流程 ---------- */
    console.log('\n[demo] 生成演示数据');
    launch();
    await sleep(1800);
    await tapText('我的', { exact: true, wait: 900 });
    shot('android-03-me.png');
    await tapText('生成演示数据', { wait: 700 });
    shot('android-04-confirm.png');
    await tapText('生成', { exact: true, wait: 1300 });
    shot('android-05-home-demo.png');

    console.log('\n[demo] 模拟同步');
    await tapText('立即同步粉丝', { wait: 650 });
    shot('android-06-syncing.png');
    await sleep(2300);
    shot('android-07-synced.png');

    console.log('\n[demo] 取关页');
    await tapText('取关', { exact: true, wait: 900 });
    shot('android-08-unfollow.png');
    await tapText('未读', { wait: 800 });
    shot('android-09-unfollow-unread.png');
    await tapText('全部 ', { wait: 800 });
    await tapText('☆', { index: 0, wait: 900 });
    shot('android-10-after-star.png');
    await tapText('星标', { wait: 900 });
    shot('android-11-starred-filter.png');
    await tapText('全部 ', { wait: 800 });

    console.log('\n[demo] 粉丝页');
    await tapText('粉丝', { exact: true, wait: 1000 });
    shot('android-12-fans.png');
    await tapText('加载更多', { wait: 900 });
    shot('android-13-fans-more.png');

    console.log('\n[demo] 导出 CSV');
    await tapText('我的', { exact: true, wait: 900 });
    await tapText('导出取关记录', { wait: 900 });
    shot('android-14-export-toast.png');
    try {
      console.log('  Download 目录:', shell('ls -la /sdcard/Download 2>/dev/null | grep -i quguan | tail -3').trim());
    } catch (e) {}

    console.log('\n[demo] 清空数据');
    shell('input swipe 540 1500 540 600 250');
    await sleep(500);
    await tapText('清空快照与记录', { wait: 700 });
    await tapText('清空', { exact: true, wait: 1000 });
    shot('android-15-cleared.png');
  }

  console.log('\n完成');
}

main().catch((e) => {
  console.error('e2e 异常:', e.message);
  process.exit(1);
});
