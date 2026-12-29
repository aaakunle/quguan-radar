# 取关雷达 · 抖音取关追踪

一个手机 App（PWA，可打包成 APK）：**扫码登录抖音网页版 → 抓取粉丝列表 → 与上次快照对比 → 找出取关你的账号**。

- 前端：移动端 App 界面（原生 HTML/CSS/JS + PWA，可"添加到主屏幕"全屏使用）
- 后端：Node.js + Playwright 驱动本机 Chrome/Edge 打开抖音网页版
- 存储：全部在运行服务的电脑上（`data/` 目录），不上传任何第三方

| 概览 | 取关记录 | 扫码登录 |
| --- | --- | --- |
| ![概览](preview/01-home.png) | ![取关记录](preview/04-unfollow.png) | ![扫码登录](preview/12-qr-waiting.png) |

> 以上截图来自演示模式（合成数据）。

---

## 快速开始

环境要求：Node.js ≥ 18，本机装有 **Chrome 或 Edge**（会直接驱动它，无需额外下载浏览器）。

```bash
npm install

npm run demo     # 演示模式：合成数据，不访问抖音，先看效果
npm start        # 真实模式：本机 Chrome 扫码登录 + 抓取
```

启动后终端会打印地址：

```
电脑访问：http://localhost:3000
手机访问：http://192.168.x.x:3000   （需与电脑同一 Wi-Fi）
```

手机浏览器打开 → 菜单选「添加到主屏幕」，即得到一个全屏 App 图标。

Windows 也可以直接双击 `start.bat`（真实模式）或 `start-demo.bat`（演示模式）。

---

## 真实模式使用流程

1. **手机打开 App → 点「扫码登录抖音」**
   电脑会弹出一个 Chrome 窗口打开抖音（独立配置目录，不影响你日常浏览器），程序自动点开登录弹窗并把二维码截图传回手机显示。
   - 若抖音弹出滑块安全验证：在弹出的 Chrome 窗口里手动拖一下即可，程序检测到后会自动继续。
   - 手机：用抖音 App 扫一扫 → 按提示在手机上确认；或长按/截图保存二维码图片，用扫一扫的「相册」识别。
2. **登录成功后点「立即同步粉丝」**
   - 第一次同步：建立基线快照（此时还没有取关可对比）。
   - 第二次及以后：抓取完自动与上一份快照对比，**上次在、这次不在**的粉丝就是取关账号，进入「取关」页，底部 Tab 显示未读数。
3. **管理取关账号**：搜索、未读/星标筛选、标星、标已读、全部已读、导出 CSV（Excel 可直接打开）。
4. **「粉丝」页**：最近一份快照的全部粉丝，本次新增的带「新粉」标记，可搜索、分页加载。

### 真实模式注意

- 同步时 Chrome 窗口会自动滚动粉丝列表（滚动加载，速度约 0.7 秒/屏），粉丝多时需要几分钟，进度实时显示在 App 里。
- 浏览器窗口空闲 5 分钟会自动关闭释放内存；登录态保存在 `data/chrome-profile`，重启服务不用重新扫码。
- 默认是**有头模式**（需要 Chrome 窗口可见，便于手动过滑块验证）。想后台跑：`DOUYIN_HEADLESS=1 npm start`（被风控拦截的概率更高）。
- 同步结果有**完整性保护**：若抓到数量明显少于接口返回的总数，或比上次骤降 20% 以上，会放弃本次结果并提示重试，避免误报大批取关。

---

## 打包成手机 App

### 方式一：PWA（最简单，无需 Android SDK）

手机浏览器打开服务地址 → 「添加到主屏幕」。之后像 App 一样全屏启动（manifest + Service Worker 已内置）。

### 方式二：Capacitor 打包 APK

手机需要能访问电脑的 IP（同一 Wi-Fi）。在项目根目录：

```bash
npm i -D @capacitor/cli @capacitor/core @capacitor/android
npx cap init "取关雷达" com.example.quguan --web-dir=app
npx cap add android
```

编辑生成的 `capacitor.config.json`，让 App 直接加载电脑上的服务：

```json
{
  "appId": "com.example.quguan",
  "appName": "取关雷达",
  "webDir": "app",
  "server": { "url": "http://192.168.x.x:3000", "cleartext": true }
}
```

```bash
npx cap sync android
npx cap open android     # 在 Android Studio 里 Build APK
```

> `server.url` 换成电脑的局域网地址；电脑上服务需保持运行（`npm start`）。

---

## 目录结构

```
douyin-unfollow-tracker/
├─ server/
│  ├─ index.js       Express API + 静态托管
│  ├─ store.js       JSON 存储：快照、对比、取关/新粉记录、统计、CSV 导出
│  ├─ douyin.js      Playwright：扫码登录、二维码截取、粉丝列表抓取
│  └─ demo.js        演示模式：合成粉丝数据 + 演示登录状态机
├─ app/              手机端界面（PWA）
│  ├─ index.html / app.css / app.js
│  ├─ manifest.webmanifest / sw.js
│  └─ icons/
├─ scripts/
│  ├─ api-check.js   接口链路自检（演示模式）
│  ├─ ui-check.js    手机视口走查 + 截图（演示模式）
│  ├─ check-browser.js 安装后检测本机浏览器
│  └─ debug-qr.js    抖音登录弹窗 DOM 调试工具
├─ preview/          UI 截图
└─ data/             运行时生成：state.json、chrome-profile/（登录态）
```

## 工作原理

**登录**：Playwright 以持久化 profile 启动系统 Chrome 打开 `douyin.com`，自动点击「登录」，从登录弹窗的 `#douyin_login_comp_scan_code_qrcode img` 直接读取 base64 二维码回传前端。是否登录以抖音的 `sessionid` 等 Cookie 为准。

**抓取粉丝**：不自己构造接口请求（抖音接口带 `a_bogus` 等动态签名）。驱动真实页面打开「粉丝」Tab 并持续滚动，监听页面自己发出的 `/aweme/v1/web/user/follower/list/` 响应解析粉丝（`sec_uid / 昵称 / 抖音号 / 头像 / 签名`）；同时从 DOM 的 `/user/` 链接提取作为兜底与补全。以 `sec_uid` 作为稳定主键。

**对比取关**：每次同步保存一份快照（只保留最近 15 份完整快照）。与上一份快照做集合差：
- `上次有、本次没有` → 取关记录（`type=unfollow`）
- `本次有、上次没有` → 新粉记录（`type=follow`）

每条变更带 `detectedAt`（本次快照时间）和 `lastSeenAt`（上次仍在的时间），按快照对去重；支持星标、已读、导出。

**竞态/误报保护**：抓取结果数量与接口 `total` 不符、或较上次骤降 → 拒绝写入快照并提示重试。

## API 一览

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/status` | 登录态、统计、历史快照、最近取关、同步任务 |
| POST | `/api/auth/qr` | 开始扫码登录（后台启动浏览器，立即返回） |
| GET | `/api/auth/qr` | 轮询登录状态：`starting/waiting/scanned/confirmed/expired/error`，含二维码 dataURL |
| POST | `/api/auth/logout` | 退出登录（清 Cookie、关浏览器，保留历史数据） |
| POST | `/api/sync` | 启动同步任务 |
| GET | `/api/sync/status` | 同步进度与结果 |
| GET | `/api/changes?type=unfollow&filter=all\|unread\|starred&q=` | 取关/新粉记录 |
| POST | `/api/changes/:id/star` · `/ack` | 星标 / 已读 |
| POST | `/api/changes/ack-all` | 全部已读 |
| GET | `/api/fans?q=` | 最新快照的粉丝列表（带 `isNew`） |
| GET | `/api/export?what=unfollow\|follow\|fans` | 导出 CSV（UTF-8 BOM） |
| POST | `/api/reset` | 清空快照与记录（保留登录态） |

## 自检

```bash
npm run demo              # 终端 1
node scripts/api-check.js # 终端 2：接口链路 30+ 项断言
node scripts/ui-check.js  # 终端 2：手机视口走查并输出 preview/*.png
```

## 环境变量

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `PORT` | `3000` | 服务端口 |
| `HOST` | `0.0.0.0` | 监听地址（手机访问需 0.0.0.0） |
| `DOUYIN_DATA_DIR` | `./data` | 数据目录；如 `E:\douyin-data` 放非系统盘可避免文件被锁时报错 |
| `DOUYIN_HEADLESS` | 未设置（有头） | 设为 `1` 无头运行 |
| `CHROME_PATH` | 自动探测 | 指定浏览器可执行文件 |

## 已知限制

- 抖音网页版结构与风控会变：二维码/粉丝列表选择器集中在 `server/douyin.js` 顶部几处，失效时改那里；`scripts/debug-qr.js` 可 dump 登录弹窗 DOM 帮助排查。
- 粉丝数很多时一次同步要数分钟（页面滚动加载 + 随机间隔，上限 320 次滚动）；单次最多翻完页面能加载出来的部分。
- 服务必须跑在一台常开的电脑上；手机和电脑需同一网络（或自行做内网穿透/反代）。
- 演示模式数据为本地合成，仅用于体验界面与流程。
- 本工具仅用于管理自己账号的粉丝数据，请遵守抖音平台规则，合理控制同步频率，不要用于批量抓取他人数据。
