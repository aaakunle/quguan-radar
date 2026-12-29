# 取关雷达 · 抖音取关追踪（Android 独立版）

**完全在手机上独立运行的 Android App**：在 App 内扫码登录抖音网页版 → 抓取粉丝列表 → 与上次快照对比 → 找出取关你的账号。不需要电脑配合、不需要服务器、不依赖任何第三方 SDK。

| 安装包 | 大小 | 包名 | 版本 | 签名 |
| --- | --- | --- | --- | --- |
| [`dist/quguan-radar-v1.6.1.apk`](dist/quguan-radar-v1.6.1.apk) | 242 KB | `com.quguan.radar` | 1.6.1 | v2 + v3（RSA 2048） |

- SHA-256：`bd21c1a7c212ef4e8678f8c0a4902541e622e5c7d0b4740a14af8441d0a5b4a1`
- 源码压缩包：[`dist/quguan-radar-v1.6.1-src.zip`](dist/quguan-radar-v1.6.1-src.zip)（含 `android/` 全部源码、测试脚本、签名密钥与 README；解压后在根目录执行 `node android/build.js` 即可重建）
- minSdk 26（Android 8.0+），targetSdk 36；纯 Java + Android Framework，**零第三方依赖**
- 源码全部在 [`android/`](android)，一条命令即可重新构建

| 概览（266 位） | 粉丝列表：头像 + 昵称 + 抖音号 + UID | 隐藏账号按 UID 补全资料 |
| --- | --- | --- |
| ![概览](preview/v12-03-home.png) | ![粉丝列表](preview/v12-01-fans-avatars.png) | ![隐藏账号](preview/v12-02-hidden-resolved.png) |

| 粉丝列表（每行右侧「主页 ›」） | 点「主页」在 App 内打开抖音主页 | 隐藏账号的主页也能打开 |
| --- | --- | --- |
| ![粉丝列表](preview/v14-01-fans-visit-btn.png) | ![主页](preview/v142-01-profile-3col.png) | ![隐藏账号主页](preview/v142-02-hidden-profile.png) |

| 粉丝页：导入 / 导出 / 刷新资料 + 备注 | 导入名单与备注（v1.5.0 实测；v1.5.1 起改为手动刷新） |
| --- | --- |
| ![备注](preview/v150-01-fans-note.png) | ![导入刷新](preview/v150-02-import-refreshed.png) |

| 备注弹窗：文字 + 多张图片（v1.6.0） | 点缩略图看大图 | 取关页每行也有「主页 ›」 |
| --- | --- | --- |
| ![备注多图](preview/v160-02-note-images.png) | ![看大图](preview/v160-03-note-preview.png) | ![取关页主页按钮](preview/v160-04-unfollow-visit.png) |

---

## 一、安装与使用

### 1. 安装

把 `dist/quguan-radar-v1.6.1.apk` 传到手机，点击安装（需在系统里允许"安装未知来源应用"）。
或连上电脑用 adb：`adb install -r dist/quguan-radar-v1.6.1.apk`。

> 从旧版升级：直接覆盖安装即可（同一签名，保留登录和数据）。从 v1.1.0 升级到 v1.2.0 后点一次「立即同步粉丝」：约 30 秒抓完 266 位后，会继续用隐藏账号的 uid 补全其昵称/抖音号/头像（85 位约 48 秒，之后每次同步自动复用这些资料、不再重复请求）。旧快照（无头像）也会在本次同步后补齐头像与 UID 展示。
>
> 从 v1.2.0 升级到 v1.3.0：覆盖安装即可（数据、登录保留）。v1.3.0 只是修正底部导航「图标与文字居中对齐」，并把对比键收紧为只用不可变的 `uid`（缺 uid 时用 `sec_uid`），昵称/抖音号完全不参与匹配；升级后无需重新同步。
>
> 升级说明：覆盖安装即可（同一签名，数据、登录保留），无需重新同步。粉丝列表每行右侧的「**主页 ›**」按钮会在 App 内置浏览器（已登录状态）打开该用户抖音主页：按 **980 宽桌面布局整体适配屏幕**（不做放大裁剪，每行 3 个作品，侧边栏/资料区完整显示）；内置浏览器采用**顶栏 + 网页上下排布**，顶栏不再遮挡网页；左上角 `‹` 或系统返回键回到粉丝列表。
>
> 升级到 v1.5.x：粉丝列表新增**备注**（点击每行的「＋ 添加备注」）、**导入 CSV / 导出 CSV / 刷新资料**按钮。导出内容为 `昵称,备注,uid,抖音号`。**导出与导入都不联网、不会自动刷新资料**；需要更新昵称、抖音号与头像时，手动点「刷新资料」（按 UID 从抖音逐个刷新）。备注按 uid 保存在本机，重新同步、改昵称都不会丢；「清空快照与记录」会保留备注。
>
> 升级到 v1.6.0：**备注支持文字 + 多张图片**（每条最多 9 张，弹窗内「＋ 添加图片」可一次多选、点缩略图看大图、点 × 删除）；新增 **导出备注(含图) / 导入备注(含图)**（ZIP 备注包，含全部备注文字与图片，按 UID 合并）；**取关列表（含概览页"最近取关"）每行也加了「主页 ›」按钮**；「我的 → 清理缓存」可查看并清理内置浏览器缓存，缓存超过 60MB 时还会自动清理。旧版纯文字备注自动兼容，无需任何操作。
>
> v1.6.1：修复底部导航「取关」红点角标被裁切、显示不全的问题（图标容器加高，红点改为在图标右上角内完整绘制）。

### 2. 想先看效果：演示模式

打开 App → 右下角 **我的** → **生成演示数据** → 确认。会生成本地合成的 3 份历史快照（不访问抖音），首页立刻有数据。
之后在首页点 **立即同步粉丝** 会模拟一次同步（随机掉 1~3 位、涨 0~2 位），可以体验完整的取关对比流程。随时可在"我的 → 清空快照与记录"清掉。

### 3. 真实使用流程

1. 首页点 **扫码登录抖音**。App 会在内置页面里打开抖音网页版并自动弹出登录框，抓到二维码后显示在 App 中央。
2. 扫码两种方式：
   - 用**另一台设备**上的抖音扫一扫直接扫屏幕；
   - 或者点 **保存到相册**（存到 `相册/Pictures/取关雷达/`），再在手机抖音里 **扫一扫 → 相册** 选这张图。
3. 手机上确认登录 → App 自动读取账号信息并回到首页。
4. 点 **立即同步粉丝**：App 在内置页面里打开你的个人主页 → 自动点顶部资料区的「**粉丝 N**」统计弹出粉丝列表 → 自动把列表滚到底（直到"暂时没有更多了"），顶部实时显示"已抓取 N 位粉丝 / 共 266"；随后显示"正在补全隐藏账号资料（x/85）…"，用隐藏账号的 uid 在已登录页面里查询公开资料，补全其昵称、抖音号、头像。全程数据都在手机里。
5. **第一次同步只建立基线**；第二次及以后每次同步会与上一份快照对比：
   - 上次在、这次不在 → **取关**（取关页，显示未读角标）
   - 这次在、上次不在 → **新粉**（粉丝页带"新粉"标记）
6. **取关页**：全部 / 未读 / 星标 筛选，搜索，单条星标、标已读，底部"全部标为已读"，右上角导出 CSV。每条记录右侧有「**主页 ›**」按钮，点开在 App 内置浏览器（已登录态）查看该用户抖音主页（概览页的"最近取关"卡片同样有）。
7. **粉丝页**：最近一份快照的全部粉丝（公开 181 + 平台隐藏 85 = 266）。每行显示 **头像、昵称、抖音号、UID**（真实头像取自资料里的 avatar_thumb；隐藏账号补全后同样显示真实资料，并在右侧带「平台隐藏」小标），搜索支持昵称 / 抖音号 / UID **/ 备注**，分页加载；每行右侧有「**主页 ›**」按钮，点开在 App 内置浏览器（已登录态）查看该用户的抖音主页（`https://www.douyin.com/user/<sec_uid>`），隐藏账号补全 sec_uid 后同样可访问，返回键回到列表。每行 UID 下方是**备注行**：点「＋ 添加备注」打开编辑弹窗——可输入多行文字，并可添加**最多 9 张图片**（「＋ 添加图片」调用系统图片选择器，支持一次多选；图片自动按 EXIF 摆正并压缩到最长边 1600 像素后存入 App 私有目录 `files/notes/`，点缩略图看大图、点 × 删除；取消编辑时新加的图片会被删掉）。备注按 uid 保存在本机，同步或改昵称都不会丢；行内显示为「备注：文字 [N图]」或「备注：[N 张图片]」。
   - **导出 CSV**：直接写出 `昵称,备注,uid,抖音号` 四列到「下载」目录（`quguan_fans_*.csv`，UTF-8 带 BOM，Excel/WPS 可直接打开）；备注列只含文字；不联网、不自动刷新（要最新昵称/头像请先点「刷新资料」）。
   - **导入 CSV**：用系统文件选择器选一份上述格式的 CSV（有表头时按表头识别列；无表头按 昵称,备注,uid,抖音号 顺序）。导入会用文件中的名单重建当前粉丝列表（作为基线，**不产生取关记录**）、按 uid 写入备注文字（**已有多图备注里的图片会保留**）；无 uid 的行会被跳过。导入**不会自动刷新**，需要更新昵称/抖音号/头像时再点「刷新资料」。
   - **导出备注(含图)**：把全部备注（文字 + 图片）打包为 ZIP 备注包 `quguan_notes_*.zip` 写入「下载」目录（内含 `notes.json` 清单 + `images/` 原始图片）；不联网、不改动数据。粉丝页第二行按钮或「我的 → 导出备注(含图)」均可。
   - **导入备注(含图)**：选一份备注包 ZIP，按 UID 合并——包里有的 uid 用包里的文字与图片覆盖，包里没有的备注保留不动；不影响粉丝名单、快照与登录状态。图片会重新校验格式与大小（单张 ≤20MB、单条 ≤20 张），失败自动清理已写出的文件。
   - **刷新资料**（唯一会按 UID 刷新资料的操作）：手动点击并确认后，按 UID 从抖音刷新当前快照全部粉丝的昵称、抖音号与头像并保存（不重新抓取粉丝列表，不影响取关对比，266 位约 2 分钟）。
8. **我的**：账号；数据导出（取关记录 / 新粉记录 / 粉丝列表 CSV / 导入粉丝列表 / 导出备注(含图) / 导入备注(含图)，写到"下载"目录，可直接用 Excel / WPS 打开）；退出登录（同时清掉抖音网页的 Cookie、localStorage/IndexedDB 等站点数据与网页缓存）；**清空快照与记录**（保留登录状态与备注）；**清理缓存**（显示当前缓存大小，点击一键清理，不影响登录、快照与备注）；原理说明。

> 说明 1：同一台手机想在 App 里直接扫码，必须用"保存到相册 → 抖音扫一扫 → 相册"这条路径（抖音扫码入口不支持扫自己屏幕）。有另一台设备时直接扫最快。
>
> 说明 2（粉丝数口径与隐藏账号补全）：抖音网页版接口会把一批被标记为风险的粉丝（`store_page.sink_risk_uids`）**从公开列表里剔除**，只返回 uid；但它们仍计入平台粉丝总数。实测某账号：公开列表 **181** 位 + 平台隐藏 **85** 位 = 接口 `total` **266**，与手机抖音 App 显示的粉丝数一致。
>
> 同步结束后，App 会用这些 uid 在已登录页面内查询公开资料接口（`/aweme/v1/web/user/profile/other/?user_id=<uid>`），**补全隐藏账号的昵称、抖音号、头像和 sec_uid**（实测 85/85 全部补全）——所以隐藏账号在粉丝页也能看到头像、昵称、抖音号、UID；只有接口确实查不到的（如已注销/封禁）才保留「平台隐藏账号 · UID · 未公开展示」。

---

## 二、工作原理

| 环节 | 做法 |
| --- | --- |
| 打开抖音 | App 内置 `WebView`，用**桌面 Chrome UA** + 注入 `viewport width=1366` 让抖音按桌面版渲染（`assets/js/viewport.js`） |
| 扫码登录 | 注入 `click_login.js` 自动点开登录弹窗；`login_probe.js` 按 `#douyin_login_comp_scan_code_qrcode img[aria-label="二维码"]` 读取二维码 `data:image/png` 的 dataURL → 原生解码显示 + 最近邻放大存相册；登录态以 WebView Cookie（`sessionid`+`uid_tt`/`sid_guard`）为准并持久化；`read_user.js` 读取昵称/抖音号/sec_uid |
| 抓取粉丝 | 不伪造签名请求：打开 `www.douyin.com/user/self?showTab=fans`，点个人主页顶部资料区的「粉丝 N」统计（`[data-e2e="user-info-fans"]`）弹出粉丝列表弹窗，再反复把弹窗容器（`[data-e2e="user-fans-container"]`）滚到底触发分页加载。`hook.js` 劫持页面的 `XMLHttpRequest` / `fetch`，只挑 `follower/list`（排除 `following`）的响应解析 `followers`（`sec_uid / uid / nickname / unique_id / avatar_thumb`），并**从响应原文按文本提取 `store_page.sink_risk_uids`**（被平台隐藏的粉丝 uid，可能是 19 位大整数，不能经 `JSON.parse` 以免丢精度）；两边统一以 `uid` 为主键合并去重；直到接口返回 `has_more=false`（"暂时没有更多了"）才认定抓取完整。`dom_fans.js` 作为兜底 |
| 补全隐藏账号 | 同步抓完后、进入收尾前先执行 `resolve_hidden.js`：对只有 uid 的平台隐藏粉丝，逐个在已登录页面内 `fetch("/aweme/v1/web/user/profile/other/?device_platform=webapp&aid=6383&channel=channel_pc_web&user_id=<uid>&source=channel_pc_web")`（间隔 0.18 秒、单个超时 8 秒），成功则回填 昵称 / 抖音号 / sec_uid / 头像 / `resolved=true`；查不到（注销/封禁等）保持原样、下次同步再试。上次快照里已补全的隐藏资料作为 known 传入页面合并，之后同步不再重复请求；整轮上限 150 秒，超时用已拿到的部分继续 |
| 对比取关 | 每次同步存一份快照（最多 15 份），与上一份做集合差；快照含公开粉丝与平台隐藏粉丝（`hidden` 标记）。**匹配只按不可变的 `uid`**（`Store.keyOf`，缺 uid 才退回同样不可变的 `sec_uid`），昵称、抖音号只用于显示/搜索、绝不参与匹配，改名不会误报取关/新粉。变更记录带 `detectedAt`（本次快照时间）与 `lastSeenAt`（上次仍在时间），按快照对去重，支持星标/已读，最多保留 3000 条 |
| 防误报 | ① 列表必须滚到底（`has_more=false`，`complete` 标志）；② 抓到总数（公开 + 平台隐藏 uid）需与接口 `total` 一致（±2%/3 位容差）；③ 人数比上次骤降超过 20%（且 ≥20 位）→ 任一不满足就**放弃本次结果**并提示重试。同一账号无论公开/隐藏状态切换，都按 `uid` 认定为同一个人，不会误报「取关 + 新粉」 |
| 口径升级 | 旧版（v1.0.0）快照只含公开列表（`full=false`），与完整口径不可比：新版本首次同步会自动丢弃旧快照与旧记录、按 266 口径重建基线（登录保留） |
| 粉丝备注 | `Store.notes`（`state.json` 的 `notes` 字段）：`uid -> {t: 文字, i: [图片文件名]}`，兼容 v1.5.x 的纯文字字符串；图片文件存放在私有目录 `files/notes/`，`state.json` 只存文件名，与快照解耦，重新同步/刷新资料/导入后仍保留。界面点击备注行弹出编辑框：多行文字 + 最多 9 张图片（`ACTION_GET_CONTENT` + `EXTRA_ALLOW_MULTIPLE` 多选 → `ExifInterface` 摆正 → 最长边 1600px 白底 JPEG q88，单张约 100~400KB → `files/notes/<uid>_<时间>_<序号>_<随机>.jpg`）；点缩略图看大图、点 × 删除；取消编辑删除新加图片，保存/清除时删除被移除的旧图片，App 启动时 `cleanupOrphanNoteImages` 清理异常退出遗留的孤立图片；搜索也会匹配备注文字 |
| 导入导出粉丝 | 导出 `Store.csv("fans")` → `昵称,备注,uid,抖音号`（备注列只含文字；UTF-8 BOM，字段加引号转义，不联网）；导入 `Store.importFansCsv` 自带的 CSV 解析器（支持 BOM/CRLF/引号/字段内逗号与换行，表头识别列），按 uid 去重建快照（source=import，基线、不对比）并写入备注文字（保留已有多图备注的图片）；导入导出均不联网、不自动刷新 |
| 备注包（含图） | `NotePack.java`：导出 `NotePack.exportTo` 生成 ZIP（`notes.json`：uid、昵称、抖音号、文字、图片路径列表；`images/`：原始图片字节），先写临时文件再复制到「下载」目录（`quguan_notes_*.zip`）；导入 `NotePack.importFrom` 两遍读 ZIP（第一遍读清单，第二遍只读清单里列出的图片），校验类型字段、单张 ≤20MB、单条 ≤20 张、总大小 ≤600MB、图片魔数（JPEG/PNG/GIF/WEBP），用新文件名写入 `files/notes/`，再 `Store.applyNotePack` 按 uid 合并（覆盖文字与图片、删除被替换的旧图、清理孤立图、保存） |
| 按 UID 刷新资料 | `mode=4`：复用已登录 WebView（不在抖音页时先开 `www.douyin.com` 首页）→ 注入 `refresh_profiles.js`，逐个 `fetch("/aweme/v1/web/user/profile/other/?...&user_id=<uid>")`（间隔 0.15 秒、单个超时 8 秒、整轮上限 420 秒），结果 `{uid:{nickname,uniqueId,secUid,avatar}}` 回传 → `Store.applyProfileUpdates` 写回最新快照（只更新资料字段，不动 uid/隐藏标记/对比记录）。仅由粉丝页手动「刷新资料」按钮触发 |
| 查看主页 | 粉丝行与**取关行**（取关页、概览页"最近取关"）右侧「主页 ›」按钮（有 `sec_uid` 才显示；取关记录缺 sec_uid 时按 uid 从最新快照补找）→ 复用 App 内置 WebView（已登录态）打开 `https://www.douyin.com/user/<sec_uid>`；浏览模式 `mode=3`：只加载页面 + 注入 `profile_viewport.js`（`width=980`，按桌面布局整体适配屏幕，每行 3 个作品，不做放大裁剪），不注入抓包 hook、不触发登录/同步逻辑；覆盖层采用 `LinearLayout` 垂直排布（顶栏 + 进度条 + WebView），网页从顶栏下方开始，不会被顶栏遮挡；页面里可继续点作品/导航；左上角 `‹` 或系统返回键 → `cancelWebFlow()` 停止加载并收起覆盖层，回到原列表 |
| 存储 | 全部在 App 私有目录：`files/state.json`（单文件 JSON，`org.json` 读写）、`files/notes/*.jpg`（备注图片）；无任何网络上传；导出 CSV / 备注包走系统 `MediaStore` 写入"下载"目录 |
| 缓存与占用 | ① `state.json`：最多 15 份快照 + 3000 条变更，实测 10 份快照（267 位/份）约 650KB，上限约 1.5MB；② 备注图片：按用户添加的数量增长（每张约 100~400KB，≤9 张/条），删除备注/清除备注/取消编辑/启动时都会删文件，不会残留；③ 头像：仅内存 `LruCache` 8MB，不落盘；④ 内置 WebView HTTP 缓存（`cache/WebView/Default/HTTP Cache`）：由 Chromium 磁盘缓存按上限自动淘汰（实测连续同步：16.9 → 20.3 → 22.6 → 23.3 → 23.3 → 23.0 MB 后不再增长），App 启动与每次同步/刷新结束后检查 `cacheDir`，超过 60MB 自动 `clearCache(true)`；「我的 → 清理缓存」可手动清理（实测 17.9MB → 53KB，登录态与数据不受影响）；⑤ 抖音网页站点数据（`app_webview/`：IndexedDB / File System / localStorage / Service Worker / Cookies）：由浏览器配额管理，实测数天使用后在 12~15MB 间波动（含固定 4MB 的 `BrowserMetrics-spare.pma`），退出登录时 `WebStorage.deleteAllData()` + `clearCache(true)` + 清 Cookie 一并清理；⑥ 手动导出的 CSV / 备注包 / 二维码图片留在「下载」或相册，属用户文件，需自行删除 |

所有注入脚本都是可读的纯 JS，位于 `android/assets/js/`，抖音改版时只需要改这里。

**为什么不用无头浏览器 / 逆向接口？** Android 上没法跑 Playwright；直接构造抖音接口请求需要 `a_bogus` 等动态签名，属于绕过平台风控，既不可靠也不合适。用 WebView 驱动真实页面、监听页面自己的请求是更稳且合规边界更清晰的做法。

---

## 三、从源码构建

### 环境

- JDK 17+（`javac` / `java` / `keytool` 在 PATH 中）
- Android SDK：`build-tools`（含 aapt2 / d8 / zipalign / apksigner）和 `platforms/android-36`
  - SDK 位置：环境变量 `ANDROID_HOME`，或默认 `%LOCALAPPDATA%\Android\Sdk`
  - 本次构建用的是 `build-tools;36.0.0` + `platforms;android-36`（从 `dl.google.com/android/repository/` 直接下载的官方压缩包）
- **不需要 Gradle / Maven**，不需要任何第三方库

### 一条命令构建

```bash
node android/build.js
```

流程：`aapt2 compile` → `aapt2 link`（含 assets、生成 R.java）→ `javac --release 8` → `d8`（脱糖 lambda）→ 追加 `classes.dex` → `zipalign` → `apksigner sign` → 自动执行 `apksigner verify` 与 `aapt2 dump badging`。
产物输出到 `dist/quguan-radar-v1.6.1.apk`。

### 签名

- 默认使用 `android/keystore/quguan.jks`（别名 `quguan`，store/key 密码 `quguan123456`），首次构建会自动用 `keytool` 生成。
- 这个密钥是随仓库提供的**测试签名**，要正式分发请换成你自己的 keystore（并妥善保管，后续升级必须同一签名才能覆盖安装）。
- 想用 debug 密钥：`node android/build.js --debug`。

### 源码结构

```
android/
├─ AndroidManifest.xml            权限：INTERNET、ACCESS_NETWORK_STATE
├─ java/com/quguan/radar/
│  ├─ MainActivity.java           4 个页面（概览/取关/粉丝/我的）+ WebView 覆盖层 + 全部交互（纯代码构建 UI）
│  ├─ DouyinEngine.java           WebView 引擎：桌面 UA、登录状态机、二维码探测、hook 注入、滚动抓取、超时/重试
│  ├─ Store.java                  数据层：快照、集合差对比、变更记录、筛选、CSV、备注（文字+图片）、JSON 持久化
│  ├─ NotePack.java               备注包（ZIP）：备注文字 + 图片的打包导出 / 校验导入
│  ├─ DemoData.java               演示数据（合成粉丝 + 随机同步）
│  ├─ QrUtils.java                dataURL → Bitmap，最近邻放大（保证二维码锐利可扫）
│  ├─ Avatars.java                真实头像：HTTP 下载 + 圆形裁剪 + 内存 LRU 缓存（失败回退首字渐变头像）
│  └─ Ui.java                     颜色、圆角/渐变/涟漪 drawable、渐变头像、快捷控件
├─ assets/js/                     注入到抖音页面的 13 个脚本
│  ├─ viewport.js  click_login.js  login_probe.js  read_user.js
│  ├─ hook.js      click_fans_tab.js  scroll.js  verify.js  dom_fans.js  page_probe.js
│  ├─ resolve_hidden.js           用 uid 调资料接口补全隐藏账号（昵称/抖音号/头像/sec_uid）
│  ├─ refresh_profiles.js         按 uid 批量刷新资料（昵称/抖音号/头像/sec_uid），由手动「刷新资料」使用
│  ├─ profile_viewport.js         浏览用户主页专用视口（width=980 桌面布局适配屏幕，每行 3 个作品）
├─ res/                           主题（Theme.Material 深色）、启动图标、底部导航矢量图
├─ build.js                       APK 构建脚本
├─ test-js.js                     注入脚本单测（桌面 Chrome 无头 + mock 页面，49 项断言）
├─ e2e-android.js                 模拟器/真机端到端走查（adb + uiautomator，自动截图到 preview/）
├─ ui.js                          模拟器 UI 小工具（uiautomator 文本查找 / 点击 / 截图）
├─ cdp-eval.js / cdp-watch.js     WebView 调试工具：经 adb 端口转发用 DevTools 协议在 App 页面里执行 JS / 监听网络
└─ keystore/quguan.jks
```

---

## 四、测试与验证

### 已实际验证（Android 15 模拟器，1080×1920，arm64）

- **安装启动**：`adb install` 成功，冷启动无崩溃（`AndroidRuntime` 无 FATAL）。
- **界面**：4 个页面、底部导航、空状态、筛选/搜索、星标/已读、确认弹窗、Toast 全部渲染正常（适配了 Android 15 强制 edge-to-edge 的状态栏/手势条 insets）。
- **演示模式全流程**（`e2e-android.js demo`，全部自动点击完成）：
  我的 → 生成演示数据 → 首页统计/趋势/最近取关 → 立即同步粉丝（进度条 → 完成 Toast）→ 取关页 → 未读筛选 → 星标 → 星标筛选 → 粉丝页 → 导出取关记录 → 清空数据。
- **导出 CSV**：`/sdcard/Download/quguan_unfollow_20261226_2348.csv` 成功写入（带 UTF-8 BOM）。
- **真实扫码登录（核心链路）**：在模拟器上 App 内 WebView 真实访问 douyin.com，自动点开登录弹窗、自动抓到二维码并在 App 内显示；"保存到相册" 写入 `/sdcard/Pictures/取关雷达/quguan_qr_*.png`；"刷新二维码" 重新取码成功。模拟器上单次取码约 **30~60 秒**（纯软件渲染，真机一般会快很多）。
- **注入脚本单测**（`test-js.js`，49 项全过）：XHR/fetch 劫持、`following` 不误捕、去重计数、`has_more`→`ended`、`mix_count` 不被当作 total、**`store_page.sink_risk_uids` 解析（含 19 位大 uid 保留原文精度、hidden 标记、同一 uid 公开优先）**、**头像 URL 解析（avatar_thumb.url_list[0]）**、**`resolve_hidden.js` 按 uid 补全（成功回填昵称/抖音号/头像/sec_uid、19 位大 uid、无资料保持原样、known 已知资料直接合并不重复请求、补全不改变数量）**、**`refresh_profiles.js` 按 uid 批量刷新（4 个 uid 中 3 成功 1 失败计数、昵称/抖音号/头像/sec_uid 回填、`unique_id=0` 用 short_id 兜底、隐藏账号同样可刷新、空名单立即结束）**、二维码定位、滑块/过期识别、读取用户信息、点击"登录"与 `[data-e2e="user-info-fans"]`、优先滚动 `[data-e2e="user-fans-container"]`、DOM 兜底解析、验证码检测。
- **APK 校验**：`apksigner verify`（v2+v3 通过）、`aapt2 dump badging` 正常。
- **真实账号实测（v1.2.0，含隐藏账号资料补全）**：用真实抖音账号在模拟器上跑通「同步 → 补全 → 再同步」：
  - 页面 `[data-e2e="user-info-fans"]` 显示「粉丝 266」，接口 `total=real_fans_count=mix_count=266`；
  - `follower/list` 共 15 次响应：`followers` 数组只返回 **181** 位（每页 9~19 条，不足 20），每页 `store_page.sink_risk_uids` 去重共 **85** 位——181 + 85 = **266**，与手机显示完全一致；
  - 同步日志：`count=266 hidden=85 ended=true apiTotal=266` → 进入补全：`resolve t=1 done=1/85` … `done=83/85`（约 48 秒，0 失败）→ `finishSync fans=266 (hidden=85, resolved=85) total=266 ended=true hits=15`；
  - **隐藏账号补全 85/85 成功**：通过 uid 拿到昵称、抖音号、头像、sec_uid（例：`4091707233943368` → 小猫不能没有妙脆角 / gy1314520991 / 真实头像）；粉丝页搜索该 uid 命中，显示「小猫不能没有妙脆角 + 抖音号 gy1314520991 + UID 4091707233943368 + 平台隐藏小标」；
  - 粉丝页每行显示 **真实头像（CDN 下载并圆形裁剪）、昵称、抖音号、UID**；提示条「共 266 位：公开 181 位 · 平台隐藏 85 位（已按 UID 补全资料）」；
  - 第二次同步：`resolveHidden start -> ok known=25412`、`resolve t=1 done=0/0 running=false`（已知资料合并复用，**不重复请求**）→ `finishSync fans=266 (hidden=85, resolved=85)`，约 12 秒完成；首页「当前粉丝 266 / 公开 181 · 隐藏 85 / 快照 5 份 / 持平」，对比 0 取关 0 新粉无误报；
  - 导出 CSV（`/sdcard/Download/quguan_fans_*.csv`）：列 `昵称,抖音号,sec_uid,uid,状态,头像`，266 行数据、其中 85 行状态为「平台隐藏(已补全)」且带头像链接；
  - 页面事实：桌面版个人主页**没有"粉丝"Tab**，粉丝列表由「粉丝 N」统计（`[data-e2e="user-info-fans"]`）弹出，列表容器 `[data-e2e="user-fans-container"]`；平台把风险粉丝从 `followers` 里剔除、只把 uid 留在 `store_page.sink_risk_uids`；已登录页面内请求 `/aweme/v1/web/user/profile/other/?...&user_id=<uid>` 可直接返回该 uid 的公开资料（无需额外签名参数）。
- **改名不影响对比（v1.3.0 实测，root 模拟器直接改 `state.json`）**：把最新快照里 3 位粉丝（2 位公开 + 1 位隐藏）的昵称与抖音号改成假名、**只保留 uid 不变**，重启 App 后粉丝页确实显示假名；随后同步一次 → 结果仍为「**取关 0、新粉 0、持平**」，`changes` 长度为 0，公开粉丝昵称被接口刷新回真实值（在地球内部有25克的谎言 / 1yx / 小猫不能没有妙脆角）。证明对比链路只认 uid，不依赖昵称/抖音号。
- **备注 + 导入导出 + 按 UID 刷新（v1.5.0 实测，模拟器真实账号）**：
  - 粉丝页新增按钮行「导入 CSV / 导出 CSV / 刷新资料」，每行 UID 下方新增备注行；点第一位的「＋ 添加备注」输入 `VIP_friend` 保存 → 行内显示「备注：VIP_friend」（黄色高亮），写回 `state.json.notes`（键为 uid `2884733414150431`）；
  - 点「导出 CSV」→ 确认「开始导出」→ 顶部显示「正在按 UID 刷新昵称与头像（x/266）」进度条；日志 `refresh t=128 done=261/266 ok=260 fail=1`，约 150 秒完成（266 位，平均 ~0.55 秒/位，失败 1 位为接口无资料账号）→ 自动写出 `Download/quguan_fans_20261228_2057.csv`：UTF-8 BOM、表头 `昵称,备注,uid,抖音号`、266 行，备注列包含 `VIP_friend`；
  - 导入测试：准备 3 位真实 uid + 1 行无 uid 的 CSV（昵称故意写成「旧昵称甲/乙/丙」、抖音号 `old_a/b/c`、备注「导入备注A/B/C」）→ 粉丝页「导入 CSV」→ 确认 → 系统文件选择器选文件 → 提示导入 3 位（无 uid 行被跳过）→ 自动切到粉丝页并刷新：列表显示「旧昵称」被替换为抖音接口最新的 在地球内部有25克的谎言 / 1yx / 小猫不能没有妙脆角，抖音号刷新为 44945aa / 131707379 / gy1314520991，头像 URL 全部写入，备注显示「导入备注A/B/C」；`state.json` 中 `notes` 为 3 条、快照 source=import（无取关记录产生）；
  - 测试后已将模拟器数据恢复为测试前的 266 位快照（含备注）。
- **v1.5.1 变更（模拟器实测）**：导出/导入不再自动刷新，仅保留手动「刷新资料」。实测：粉丝页点「导出 CSV」立即写出 `quguan_fans_20261228_2109.csv`（267 行、含备注列，无刷新覆盖层）；导入 2 位测试 CSV 后列表直接显示文件里的「旧昵称甲 / old_a」与「导入备注A」（无 QGL 刷新日志、无网络请求），备注写入；「刷新资料」按钮确认框显示「将按 UID 从抖音刷新全部 266 位粉丝…」正常。
- **备注多图 + 备注包 + 取关主页按钮 + 缓存（v1.6.0 实测，Android 15 模拟器，真实账号登录态）**：
  - **兼容旧备注**：v1.5.1 的纯文字备注（`notes` 为字符串）升级后正常显示「备注：VIP_friend」；
  - **多图编辑**：备注弹窗显示「图片（0/9）· 支持多选，最多 9 张」→「＋ 添加图片」拉起系统照片选择器（`EXTRA_ALLOW_MULTIPLE`）→ 选 3 张截图 → 返回弹窗显示 3 张缩略图（`图片（3/9）`，每张带 ×）→ 点缩略图弹出大图预览（可滚动、关闭释放 Bitmap）→ 保存后行内显示「备注：VIP_friend  [3图]」，`files/notes/` 写入 3 个 JPEG（75KB / 137KB / 63KB，原图 124KB / 390KB / 110KB PNG），`state.json` 的 `notes` 变为 `{"2884733414150431":{"t":"VIP_friend","i":[3 个文件名]}}`（state.json 不存图片字节）；
  - **取消 / 删除**：编辑中加第 4 张后点「取消」→ 文件数 4 → 3、新加图片被删除、备注不变；删除第 1 张后保存 → 文件数 3 → 2、行内变「[2图]」、对应文件被删；清空文字只留图片保存 → 行内显示「备注：[2 张图片]」；点「清除」→ `notes` 清空且图片文件全部删除；
  - **备注包导出**：点「导出备注(含图)」→「下载」出现 `quguan_notes_20261229_1203.zip`（226KB），解包为 `notes.json` + `images/` 3 张原图，`notes.json` 含 uid、昵称、抖音号、文字、图片路径；
  - **备注包导入**：清除备注后点「导入备注(含图)」→ 文件选择器选该 ZIP → 提示导入 1 条备注、3 张图片 → 行内恢复「备注：VIP_friend  [3图]」，`files/notes/` 3 个新文件名、字节数与导出前一致；
  - **CSV 与图片共存**：导入只含文字备注的 CSV → `notes` 文字被更新为 CSV 中的值，原有 2 张图片仍保留；
  - **孤立图片清理**：在 `files/notes/` 放一个未引用的 `stray_test.jpg` → 重启 App 后自动删除；
  - **取关页主页按钮**：取关页两条记录与概览页「最近取关」均出现「主页 ›」（与 ☆、✓ 并排，布局正常）；点「啊嘛」→ 内置浏览器打开抖音主页（该账号已被平台注销，页面显示"用户不存在"）；返回后点「そら」→ 正常显示主页（关注 217 / 粉丝 47 / 获赞 121 / 已关注）；返回键回到取关列表；
  - **缓存**：连续 6 次同步后 `cache/WebView/Default/HTTP Cache` 依次为 16.9 → 20.3 → 22.6 → 23.3 → 23.3 → 23.0 MB（Chromium 磁盘缓存按上限淘汰，不会无限增长）；`app_webview` 站点数据在 12~15MB 间波动（含固定 4MB 的 `BrowserMetrics-spare.pma`）；「我的 → 清理缓存」显示「当前缓存 17.9 MB」→ 确认清理 → 提示「缓存已清理：17.9 MB → 53.1 KB」，`du` 实测 cache 19680KB → 160KB，清理后打开抖音主页仍为登录态；`state.json` 在 10 份快照时 656KB；
  - 测试后已将模拟器数据恢复为测试前状态（10 份快照、备注还原为纯文字 `VIP_friend`），并清理测试用的导出文件与图片。
- **底栏红点角标（v1.6.1 实测）**：修复前红点以负上边距画到图标容器外，被底栏项裁掉上半部分；改为图标容器固定 30×28dp、图标居中，红点 `Gravity.TOP|END` 完全画在容器内（`preview/v161-01-nav-badge.png`，放大图 `preview/v161-02-nav-badge-zoom.png`）。实测有 2 条未读取关时，底栏「取关」图标右上角完整显示红色圆角角标「2」，不遮挡图标、不被裁切。
- **底部导航对齐（v1.3.0）**：uiautomator 实测四格图标与文字中心 x 坐标完全一致（159 / 413 / 667 / 921），截图 `preview/v13-01-nav.png`。
- **粉丝主页按钮（v1.4.2 实测，模拟器真实账号）**：粉丝列表每行右侧出现「主页 ›」（隐藏账号补全 sec_uid 后同样有）；点第一位粉丝 → App 内置 WebView 打开 `https://www.douyin.com/user/MS4wLjABAAAAWL12…`，标题栏显示「抖音主页 / 在地球内部有25克的谎言 · 抖音号 44945aa」；
  - 页面按 **980 宽桌面布局**整体适配屏幕（WebView 实际布局宽 1024，侧边栏、搜索栏、资料区完整显示，作品网格**每行 3 个**，与用户期望的视图一致）；
  - 覆盖层改为垂直排布（顶栏 → 进度条 → WebView），网页内容从顶栏下方开始（CDP 测得网页顶边 y=199 设备像素，顶栏底部约 169），抖音顶部导航/搜索栏不再被遮挡；
  - 返回键回到粉丝列表；搜索隐藏 uid `4091707233943368`（小猫不能没有妙脆角）点「主页 ›」→ 打开 `/user/MS4wLjABAAAA7Amg…`，标题「小猫不能没有妙脆角的抖音 - 抖音」，同样按桌面视图显示。

### 未能在本环境验证的部分（请知悉）

- **取关/新粉的真实变动场景**：已实测"两次同步名单一致 → 0 变更"，但"有粉丝真实取关时能否准确报出"依赖真实账号发生取关（或手动让某人取关）才能验证，逻辑与单测已覆盖（集合差按 `uid` 比对，公开/隐藏粉丝同一口径）。
- 不同厂商 ROM 的 WebView 版本、真机速度、抖音针对 WebView 的风控策略可能存在差异。若二维码长时间不出：退出重进"扫码登录"再试，或检查网络；若页面弹出滑块验证，直接在弹出的页面里手动完成即可（页面可见）。
- 本环境未遇到需要人工完成的验证码（登录成功一次后 Cookie 持久化，后续同步不再需要扫码）。

### 重新跑测试

```bash
# 1) 注入脚本单测（需要 node + Chrome；playwright-core 在 legacy-pc-version/node_modules）
node android/test-js.js

# 2) 模拟器端到端（需要 adb、一台已启动的模拟器/真机，默认 serial=emulator-5554）
node android/e2e-android.js demo      # 演示模式全流程
node android/e2e-android.js webview   # 真实打开抖音扫码页（需要外网）
node android/e2e-android.js all       # 两者都跑
```

---

## 五、已知限制与注意事项

- **取码速度**：抖音首页很重，模拟器上 30~60 秒，真机预计 10~25 秒；App 内超时为 3 分钟。慢设备请耐心等待，不要反复退出重进。
- **同步耗时**：实测抓取 266 位粉丝约 **28 秒**（14 页、每页 9~19 人、约 1 秒/页，模拟器）。**首次**同步后要补全 85 位隐藏账号资料，再花约 **48 秒**（约 0.55 秒/位）；之后每次同步用快照里已补全的资料合并复用，**不再重复请求**（实测第二次全程约 12 秒，页面有缓存时更快）。隐藏账号很多时首次会更久，整轮补全上限 150 秒，超时则用已拿到的资料继续完成同步。滚动期间页面弹窗会自动打开并快速滚动，属正常现象。
- **首次同步只建立基线**，第二次起才会产生取关记录。
- **登录态与数据**：登录态保存在 App 的 WebView Cookie 里；"清空快照与记录"只清快照/取关记录/星标，**保留登录**；卸载 App 或系统设置里"清除数据"才会清掉登录态（需要重新扫码）。
- **退出登录**会清掉 WebView 里的抖音 Cookie。
- **抖音改版**：页面结构或接口字段变化会导致取码/抓取出问题。取码定位在 `assets/js/login_probe.js`；按 UID 刷新资料在 `assets/js/refresh_profiles.js`（日志关键字 `refresh t=` / `refresh done`）；抓取相关：点弹窗 `click_fans_tab.js`（`[data-e2e="user-info-fans"]`）、滚动 `scroll.js`（`[data-e2e="user-fans-container"]`）、解析 `hook.js`（`follower/list` 的 `followers / has_more / total` + 原文里的 `store_page.sink_risk_uids`）、隐藏账号补全在 `resolve_hidden.js`（接口字段变了改这里；日志关键字 `resolve t=`）、完整性在 `DouyinEngine.finishSync` / `MainActivity.onSyncDone`。引擎带诊断日志：`adb logcat -s QGL:*` 可看每次探测结果（页面状态、命中数、计数、隐藏数、是否到底、`apiTotal`），`QGCONSOLE` 看页面 JS 报错；配合 `cdp-eval.js` / `cdp-watch.js` 可在 App 页面里直接执行 JS 排查（需 `adb forward tcp:9333 localabstract:webview_devtools_remote_<pid>`）。
- **平台隐藏粉丝**：抖音网页版接口会把一批被标记为风险的粉丝（`store_page.sink_risk_uids`）从 `followers` 数组剔除、只返回 uid，但计入 `total`。App 把这些 uid 纳入总数和对比（所以「当前粉丝」与手机抖音 App 一致），并在同步结束前用 uid 在已登录页面内调用资料接口 `/aweme/v1/web/user/profile/other/?...&user_id=<uid>` **补全昵称、抖音号、头像、sec_uid**（实测 85/85 成功），列表里照常显示四项信息并带「平台隐藏」小标；若账号已注销/封禁等接口查不到，则保留「平台隐藏账号 + UID」原样，下次同步会再试。被隐藏是动态的：同一账号从公开变为隐藏（或反之）时，按 uid 认作同一个人，不算取关/新粉；只有从「公开 ∪ 隐藏」里彻底消失才算取关。
- **已补全的隐藏账号资料会被缓存复用**：为避免每次同步都请求 85 次资料接口，已补全的隐藏账号（昵称/抖音号/头像）会随快照保存并在下次同步直接合并；因此若某位隐藏账号之后改了昵称或抖音号，缓存里的显示名不会立刻刷新（不影响 uid 匹配与取关判断）。想强制刷新可在「我的 → 清空快照与记录」后重新同步（需保留登录，清空后再同步会重新补全）。
- 在模拟器日志里观察到抖音的 WebView 内会出现 `cryptoSDK.getStorageCookieMatchInfo is not a function` 的页面 JS 报错，但二维码仍能生成（只是慢）。真机上是否出现取决于 WebView 版本；若长时间不出码，先点"刷新二维码"重试。
- 本工具仅用于管理**你自己账号**的粉丝数据，请遵守抖音平台规则、合理控制同步频率；不要把 App 用于批量抓取他人数据。

---

## 六、旧版说明

`legacy-pc-version/` 是最初的"手机 PWA + 电脑 Node/Playwright 协同"方案（手机只是界面，扫码和抓取跑在电脑的 Chrome 上），已被本 Android 独立版取代，仅作留档，不再维护。
