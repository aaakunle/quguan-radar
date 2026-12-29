package com.quguan.radar;

import android.app.Activity;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 抖音网页版引擎（全部在手机内完成，不依赖电脑）：
 * - 用桌面 UA + 1366 宽视口在 WebView 里加载 www.douyin.com
 * - 登录：自动点开登录弹窗 → 读取二维码 img 的 dataURL → 传给界面显示（可保存到相册用抖音扫一扫识别）
 * - 抓粉：监听页面自己发出的 follower/list 接口响应（注入 hook.js），同时自动滚动加载更多，
 *         结果以 hook 数据为准，DOM 提取作为兜底
 */
public class DouyinEngine {

    private static final String TAG = "DouyinEngine";
    public static final String HOME = "https://www.douyin.com/";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    public interface Listener {
        void onStatus(String phase, String message);
        void onQr(String dataUrl);
        void onLoginConfirmed(Store.User user);
        void onLoginFailed(String message);
        void onSyncProgress(int count, int total, String notice);
        /** complete=true 表示接口已返回 has_more=false（列表滚到底），即抓取完整 */
        void onSyncDone(List<Store.Fan> fans, int total, String strategy, boolean complete);
        void onSyncError(String message);
        /** 按 UID 刷新资料进度：done/total 为已处理数量，ok/fail 为成功/失败数 */
        void onRefreshProgress(int done, int total, int ok, int fail);
        /** profilesJson: {"<uid>":{nickname,uniqueId,secUid,avatar}}；timedOut=true 表示超时或异常，仅拿到部分资料 */
        void onRefreshDone(String profilesJson, boolean timedOut);
    }

    private final WebView web;
    private final Handler h = new Handler(Looper.getMainLooper());

    // 注入脚本（从 assets/js 读取）
    private final String jsViewport;
    private final String jsHook;
    private final String jsClickLogin;
    private final String jsLoginProbe;
    private final String jsReadUser;
    private final String jsClickFansTab;
    private final String jsScroll;
    private final String jsVerify;
    private final String jsDomFans;
    private final String jsPageProbe;
    private final String jsProfileViewport;
    private final String jsResolve;
    private final String jsRefresh;
    private static final String JS_SNAPSHOT_CALL = "(window.__qg && window.__qg.snapshot) ? window.__qg.snapshot() : ''";
    private static final String JS_RH_STATE = "(window.__qg && window.__qg.rhState) ? JSON.stringify(window.__qg.rhState()) : ''";
    private static final String JS_RF_STATE = "(window.__rf && window.__rf.state) ? window.__rf.state() : ''";
    private static final String JS_RF_RESULT = "(window.__rf && window.__rf.result) ? window.__rf.result() : '{}'";

    private Listener listener;
    private int mode = 0; // 0 idle, 1 login, 2 sync
    private long modeStart = 0;

    // 登录状态
    private String lastQr = "";
    private boolean loginChain = false;
    private boolean readUserPending = false;
    private int readUserTries = 0;
    private int loginTicks = 0;
    private boolean sawVerify = false;

    // 同步状态
    private boolean syncChain = false;
    private boolean fansTabClicked = false;
    private int tickCount = 0;
    private int lastCount = -1;
    private int stableTicks = 0;
    private int syncTotal = -1;
    private String lastNotice = "";
    private boolean syncPageReady = false;
    private int syncReadyTick = 0;
    private int syncHits = 0;          // 已捕获到的 follower/list 响应数
    private boolean fansBoxOpen = false; // 粉丝列表弹窗是否已出现
    private int lastClickTick = 0;
    private boolean syncEnded = false;   // 接口是否已返回 has_more=false（列表到底）
    // 隐藏账号资料补全（sink_risk uid → profile/other）
    private boolean resolveStarted = false;
    private boolean resolving = false;
    private int resolveTick = 0;
    private long resolveStart = 0;
    private List<Store.Fan> knownProfiles = null;
    // 按 UID 刷新资料（mode=4：打开/复用已登录抖音页面 → 注入 refresh_profiles.js 批量请求 profile/other）
    private boolean refreshStarted = false;
    private int refreshTick = 0;
    private int refreshBootTries = 0;
    private long refreshStart = 0;
    private String refreshListJson = "[]";
    private int refreshCount = 0;

    public DouyinEngine(Activity act) {
        jsViewport = loadAsset(act, "viewport.js");
        jsHook = loadAsset(act, "hook.js");
        jsClickLogin = loadAsset(act, "click_login.js");
        jsLoginProbe = loadAsset(act, "login_probe.js");
        jsReadUser = loadAsset(act, "read_user.js");
        jsClickFansTab = loadAsset(act, "click_fans_tab.js");
        jsScroll = loadAsset(act, "scroll.js");
        jsVerify = loadAsset(act, "verify.js");
        jsDomFans = loadAsset(act, "dom_fans.js");
        jsPageProbe = loadAsset(act, "page_probe.js");
        jsProfileViewport = loadAsset(act, "profile_viewport.js");
        jsResolve = loadAsset(act, "resolve_hidden.js");
        jsRefresh = loadAsset(act, "refresh_profiles.js");

        WebView.setWebContentsDebuggingEnabled(true); // 方便 adb/chrome://inspect 排查页面问题
        web = new WebView(act);
        web.setBackgroundColor(Color.WHITE);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUserAgentString(DESKTOP_UA);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage cm) {
                try {
                    Log.d("QGCONSOLE", cm.messageLevel() + " " + cm.message() + " @" + cm.lineNumber());
                } catch (Exception ignored) {}
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                // 尽早注入抓包 hook（页面自己发的第一个 follower/list 请求也能被捕获）
                if (mode == 2) {
                    web.evaluateJavascript(jsViewport, null);
                    web.evaluateJavascript(jsHook, null);
                }
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                // 页面首帧可见即开始（早于 onPageFinished，抖音首页资源重时 onPageFinished 可能很晚才来）
                // 浏览用户主页（mode=3）按 1366 桌面布局适配屏幕；登录/同步仍用原视口
                web.evaluateJavascript(mode == 3 ? jsProfileViewport : jsViewport, null);
                if (mode == 1) {
                    if (!readUserPending) h.postDelayed(DouyinEngine.this::startLoginChain, 1500);
                } else if (mode == 2) {
                    web.evaluateJavascript(jsHook, null);
                    h.postDelayed(DouyinEngine.this::afterSyncPage, 1500);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                handlePageFinished(url);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return false;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request == null || !request.isForMainFrame()) return;
                String d = (error == null || error.getDescription() == null) ? "网络错误" : error.getDescription().toString();
                if (mode == 1) failLogin("页面加载失败：" + d);
                else if (mode == 2) failSync("页面加载失败：" + d);
                else if (mode == 4) failRefresh("页面加载失败：" + d);
            }
        });
    }

    public WebView getWebView() {
        return web;
    }

    public boolean isLoggingIn() {
        return mode == 1;
    }

    public boolean isSyncing() {
        return mode == 2;
    }

    private static String loadAsset(Activity act, String name) {
        try {
            InputStream is = act.getAssets().open("js/" + name);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            is.close();
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.w(TAG, "asset missing: " + name);
            return "";
        }
    }

    /* ======================== 登录 ======================== */

    public void startLogin(Listener l) {
        listener = l;
        mode = 1;
        modeStart = System.currentTimeMillis();
        lastQr = "";
        loginChain = false;
        readUserPending = false;
        readUserTries = 0;
        loginTicks = 0;
        sawVerify = false;
        h.removeCallbacksAndMessages(null);
        if (l != null) l.onStatus("starting", "正在打开抖音…");
        web.loadUrl(HOME);
        // 兜底：即使 onPageCommitVisible / onPageFinished 迟迟不来，也在 4.2 秒后开始轮询（轮询本身会等页面就绪）
        h.postDelayed(this::startLoginChain, 4200);
    }

    private void startLoginChain() {
        if (mode != 1 || loginChain) return;
        loginChain = true;
        loginTick();
    }

    private void loginTick() {
        if (mode != 1) {
            loginChain = false;
            return;
        }
        loginTicks++;
        long elapsed = System.currentTimeMillis() - modeStart;

        if (isLoggedInCookie()) {
            loginChain = false;
            beginReadUser();
            return;
        }

        web.evaluateJavascript(jsLoginProbe, value -> {
            if (mode != 1) return;
            String qr = "";
            boolean expired = false, verify = false;
            String snippet = "";
            try {
                JSONObject o = new JSONObject(unquote(value));
                qr = o.optString("qr", "");
                expired = o.optBoolean("expired", false);
                verify = o.optBoolean("verify", false);
                snippet = o.optString("snippet", "");
            } catch (Exception ignored) {}
            Log.d("QGL", "tick=" + loginTicks + " qrLen=" + qr.length() + " expired=" + expired + " verify=" + verify + " snippet=" + snippet);

            if (verify) sawVerify = true;

            if (!qr.isEmpty() && !qr.equals(lastQr)) {
                lastQr = qr;
                if (listener != null) {
                    listener.onQr(qr);
                    listener.onStatus("waiting", "请用抖音 App 扫码登录");
                }
            }

            if (expired && qr.isEmpty()) {
                if (listener != null) listener.onStatus("expired", "二维码已过期，请点击「刷新二维码」");
            } else if (verify && qr.isEmpty()) {
                if (listener != null) listener.onStatus("verify", "抖音弹出安全验证，请在页面中完成验证");
            }

            // 自动点开登录弹窗；若没反应，每 6 轮重试一次
            boolean shouldClick = qr.isEmpty() && !verify && !expired
                    && (loginTicks == 2 || (loginTicks > 2 && loginTicks % 6 == 0 && lastQr.isEmpty()));
            if (shouldClick) web.evaluateJavascript(jsClickLogin, null);
        });

        // 抖音首页资源很重，慢设备（或模拟器）上出码可能要 1 分钟以上，超时放宽到 3 分钟
        long limit = sawVerify ? 300000L : 180000L;
        if (elapsed > limit && lastQr.isEmpty() && !readUserPending) {
            failLogin("未能获取到登录二维码：请检查网络后重试，或在页面里手动点「登录」");
            return;
        }
        h.postDelayed(this::loginTick, 1300);
    }

    private void failLogin(String msg) {
        if (mode != 1) return;
        mode = 0;
        loginChain = false;
        readUserPending = false;
        h.removeCallbacksAndMessages(null);
        if (listener != null) listener.onLoginFailed(msg);
    }

    private boolean isLoggedInCookie() {
        try {
            String c = CookieManager.getInstance().getCookie("https://www.douyin.com");
            if (c == null) return false;
            return c.contains("sessionid=") && (c.contains("uid_tt=") || c.contains("sid_guard="));
        } catch (Exception e) {
            return false;
        }
    }

    private void beginReadUser() {
        if (mode != 1) return;
        readUserPending = true;
        readUserTries = 0;
        h.removeCallbacksAndMessages(null);
        web.loadUrl(HOME + "user/self");
        // 同 URL 不触发 onPageFinished 时兜底
        h.postDelayed(() -> {
            if (mode == 1 && readUserPending) doReadUser();
        }, 6000);
    }

    private void doReadUser() {
        if (mode != 1) return;
        readUserTries++;
        if (readUserTries > 6) {
            Store.User u = new Store.User();
            u.secUid = "self";
            u.nickname = "";
            u.uniqueId = "";
            readUserPending = false;
            confirmLogin(u);
            return;
        }
        web.evaluateJavascript(jsReadUser, value -> {
            if (mode != 1) return;
            String href = "", nickname = "", uniqueId = "", secUid = "";
            try {
                JSONObject o = new JSONObject(unquote(value));
                href = o.optString("href", "");
                nickname = o.optString("nickname", "");
                uniqueId = o.optString("uniqueId", "");
                secUid = o.optString("secUid", "");
            } catch (Exception ignored) {}

            if (secUid.isEmpty()) {
                int idx = href.indexOf("/user/");
                if (idx >= 0) {
                    String rest = href.substring(idx + 6);
                    int cut = rest.length();
                    for (char ch : new char[]{'/', '?', '#'}) {
                        int k = rest.indexOf(ch);
                        if (k >= 0 && k < cut) cut = k;
                    }
                    secUid = rest.substring(0, cut);
                }
            }
            if (secUid.isEmpty() && readUserTries < 6) {
                h.postDelayed(this::doReadUser, 1500);
                return;
            }
            Store.User u = new Store.User();
            u.secUid = secUid.isEmpty() ? "self" : secUid;
            u.nickname = nickname;
            u.uniqueId = uniqueId;
            readUserPending = false;
            confirmLogin(u);
        });
    }

    private void confirmLogin(Store.User u) {
        mode = 0;
        loginChain = false;
        readUserPending = false;
        h.removeCallbacksAndMessages(null);
        try {
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {}
        if (listener != null) listener.onLoginConfirmed(u);
    }

    /* ======================== 同步粉丝 ======================== */

    public void startSync(Listener l) {
        startSync(l, null);
    }

    /** known：上一份快照的粉丝（其中的已补全隐藏账号资料会带入页面，避免重复请求） */
    public void startSync(Listener l, List<Store.Fan> known) {
        listener = l;
        knownProfiles = known;
        mode = 2;
        modeStart = System.currentTimeMillis();
        tickCount = 0;
        lastCount = -1;
        stableTicks = 0;
        syncTotal = -1;
        lastNotice = "";
        syncChain = false;
        fansTabClicked = false;
        syncPageReady = false;
        syncReadyTick = 0;
        syncHits = 0;
        fansBoxOpen = false;
        lastClickTick = 0;
        syncEnded = false;
        resolveStarted = false;
        resolving = false;
        resolveTick = 0;
        h.removeCallbacksAndMessages(null);
        if (l != null) l.onSyncProgress(0, -1, "正在打开个人主页…");
        web.loadUrl(HOME + "user/self?showTab=fans");
        // 兜底：不依赖 onPageFinished
        h.postDelayed(this::afterSyncPage, 5200);
    }

    /**
     * 点击个人主页顶部「粉丝 N」统计（[data-e2e="user-info-fans"]）以弹出粉丝列表。
     * 只在未捕获到数据、且弹窗还没出现时被反复调用（见 syncTick 尾部）。
     */
    private void clickFansTabIfNeeded() {
        if (mode != 2) return;
        lastClickTick = tickCount;
        web.evaluateJavascript(jsClickFansTab, value -> {
            String r = unquote(value);
            boolean clicked = !r.isEmpty() && !"0".equals(r);
            Log.d("QGL", "clickFansTab t=" + tickCount + " -> " + r);
            if (mode == 2 && clicked) fansTabClicked = true;
        });
    }

    private void handlePageFinished(String url) {
        if (mode == 0) return;
        web.evaluateJavascript(mode == 3 ? jsProfileViewport : jsViewport, null);

        if (mode == 4) {
            afterRefreshPage();
            return;
        }
        if (mode == 1) {
            if (readUserPending) {
                doReadUser();
                return;
            }
            h.postDelayed(this::startLoginChain, 1200);
        } else if (mode == 2) {
            web.evaluateJavascript(jsHook, null);
            h.postDelayed(this::afterSyncPage, 1200);
        }
    }

    private void afterSyncPage() {
        if (mode != 2) return;
        web.evaluateJavascript(jsHook, null);
        h.postDelayed(() -> {
            if (mode != 2) return;
            // 点击由 syncTick 统一调度（等页面 complete + 元素出现 + 未收到数据时重试）
            h.postDelayed(this::startSyncChain, 700);
        }, 500);
    }

    private void startSyncChain() {
        if (mode != 2 || syncChain) return;
        syncChain = true;
        syncTick();
    }

    private void syncTick() {
        if (mode != 2 || resolving) {
            syncChain = false;
            return;
        }
        tickCount++;
        final int tc = tickCount;

        // 1) 页面探针：是否就绪（同时打日志，便于 adb logcat -s QGL 诊断）
        web.evaluateJavascript(jsPageProbe, pv -> {
            if (mode != 2) return;
            String ps = unquote(pv);
            if (ps.isEmpty()) return;
            try {
                JSONObject po = new JSONObject(ps);
                String href = po.optString("href", "");
                String ready = po.optString("ready", "");
                int users = po.optInt("users", 0);
                boolean qg = po.optBoolean("qg", false);
                boolean fansBox = po.optBoolean("fansBox", false);
                String text = po.optString("text", "");
                if (fansBox) fansBoxOpen = true;

                if (tc <= 4 || tc % 8 == 1) {
                    Log.d("QGL", "sync t=" + tc + " ready=" + ready + " users=" + users + " qg=" + qg
                            + " fansBox=" + fansBox + " href=" + href + " text=" + text);
                }
                // 就绪判定：页面完全加载完（complete），并且已经出现用户链接 / 「粉丝」文案
                boolean pageOk = "complete".equals(ready) && (users > 0 || text.contains("粉丝"));
                if (!syncPageReady && pageOk) {
                    syncPageReady = true;
                    syncReadyTick = tc;
                    Log.d("QGL", "sync page READY at tick " + tc);
                }
                // 页面一直没就绪（如登录失效/空白页）→ 约 1 分钟后放弃
                if (!syncPageReady && tc >= 60) {
                    Log.d("QGL", "sync page never ready, give up at tick " + tc);
                    finishSync();
                }
            } catch (Exception ignored) {}
        });

        // 2) 读取 hook 抓到的粉丝数据
        web.evaluateJavascript(JS_SNAPSHOT_CALL, value -> {
            if (mode != 2) return;
            String s = unquote(value);
            if (s.isEmpty() || "null".equals(s)) {
                if (tc % 3 == 1) web.evaluateJavascript(jsHook, null); // 页面被刷新过，重新注入
                return;
            }
            try {
                JSONObject o = new JSONObject(s);
                int count = o.optInt("count", 0);
                int hidden = o.optInt("hidden", 0);
                int total = o.optInt("total", -1);
                boolean hasMore = o.optBoolean("hasMore", true);
                int hits = o.optInt("hits", 0);
                syncHits = hits;
                boolean ended = o.optBoolean("ended", false) || !hasMore;
                if (ended) syncEnded = true;
                // total = 平台口径的粉丝总数；count = 公开列表粉丝 + 被平台隐藏（store_page.sink_risk_uids）的粉丝，两者应一致
                if (total > 0) syncTotal = total;

                if (tc <= 4 || tc % 5 == 0 || count != lastCount) {
                    Log.d("QGL", "sync t=" + tc + " count=" + count + " hidden=" + hidden + " hits=" + hits + " ended=" + ended
                            + " apiTotal=" + total + " pageReady=" + syncPageReady + " fansBox=" + fansBoxOpen);
                }

                // 页面就绪之前不计数、不提前结束
                if (!syncPageReady) return;

                if (count == lastCount) stableTicks++;
                else {
                    stableTicks = 0;
                    lastCount = count;
                }

                if (listener != null) listener.onSyncProgress(count, syncTotal, null);

                if (count > 0) {
                    // 列表到底（has_more=false）或长时间不再增长 → 结束；complete 由 ended 决定
                    if (ended || stableTicks >= 6 || tc > 500) {
                        requestFinish();
                        return;
                    }
                } else if (syncHits > 0 && tc - syncReadyTick >= 14 && stableTicks >= 6) {
                    // 确实收到了接口响应且一直为空（账号 0 粉丝），才认可「0 位粉丝」
                    requestFinish();
                    return;
                } else if (tc > 500) {
                    requestFinish();
                    return;
                }
            } catch (Exception ignored) {}
        });

        web.evaluateJavascript(jsScroll, null);

        // 点击「粉丝 N」弹出粉丝列表：弹窗未出现且还没收到接口数据时，周期性点击/重试
        if (syncPageReady && !fansBoxOpen && syncHits == 0 && tickCount % 2 == 0) {
            boolean need = !fansTabClicked || tickCount - lastClickTick >= 8;
            if (need) clickFansTabIfNeeded();
        }

        if (tickCount % 5 == 0) {
            web.evaluateJavascript(jsVerify, value -> {
                if (mode != 2) return;
                String v = unquote(value);
                boolean verifying = "1".equals(v);
                if (verifying && !"verify".equals(lastNotice)) {
                    lastNotice = "verify";
                    if (listener != null) {
                        listener.onSyncProgress(Math.max(0, lastCount), syncTotal, "检测到安全验证，请在页面中完成验证，通过后会自动继续…");
                    }
                } else if (!verifying && "verify".equals(lastNotice)) {
                    lastNotice = "";
                }
            });
        }

        h.postDelayed(this::syncTick, 950);
    }

    /**
     * 抓取完成后先补全「平台隐藏账号」资料（sink_risk_uids 只有 uid）：
     * 在已登录页面内请求 /aweme/v1/web/user/profile/other/?user_id=<uid>，拿到昵称/抖音号/头像/sec_uid。
     * 全部处理完（或超时）后再进入 finishSync 读取快照。
     */
    private void requestFinish() {
        if (mode != 2 || resolveStarted) return;
        resolveStarted = true;
        resolving = true;
        resolveTick = 0;
        resolveStart = System.currentTimeMillis();
        syncChain = false;
        h.removeCallbacksAndMessages(null);

        String knownJson = "[]";
        if (knownProfiles != null) {
            try {
                JSONArray arr = new JSONArray();
                for (Store.Fan f : knownProfiles) {
                    if (f == null || !f.hidden || f.nickname == null || f.nickname.isEmpty() || f.uid == null || f.uid.isEmpty()) continue;
                    JSONObject o = new JSONObject();
                    o.put("uid", f.uid);
                    o.put("nickname", f.nickname);
                    o.put("uniqueId", f.uniqueId == null ? "" : f.uniqueId);
                    o.put("secUid", f.secUid == null ? "" : f.secUid);
                    o.put("avatar", f.avatar == null ? "" : f.avatar);
                    arr.put(o);
                }
                knownJson = arr.toString();
            } catch (Exception ignored) {}
        }

        web.evaluateJavascript(jsResolve, null);
        final String kj = knownJson;
        web.evaluateJavascript("(window.__qg && window.__qg.resolveHidden) ? (window.__qg.resolveHidden(" + JSONObject.quote(kj) + "), 'ok') : '0'", v -> {
            Log.d("QGL", "resolveHidden start -> " + unquote(v) + " known=" + kj.length());
        });
        h.postDelayed(this::pollResolve, 800);
    }

    private void pollResolve() {
        if (mode != 2) return;
        resolveTick++;
        web.evaluateJavascript(JS_RH_STATE, value -> {
            if (mode != 2) return;
            String s = unquote(value);
            boolean done = true;
            int d = 0, t = 0, ok = 0, fail = 0;
            if (s.startsWith("{")) {
                try {
                    JSONObject o = new JSONObject(s);
                    done = !o.optBoolean("running", false);
                    d = o.optInt("done", 0);
                    t = o.optInt("total", 0);
                    ok = o.optInt("ok", 0);
                    fail = o.optInt("fail", 0);
                } catch (Exception ignored) {}
            }
            if (resolveTick <= 2 || resolveTick % 6 == 0) {
                Log.d("QGL", "resolve t=" + resolveTick + " done=" + d + "/" + t + " ok=" + ok + " fail=" + fail + " running=" + !done);
            }
            if (!done && t > 0 && listener != null) {
                listener.onSyncProgress(Math.max(0, lastCount), syncTotal, "正在补全隐藏账号资料（" + d + "/" + t + "）…");
            }
            boolean timeout = System.currentTimeMillis() - resolveStart > 150000L;
            if (done || timeout || resolveTick > 600) {
                if (timeout) Log.d("QGL", "resolve timeout at " + d + "/" + t);
                resolving = false;
                finishSync();
                return;
            }
            h.postDelayed(this::pollResolve, 1100);
        });
    }

    private void finishSync() {
        if (mode != 2) return;
        syncChain = false;
        final int totalFromState = syncTotal;

        web.evaluateJavascript(JS_SNAPSHOT_CALL, value -> {
            if (mode != 2) return;
            List<Store.Fan> fans = new ArrayList<>();
            int total = totalFromState;
            boolean ended = syncEnded;
            String s = unquote(value);
            if (s.startsWith("{")) {
                try {
                    JSONObject o = new JSONObject(s);
                    JSONArray arr = o.optJSONArray("fans");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject f = arr.optJSONObject(i);
                            if (f == null) continue;
                            Store.Fan fan = new Store.Fan();
                            fan.secUid = f.optString("secUid", "");
                            fan.uid = f.optString("uid", "");
                            fan.nickname = f.optString("nickname", "");
                            fan.uniqueId = f.optString("uniqueId", "");
                            fan.avatar = f.optString("avatar", "");
                            fan.resolved = f.optBoolean("resolved", false);
                            fan.hidden = f.optBoolean("hidden", false);
                            if (!fan.secUid.isEmpty() || !fan.uid.isEmpty()) fans.add(fan);
                        }
                    }
                    if (o.optBoolean("ended", false) || !o.optBoolean("hasMore", true)) ended = true;
                } catch (Exception ignored) {}
            }
            int hiddenN = 0, resolvedN = 0;
            for (Store.Fan f : fans) { if (f.hidden) hiddenN++; if (f.resolved) resolvedN++; }
            final boolean endedFinal = ended;
            Log.d("QGL", "finishSync fans=" + fans.size() + " (hidden=" + hiddenN + ", resolved=" + resolvedN + ") total=" + total + " ended=" + endedFinal + " hits=" + syncHits);
            if (!fans.isEmpty()) {
                finishWithFans(fans, total, "hook", endedFinal);
                return;
            }
            final int totalFinal = total;
            // DOM 兜底（DOM 无法确认是否列表到底，complete=false）
            web.evaluateJavascript(jsDomFans, dv -> {
                if (mode != 2) return;
                List<Store.Fan> dom = parseFansArray(unquote(dv));
                finishWithFans(dom, totalFinal, dom.isEmpty() ? "none" : "dom", false);
            });
        });
    }

    private void finishWithFans(List<Store.Fan> fans, int total, String strategy, boolean complete) {
        if (mode != 2) return;
        mode = 0;
        syncChain = false;
        h.removeCallbacksAndMessages(null);
        Log.d("QGL", "finishWithFans n=" + (fans == null ? 0 : fans.size()) + " strategy=" + strategy + " complete=" + complete);
        if (listener != null) listener.onSyncDone(fans, total, strategy, complete);
    }

    private void failSync(String msg) {
        if (mode != 2) return;
        mode = 0;
        syncChain = false;
        h.removeCallbacksAndMessages(null);
        if (listener != null) listener.onSyncError(msg);
    }

    private static List<Store.Fan> parseFansArray(String json) {
        List<Store.Fan> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject f = arr.optJSONObject(i);
                if (f == null) continue;
                Store.Fan fan = new Store.Fan();
                fan.secUid = f.optString("secUid", "");
                fan.uid = f.optString("uid", "");
                fan.nickname = f.optString("nickname", "");
                fan.uniqueId = f.optString("uniqueId", "");
                fan.avatar = f.optString("avatar", "");
                fan.resolved = f.optBoolean("resolved", false);
                fan.hidden = f.optBoolean("hidden", false);
                if (!fan.secUid.isEmpty() || !fan.uid.isEmpty()) out.add(fan);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /* ======================== 按 UID 刷新资料（mode=4） ======================== */

    /**
     * 在已登录的 WebView 内逐个按 uid 请求用户资料接口，刷新昵称 / 抖音号 / 头像 / sec_uid。
     * 如果当前页面不是抖音域名（如刚启动），先打开 www.douyin.com 首页（Cookie 登录态沿用）。
     */
    public void startProfileRefresh(List<Store.Fan> targets, Listener l) {
        listener = l;
        mode = 4;
        loginChain = false;
        syncChain = false;
        resolving = false;
        resolveStarted = false;
        readUserPending = false;
        refreshStarted = false;
        refreshTick = 0;
        refreshBootTries = 0;
        h.removeCallbacksAndMessages(null);

        JSONArray arr = new JSONArray();
        if (targets != null) {
            for (Store.Fan f : targets) {
                if (f == null || Store.nz(f.uid).isEmpty()) continue;
                try {
                    JSONObject o = new JSONObject();
                    o.put("uid", f.uid);
                    arr.put(o);
                } catch (Exception ignored) {}
            }
        }
        refreshListJson = arr.toString();
        refreshCount = arr.length();
        if (l != null) l.onRefreshProgress(0, refreshCount, 0, 0);

        String cur = "";
        try { cur = web.getUrl(); } catch (Exception ignored) {}
        if (cur != null && cur.startsWith("https://www.douyin.com/")) {
            // 已经打开过抖音页面，直接复用当前页面（同源请求资料接口）
            refreshStart = System.currentTimeMillis();
            h.postDelayed(this::afterRefreshPage, 350);
        } else {
            web.loadUrl(HOME);
            h.postDelayed(this::afterRefreshPage, 5200);
        }
    }

    private void afterRefreshPage() {
        if (mode != 4) return;
        if (refreshStarted) return;
        String cur = "";
        try { cur = web.getUrl(); } catch (Exception ignored) {}
        boolean onDouyin = cur != null && cur.startsWith("https://www.douyin.com/") && !cur.startsWith("about:");
        if (!onDouyin) {
            refreshBootTries++;
            if (refreshBootTries > 40) {
                failRefresh("打开抖音页面超时，请检查网络后重试");
                return;
            }
            h.postDelayed(this::afterRefreshPage, 700);
            return;
        }
        if (refreshStart <= 0) refreshStart = System.currentTimeMillis();
        web.evaluateJavascript(jsViewport, null);
        web.evaluateJavascript(jsRefresh, null);
        h.postDelayed(() -> {
            if (mode != 4 || refreshStarted) return;
            refreshStarted = true;
            final String call = "(window.__rf && window.__rf.start) ? window.__rf.start(" + JSONObject.quote(refreshListJson) + ") : 'no'";
            web.evaluateJavascript(call, v -> Log.d("QGL", "refresh start -> " + unquote(v) + " n=" + refreshCount));
            h.postDelayed(this::pollRefresh, 800);
        }, 700);
    }

    private void pollRefresh() {
        if (mode != 4) return;
        refreshTick++;
        web.evaluateJavascript(JS_RF_STATE, value -> {
            if (mode != 4) return;
            String st = unquote(value);
            boolean done = true;
            int d = 0, t = refreshCount, ok = 0, fail = 0;
            if (st.startsWith("{")) {
                try {
                    JSONObject o = new JSONObject(st);
                    done = !o.optBoolean("running", false);
                    d = o.optInt("done", 0);
                    t = o.optInt("total", t);
                    ok = o.optInt("ok", 0);
                    fail = o.optInt("fail", 0);
                } catch (Exception ignored) {}
            }
            if (refreshTick <= 2 || refreshTick % 8 == 0) {
                Log.d("QGL", "refresh t=" + refreshTick + " done=" + d + "/" + t + " ok=" + ok + " fail=" + fail + " running=" + !done);
            }
            if (listener != null) listener.onRefreshProgress(d, t, ok, fail);
            boolean timeout = System.currentTimeMillis() - refreshStart > 420000L;
            if (done || timeout || refreshTick > 900) {
                if (timeout) Log.d("QGL", "refresh timeout at " + d + "/" + t);
                final boolean to = timeout && !done;
                web.evaluateJavascript(JS_RF_RESULT, rv -> finishRefresh(unquote(rv), to));
                return;
            }
            h.postDelayed(this::pollRefresh, 1000);
        });
    }

    private void finishRefresh(String profilesJson, boolean timedOut) {
        if (mode != 4) return;
        mode = 0;
        h.removeCallbacksAndMessages(null);
        Log.d("QGL", "refresh done len=" + (profilesJson == null ? 0 : profilesJson.length()) + " timedOut=" + timedOut);
        if (listener != null) listener.onRefreshDone(profilesJson == null ? "{}" : profilesJson, timedOut);
    }

    private void failRefresh(String message) {
        if (mode != 4) return;
        Log.d("QGL", "refresh fail: " + message);
        mode = 0;
        h.removeCallbacksAndMessages(null);
        if (listener != null) listener.onRefreshDone("{}", true);
    }

    /* ======================== 控制 ======================== */

    /**
     * 在内置 WebView 中打开抖音用户主页（mode=3 浏览模式：只加载页面并注入桌面视口，
     * 不注入抓包 hook、不触发登录/同步逻辑；返回由界面调用 cancel() 结束）。
     */
    public void openProfile(String url) {
        mode = 3;
        loginChain = false;
        syncChain = false;
        readUserPending = false;
        resolving = false;
        resolveStarted = false;
        h.removeCallbacksAndMessages(null);
        listener = null;
        try {
            web.loadUrl(url);
        } catch (Exception ignored) {}
    }

    public void cancel() {
        mode = 0;
        loginChain = false;
        syncChain = false;
        resolving = false;
        resolveStarted = false;
        refreshStarted = false;
        readUserPending = false;
        h.removeCallbacksAndMessages(null);
        listener = null;
        try {
            web.stopLoading();
        } catch (Exception ignored) {}
    }

    public void destroy() {
        cancel();
        try {
            web.destroy();
        } catch (Exception ignored) {}
    }

    /** evaluateJavascript 的返回值是 JSON 形式：字符串会带引号并转义，这里还原成原始字符串 */
    static String unquote(String v) {
        if (v == null) return "";
        if ("null".equals(v)) return "";
        if (v.length() >= 2 && v.charAt(0) == '"') {
            try {
                Object o = new JSONTokener(v).nextValue();
                return o == null ? "" : String.valueOf(o);
            } catch (Exception e) {
                return v;
            }
        }
        return v;
    }
}
