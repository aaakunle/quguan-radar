#!/usr/bin/env node
'use strict';

/**
 * 取关雷达 · APK 构建脚本（不依赖 Gradle / Maven，只用 Android SDK 官方命令行工具）
 *
 * 流程：aapt2 编译资源 → aapt2 link → javac → d8 → 打 dex 进 APK → zipalign → apksigner 签名
 * 依赖：JDK 17+（javac/java/keytool），Android SDK build-tools + platform（ANDROID_HOME 或默认位置）
 *
 * 用法：node build.js  [--debug]
 *   --debug  用 debug 密钥签名（默认使用 keystore/quguan.jks，不存在会自动生成）
 */

const fs = require('fs');
const path = require('path');
const { spawnSync } = require('child_process');

const ROOT = __dirname;                                   // .../android
const PROJECT_ROOT = path.join(ROOT, '..');
const BUILD = path.join(ROOT, 'build');
const DIST = path.join(PROJECT_ROOT, 'dist');
const VERSION = '1.6.1';
const APK_NAME = `quguan-radar-v${VERSION}.apk`;
const KEY_ALIAS = 'quguan';
const KEY_PASS = 'quguan123456';

const IS_WIN = process.platform === 'win32';
const EXE = IS_WIN ? '.exe' : '';

function findSdk() {
  const cands = [
    process.env.ANDROID_HOME,
    process.env.ANDROID_SDK_ROOT,
    path.join(process.env.LOCALAPPDATA || '', 'Android', 'Sdk'),
    path.join(process.env.HOME || '', 'Android', 'Sdk')
  ].filter(Boolean);
  for (const c of cands) if (fs.existsSync(c)) return c;
  throw new Error('未找到 Android SDK：请设置环境变量 ANDROID_HOME 指向 SDK 目录');
}

function latestDir(parent) {
  if (!fs.existsSync(parent)) return null;
  const dirs = fs.readdirSync(parent).filter((d) => fs.statSync(path.join(parent, d)).isDirectory()).sort();
  return dirs.length ? path.join(parent, dirs[dirs.length - 1]) : null;
}

function run(cmd, args, opts = {}) {
  const r = spawnSync(cmd, args, { stdio: 'inherit', ...opts });
  if (r.error) throw r.error;
  if (r.status !== 0) throw new Error(`${path.basename(cmd)} 退出码 ${r.status}`);
}

function walk(dir, out = []) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) walk(p, out);
    else out.push(p);
  }
  return out;
}

function main() {
  const debugSign = process.argv.includes('--debug');

  const sdk = findSdk();
  const btDir = latestDir(path.join(sdk, 'build-tools'));
  const pfDir = latestDir(path.join(sdk, 'platforms'));
  if (!btDir) throw new Error('SDK 缺少 build-tools，请先安装');
  if (!pfDir) throw new Error('SDK 缺少 platforms，请先安装');

  const aapt2 = path.join(btDir, 'aapt2' + EXE);
  const zipalign = path.join(btDir, 'zipalign' + EXE);
  const d8Jar = path.join(btDir, 'lib', 'd8.jar');
  const apksignerJar = path.join(btDir, 'lib', 'apksigner.jar');
  const androidJar = path.join(pfDir, 'android.jar');
  for (const f of [aapt2, zipalign, d8Jar, apksignerJar, androidJar]) {
    if (!fs.existsSync(f)) throw new Error('缺少构建组件: ' + f);
  }
  console.log(`SDK: ${sdk}`);
  console.log(`build-tools: ${path.basename(btDir)}  platform: ${path.basename(pfDir)}`);

  // 0. 清理中间产物
  fs.rmSync(BUILD, { recursive: true, force: true });
  fs.mkdirSync(path.join(BUILD, 'gen'), { recursive: true });
  fs.mkdirSync(path.join(BUILD, 'classes'), { recursive: true });
  fs.mkdirSync(path.join(BUILD, 'dex'), { recursive: true });
  fs.mkdirSync(DIST, { recursive: true });

  // 1. 编译资源
  console.log('\n[1/7] aapt2 compile ...');
  run(aapt2, ['compile', '--dir', 'res', '-o', path.join(BUILD, 'res.zip')], { cwd: ROOT });

  // 2. 链接资源 + assets，生成 R.java 与基础 APK
  console.log('[2/7] aapt2 link ...');
  run(aapt2, [
    'link',
    '-o', path.join(BUILD, 'base.apk'),
    '-I', androidJar,
    '--manifest', 'AndroidManifest.xml',
    '-R', path.join(BUILD, 'res.zip'),
    '-A', 'assets',
    '--java', path.join(BUILD, 'gen'),
    '--auto-add-overlay'
  ], { cwd: ROOT });

  // 3. 编译 Java
  console.log('[3/7] javac ...');
  const sources = [
    ...walk(path.join(ROOT, 'java')).filter((f) => f.endsWith('.java')),
    ...walk(path.join(BUILD, 'gen')).filter((f) => f.endsWith('.java'))
  ];
  fs.writeFileSync(path.join(BUILD, 'sources.txt'), sources.map((s) => '"' + s.replace(/\\/g, '/') + '"').join('\n'), 'utf8');
  // 用 --release 8 + classpath=android.jar：lambda 的 invokedynamic 由 D8 负责脱糖
  run('javac', [
    '-encoding', 'UTF-8',
    '--release', '8',
    '-classpath', androidJar,
    '-d', path.join(BUILD, 'classes'),
    '@' + path.join(BUILD, 'sources.txt')
  ], { cwd: ROOT });

  // 4. dex
  console.log('[4/7] d8 ...');
  const classes = walk(path.join(BUILD, 'classes')).filter((f) => f.endsWith('.class'));
  run('java', [
    '-cp', d8Jar, 'com.android.tools.r8.D8',
    '--release', '--lib', androidJar, '--min-api', '26',
    '--output', path.join(BUILD, 'dex'),
    ...classes
  ], { cwd: ROOT });

  // 5. 把 classes.dex 追加进 APK
  console.log('[5/7] 打包 classes.dex ...');
  run('python', [
    '-c',
    'import sys, zipfile; z = zipfile.ZipFile(sys.argv[1], "a", zipfile.ZIP_DEFLATED); z.write(sys.argv[2], "classes.dex"); z.close()',
    path.join(BUILD, 'base.apk'),
    path.join(BUILD, 'dex', 'classes.dex')
  ], { cwd: ROOT });

  // 6. zipalign
  console.log('[6/7] zipalign ...');
  run(zipalign, ['-f', '-p', '4', path.join(BUILD, 'base.apk'), path.join(BUILD, 'aligned.apk')], { cwd: ROOT });

  // 7. 签名
  console.log('[7/7] apksigner ...');
  let ksPath;
  let ksPass;
  let keyPass;
  let alias;
  if (debugSign) {
    ksPath = path.join(process.env.USERPROFILE || process.env.HOME || ROOT, '.android', 'debug.keystore');
    if (!fs.existsSync(ksPath)) {
      fs.mkdirSync(path.dirname(ksPath), { recursive: true });
      run('keytool', ['-genkeypair', '-keystore', ksPath, '-alias', 'androiddebugkey', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000', '-storepass', 'android', '-keypass', 'android', '-dname', 'CN=Android Debug,O=Android,C=US']);
    }
    alias = 'androiddebugkey';
    ksPass = 'android';
    keyPass = 'android';
  } else {
    const ksDir = path.join(ROOT, 'keystore');
    fs.mkdirSync(ksDir, { recursive: true });
    ksPath = path.join(ksDir, 'quguan.jks');
    if (!fs.existsSync(ksPath)) {
      console.log('  生成签名密钥 keystore/quguan.jks ...');
      run('keytool', [
        '-genkeypair', '-keystore', ksPath, '-alias', KEY_ALIAS,
        '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
        '-storepass', KEY_PASS, '-keypass', KEY_PASS,
        '-dname', 'CN=QuGuan Radar, OU=Personal, O=Personal, L=Local, S=Local, C=CN'
      ]);
    }
    alias = KEY_ALIAS;
    ksPass = KEY_PASS;
    keyPass = KEY_PASS;
  }

  const outApk = path.join(DIST, APK_NAME);
  if (fs.existsSync(outApk)) fs.unlinkSync(outApk);
  run('java', [
    '-jar', apksignerJar, 'sign',
    '--ks', ksPath,
    '--ks-key-alias', alias,
    '--ks-pass', 'pass:' + ksPass,
    '--key-pass', 'pass:' + keyPass,
    '--v1-signing-enabled', 'true',
    '--v2-signing-enabled', 'true',
    '--out', outApk,
    path.join(BUILD, 'aligned.apk')
  ], { cwd: ROOT });

  // 校验
  console.log('\n校验签名：');
  run('java', ['-jar', apksignerJar, 'verify', '--verbose', '--print-certs', outApk], { cwd: ROOT });

  const size = fs.statSync(outApk).size;
  console.log(`\n✓ 构建完成：${outApk}`);
  console.log(`  APK 大小：${(size / 1024).toFixed(1)} KB`);

  // 输出 badging 摘要
  const r = spawnSync(aapt2, ['dump', 'badging', outApk], { encoding: 'utf8' });
  if (r.status === 0 && r.stdout) {
    const lines = r.stdout.split(/\r?\n/).filter((l) => /^(package|application-label|sdkVersion|targetSdkVersion|launchable-activity|uses-permission)/.test(l));
    console.log('\n' + lines.slice(0, 12).join('\n'));
  }
}

try {
  main();
} catch (e) {
  console.error('\n✗ 构建失败：' + (e && e.message ? e.message : e));
  process.exit(1);
}
