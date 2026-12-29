package com.quguan.radar;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebViewDatabase;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 取关雷达 · 主界面（纯代码构建 UI，无第三方库）
 * 全部在手机内运行：内嵌 WebView 打开抖音网页版，扫码登录 → 抓取粉丝 → 快照对比找取关。
 */
public class MainActivity extends Activity implements DouyinEngine.Listener {

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int REQ_IMPORT = 1001;
    private static final int REQ_PICK_NOTE_IMAGES = 1002;
    private static final int REQ_IMPORT_NOTES = 1003;

    /** 每条备注最多图片数 */
    private static final int MAX_NOTE_IMAGES = 9;
    /** 备注图片保存时的最长边（像素）：够看清截图文字，单张约 100~400KB */
    private static final int NOTE_IMG_MAX_SIDE = 1600;
    /** 缓存（cacheDir，主要是 WebView HTTP 缓存）超过该值时自动清理 */
    private static final long CACHE_TRIM_BYTES = 60L * 1024 * 1024;

    private Store store;
    private DouyinEngine engine;
    private final Handler ui = new Handler(Looper.getMainLooper());

    /* ---------- 导航 ---------- */
    private int tab = 0;
    private FrameLayout container;
    private LinearLayout navBox;
    private final ImageView[] navIcons = new ImageView[4];
    private final TextView[] navLabels = new TextView[4];
    private TextView navBadge;

    /* ---------- WebView 覆盖层 ---------- */
    private FrameLayout webLayer;
    private LinearLayout qrPanel;
    private ImageView qrImage;
    private TextView webTitle, webStatus, qrPanelStatus, qrTip;
    private ProgressBar webProgress;
    private TextView qrSaveBtn, qrRefreshBtn;

    /* ---------- 页面状态 ---------- */
    private int unfollowFilter = 0; // 0 全部 1 未读 2 星标
    private String unfollowQuery = "";
    private String fansQuery = "";
    private int fansShown = 60;

    private boolean syncRunning = false;
    private String syncMsg = "";
    private int syncCount = 0;
    private int syncTotal = -1;
    private String syncNotice = "";

    private boolean refreshing = false;

    private boolean loginRunning = false;
    private String qrDataUrl = "";
    private Bitmap qrBitmap = null;

    /* ---------- 备注编辑弹窗（文字 + 多张图片） ---------- */
    private AlertDialog noteDialog;
    private EditText noteEditText;
    private LinearLayout noteThumbsBox;
    private TextView noteImgLabel, noteAddImgBtn;
    private String noteEditKey = "";
    private int noteEditSession = 0;       // 每次打开弹窗 +1，用于丢弃过期的图片处理结果
    private boolean noteImporting = false; // 正在压缩/保存所选图片
    private boolean noteEditSaved = false; // 本次编辑是否已保存（未保存关闭时删除新加图片）
    private int noteImgSeq = 0;
    private final List<String> noteEditImages = new ArrayList<>(); // 弹窗当前显示的图片文件名
    private final List<String> noteEditAdded = new ArrayList<>();  // 本次编辑新加入的图片文件名
    private boolean cacheClearing = false;

    /* ---------- 各页引用 ---------- */
    private ScrollView homeScroll, unfollowScroll, fansScroll, meScroll;
    private LinearLayout homeBox, homeSyncSlot;
    private LinearLayout unfollowListBox, unfollowFootBox;
    private TextView segAll, segUnread, segStarred;
    private EditText unfollowSearch;
    private LinearLayout fansListBox, fansFootBox;
    private EditText fansSearch;
    private TextView fansPill;
    private TextView fansHint;

    /* ================================================================ */
    /* 生命周期                                                          */
    /* ================================================================ */

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.ctx = this;
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);

        store = Store.get(this);
        engine = new DouyinEngine(this);

        buildRoot();
        switchTab(0);
        maybeTrimCache(); // 缓存超过阈值时自动清理（不动登录态）
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (engine != null) engine.destroy();
        if (Ui.ctx == this) Ui.ctx = null;
    }

    @Override
    public void onBackPressed() {
        if (webLayer != null && webLayer.getVisibility() == View.VISIBLE) {
            cancelWebFlow();
            return;
        }
        if (tab != 0) {
            switchTab(0);
            return;
        }
        super.onBackPressed();
    }

    /* ================================================================ */
    /* 根布局 & 底部导航                                                 */
    /* ================================================================ */

    private void buildRoot() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        // Android 15（targetSdk 35+）强制 edge-to-edge：给根布局加系统栏内边距，避免内容被状态栏/手势条遮挡
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int l, t, r, b;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets in = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                l = in.left;
                t = in.top;
                r = in.right;
                b = in.bottom;
            } else {
                l = insets.getSystemWindowInsetLeft();
                t = insets.getSystemWindowInsetTop();
                r = insets.getSystemWindowInsetRight();
                b = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(l, t, r, b);
            return Build.VERSION.SDK_INT >= 30 ? WindowInsets.CONSUMED : insets;
        });

        container = new FrameLayout(this);
        root.addView(container, new FrameLayout.LayoutParams(MATCH, MATCH));

        navBox = Ui.row(this);
        navBox.setBackground(Ui.roundStroke(0xF014141C, 26, Ui.LINE, 1, this));
        navBox.setPadding(dp(6), dp(6), dp(6), dp(6));
        navBox.setElevation(dp(8));

        String[] labels = {"概览", "取关", "粉丝", "我的"};
        int[] icons = {R.drawable.ic_tab_home, R.drawable.ic_tab_unfollow, R.drawable.ic_tab_fans, R.drawable.ic_tab_me};

        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setBackground(Ui.ripple(Ui.round(0x00000000, 18, this), 0x22FFFFFF));

            // iconWrap 比图标略高（30dp），给右上角红点留出空间；红点完全画在 iconWrap 内部，不会被父容器裁掉
            FrameLayout iconWrap = new FrameLayout(this);
            ImageView iv = new ImageView(this);
            iv.setImageResource(icons[i]);
            iv.setColorFilter(Ui.TEXT3);
            iconWrap.setClipChildren(false);
            iconWrap.setClipToPadding(false);
            iconWrap.addView(iv, new FrameLayout.LayoutParams(dp(23), dp(23), Gravity.CENTER));

            if (i == 1) {
                navBadge = Ui.tv("", 9f, 0xFFFFFFFF, true);
                navBadge.setGravity(Gravity.CENTER);
                navBadge.setBackground(Ui.round(Ui.RED, 999, this));
                navBadge.setPadding(dp(4), dp(1), dp(4), dp(1));
                navBadge.setMinWidth(dp(16));
                navBadge.setVisibility(View.GONE);
                FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.END);
                blp.rightMargin = dp(-2);
                blp.topMargin = dp(0);
                iconWrap.addView(navBadge, blp);
            }

            TextView tv = Ui.tv(labels[i], 10.5f, Ui.TEXT3, true);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(WRAP, WRAP);
            tlp.topMargin = dp(1);
            item.addView(iconWrap, new LinearLayout.LayoutParams(dp(30), dp(28)));
            item.addView(tv, tlp);

            item.setOnClickListener(v -> switchTab(idx));
            navBox.addView(item, new LinearLayout.LayoutParams(0, MATCH, 1f));

            navIcons[i] = iv;
            navLabels[i] = tv;
        }

        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(MATCH, dp(64), Gravity.BOTTOM);
        nlp.setMargins(dp(12), 0, dp(12), dp(10));
        root.addView(navBox, nlp);

        buildWebLayer();
        root.addView(webLayer, new FrameLayout.LayoutParams(MATCH, MATCH));

        setContentView(root);
    }

    private void updateNav() {
        Store.Stats st = store.stats();
        for (int i = 0; i < 4; i++) {
            boolean on = i == tab;
            navIcons[i].setColorFilter(on ? Ui.RED : Ui.TEXT3);
            navLabels[i].setTextColor(on ? Ui.TEXT : Ui.TEXT3);
        }
        if (navBadge != null) {
            if (st.unfollowUnread > 0) {
                navBadge.setVisibility(View.VISIBLE);
                navBadge.setText(st.unfollowUnread > 99 ? "99+" : String.valueOf(st.unfollowUnread));
            } else {
                navBadge.setVisibility(View.GONE);
            }
        }
    }

    /* ================================================================ */
    /* WebView 覆盖层（登录 / 同步时全屏显示）                             */
    /* ================================================================ */

    private void buildWebLayer() {
        webLayer = new FrameLayout(this);
        webLayer.setBackgroundColor(Ui.BG);
        webLayer.setVisibility(View.GONE);
        webLayer.setClickable(true);
        // 高于底部导航的 elevation，确保覆盖层盖住导航栏
        webLayer.setElevation(dp(24));

        // 网页与顶栏采用上下排布：顶栏不再悬浮遮挡网页，WebView 从顶栏下方开始
        LinearLayout pageBox = new LinearLayout(this);
        pageBox.setOrientation(LinearLayout.VERTICAL);
        pageBox.setBackgroundColor(Ui.BG);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(0xFF0B0B10);
        top.setPadding(dp(4), dp(10), dp(12), dp(10));

        TextView back = Ui.tv("‹", 30, Ui.TEXT, true);
        back.setPadding(dp(14), 0, dp(14), dp(4));
        back.setOnClickListener(v -> cancelWebFlow());
        top.addView(back);

        LinearLayout tt = Ui.col(this);
        tt.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP, 1f));
        webTitle = Ui.tv("", 15, Ui.TEXT, true);
        webStatus = Ui.tv("", 12, Ui.TEXT2, false);
        webStatus.setSingleLine(true);
        webStatus.setEllipsize(TextUtils.TruncateAt.END);
        tt.addView(webTitle);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
        slp.topMargin = dp(2);
        tt.addView(webStatus, slp);
        top.addView(tt);

        pageBox.addView(top, new LinearLayout.LayoutParams(MATCH, WRAP));

        webProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        webProgress.setMax(100);
        webProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.CYAN));
        webProgress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x22FFFFFF));
        webProgress.setVisibility(View.GONE);
        pageBox.addView(webProgress, new LinearLayout.LayoutParams(MATCH, dp(3)));

        // WebView 占据顶栏与进度条下方的剩余高度，再由覆盖层整体承载
        pageBox.addView(engine.getWebView(), new LinearLayout.LayoutParams(MATCH, 0, 1f));
        webLayer.addView(pageBox, new FrameLayout.LayoutParams(MATCH, MATCH));

        // ---- 二维码面板 ----
        qrPanel = Ui.col(this);
        qrPanel.setBackground(Ui.roundStroke(0xFF16161F, 24, 0x1FFFFFFF, 1, this));
        qrPanel.setPadding(dp(20), dp(18), dp(20), dp(16));
        qrPanel.setGravity(Gravity.CENTER_HORIZONTAL);
        qrPanel.setElevation(dp(12));
        qrPanel.setVisibility(View.GONE);

        qrPanel.addView(Ui.tv("扫码登录抖音", 19, Ui.TEXT, true));
        qrPanel.addView(Ui.tv("登录态只保存在这台手机里", 11.5f, Ui.TEXT3, false));

        FrameLayout qrBox = new FrameLayout(this);
        qrBox.setBackground(Ui.round(0xFFFFFFFF, 20, this));
        qrBox.setPadding(dp(8), dp(8), dp(8), dp(8));
        qrImage = new ImageView(this);
        qrBox.addView(qrImage, new FrameLayout.LayoutParams(dp(212), dp(212)));
        LinearLayout.LayoutParams qblp = new LinearLayout.LayoutParams(WRAP, WRAP);
        qblp.topMargin = dp(14);
        qblp.bottomMargin = dp(12);
        qrPanel.addView(qrBox, qblp);

        qrPanelStatus = Ui.tv("等待扫码…", 13.5f, Ui.TEXT, true);
        qrPanel.addView(qrPanelStatus);

        qrTip = Ui.tv("打开抖音 App → 扫一扫\n或点「保存到相册」后用扫一扫的「相册」识别", 11.5f, Ui.TEXT3, false);
        qrTip.setGravity(Gravity.CENTER);
        qrTip.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(WRAP, WRAP);
        tipLp.topMargin = dp(5);
        tipLp.bottomMargin = dp(12);
        qrPanel.addView(qrTip, tipLp);

        LinearLayout btns = Ui.row(this);
        btns.setGravity(Gravity.CENTER);
        qrSaveBtn = pillBtn("保存到相册", true);
        qrRefreshBtn = pillBtn("刷新二维码", false);
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(WRAP, WRAP);
        b1.rightMargin = dp(8);
        btns.addView(qrSaveBtn, b1);
        btns.addView(qrRefreshBtn, new LinearLayout.LayoutParams(WRAP, WRAP));
        qrPanel.addView(btns);

        qrSaveBtn.setOnClickListener(v -> saveQrToGallery());
        qrRefreshBtn.setOnClickListener(v -> refreshLogin());

        FrameLayout.LayoutParams qlp = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER);
        qlp.leftMargin = dp(16);
        qlp.rightMargin = dp(16);
        webLayer.addView(qrPanel, qlp);
    }

    /* ================================================================ */
    /* 页面切换                                                          */
    /* ================================================================ */

    private void switchTab(int i) {
        tab = i;
        container.removeAllViews();

        homeBox = null;
        homeSyncSlot = null;
        homeScroll = null;
        unfollowListBox = null;
        unfollowFootBox = null;
        unfollowSearch = null;
        segAll = segUnread = segStarred = null;
        fansListBox = null;
        fansFootBox = null;
        fansSearch = null;
        fansPill = null;
        fansHint = null;

        ScrollView sv;
        if (i == 0) sv = buildHome();
        else if (i == 1) sv = buildUnfollow();
        else if (i == 2) sv = buildFans();
        else sv = buildMe();

        container.addView(sv, new FrameLayout.LayoutParams(MATCH, MATCH));
        updateNav();
    }

    /** 数据变化后刷新当前页 */
    private void refreshTab() {
        if (tab == 0) fillHome();
        else if (tab == 1) fillUnfollow();
        else if (tab == 2) fillFans();
        else switchTab(3);
        updateNav();
    }

    /* ================================================================ */
    /* 概览页                                                            */
    /* ================================================================ */

    private ScrollView buildHome() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        homeScroll = sv;

        homeBox = Ui.col(this);
        homeBox.setPadding(dp(16), dp(14), dp(16), dp(112));
        sv.addView(homeBox, new ScrollView.LayoutParams(MATCH, WRAP));
        fillHome();
        return sv;
    }

    private void fillHome() {
        if (homeBox == null) return;
        homeBox.removeAllViews();
        homeSyncSlot = null;

        Store.Stats st = store.stats();
        boolean logged = store.isLoggedIn();

        // 顶部标题
        LinearLayout head = Ui.row(this);
        LinearLayout hl = Ui.col(this);
        hl.addView(Ui.tv("取关雷达", 27, Ui.TEXT, true));
        hl.addView(Ui.tv(store.isDemo() ? "演示模式 · 合成数据体验完整流程" : "抖音粉丝取关追踪", 12.5f, Ui.TEXT3, false));
        head.addView(hl, new LinearLayout.LayoutParams(0, WRAP, 1f));
        if (store.isDemo()) {
            TextView badge = Ui.tv("演示模式", 11, Ui.AMBER, true);
            badge.setPadding(dp(10), dp(4), dp(10), dp(4));
            badge.setBackground(Ui.roundStroke(0x1AF5B942, 999, 0x44F5B942, 0.7f, this));
            head.addView(badge);
        }
        homeBox.addView(head, flp(0, 12));

        // 账号 / 登录卡片
        if (!logged) {
            LinearLayout hero = Ui.col(this);
            GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF3B1622, 0xFF17161F});
            gd.setCornerRadius(dp(22));
            gd.setStroke(dp(1), 0x44FE2C55);
            hero.setBackground(gd);
            hero.setPadding(dp(18), dp(18), dp(18), dp(18));

            hero.addView(Ui.tv("● 尚未登录抖音", 11.5f, 0xFFFF9FB0, true));
            TextView ht = Ui.tv("扫码登录，开始追踪取关", 20.5f, Ui.TEXT, true);
            hero.addView(ht, flp(8, 6));
            TextView hd = Ui.tv("在 App 内扫码登录抖音网页版，自动抓取粉丝列表并与上次快照对比，找出悄悄取关你的账号。", 12.5f, Ui.TEXT2, false);
            hd.setLineSpacing(dp(3), 1f);
            hero.addView(hd, flp(0, 14));

            TextView btn = primaryBtn("扫码登录抖音");
            btn.setOnClickListener(v -> openLogin());
            hero.addView(btn, new LinearLayout.LayoutParams(MATCH, WRAP));

            homeBox.addView(hero, flp(0, 12));
        } else {
            Store.User u = store.getUser();
            LinearLayout hero = Ui.col(this);
            hero.setBackground(Ui.roundStroke(0xFF15151E, 22, Ui.LINE, 1, this));
            hero.setPadding(dp(16), dp(16), dp(16), dp(16));

            LinearLayout acct = Ui.row(this);
            String nm = u.nickname == null ? "" : u.nickname;
            acct.addView(Ui.avatar(this, nm.isEmpty() ? "抖" : nm, 54));

            LinearLayout meta = Ui.col(this);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
            mlp.leftMargin = dp(12);
            mlp.rightMargin = dp(8);
            meta.setLayoutParams(mlp);
            TextView nameTv = Ui.tv(nm.isEmpty() ? "抖音用户" : nm, 16.5f, Ui.TEXT, true);
            nameTv.setSingleLine(true);
            nameTv.setEllipsize(TextUtils.TruncateAt.END);
            meta.addView(nameTv);
            meta.addView(Ui.tv(Store.nz(u.uniqueId).isEmpty() ? "已登录" : "抖音号 " + u.uniqueId, 12, Ui.TEXT3, false));
            acct.addView(meta);

            TextView logout = Ui.tv("退出", 12.5f, Ui.TEXT2, false);
            logout.setPadding(dp(13), dp(8), dp(13), dp(8));
            logout.setBackground(Ui.ripple(Ui.roundStroke(0x0DFFFFFF, 12, Ui.LINE, 1, this), 0x22FFFFFF));
            logout.setOnClickListener(v -> confirm("退出登录", "退出后需要重新扫码才能同步。本地已保存的快照和取关记录会保留。", "退出", this::doLogout));
            acct.addView(logout);
            hero.addView(acct);

            homeSyncSlot = Ui.col(this);
            LinearLayout.LayoutParams slotLp = new LinearLayout.LayoutParams(MATCH, WRAP);
            slotLp.topMargin = dp(14);
            hero.addView(homeSyncSlot, slotLp);

            String err = store.getLastError();
            if (!syncRunning && err != null && !err.isEmpty()) {
                TextView errTv = Ui.tv(err, 12, 0xFFFF8FA3, false);
                errTv.setLineSpacing(dp(2), 1f);
                errTv.setPadding(dp(12), dp(10), dp(12), dp(10));
                errTv.setBackground(Ui.roundStroke(0x1AFE2C55, 12, 0x38FE2C55, 1, this));
                LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(MATCH, WRAP);
                elp.topMargin = dp(10);
                hero.addView(errTv, elp);
            }

            homeBox.addView(hero, flp(0, 12));
            renderSyncSlot();
        }

        // 统计两格
        LinearLayout grid = Ui.row(this);
        String fanSub;
        if (st.snapshotCount > 0) {
            fanSub = "公开 " + st.visibleCount + " · 隐藏 " + st.hiddenCount
                    + (st.lastSyncAt > 0 ? "\n同步于 " + rel(st.lastSyncAt) : "");
        } else {
            fanSub = st.lastSyncAt > 0 ? "同步于 " + rel(st.lastSyncAt) : "尚未同步";
        }
        grid.addView(statCard("当前粉丝", st.snapshotCount > 0 ? String.valueOf(st.fanCount) : "—",
                fanSub, Ui.TEXT, false),
                new LinearLayout.LayoutParams(0, WRAP, 1.12f));
        LinearLayout.LayoutParams g2 = new LinearLayout.LayoutParams(0, WRAP, 1f);
        g2.leftMargin = dp(10);
        grid.addView(statCard("待看取关", String.valueOf(st.unfollowUnread), "累计取关 " + st.unfollowTotal,
                st.unfollowUnread > 0 ? 0xFFFF6B85 : Ui.TEXT, st.unfollowUnread > 0),
                g2);
        homeBox.addView(grid, flp(0, 12));

        // 小指标
        LinearLayout chips = Ui.row(this);
        chips.addView(Ui.chip(this, "新粉 " + st.followTotal));
        LinearLayout.LayoutParams c2 = new LinearLayout.LayoutParams(WRAP, WRAP);
        c2.leftMargin = dp(8);
        chips.addView(Ui.chip(this, "星标 " + st.unfollowStarred), c2);
        LinearLayout.LayoutParams c3 = new LinearLayout.LayoutParams(WRAP, WRAP);
        c3.leftMargin = dp(8);
        chips.addView(Ui.chip(this, "快照 " + st.snapshotCount + " 份"), c3);
        homeBox.addView(chips, flp(0, 12));

        // 提示
        Store.Snapshot lastSnap = store.latest();
        if (lastSnap != null && !lastSnap.full) {
            homeBox.addView(noticeView("当前快照由旧版本生成（只含公开列表 " + st.fanCount + " 位，不含平台隐藏粉丝）。点「立即同步粉丝」会按完整口径重建基线，之后数字与抖音 App 一致。"), flp(0, 12));
        } else if (st.snapshotCount == 1) {
            homeBox.addView(noticeView("已建立粉丝基线（" + st.fanCount + " 位：公开 " + st.visibleCount + " · 平台隐藏 " + st.hiddenCount + "）。下次同步后，就能对比出这期间取关的账号。"), flp(0, 12));
        } else if (st.snapshotCount == 0 && logged) {
            homeBox.addView(noticeView("还没有粉丝快照。点上方按钮抓取第一份快照；之后每次同步都会与上一次自动对比。"), flp(0, 12));
        }

        // 趋势
        if (st.history.size() >= 2) homeBox.addView(trendCard(st), flp(0, 12));

        // 最近取关
        List<Store.Change> recent = store.listChanges("unfollow", "all", "");
        if (!recent.isEmpty()) {
            LinearLayout sh = Ui.row(this);
            sh.addView(Ui.tv("最近取关", 14, Ui.TEXT, true), new LinearLayout.LayoutParams(0, WRAP, 1f));
            TextView all = Ui.tv("全部 " + st.unfollowTotal + " ›", 12.5f, 0xFFFF8FA3, true);
            all.setPadding(dp(8), dp(4), dp(0), dp(4));
            all.setOnClickListener(v -> switchTab(1));
            sh.addView(all);
            homeBox.addView(sh, flp(4, 8));

            LinearLayout list = Ui.col(this);
            list.setBackground(Ui.roundStroke(0xFF15151E, 22, Ui.LINE, 1, this));
            list.setPadding(dp(12), dp(6), dp(8), dp(6));
            int n = Math.min(4, recent.size());
            for (int i = 0; i < n; i++) {
                if (i > 0) list.addView(Ui.divider(this));
                list.addView(unfollowRow(recent.get(i)));
            }
            homeBox.addView(list, flp(0, 12));
        }
    }

    private void renderSyncSlot() {
        if (homeSyncSlot == null) return;
        homeSyncSlot.removeAllViews();

        if (!syncRunning) {
            Store.Stats st = store.stats();
            TextView btn = primaryBtn(st.snapshotCount > 0 ? "立即同步粉丝" : "抓取第一份粉丝快照");
            btn.setOnClickListener(v -> startSyncFlow());
            homeSyncSlot.addView(btn, new LinearLayout.LayoutParams(MATCH, WRAP));
            return;
        }

        LinearLayout head = Ui.row(this);
        TextView msg = Ui.tv(syncMsg.isEmpty() ? "同步中…" : syncMsg, 13, Ui.TEXT, false);
        msg.setSingleLine(true);
        msg.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(msg, new LinearLayout.LayoutParams(0, WRAP, 1f));
        String pct = syncTotal > 0 ? Math.min(100, Math.round(syncCount * 100f / syncTotal)) + "%" : "…";
        head.addView(Ui.tv(pct, 12, Ui.TEXT2, false));
        homeSyncSlot.addView(head);

        ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        if (syncTotal > 0) {
            pb.setIndeterminate(false);
            pb.setProgress(Math.min(100, Math.round(syncCount * 100f / syncTotal)));
        } else {
            pb.setIndeterminate(true);
        }
        pb.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.CYAN));
        pb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x22FFFFFF));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, dp(6));
        plp.topMargin = dp(9);
        homeSyncSlot.addView(pb, plp);

        if (!syncNotice.isEmpty()) {
            TextView nt = Ui.tv(syncNotice, 11.5f, Ui.AMBER, false);
            nt.setLineSpacing(dp(2), 1f);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            nlp.topMargin = dp(8);
            homeSyncSlot.addView(nt, nlp);
        }
    }

    private LinearLayout statCard(String label, String value, String sub, int valueColor, boolean hot) {
        LinearLayout c = Ui.col(this);
        if (hot) {
            GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF3A1A26, 0xFF17161E});
            gd.setCornerRadius(dp(22));
            gd.setStroke(dp(1), 0x44FE2C55);
            c.setBackground(gd);
        } else {
            c.setBackground(Ui.roundStroke(0xFF15151E, 22, Ui.LINE, 1, this));
        }
        c.setPadding(dp(16), dp(15), dp(14), dp(14));
        c.addView(Ui.tv(label, 12.5f, Ui.TEXT2, false));
        TextView v = Ui.tv(value, 34, valueColor, true);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        vlp.topMargin = dp(6);
        c.addView(v, vlp);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(WRAP, WRAP);
        slp.topMargin = dp(4);
        c.addView(Ui.tv(sub, 11.5f, Ui.TEXT3, false), slp);
        return c;
    }

    private LinearLayout noticeView(String text) {
        LinearLayout n = Ui.row(this);
        n.setBackground(Ui.roundStroke(0x0F25F4EE, 16, 0x2925F4EE, 1, this));
        n.setPadding(dp(13), dp(11), dp(13), dp(11));
        TextView ic = Ui.tv("ⓘ", 14, Ui.CYAN, true);
        TextView tv = Ui.tv(text, 12, 0xFF9FD8D6, false);
        tv.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        lp.leftMargin = dp(8);
        n.addView(ic);
        n.addView(tv, lp);
        return n;
    }

    private LinearLayout trendCard(Store.Stats st) {
        LinearLayout card = Ui.col(this);
        card.setBackground(Ui.roundStroke(0xFF15151E, 22, Ui.LINE, 1, this));
        card.setPadding(dp(16), dp(15), dp(16), dp(14));

        List<Store.Snapshot> hist = st.history;
        int first = hist.get(0).count;
        int last = hist.get(hist.size() - 1).count;
        int delta = last - first;

        LinearLayout head = Ui.row(this);
        head.addView(Ui.tv("粉丝数变化 · 近 " + hist.size() + " 次快照", 13, Ui.TEXT2, true), new LinearLayout.LayoutParams(0, WRAP, 1f));
        String dtxt = delta == 0 ? "持平" : (delta > 0 ? "+" + delta : String.valueOf(delta));
        head.addView(Ui.tv(dtxt, 12.5f, delta > 0 ? Ui.GREEN : (delta < 0 ? 0xFFFF6B85 : Ui.TEXT3), true));
        card.addView(head);

        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (Store.Snapshot s : hist) {
            if (s.count < min) min = s.count;
            if (s.count > max) max = s.count;
        }
        int span = Math.max(1, max - min);

        LinearLayout bars = Ui.row(this);
        bars.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MATCH, dp(62));
        blp.topMargin = dp(14);
        for (int i = 0; i < hist.size(); i++) {
            Store.Snapshot s = hist.get(i);
            int h = dp(6) + (int) ((s.count - min) * 1f / span * dp(50));
            View bar = new View(this);
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    i == hist.size() - 1 ? new int[]{Ui.CYAN, 0x5525F4EE} : new int[]{0xD9FE2C55, 0x33FE2C55});
            g.setCornerRadius(dp(4));
            bar.setBackground(g);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, h, 1f);
            p.leftMargin = dp(3);
            p.rightMargin = dp(3);
            bars.addView(bar, p);
        }
        card.addView(bars, blp);

        LinearLayout foot = Ui.row(this);
        foot.addView(Ui.tv(dateTime(hist.get(0).takenAt), 10.5f, Ui.TEXT3, false), new LinearLayout.LayoutParams(0, WRAP, 1f));
        foot.addView(Ui.tv(dateTime(hist.get(hist.size() - 1).takenAt), 10.5f, Ui.TEXT3, false));
        LinearLayout.LayoutParams flp2 = new LinearLayout.LayoutParams(MATCH, WRAP);
        flp2.topMargin = dp(7);
        card.addView(foot, flp2);
        return card;
    }

    /* ================================================================ */
    /* 取关页                                                            */
    /* ================================================================ */

    private ScrollView buildUnfollow() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        unfollowScroll = sv;

        LinearLayout box = Ui.col(this);
        box.setPadding(dp(16), dp(14), dp(16), dp(112));
        sv.addView(box, new ScrollView.LayoutParams(MATCH, WRAP));

        LinearLayout head = Ui.row(this);
        LinearLayout hl = Ui.col(this);
        hl.addView(Ui.tv("取关记录", 25, Ui.TEXT, true));
        hl.addView(Ui.tv("对比每次同步，谁不再关注你了", 12, Ui.TEXT3, false));
        head.addView(hl, new LinearLayout.LayoutParams(0, WRAP, 1f));

        TextView exp = Ui.tv("导出", 12, 0xFFFF8FA3, true);
        exp.setPadding(dp(12), dp(8), dp(12), dp(8));
        exp.setBackground(Ui.ripple(Ui.roundStroke(0x1AFE2C55, 12, 0x33FE2C55, 1, this), 0x33FFFFFF));
        exp.setOnClickListener(v -> exportCsv("unfollow"));
        head.addView(exp);
        box.addView(head, flp(0, 12));

        LinearLayout seg = Ui.row(this);
        seg.setBackground(Ui.roundStroke(0x0DFFFFFF, 14, Ui.LINE, 1, this));
        seg.setPadding(dp(4), dp(4), dp(4), dp(4));
        segAll = segBtn(0);
        segUnread = segBtn(1);
        segStarred = segBtn(2);
        seg.addView(segAll, new LinearLayout.LayoutParams(0, dp(34), 1f));
        seg.addView(segUnread, new LinearLayout.LayoutParams(0, dp(34), 1f));
        seg.addView(segStarred, new LinearLayout.LayoutParams(0, dp(34), 1f));
        box.addView(seg, flp(0, 10));

        unfollowSearch = buildSearch("搜索昵称 / 抖音号", unfollowQuery, s -> {
            unfollowQuery = s;
            fillUnfollowList();
        });
        box.addView(wrapSearch(unfollowSearch), flp(0, 6));

        unfollowListBox = Ui.col(this);
        box.addView(unfollowListBox, flp(0, 0));

        unfollowFootBox = Ui.col(this);
        box.addView(unfollowFootBox, flp(0, 0));

        fillUnfollow();
        return sv;
    }

    private TextView segBtn(final int idx) {
        TextView t = Ui.tv("", 13, Ui.TEXT2, true);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(v -> {
            unfollowFilter = idx;
            fillUnfollow();
        });
        return t;
    }

    private void styleSeg() {
        TextView[] arr = {segAll, segUnread, segStarred};
        for (int i = 0; i < 3; i++) {
            if (arr[i] == null) continue;
            boolean on = i == unfollowFilter;
            arr[i].setTextColor(on ? Ui.TEXT : Ui.TEXT2);
            arr[i].setBackground(on ? Ui.round(0x1AFFFFFF, 10, this)
                    : Ui.ripple(Ui.round(0x00000000, 10, this), 0x22FFFFFF));
        }
    }

    private String filterStr() {
        if (unfollowFilter == 1) return "unread";
        if (unfollowFilter == 2) return "starred";
        return "all";
    }

    private void fillUnfollow() {
        if (unfollowListBox == null) return;
        Store.Stats st = store.stats();
        if (segAll != null) segAll.setText("全部 " + st.unfollowTotal);
        if (segUnread != null) segUnread.setText("未读 " + st.unfollowUnread);
        if (segStarred != null) segStarred.setText("星标 " + st.unfollowStarred);
        styleSeg();
        fillUnfollowList();
    }

    private void fillUnfollowList() {
        if (unfollowListBox == null || unfollowFootBox == null) return;
        unfollowListBox.removeAllViews();
        unfollowFootBox.removeAllViews();

        Store.Stats st = store.stats();
        boolean logged = store.isLoggedIn();

        if (!logged && st.snapshotCount == 0) {
            unfollowListBox.addView(emptyView("☺", "先登录抖音账号", "扫码登录并同步粉丝后，这里会显示谁取关了你。", "扫码登录", () -> openLogin()));
            return;
        }
        if (st.snapshotCount == 0) {
            unfollowListBox.addView(emptyView("◎", "还没有同步过", "抓取第一份粉丝快照建立基线，之后再同步就会自动对比出取关。", "去同步", () -> switchTab(0)));
            return;
        }

        List<Store.Change> items = store.listChanges("unfollow", filterStr(), unfollowQuery);
        if (items.isEmpty()) {
            if (!unfollowQuery.trim().isEmpty()) {
                unfollowListBox.addView(emptyView("◎", "没有找到匹配的账号", "换个关键词试试，支持昵称和抖音号。", null, null));
            } else if (unfollowFilter == 1) {
                unfollowListBox.addView(emptyView("✓", "都看完啦", "没有未读的取关记录了。", null, null));
            } else if (unfollowFilter == 2) {
                unfollowListBox.addView(emptyView("☆", "还没有星标记录", "在列表里点星标，把重要的取关账号收藏到这里。", null, null));
            } else {
                unfollowListBox.addView(emptyView("☺", "一个取关都没有", "最近两次同步之间没有粉丝取关，人缘不错～", null, null));
            }
            return;
        }

        LinearLayout list = Ui.col(this);
        list.setBackground(Ui.roundStroke(0xFF15151E, 22, Ui.LINE, 1, this));
        list.setPadding(dp(12), dp(6), dp(8), dp(6));
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) list.addView(Ui.divider(this));
            list.addView(unfollowRow(items.get(i)));
        }
        unfollowListBox.addView(list, flp(0, 8));

        if (st.unfollowUnread > 0 && unfollowFilter != 1) {
            TextView ackAll = ghostBtn("全部标为已读（" + st.unfollowUnread + "）");
            ackAll.setOnClickListener(v -> {
                int n = store.ackAll("unfollow");
                toast("已将 " + n + " 条记录标为已读");
                refreshTab();
            });
            unfollowFootBox.addView(ackAll, new LinearLayout.LayoutParams(MATCH, dp(46)));
        } else {
            TextView cnt = Ui.tv("共 " + items.size() + " 条记录", 12, Ui.TEXT3, false);
            cnt.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, WRAP);
            clp.topMargin = dp(8);
            unfollowFootBox.addView(cnt, clp);
        }
    }

    private LinearLayout unfollowRow(final Store.Change c) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, dp(9), 0, dp(9));

        String nm = Store.nz(c.nickname);
        boolean hidden = c.hidden || (nm.isEmpty() && !Store.nz(c.uid).isEmpty() && Store.nz(c.uniqueId).isEmpty() && Store.nz(c.secUid).isEmpty());
        if (nm.isEmpty() && hidden) nm = "平台隐藏账号";
        row.addView(Avatars.view(this, c.avatar, hidden && "平台隐藏账号".equals(nm) ? "隐" : nm, 44));

        LinearLayout mid = Ui.col(this);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        mlp.leftMargin = dp(11);
        mlp.rightMargin = dp(4);
        mid.setLayoutParams(mlp);

        TextView nameTv = Ui.tv(nm.isEmpty() ? "未知用户" : nm, 15, Ui.TEXT, true);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(nameTv);

        TextView dyTv = Ui.tv("抖音号 " + (Store.nz(c.uniqueId).isEmpty() ? "未获取" : c.uniqueId), 11.5f, Ui.TEXT3, false);
        dyTv.setSingleLine(true);
        dyTv.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(dyTv);

        TextView uidTv = Ui.tv("UID " + (Store.nz(c.uid).isEmpty() ? "—" : c.uid), 11.5f, Ui.TEXT3, false);
        uidTv.setSingleLine(true);
        uidTv.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(uidTv);

        String meta = "取关于 " + rel(c.detectedAt) + (c.lastSeenAt > 0 ? " · 上次 " + dateTime(c.lastSeenAt) : "");
        TextView metaTv = Ui.tv(meta, 11.5f, Ui.TEXT3, false);
        metaTv.setSingleLine(true);
        metaTv.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(metaTv);
        row.addView(mid);

        // 右侧「主页 ›」按钮：取关的账号同样可以在 App 内打开抖音主页查看
        final String sec = secUidOfChange(c);
        if (!sec.isEmpty()) row.addView(visitProfileBtn(sec, c.nickname, c.uniqueId));

        final TextView star = Ui.tv(c.star ? "★" : "☆", 20, c.star ? Ui.AMBER : Ui.TEXT3, false);
        star.setGravity(Gravity.CENTER);
        star.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        star.setBackground(Ui.ripple(Ui.round(0x00000000, 12, this), 0x33FFFFFF));
        star.setOnClickListener(v -> {
            store.setStar(c.id, !c.star);
            refreshTab();
        });
        row.addView(star);

        final TextView ack = Ui.tv("✓", 18, c.ack ? Ui.GREEN : Ui.TEXT3, true);
        ack.setGravity(Gravity.CENTER);
        ack.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        ack.setBackground(Ui.ripple(Ui.round(0x00000000, 12, this), 0x33FFFFFF));
        ack.setOnClickListener(v -> {
            if (!c.ack) {
                store.setAck(c.id, true);
                refreshTab();
            }
        });
        row.addView(ack);

        if (c.ack) row.setAlpha(0.45f);
        return row;
    }

    /* ================================================================ */
    /* 粉丝页                                                            */
    /* ================================================================ */

    private ScrollView buildFans() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        fansScroll = sv;

        LinearLayout box = Ui.col(this);
        box.setPadding(dp(16), dp(14), dp(16), dp(112));
        sv.addView(box, new ScrollView.LayoutParams(MATCH, WRAP));

        LinearLayout head = Ui.row(this);
        LinearLayout hl = Ui.col(this);
        hl.addView(Ui.tv("全部粉丝", 25, Ui.TEXT, true));
        hl.addView(Ui.tv(fansSubtitle(), 12, Ui.TEXT3, false));
        head.addView(hl, new LinearLayout.LayoutParams(0, WRAP, 1f));

        fansPill = Ui.tv("—", 12, 0xFFFF8FA3, true);
        fansPill.setPadding(dp(11), dp(5), dp(11), dp(5));
        fansPill.setBackground(Ui.roundStroke(0x24FE2C55, 999, 0x40FE2C55, 0.7f, this));
        head.addView(fansPill);
        box.addView(head, flp(0, 12));

        fansHint = Ui.tv("", 11.5f, Ui.TEXT3, false);
        fansHint.setLineSpacing(dp(2), 1f);
        box.addView(fansHint, flp(0, 8));

        fansSearch = buildSearch("搜索粉丝昵称 / 抖音号 / UID", fansQuery, s -> {
            fansQuery = s;
            fansShown = 60;
            fillFans();
        });
        box.addView(wrapSearch(fansSearch), flp(0, 6));

        // 导入 / 导出 / 刷新资料（刷新昵称与头像仅手动点「刷新资料」时执行）
        LinearLayout tools = Ui.row(this);
        TextView bImp = fansToolBtn("导入 CSV");
        TextView bExp = fansToolBtn("导出 CSV");
        TextView bRef = fansToolBtn("刷新资料");
        bImp.setOnClickListener(v -> askImportFans());
        bExp.setOnClickListener(v -> askExportFans());
        bRef.setOnClickListener(v -> askRefreshProfiles());
        LinearLayout.LayoutParams t1 = new LinearLayout.LayoutParams(0, WRAP, 1f);
        t1.rightMargin = dp(6);
        LinearLayout.LayoutParams t2 = new LinearLayout.LayoutParams(0, WRAP, 1f);
        t2.rightMargin = dp(6);
        tools.addView(bImp, t1);
        tools.addView(bExp, t2);
        tools.addView(bRef, new LinearLayout.LayoutParams(0, WRAP, 1f));
        box.addView(tools, flp(8, 0));

        // 备注包（ZIP：备注文字 + 图片），CSV 的「备注」列只带文字，图片走备注包
        LinearLayout tools2 = Ui.row(this);
        TextView bNoteExp = fansToolBtn("导出备注(含图)");
        TextView bNoteImp = fansToolBtn("导入备注(含图)");
        bNoteExp.setOnClickListener(v -> exportNotesPack());
        bNoteImp.setOnClickListener(v -> askImportNotesPack());
        LinearLayout.LayoutParams t3 = new LinearLayout.LayoutParams(0, WRAP, 1f);
        t3.rightMargin = dp(6);
        tools2.addView(bNoteExp, t3);
        tools2.addView(bNoteImp, new LinearLayout.LayoutParams(0, WRAP, 1f));
        box.addView(tools2, flp(6, 0));

        fansListBox = Ui.col(this);
        box.addView(fansListBox, flp(0, 0));

        fansFootBox = Ui.col(this);
        box.addView(fansFootBox, flp(0, 0));

        fillFans();
        return sv;
    }

    private String fansSubtitle() {
        Store.Stats st = store.stats();
        if (st.lastSyncAt <= 0) return "最近一次快照";
        return "快照于 " + rel(st.lastSyncAt) + (st.snapshotCount > 0 ? " · 第 " + st.snapshotCount + " 次" : "");
    }

    private void fillFans() {
        if (fansListBox == null || fansFootBox == null) return;
        fansListBox.removeAllViews();
        fansFootBox.removeAllViews();

        Store.Stats st = store.stats();
        if (fansPill != null) fansPill.setText(st.snapshotCount > 0 ? String.valueOf(st.fanCount) : "—");

        Store.Snapshot last = store.latest();
        if (fansHint != null) {
            if (last == null) fansHint.setText("");
            else if (!last.full) fansHint.setText("旧版快照：只含公开列表 " + last.count + " 位；点一次同步后补全平台隐藏粉丝（总数将与抖音 App 一致）");
            else if (st.hiddenCount > 0) {
                int resolvedN = 0;
                for (Store.Fan f : last.fans) if (f.hidden && !Store.nz(f.nickname).isEmpty()) resolvedN++;
                String extra = resolvedN >= st.hiddenCount
                        ? "已按 UID 补全资料"
                        : (resolvedN > 0 ? "已按 UID 补全 " + resolvedN + "/" + st.hiddenCount + " 位" : "暂未获取到资料，仅 UID");
                fansHint.setText("共 " + st.fanCount + " 位：公开 " + st.visibleCount + " 位 · 平台隐藏 " + st.hiddenCount
                        + " 位（" + extra + "）");
            } else {
                fansHint.setText("共 " + st.fanCount + " 位：公开列表 " + st.visibleCount + " 位");
            }
        }
        if (last == null) {
            fansListBox.addView(emptyView("◎", "还没有粉丝快照", "先去首页点「立即同步粉丝」抓取一次。", "去同步", () -> switchTab(0)));
            return;
        }

        String q = fansQuery == null ? "" : fansQuery.trim().toLowerCase(Locale.ROOT);
        Set<String> newKeys = store.latestFollowKeys();
        List<Store.Fan> list = new ArrayList<>();
        // 公开粉丝在前，平台隐藏账号（只有 uid）排在后面
        for (int pass = 0; pass < 2; pass++) {
            for (Store.Fan f : last.fans) {
                if ((pass == 0) == f.hidden) continue;
                if (!q.isEmpty()) {
                    String n = Store.nz(f.nickname).toLowerCase(Locale.ROOT);
                    String u = Store.nz(f.uniqueId).toLowerCase(Locale.ROOT);
                    String id = Store.nz(f.uid).toLowerCase(Locale.ROOT);
                    String nt = store.noteOf(f).toLowerCase(Locale.ROOT);
                    if (!n.contains(q) && !u.contains(q) && !id.contains(q) && !nt.contains(q)) continue;
                }
                list.add(f);
            }
        }

        if (list.isEmpty()) {
            if (!q.isEmpty()) fansListBox.addView(emptyView("◎", "没有找到匹配的粉丝", "换个关键词试试，支持昵称、抖音号、UID 和备注。", null, null));
            else fansListBox.addView(emptyView("◎", "还没有粉丝数据", "同步一次后这里会出现粉丝列表。", null, null));
            return;
        }

        int shown = Math.min(fansShown, list.size());
        LinearLayout card = Ui.col(this);
        card.setBackground(Ui.roundStroke(0xFF15151E, 22, Ui.LINE, 1, this));
        card.setPadding(dp(12), dp(6), dp(12), dp(6));
        for (int i = 0; i < shown; i++) {
            if (i > 0) card.addView(Ui.divider(this));
            Store.Fan f = list.get(i);
            card.addView(fanRow(f, newKeys.contains(Store.keyOf(f))));
        }
        fansListBox.addView(card, flp(0, 8));

        if (list.size() > shown) {
            TextView more = ghostBtn("加载更多（还有 " + (list.size() - shown) + " 位）");
            more.setOnClickListener(v -> {
                fansShown += 80;
                fillFans();
            });
            fansFootBox.addView(more, new LinearLayout.LayoutParams(MATCH, dp(46)));
        } else {
            TextView cnt = Ui.tv("共 " + list.size() + " 位" + (q.isEmpty() ? "粉丝" : "匹配的粉丝"), 12, Ui.TEXT3, false);
            cnt.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, WRAP);
            clp.topMargin = dp(8);
            fansFootBox.addView(cnt, clp);
        }
    }

    /** 粉丝行：头像 + 昵称 + 抖音号 + UID（平台隐藏粉丝补全资料后同样显示，附「平台隐藏」标记） */
    private LinearLayout fanRow(Store.Fan f, boolean isNew) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, dp(10), 0, dp(10));

        boolean hidden = f.hidden;
        String nm = Store.nz(f.nickname);
        boolean unresolved = hidden && nm.isEmpty();
        String display = unresolved ? "平台隐藏账号" : (nm.isEmpty() ? "未知用户" : nm);
        row.addView(Avatars.view(this, f.avatar, unresolved ? "隐" : nm, 42));

        LinearLayout mid = Ui.col(this);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        mlp.leftMargin = dp(11);
        mid.setLayoutParams(mlp);

        LinearLayout nameRow = Ui.row(this);
        TextView nameTv = Ui.tv(display, 15, Ui.TEXT, true);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        nameRow.addView(nameTv, new LinearLayout.LayoutParams(0, WRAP, 1f));
        if (isNew) {
            TextView badge = Ui.tv("新粉", 10, Ui.CYAN, true);
            badge.setPadding(dp(6), dp(2), dp(6), dp(2));
            badge.setBackground(Ui.roundStroke(0x2425F4EE, 6, 0x4425F4EE, 0.7f, this));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(WRAP, WRAP);
            blp.leftMargin = dp(6);
            nameRow.addView(badge, blp);
        }
        if (hidden) {
            TextView hb = Ui.tv("平台隐藏", 10, Ui.AMBER, true);
            hb.setPadding(dp(6), dp(2), dp(6), dp(2));
            hb.setBackground(Ui.roundStroke(0x1AF5B942, 6, 0x44F5B942, 0.7f, this));
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(WRAP, WRAP);
            hlp.leftMargin = dp(6);
            nameRow.addView(hb, hlp);
        }
        mid.addView(nameRow);

        TextView dyTv = Ui.tv("抖音号 " + (Store.nz(f.uniqueId).isEmpty() ? "未获取" : f.uniqueId), 11.5f, Ui.TEXT3, false);
        dyTv.setSingleLine(true);
        dyTv.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(dyTv);

        TextView uidTv = Ui.tv("UID " + Store.nz(f.uid), 11.5f, Ui.TEXT3, false);
        uidTv.setSingleLine(true);
        uidTv.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(uidTv);

        // 备注：按 uid 保存在本机（文字 + 多张图片），同步/导入后仍保留；点击编辑
        String noteVal = Store.nz(store.noteOf(f));
        int noteImgs = store.noteImageCountOf(f);
        boolean hasNote = !noteVal.isEmpty() || noteImgs > 0;
        String noteLabel;
        if (!hasNote) noteLabel = "＋ 添加备注";
        else if (!noteVal.isEmpty()) noteLabel = "备注：" + noteVal + (noteImgs > 0 ? "  [" + noteImgs + "图]" : "");
        else noteLabel = "备注：[" + noteImgs + " 张图片]";
        TextView noteTv = Ui.tv(noteLabel, 11.5f, hasNote ? 0xFFFFC857 : Ui.TEXT3, hasNote);
        noteTv.setSingleLine(true);
        noteTv.setEllipsize(TextUtils.TruncateAt.END);
        noteTv.setPadding(0, dp(3), 0, 0);
        noteTv.setBackground(Ui.ripple(Ui.round(0x00000000, 8, this), 0x22FFFFFF));
        noteTv.setOnClickListener(v -> editNote(f));
        mid.addView(noteTv);

        row.addView(mid);

        // 右侧「主页 ›」按钮：在 App 内（已登录 WebView）打开该用户的抖音主页
        final String sec = Store.nz(f.secUid);
        if (!sec.isEmpty()) {
            row.addView(visitProfileBtn(sec, f.nickname, f.uniqueId));
        }
        return row;
    }

    /** 列表行右侧的「主页 ›」按钮：在 App 内置 WebView（已登录态）打开该用户抖音主页 */
    private TextView visitProfileBtn(final String secUid, final String nickname, final String uniqueId) {
        TextView visit = Ui.tv("主页 ›", 12, 0xFFFF8FA3, true);
        visit.setGravity(Gravity.CENTER);
        visit.setPadding(dp(10), dp(7), dp(10), dp(7));
        visit.setBackground(Ui.ripple(Ui.roundStroke(0x24FE2C55, 999, 0x40FE2C55, 0.7f, this), 0x33FFFFFF));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        vlp.leftMargin = dp(7);
        visit.setLayoutParams(vlp);
        visit.setOnClickListener(v -> openDouyinProfile(secUid, nickname, uniqueId));
        return visit;
    }

    /* ================================================================ */
    /* 我的                                                              */
    /* ================================================================ */

    private ScrollView buildMe() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        meScroll = sv;

        LinearLayout box = Ui.col(this);
        box.setPadding(dp(16), dp(14), dp(16), dp(112));
        sv.addView(box, new ScrollView.LayoutParams(MATCH, WRAP));

        box.addView(Ui.tv("我的", 25, Ui.TEXT, true), flp(0, 2));
        box.addView(Ui.tv("账号 · 数据 · 说明", 12, Ui.TEXT3, false), flp(0, 12));

        // 账号卡片
        LinearLayout acc = Ui.row(this);
        acc.setBackground(Ui.roundStroke(0xFF15151E, 22, Ui.LINE, 1, this));
        acc.setPadding(dp(16), dp(16), dp(16), dp(16));
        if (store.isLoggedIn()) {
            Store.User u = store.getUser();
            String nm = Store.nz(u.nickname);
            acc.addView(Ui.avatar(this, nm.isEmpty() ? "抖" : nm, 52));
            LinearLayout meta = Ui.col(this);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
            mlp.leftMargin = dp(12);
            meta.setLayoutParams(mlp);
            meta.addView(Ui.tv(nm.isEmpty() ? "抖音用户" : nm, 16, Ui.TEXT, true));
            meta.addView(Ui.tv(Store.nz(u.uniqueId).isEmpty() ? "已登录" : "抖音号 " + u.uniqueId, 12, Ui.TEXT3, false));
            acc.addView(meta);
            TextView tag = Ui.tv("已登录", 10.5f, Ui.GREEN, true);
            tag.setPadding(dp(8), dp(4), dp(8), dp(4));
            tag.setBackground(Ui.roundStroke(0x1A2DD4A7, 8, 0x3A2DD4A7, 0.7f, this));
            acc.addView(tag);
        } else {
            TextView av = Ui.tv("?", 20, 0xFFFFFFFF, true);
            av.setGravity(Gravity.CENTER);
            av.setLayoutParams(new LinearLayout.LayoutParams(dp(52), dp(52)));
            av.setBackground(Ui.oval(0xFF667EEA, 0xFF764BA2));
            acc.addView(av);
            LinearLayout meta = Ui.col(this);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
            mlp.leftMargin = dp(12);
            meta.setLayoutParams(mlp);
            meta.addView(Ui.tv("未登录", 16, Ui.TEXT, true));
            meta.addView(Ui.tv("扫码登录后显示抖音账号信息", 12, Ui.TEXT3, false));
            acc.addView(meta);
            TextView login = Ui.tv("登录", 12, 0xFFFF8FA3, true);
            login.setPadding(dp(12), dp(8), dp(12), dp(8));
            login.setBackground(Ui.ripple(Ui.roundStroke(0x1AFE2C55, 12, 0x33FE2C55, 1, this), 0x33FFFFFF));
            login.setOnClickListener(v -> openLogin());
            acc.addView(login);
        }
        box.addView(acc, flp(0, 10));

        // 数据导出
        box.addView(secTitle("数据导出"), flp(6, 6));
        LinearLayout m1 = menuCard();
        m1.addView(menuRow("↓", "导出取关记录", "CSV 文件，可直接用 Excel / WPS 打开", () -> exportCsv("unfollow")));
        m1.addView(Ui.divider(this));
        m1.addView(menuRow("★", "导出新粉记录", "最近一次同步新增的粉丝", () -> exportCsv("follow")));
        m1.addView(Ui.divider(this));
        m1.addView(menuRow("☰", "导出粉丝列表（含备注）", "CSV：昵称、备注、UID、抖音号（写入「下载」目录）", () -> askExportFans()));
        m1.addView(Ui.divider(this));
        m1.addView(menuRow("↥", "导入粉丝列表", "从 CSV 恢复名单与备注（不自动刷新，可点「刷新资料」）", () -> askImportFans()));
        m1.addView(Ui.divider(this));
        m1.addView(menuRow("↧", "导出备注(含图)", "ZIP 备注包：备注文字 + 图片（写入「下载」目录）", this::exportNotesPack));
        m1.addView(Ui.divider(this));
        m1.addView(menuRow("↥", "导入备注(含图)", "从 ZIP 备注包恢复文字与图片（按 UID 合并，不动粉丝名单）", this::askImportNotesPack));
        box.addView(m1, flp(0, 10));

        // 演示
        box.addView(secTitle("演示模式"), flp(6, 6));
        LinearLayout m2 = menuCard();
        if (store.isDemo()) {
            m2.addView(menuRow("▶", "演示同步一次", "模拟一次同步，看看取关对比效果", this::demoNextSync));
            m2.addView(Ui.divider(this));
        }
        m2.addView(menuRow("✦", store.isDemo() ? "重新生成演示数据" : "生成演示数据",
                "本地合成数据，不访问抖音；会清空现有快照与登录状态", this::askDemo));
        box.addView(m2, flp(0, 10));

        // 数据管理
        box.addView(secTitle("数据管理"), flp(6, 6));
        LinearLayout m3 = menuCard();
        if (store.isLoggedIn()) {
            m3.addView(menuRow("⇥", "退出登录 / 切换账号", "保留本地快照与取关记录", () -> confirm("退出登录", "退出后需要重新扫码才能同步。本地已保存的快照和取关记录会保留。", "退出", this::doLogout)));
            m3.addView(Ui.divider(this));
        }
        m3.addView(menuRow("⌫", "清空快照与记录", "删除所有粉丝快照、取关记录与星标（保留登录与备注）", () -> confirm("清空快照与记录", "将删除本机保存的所有粉丝快照、取关记录与星标，且无法恢复。登录状态与粉丝备注会保留，之后可直接重新同步。", "清空", this::doClearAll)));
        m3.addView(Ui.divider(this));
        m3.addView(menuRow("清", "清理缓存", "当前缓存 " + fmtSize(cacheBytes()) + " · 内置浏览器网页缓存与临时文件（不影响登录、快照与备注）", this::askClearCache));
        box.addView(m3, flp(0, 10));

        // 说明
        box.addView(secTitle("原理说明"), flp(6, 6));
        LinearLayout about = Ui.col(this);
        about.setBackground(Ui.roundStroke(0xFF15151E, 22, Ui.LINE, 1, this));
        about.setPadding(dp(16), dp(14), dp(16), dp(14));
        about.addView(para("怎么找到取关的人？", "每次同步抓取一遍粉丝列表存为快照，和上一份快照对比：上次还在、这次不在的粉丝，就是这段时间取关你的账号。"));
        about.addView(para("为什么要在 App 内登录？", "粉丝列表只有本人可见。App 内置浏览器打开的是抖音网页版，扫码登录态只保存在这台手机的 App 私有目录里。"));
        about.addView(para("数据存在哪？", "全部保存在手机本地（App 私有目录），不会上传到任何服务器，也不需要电脑配合。"));
        about.addView(para("第一次同步为什么没有取关？", "第一次只是建立基线，没有可对比的历史；从第二次开始才会产出差异。"));
        about.addView(para("为什么粉丝数包含「平台隐藏」？", "抖音网页版接口会把一批被标记为风险的粉丝（store_page.sink_risk_uids）从公开列表里剔除，只返回 uid；但它们仍计入平台粉丝总数。App 会把这些隐藏 uid 一并计入总数并纳入对比，所以总数与抖音 App 显示的一致。同步结束时会用这些 uid 在已登录页面里查询公开资料，尽力补全昵称、抖音号与头像；查不到的保留「平台隐藏账号」+ UID。"));
        about.addView(para("粉丝列表显示哪些信息？", "每行显示 头像、昵称、抖音号、UID 四项（隐藏账号补全后也显示真实资料并带「平台隐藏」小标）；搜索支持昵称、抖音号、UID；导出 CSV 也包含 UID。每行右侧有「主页 ›」按钮，点开可在 App 内（已登录状态）查看该用户的抖音主页，左上角返回或系统返回键即可回到列表。取关列表的每条记录右侧同样有「主页 ›」按钮。"));
        about.addView(para("取关对比按什么识别同一个人？", "只按不可变的 uid 匹配（没有 uid 时退回同样不可变的 sec_uid），公开粉丝与平台隐藏粉丝共用同一个 uid 空间。昵称、抖音号随时可改，只用于显示和搜索，改动它们不会被误判为取关或新粉。"));
        about.addView(para("备注与导入导出", "粉丝列表每位用户可添加备注：文字 + 最多 9 张图片（点「＋ 添加图片」可一次多选，自动压缩到最长边 1600 像素后存到本机私有目录，点缩略图看大图、点 × 删除）。备注按 uid 关联，改昵称/抖音号或重新同步都不会丢。\n「导出 CSV」写出 昵称、备注、uid、抖音号 四列（备注列只有文字），「导入 CSV」读回名单与文字备注。\n「导出备注(含图)」生成 ZIP 备注包（备注文字 + 全部图片）到「下载」目录；「导入备注(含图)」选择该 ZIP 恢复，按 UID 合并（包里有的覆盖文字与图片，没有的保留）。导入导出都不联网、不自动刷新资料；需要更新昵称、抖音号与头像时，手动点「刷新资料」。"));
        about.addView(para("缓存会一直累计吗？", "不会。App 自身只占用：① 数据文件 state.json（最多保留 15 份快照与 3000 条变更，约 1MB 以内）；② 备注图片（每张压缩到约 100~400KB，删除备注/清除备注时立即删文件，启动时还会清理异常退出遗留的孤立图片）；③ 头像只在内存里做 8MB 的 LRU 缓存，不落盘，退出即释放。\n内置浏览器的网页缓存（HTTP 缓存）由系统按上限自动淘汰（实测约 23MB 后不再增长），App 还会在超过 60MB 时自动清理；可在「我的 → 清理缓存」查看并手动清理，不影响登录、快照与备注。网页的登录态与站点数据（Cookie、IndexedDB 等，约十几 MB）在「退出登录」时会一并清除。\n只有手动导出的 CSV / 备注包 / 二维码图片会留在「下载」或相册里，需要时自行删除。"));
        about.addView(para("抓取不完整怎么办？", "如果抓到的人数与平台总数不一致、列表没滚到底，或比上次骤降，App 会放弃本次结果并提示重试，避免误报大量取关。"));
        box.addView(about, flp(0, 8));

        TextView ver = Ui.tv("取关雷达 v1.6.1 · 手机本地版" + (store.isDemo() ? " · 演示模式" : ""), 11, Ui.TEXT3, false);
        ver.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        vlp.topMargin = dp(14);
        box.addView(ver, vlp);

        return sv;
    }

    private TextView secTitle(String text) {
        return Ui.tv(text, 14, Ui.TEXT, true);
    }

    private LinearLayout menuCard() {
        LinearLayout c = Ui.col(this);
        c.setBackground(Ui.roundStroke(0xFF15151E, 22, Ui.LINE, 1, this));
        c.setPadding(dp(10), dp(4), dp(10), dp(4));
        return c;
    }

    private LinearLayout menuRow(String icon, String title, String sub, Runnable onClick) {
        LinearLayout r = Ui.row(this);
        r.setPadding(dp(4), dp(12), dp(4), dp(12));
        r.setBackground(Ui.ripple(Ui.round(0x00000000, 12, this), 0x22FFFFFF));

        TextView ic = Ui.tv(icon, 16, Ui.TEXT2, true);
        ic.setGravity(Gravity.CENTER);
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        ic.setBackground(Ui.round(0x14FFFFFF, 12, this));
        r.addView(ic);

        LinearLayout mid = Ui.col(this);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        mlp.leftMargin = dp(12);
        mlp.rightMargin = dp(6);
        mid.setLayoutParams(mlp);
        mid.addView(Ui.tv(title, 14, Ui.TEXT, true));
        if (sub != null && !sub.isEmpty()) mid.addView(Ui.tv(sub, 11.5f, Ui.TEXT3, false));
        r.addView(mid);
        r.addView(Ui.tv("›", 18, Ui.TEXT3, false));

        r.setOnClickListener(v -> onClick.run());
        return r;
    }

    private LinearLayout para(String title, String body) {
        LinearLayout c = Ui.col(this);
        c.setLayoutParams(new LinearLayout.LayoutParams(MATCH, WRAP));
        c.addView(Ui.tv(title, 14, Ui.TEXT, true));
        TextView b = Ui.tv(body, 12.5f, Ui.TEXT2, false);
        b.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MATCH, WRAP);
        blp.topMargin = dp(5);
        blp.bottomMargin = dp(14);
        c.addView(b, blp);
        return c;
    }

    /* ================================================================ */
    /* 通用控件                                                          */
    /* ================================================================ */

    private TextView primaryBtn(String text) {
        TextView t = Ui.tv(text, 15.5f, 0xFFFFFFFF, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(15), dp(16), dp(15));
        t.setBackground(Ui.ripple(Ui.grad(Ui.RED, 0xFFFF7A45, 16, this), 0x44FFFFFF));
        return t;
    }

    private TextView ghostBtn(String text) {
        TextView t = Ui.tv(text, 13.5f, Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.ripple(Ui.roundStroke(0x12FFFFFF, 14, Ui.LINE, 1, this), 0x22FFFFFF));
        return t;
    }

    private TextView pillBtn(String text, boolean primary) {
        TextView t = Ui.tv(text, 13.5f, primary ? 0xFFFFFFFF : Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(10), dp(16), dp(10));
        t.setBackground(primary
                ? Ui.ripple(Ui.grad(Ui.RED, 0xFFFF7A45, 999, this), 0x33FFFFFF)
                : Ui.ripple(Ui.roundStroke(0x14FFFFFF, 999, Ui.LINE, 1, this), 0x22FFFFFF));
        return t;
    }

    private EditText buildSearch(String hint, String initial, Consumer<String> onChange) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(initial == null ? "" : initial);
        et.setSelection(et.getText().length());
        et.setTextSize(14);
        et.setTextColor(Ui.TEXT);
        et.setHintTextColor(Ui.TEXT3);
        et.setBackground(null);
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        et.setPadding(dp(12), dp(11), dp(12), dp(11));
        et.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                onChange.accept(s == null ? "" : s.toString().trim());
            }
        });
        return et;
    }

    private LinearLayout wrapSearch(EditText et) {
        LinearLayout box = Ui.row(this);
        box.setBackground(Ui.roundStroke(0x0DFFFFFF, 14, Ui.LINE, 1, this));
        box.addView(et, new LinearLayout.LayoutParams(0, WRAP, 1f));
        return box;
    }

    private LinearLayout emptyView(String icon, String title, String desc, String actionText, Runnable action) {
        LinearLayout box = Ui.col(this);
        box.setLayoutParams(new LinearLayout.LayoutParams(MATCH, WRAP));
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(20), dp(38), dp(20), dp(20));

        TextView ic = Ui.tv(icon, 32, 0xFFFF8FA3, true);
        ic.setGravity(Gravity.CENTER);
        int s = dp(80);
        ic.setLayoutParams(new LinearLayout.LayoutParams(s, s));
        ic.setBackground(Ui.roundStroke(0x14FE2C55, 26, Ui.LINE, 1, this));
        box.addView(ic);

        TextView t = Ui.tv(title, 15.5f, Ui.TEXT, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        tlp.topMargin = dp(14);
        box.addView(t, tlp);

        TextView d = Ui.tv(desc, 12.5f, Ui.TEXT3, false);
        d.setGravity(Gravity.CENTER);
        d.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        dlp.topMargin = dp(6);
        box.addView(d, dlp);

        if (actionText != null && action != null) {
            TextView b = pillBtn(actionText, true);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(WRAP, WRAP);
            blp.topMargin = dp(14);
            b.setOnClickListener(v -> action.run());
            box.addView(b, blp);
        }
        return box;
    }

    /* ================================================================ */
    /* 登录 / 同步流程                                                   */
    /* ================================================================ */

    private void openLogin() {
        if (refreshing) return;
        if (loginRunning) {
            webLayer.setVisibility(View.VISIBLE);
            return;
        }
        if (store.isDemo()) {
            demoLogin();
            return;
        }
        loginRunning = true;
        qrDataUrl = "";
        qrBitmap = null;
        qrImage.setImageDrawable(null);
        qrPanel.setVisibility(View.GONE);
        webTitle.setText("扫码登录抖音");
        webStatus.setText("正在打开抖音…");
        webProgress.setVisibility(View.GONE);
        webLayer.setVisibility(View.VISIBLE);
        engine.startLogin(this);
    }

    /** 刷新二维码：重新走一遍登录流程 */
    private void refreshLogin() {
        if (!loginRunning) {
            openLogin();
            return;
        }
        qrPanel.setVisibility(View.GONE);
        qrBitmap = null;
        qrDataUrl = "";
        webStatus.setText("正在刷新二维码…");
        engine.startLogin(this);
    }

    private void demoLogin() {
        toast("演示模式：正在模拟登录…");
        ui.postDelayed(() -> {
            if (isFinishing()) return;
            store.setUser(DemoData.demoUser());
            refreshTab();
            updateNav();
            toast("已登录（演示）：抖音用户_演示");
        }, 900);
    }

    private void startSyncFlow() {
        if (syncRunning || refreshing) return;
        if (!store.isLoggedIn()) {
            if (store.isDemo()) {
                demoLogin();
            } else {
                toast("请先扫码登录抖音");
                openLogin();
            }
            return;
        }
        if (store.isDemo()) {
            demoNextSync();
            return;
        }

        syncRunning = true;
        syncMsg = "正在打开抖音个人主页…";
        syncCount = 0;
        syncTotal = -1;
        syncNotice = "";

        webTitle.setText("同步粉丝");
        webStatus.setText(syncMsg);
        webProgress.setVisibility(View.VISIBLE);
        webProgress.setIndeterminate(true);
        webProgress.setProgress(0);
        qrPanel.setVisibility(View.GONE);
        webLayer.setVisibility(View.VISIBLE);
        renderSyncSlot();

        Store.Snapshot prevSnap = store.latest();
        engine.startSync(this, prevSnap == null ? null : prevSnap.fans);
    }

    /** 演示模式：模拟一次同步（约 1.4 秒进度 + 随机取关/新粉） */
    private void demoNextSync() {
        if (syncRunning) return;
        if (!store.isLoggedIn()) {
            store.setUser(DemoData.demoUser());
        }
        syncRunning = true;
        syncMsg = "正在获取粉丝列表（演示）…";
        syncCount = 0;
        syncTotal = 180;
        syncNotice = "";
        if (tab == 0) renderSyncSlot();

        for (int i = 1; i <= 6; i++) {
            final int step = i;
            ui.postDelayed(() -> {
                if (!syncRunning) return;
                syncCount = step * 30;
                syncMsg = "正在获取粉丝列表（演示）… " + Math.round(step * 100f / 6) + "%";
                if (tab == 0) renderSyncSlot();
            }, i * 170L);
        }
        ui.postDelayed(() -> {
            if (!syncRunning) return;
            syncRunning = false;
            Store.DiffResult r = DemoData.nextSync(store);
            syncMsg = "";
            syncNotice = "";
            refreshTab();
            updateNav();
            if (!r.hasBaseline) toast("已建立基线：" + r.count + " 位粉丝");
            else if (r.unfollowed > 0 || r.followed > 0) toast("同步完成（演示）：取关 " + r.unfollowed + " 位，新粉 " + r.followed + " 位");
            else toast("同步完成（演示）：粉丝没有变化");
        }, 6 * 170L + 320);
    }

    /** 取关记录缺 sec_uid 时（早期未补全资料的隐藏账号），按 uid 从最新快照里找主页标识 */
    private String secUidOfChange(Store.Change c) {
        String sec = Store.nz(c.secUid);
        if (!sec.isEmpty()) return sec;
        String uid = Store.nz(c.uid);
        if (uid.isEmpty()) return "";
        Store.Snapshot last = store.latest();
        if (last == null) return "";
        for (Store.Fan f : last.fans) {
            if (uid.equals(Store.nz(f.uid)) && !Store.nz(f.secUid).isEmpty()) return f.secUid;
        }
        return "";
    }

    /** 在 App 内置 WebView（已登录态）中打开该用户的抖音主页 */
    private void openDouyinProfile(String secUid, String nickname, String uniqueId) {
        String sec = Store.nz(secUid);
        if (sec.isEmpty()) {
            toast("缺少该用户的主页标识，暂时无法打开");
            return;
        }
        if (syncRunning || loginRunning || refreshing) return; // 同步/登录/刷新进行中不打断当前流程
        String nm = Store.nz(nickname);
        webTitle.setText("抖音主页");
        String sub = nm.isEmpty() ? "抖音用户" : nm;
        if (!Store.nz(uniqueId).isEmpty()) sub += " · 抖音号 " + uniqueId;
        webStatus.setText(sub);
        webProgress.setVisibility(View.VISIBLE);
        webProgress.setIndeterminate(true);
        qrPanel.setVisibility(View.GONE);
        webLayer.setVisibility(View.VISIBLE);
        engine.openProfile("https://www.douyin.com/user/" + sec);
    }

    private void cancelWebFlow() {
        if (loginRunning) {
            loginRunning = false;
            engine.cancel();
            qrPanel.setVisibility(View.GONE);
            webLayer.setVisibility(View.GONE);
            toast("已取消登录");
        } else if (syncRunning && !store.isDemo()) {
            syncRunning = false;
            engine.cancel();
            webLayer.setVisibility(View.GONE);
            webProgress.setVisibility(View.GONE);
            syncMsg = "";
            syncNotice = "";
            refreshTab();
            toast("已取消同步");
        } else if (refreshing) {
            refreshing = false;
            engine.cancel();
            webLayer.setVisibility(View.GONE);
            webProgress.setVisibility(View.GONE);
            toast("已取消刷新资料");
        } else {
            // 粉丝主页等浏览页面：返回时停止加载并收起覆盖层
            engine.cancel();
            webLayer.setVisibility(View.GONE);
            webProgress.setVisibility(View.GONE);
        }
    }

    /* ================================================================ */
    /* DouyinEngine.Listener 回调（都在主线程）                           */
    /* ================================================================ */

    @Override
    public void onStatus(String phase, String message) {
        if (!loginRunning) return;
        webStatus.setText(message == null ? "" : message);
        if ("verify".equals(phase)) {
            qrPanel.setVisibility(View.GONE);
        } else if ("expired".equals(phase)) {
            qrPanelStatus.setText("二维码已过期，点击「刷新二维码」");
        }
    }

    @Override
    public void onQr(String dataUrl) {
        if (!loginRunning) return;
        qrDataUrl = dataUrl;
        Bitmap bmp = QrUtils.decode(dataUrl);
        qrBitmap = QrUtils.upscale(bmp, 560, 40);
        if (qrBitmap != null) {
            BitmapDrawable bd = new BitmapDrawable(getResources(), qrBitmap);
            bd.setFilterBitmap(false);
            qrImage.setImageDrawable(bd);
        }
        qrPanel.setVisibility(View.VISIBLE);
        qrPanelStatus.setText("请用抖音 App 扫码登录");
        webProgress.setVisibility(View.GONE);
        webStatus.setText("请用抖音 App 扫码登录");
    }

    @Override
    public void onLoginConfirmed(Store.User user) {
        if (!loginRunning) return;
        loginRunning = false;
        qrDataUrl = "";
        qrBitmap = null;
        qrImage.setImageDrawable(null);
        webLayer.setVisibility(View.GONE);
        qrPanel.setVisibility(View.GONE);
        store.setUser(user);
        refreshTab();
        updateNav();
        String nm = user == null ? "" : Store.nz(user.nickname);
        toast(nm.isEmpty() ? "登录成功" : "登录成功：" + nm);
    }

    @Override
    public void onLoginFailed(String message) {
        if (!loginRunning) return;
        loginRunning = false;
        webLayer.setVisibility(View.GONE);
        qrPanel.setVisibility(View.GONE);
        toast(message == null ? "登录失败" : message);
    }

    @Override
    public void onSyncProgress(int count, int total, String notice) {
        if (!syncRunning) return;
        syncCount = count;
        if (total > 0) syncTotal = total;
        if (notice != null && !notice.isEmpty()) {
            syncNotice = notice;
            syncMsg = notice;
        } else if (!"verify".equals(syncNotice)) {
            syncNotice = "";
            syncMsg = count <= 0 ? "正在定位粉丝列表…"
                    : ("已抓取 " + count + " 位粉丝" + (syncTotal > 0 ? " / 共 " + syncTotal : "") + "…");
        }
        webStatus.setText(syncMsg);
        if (syncTotal > 0) {
            webProgress.setVisibility(View.VISIBLE);
            webProgress.setIndeterminate(false);
            webProgress.setProgress(Math.min(100, Math.round(count * 100f / syncTotal)));
        } else {
            webProgress.setVisibility(View.VISIBLE);
            webProgress.setIndeterminate(true);
        }
        renderSyncSlot();
    }

    @Override
    public void onSyncDone(List<Store.Fan> fans, int total, String strategy, boolean complete) {
        if (store.isDemo()) return;
        syncRunning = false;
        webLayer.setVisibility(View.GONE);
        webProgress.setVisibility(View.GONE);
        maybeTrimCache();
        syncMsg = "";
        syncNotice = "";
        syncCount = 0;
        syncTotal = -1;

        if (fans == null || fans.isEmpty()) {
            store.setLastError("未抓取到任何粉丝：请确认账号有粉丝、页面能正常打开（可能需要完成页面里的验证后重试）");
            toast("未抓取到粉丝，请重试");
            refreshTab();
            return;
        }

        int hiddenN = 0;
        for (Store.Fan f : fans) if (f.hidden) hiddenN++;
        final int visibleN = fans.size() - hiddenN;

        Store.Snapshot prev = store.latest();
        boolean prevOld = prev != null && !prev.full;
        // 完整性：① 列表必须滚到底（has_more=false）；② 抓到总数（公开 + 平台隐藏 uid）应与接口 total 一致
        boolean incomplete = !complete;
        boolean mismatch = total > 0 && Math.abs(fans.size() - total) > Math.max(3, (int) (total * 0.02));
        boolean suspicious = prev != null && prev.full && fans.size() < prev.count
                && (prev.count - fans.size()) > Math.max(20, (int) (prev.count * 0.2));
        if (incomplete || mismatch || suspicious) {
            String detail;
            if (incomplete) detail = "粉丝列表没有滚动到底就中断了，只抓到 " + fans.size() + " 位";
            else if (mismatch) detail = "平台显示共 " + total + " 位，本次抓到 " + fans.size() + " 位（公开 " + visibleN + " + 隐藏 " + hiddenN + "）";
            else detail = "上次 " + prev.count + " 位，本次 " + fans.size() + " 位";
            String msg = "抓取可能不完整（" + detail + "）。为避免误报取关，本次结果已放弃，请重试";
            store.setLastError(msg);
            toast("抓取不完整，已放弃本次结果，请重试");
            refreshTab();
            return;
        }

        Store.DiffResult r = store.saveSnapshot(fans, System.currentTimeMillis(), "sync");
        refreshTab();
        if (!r.hasBaseline) {
            toast((prevOld ? "已按新口径重建基线" : "首次同步完成：已建立基线")
                    + "（" + r.count + " 位：公开 " + visibleN + " + 隐藏 " + hiddenN + "）");
        } else if (r.unfollowed > 0 || r.followed > 0) {
            toast("同步完成：取关 " + r.unfollowed + " 位，新粉 " + r.followed + " 位");
        } else {
            toast("同步完成：粉丝没有变化（" + r.count + " 位）");
        }
    }

    @Override
    public void onRefreshProgress(int done, int total, int ok, int fail) {
        if (!refreshing) return;
        webStatus.setText("正在按 UID 刷新昵称与头像（" + done + (total > 0 ? "/" + total : "") + "）…");
        webProgress.setVisibility(View.VISIBLE);
        if (total > 0) {
            webProgress.setIndeterminate(false);
            webProgress.setProgress(Math.min(100, Math.round(done * 100f / total)));
        } else {
            webProgress.setIndeterminate(true);
        }
    }

    @Override
    public void onRefreshDone(String profilesJson, boolean timedOut) {
        if (!refreshing) return;
        refreshing = false;
        webLayer.setVisibility(View.GONE);
        webProgress.setVisibility(View.GONE);
        maybeTrimCache();
        int updated = store.applyProfileUpdates(profilesJson);
        refreshTab();
        updateNav();
        String doneMsg = updated > 0 ? "已按 UID 刷新 " + updated + " 位粉丝的昵称与头像" : "没有刷新到资料（可能网络异常或账号受限）";
        if (timedOut) doneMsg += "（部分完成）";
        toast(doneMsg);
    }

    @Override
    public void onSyncError(String message) {
        if (store.isDemo()) return;
        syncRunning = false;
        webLayer.setVisibility(View.GONE);
        webProgress.setVisibility(View.GONE);
        maybeTrimCache();
        syncMsg = "";
        syncNotice = "";
        store.setLastError(message == null ? "同步失败" : message);
        toast(message == null ? "同步失败" : message);
        refreshTab();
    }

    /* ================================================================ */
    /* 二维码保存 / 导出 / 数据操作                                       */
    /* ================================================================ */

    private void saveQrToGallery() {
        if (qrBitmap == null) {
            toast("二维码还没有出来");
            return;
        }
        String name = "quguan_qr_" + stamp() + ".png";
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "image/png");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/取关雷达");
                Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                if (uri == null) {
                    toast("保存失败：无法创建图片");
                    return;
                }
                OutputStream os = getContentResolver().openOutputStream(uri);
                qrBitmap.compress(Bitmap.CompressFormat.PNG, 100, os);
                os.flush();
                os.close();
                toast("已保存到相册（图片/取关雷达），去抖音扫一扫 → 相册 选择它");
            } else {
                File dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
                if (dir == null) dir = getFilesDir();
                File f = new File(dir, name);
                FileOutputStream fos = new FileOutputStream(f);
                qrBitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
                fos.flush();
                fos.close();
                toast("已保存到：" + f.getAbsolutePath());
            }
        } catch (Exception e) {
            toast("保存失败：" + e.getMessage());
        }
    }

    private String exportCsv(String what) {
        String name;
        if ("fans".equals(what)) name = "quguan_fans_" + stamp() + ".csv";
        else if ("follow".equals(what)) name = "quguan_newfans_" + stamp() + ".csv";
        else name = "quguan_unfollow_" + stamp() + ".csv";

        String csv = store.csv(what);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "text/csv");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) {
                    toast("导出失败：无法创建文件");
                    return null;
                }
                OutputStream os = getContentResolver().openOutputStream(uri);
                os.write(csv.getBytes(StandardCharsets.UTF_8));
                os.flush();
                os.close();
                toast("已导出到「下载」：" + name);
                return name;
            } else {
                File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) dir = getFilesDir();
                File f = new File(dir, name);
                FileOutputStream fos = new FileOutputStream(f);
                fos.write(csv.getBytes(StandardCharsets.UTF_8));
                fos.flush();
                fos.close();
                toast("已导出到：" + f.getAbsolutePath());
                return name;
            }
        } catch (Exception e) {
            toast("导出失败：" + e.getMessage());
        }
        return null;
    }

    /* ---------------- 备注（文字 + 多张图片） ---------------- */

    private void editNote(Store.Fan f) {
        final String key = Store.noteKey(f);
        if (key.isEmpty()) {
            toast("该粉丝缺少 UID，无法添加备注");
            return;
        }
        final String oldText = store.getNote(key);
        final List<String> oldImages = store.getNoteImages(key);

        noteEditSession++;
        noteEditKey = key;
        noteEditSaved = false;
        noteImporting = false;
        noteEditImages.clear();
        noteEditImages.addAll(oldImages);
        noteEditAdded.clear();

        LinearLayout box = Ui.col(this);
        box.setPadding(dp(20), dp(12), dp(20), dp(2));

        noteEditText = new EditText(this);
        noteEditText.setText(oldText);
        noteEditText.setSelection(noteEditText.getText().length());
        noteEditText.setHint("例如：大学同学 / 客户 / 备注信息");
        noteEditText.setTextSize(15);
        noteEditText.setTextColor(Ui.TEXT);
        noteEditText.setHintTextColor(Ui.TEXT3);
        noteEditText.setSingleLine(false);
        noteEditText.setMinLines(2);
        noteEditText.setMaxLines(5);
        noteEditText.setGravity(Gravity.TOP | Gravity.START);
        noteEditText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        noteEditText.setPadding(dp(12), dp(11), dp(12), dp(11));
        noteEditText.setBackground(Ui.roundStroke(0x14FFFFFF, 12, Ui.LINE, 1, this));
        box.addView(noteEditText, new LinearLayout.LayoutParams(MATCH, WRAP));

        noteImgLabel = Ui.tv("", 11.5f, Ui.TEXT3, false);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(MATCH, WRAP);
        llp.topMargin = dp(12);
        box.addView(noteImgLabel, llp);

        noteThumbsBox = Ui.col(this);
        box.addView(noteThumbsBox, new LinearLayout.LayoutParams(MATCH, WRAP));

        noteAddImgBtn = Ui.tv("＋ 添加图片", 13, 0xFFFF8FA3, true);
        noteAddImgBtn.setGravity(Gravity.CENTER);
        noteAddImgBtn.setPadding(dp(10), dp(9), dp(10), dp(9));
        noteAddImgBtn.setBackground(Ui.ripple(Ui.roundStroke(0x24FE2C55, 12, 0x40FE2C55, 0.8f, this), 0x33FFFFFF));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(MATCH, WRAP);
        alp.topMargin = dp(8);
        box.addView(noteAddImgBtn, alp);
        noteAddImgBtn.setOnClickListener(v -> pickNoteImages());

        TextView hint = Ui.tv("备注与图片只保存在本机，按 UID 关联，改昵称/抖音号或重新同步都不会丢失；图片会随「导出备注(含图)」一起备份。", 11f, Ui.TEXT3, false);
        hint.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        hlp.topMargin = dp(8);
        box.addView(hint, hlp);

        String nm = Store.nz(f.nickname);
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle(nm.isEmpty() ? "编辑备注" : "编辑备注 · " + nm)
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", null);
        if (!oldText.isEmpty() || !oldImages.isEmpty()) b.setNeutralButton("清除", null);
        final AlertDialog d = b.create();
        noteDialog = d;
        d.setOnDismissListener(dd -> onNoteDialogDismissed());
        d.show();

        // 自定义按钮点击：图片还在处理时不允许保存 / 清除，避免丢图
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (noteImporting) {
                toast("图片正在处理，请稍候…");
                return;
            }
            store.setNote(key, noteEditText.getText().toString(), noteEditImages);
            noteEditSaved = true;
            noteEditAdded.clear();
            d.dismiss();
            if (tab == 2) fillFans(); else refreshTab();
            toast("备注已保存");
        });
        Button clearBtn = d.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (clearBtn != null) {
            clearBtn.setOnClickListener(v -> {
                if (noteImporting) {
                    toast("图片正在处理，请稍候…");
                    return;
                }
                store.setNote(key, "", Collections.emptyList());
                for (String n : noteEditAdded) store.deleteNoteImage(n);
                noteEditSaved = true;
                noteEditAdded.clear();
                d.dismiss();
                if (tab == 2) fillFans(); else refreshTab();
                toast("备注已清除");
            });
        }
        fillNoteThumbs();
    }

    private void onNoteDialogDismissed() {
        if (!noteEditSaved) {
            // 取消 / 返回 / 点外部关闭：删除本次编辑新加入、还没保存的图片
            for (String n : noteEditAdded) store.deleteNoteImage(n);
        }
        noteEditAdded.clear();
        noteEditImages.clear();
        noteDialog = null;
        noteEditText = null;
        noteThumbsBox = null;
        noteImgLabel = null;
        noteAddImgBtn = null;
        noteImporting = false;
        noteEditSession++; // 让仍在后台处理的图片结果作废
    }

    /** 刷新备注弹窗里的图片缩略图网格与按钮文字 */
    private void fillNoteThumbs() {
        if (noteThumbsBox == null) return;
        noteThumbsBox.removeAllViews();
        int n = noteEditImages.size();
        if (noteImgLabel != null) {
            noteImgLabel.setText(n == 0
                    ? "图片（0/" + MAX_NOTE_IMAGES + "）· 支持多选，最多 " + MAX_NOTE_IMAGES + " 张"
                    : "图片（" + n + "/" + MAX_NOTE_IMAGES + "）· 点图片看大图，点 × 删除");
        }
        if (noteAddImgBtn != null) {
            if (noteImporting) {
                noteAddImgBtn.setText("正在处理图片…");
                noteAddImgBtn.setAlpha(0.6f);
            } else if (n >= MAX_NOTE_IMAGES) {
                noteAddImgBtn.setText("已达上限（" + MAX_NOTE_IMAGES + " 张），点 × 删除后可再添加");
                noteAddImgBtn.setAlpha(0.45f);
            } else {
                noteAddImgBtn.setText("＋ 添加图片（还可添加 " + (MAX_NOTE_IMAGES - n) + " 张）");
                noteAddImgBtn.setAlpha(1f);
            }
        }
        if (n == 0) return;
        final int size = dp(60);
        final int perRow = 4;
        LinearLayout row = null;
        for (int i = 0; i < n; i++) {
            if (i % perRow == 0) {
                row = Ui.row(this);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
                rlp.topMargin = dp(8);
                noteThumbsBox.addView(row, rlp);
            }
            final String fname = noteEditImages.get(i);
            FrameLayout cell = new FrameLayout(this);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(size, size);
            clp.rightMargin = dp(8);
            cell.setLayoutParams(clp);

            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(Ui.round(0x1AFFFFFF, 10, this));
            iv.setClipToOutline(true);
            Bitmap bmp = decodeNoteImage(new File(store.notesDir(), fname), size);
            if (bmp != null) iv.setImageBitmap(bmp);
            iv.setOnClickListener(v -> previewNoteImage(fname));
            cell.addView(iv, new FrameLayout.LayoutParams(MATCH, MATCH));

            TextView x = Ui.tv("×", 13, 0xFFFFFFFF, true);
            x.setGravity(Gravity.CENTER);
            x.setBackground(Ui.oval(0xE6000000, 0xE6000000));
            x.setOnClickListener(v -> removeNoteImage(fname));
            FrameLayout.LayoutParams xlp = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.END);
            cell.addView(x, xlp);
            row.addView(cell);
        }
    }

    private void removeNoteImage(String fname) {
        if (noteImporting) {
            toast("图片正在处理，请稍候…");
            return;
        }
        noteEditImages.remove(fname);
        // 旧图（已保存过的）先只从列表移除，保存时由 Store 删除文件；取消则原样保留
        if (noteEditAdded.remove(fname)) store.deleteNoteImage(fname);
        fillNoteThumbs();
    }

    /** 打开系统图片选择器（支持多选）；选完后在 onActivityResult 里处理 */
    private void pickNoteImages() {
        if (noteDialog == null || !noteDialog.isShowing()) return;
        if (noteImporting) {
            toast("图片正在处理，请稍候…");
            return;
        }
        if (noteEditImages.size() >= MAX_NOTE_IMAGES) {
            toast("每条备注最多 " + MAX_NOTE_IMAGES + " 张图片，可先点 × 删除再添加");
            return;
        }
        try {
            Intent it = new Intent(Intent.ACTION_GET_CONTENT);
            it.addCategory(Intent.CATEGORY_OPENABLE);
            it.setType("image/*");
            it.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(Intent.createChooser(it, "选择图片（可多选）"), REQ_PICK_NOTE_IMAGES);
        } catch (Exception e) {
            toast("无法打开图片选择器：" + e.getMessage());
        }
    }

    /** 处理图片选择结果：后台逐张压缩存盘，完成后刷新缩略图 */
    private void onNoteImagesPicked(int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null) return;
        if (noteDialog == null || !noteDialog.isShowing()) return;
        List<Uri> uris = new ArrayList<>();
        ClipData cd = data.getClipData();
        if (cd != null) {
            for (int i = 0; i < cd.getItemCount(); i++) {
                ClipData.Item item = cd.getItemAt(i);
                if (item != null && item.getUri() != null) uris.add(item.getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        int room = MAX_NOTE_IMAGES - noteEditImages.size();
        if (room <= 0) {
            toast("每条备注最多 " + MAX_NOTE_IMAGES + " 张图片");
            return;
        }
        if (uris.size() > room) {
            toast("每条备注最多 " + MAX_NOTE_IMAGES + " 张图片，已只保留前 " + room + " 张");
            uris = new ArrayList<>(uris.subList(0, room));
        }
        final List<Uri> pick = uris;
        final String key = noteEditKey;
        final int session = noteEditSession;
        noteImporting = true;
        fillNoteThumbs();
        new Thread(() -> {
            List<String> added = new ArrayList<>();
            int failed = 0;
            for (Uri u : pick) {
                String name = store.newNoteImageName(key, noteImgSeq++, "jpg");
                if (saveNoteImage(u, name)) added.add(name);
                else failed++;
            }
            final int f = failed;
            ui.post(() -> {
                if (session != noteEditSession || noteDialog == null || !noteDialog.isShowing()) {
                    for (String n : added) store.deleteNoteImage(n); // 弹窗已关闭：丢弃本次结果
                    return;
                }
                noteImporting = false;
                noteEditImages.addAll(added);
                noteEditAdded.addAll(added);
                fillNoteThumbs();
                if (f > 0) toast("有 " + f + " 张图片无法读取，已跳过");
            });
        }).start();
    }

    /**
     * 把用户选的图片解码 → 按 EXIF 摆正 → 缩到最长边 NOTE_IMG_MAX_SIDE → 白底 JPEG 存入 files/notes/。
     * 压缩后单张约 100~400KB，避免相册原图（几 MB~十几 MB）把存储撑大。
     */
    private boolean saveNoteImage(Uri uri, String outName) {
        File out = new File(store.notesDir(), outName);
        Bitmap src = null, fixed = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            InputStream is = getContentResolver().openInputStream(uri);
            if (is == null) return false;
            try {
                BitmapFactory.decodeStream(is, null, bounds);
            } finally {
                is.close();
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;

            int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            // 解码尺寸控制在 [NOTE_IMG_MAX_SIDE, 2*NOTE_IMG_MAX_SIDE) 之间，兼顾清晰度与内存
            while (maxSide / (sample * 2) >= NOTE_IMG_MAX_SIDE) sample *= 2;
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            is = getContentResolver().openInputStream(uri);
            if (is == null) return false;
            try {
                src = BitmapFactory.decodeStream(is, null, opt);
            } finally {
                is.close();
            }
            if (src == null) return false;

            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try {
                InputStream eis = getContentResolver().openInputStream(uri);
                if (eis != null) {
                    try {
                        ExifInterface ex = new ExifInterface(eis);
                        orientation = ex.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                    } finally {
                        eis.close();
                    }
                }
            } catch (Exception ignored) {}

            Matrix m = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_ROTATE_90: m.postRotate(90); break;
                case ExifInterface.ORIENTATION_ROTATE_180: m.postRotate(180); break;
                case ExifInterface.ORIENTATION_ROTATE_270: m.postRotate(270); break;
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: m.postScale(-1, 1); break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL: m.postScale(1, -1); break;
                case ExifInterface.ORIENTATION_TRANSPOSE: m.postRotate(90); m.postScale(-1, 1); break;
                case ExifInterface.ORIENTATION_TRANSVERSE: m.postRotate(270); m.postScale(-1, 1); break;
                default: break;
            }
            Bitmap oriented = src;
            if (!m.isIdentity()) {
                oriented = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
                if (oriented != src) {
                    src.recycle();
                    src = null;
                }
            }
            int w = oriented.getWidth(), h = oriented.getHeight();
            float scale = Math.min(1f, NOTE_IMG_MAX_SIDE * 1f / Math.max(w, h));
            int dw = Math.max(1, Math.round(w * scale));
            int dh = Math.max(1, Math.round(h * scale));
            fixed = Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(fixed);
            cv.drawColor(Color.WHITE); // PNG 透明底转 JPEG 时铺白底
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            cv.drawBitmap(oriented, null, new android.graphics.Rect(0, 0, dw, dh), p);
            oriented.recycle();

            FileOutputStream fos = new FileOutputStream(out);
            boolean ok;
            try {
                ok = fixed.compress(Bitmap.CompressFormat.JPEG, 88, fos);
                fos.flush();
            } finally {
                fos.close();
            }
            if (!ok) {
                out.delete();
                return false;
            }
            return out.length() > 0;
        } catch (Exception e) {
            try {
                out.delete();
            } catch (Exception ignored) {}
            return false;
        } finally {
            if (src != null) src.recycle();
            if (fixed != null) fixed.recycle();
        }
    }

    /** 解码缩略图（长边约 targetPx 的 2 倍内，省内存） */
    private static Bitmap decodeNoteImage(File f, int targetPx) {
        try {
            if (f == null || !f.isFile()) return null;
            BitmapFactory.Options b = new BitmapFactory.Options();
            b.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), b);
            if (b.outWidth <= 0 || b.outHeight <= 0) return null;
            int sample = 1;
            while (Math.min(b.outWidth, b.outHeight) / sample > targetPx * 2) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        } catch (Exception e) {
            return null;
        }
    }

    /** 点缩略图查看大图（可滚动） */
    private void previewNoteImage(String fname) {
        File f = new File(store.notesDir(), fname);
        if (!f.isFile()) {
            toast("图片文件不存在");
            return;
        }
        int w = getResources().getDisplayMetrics().widthPixels;
        Bitmap bmp = decodeNoteImage(f, Math.min(w, 1440));
        if (bmp == null) {
            toast("图片无法显示");
            return;
        }
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(bmp);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF000000);
        sv.addView(iv, new ScrollView.LayoutParams(MATCH, WRAP));
        AlertDialog d = new AlertDialog.Builder(this)
                .setView(sv)
                .setPositiveButton("关闭", null)
                .create();
        d.setOnDismissListener(dd -> {
            try {
                bmp.recycle();
            } catch (Exception ignored) {}
        });
        d.show();
    }

    private TextView fansToolBtn(String text) {
        TextView t = Ui.tv(text, 12.5f, Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(10), dp(8), dp(10));
        t.setBackground(Ui.ripple(Ui.roundStroke(0x12FFFFFF, 12, Ui.LINE, 1, this), 0x22FFFFFF));
        return t;
    }

    /** 导出粉丝列表（CSV：昵称,备注,uid,抖音号）；不联网、不自动刷新资料 */
    private void askExportFans() {
        Store.Snapshot last = store.latest();
        if (last == null || last.fans.isEmpty()) {
            toast("还没有粉丝列表，先同步一次");
            return;
        }
        exportCsv("fans");
    }

    /** 手动刷新当前快照中全部粉丝的昵称、抖音号、头像 */
    private void askRefreshProfiles() {
        Store.Snapshot last = store.latest();
        if (last == null || last.fans.isEmpty()) {
            toast("还没有粉丝列表，先同步一次");
            return;
        }
        if (store.isDemo()) {
            toast("演示模式不支持刷新资料");
            return;
        }
        if (!store.isLoggedIn()) {
            toast("请先扫码登录抖音，才能按 UID 刷新资料");
            return;
        }
        final int n = last.fans.size();
        confirm("刷新粉丝资料",
                "将按 UID 从抖音刷新全部 " + n + " 位粉丝的昵称、抖音号与头像（约 " + Math.max(10, Math.round(n * 0.5)) + " 秒），并更新当前快照。",
                "开始刷新", this::startRefresh);
    }

    /** 选择 CSV 文件导入粉丝列表（昵称,备注,uid,抖音号） */
    private void askImportFans() {
        if (refreshing || syncRunning || loginRunning) {
            toast("请等待当前任务结束");
            return;
        }
        confirm("导入粉丝列表",
                "从 CSV 文件恢复粉丝名单与备注（列：昵称、备注、uid、抖音号）。\n导入会用文件中的名单重建当前粉丝列表（不产生取关记录），并按 uid 写入备注。导入不会自动刷新资料；需要更新昵称、抖音号与头像时，导入后点粉丝页的「刷新资料」。",
                "选择文件", () -> {
                    try {
                        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        it.addCategory(Intent.CATEGORY_OPENABLE);
                        it.setType("*/*");
                        startActivityForResult(it, REQ_IMPORT);
                    } catch (Exception e) {
                        toast("无法打开文件选择器：" + e.getMessage());
                    }
                });
    }

    /* ---------------- 备注包（ZIP：备注文字 + 图片）导出 / 导入 ---------------- */

    /** 导出备注包到「下载」目录：ZIP 内含 notes.json + images/ 原始图片；不联网、不改动数据 */
    private void exportNotesPack() {
        final int noteN = store.noteCount();
        final int imgN = store.noteImageTotal();
        if (noteN <= 0) {
            toast("还没有备注可导出（先在粉丝列表里点「添加备注」）");
            return;
        }
        final String name = "quguan_notes_" + stamp() + ".zip";
        toast("正在导出备注包…");
        new Thread(() -> {
            String err = null;
            int exported = 0;
            File tmp = new File(getCacheDir(), "notes_export.zip");
            try {
                FileOutputStream fos = new FileOutputStream(tmp);
                try {
                    exported = NotePack.exportTo(store, fos);
                } finally {
                    fos.close();
                }
                if (exported <= 0) throw new Exception("没有可导出的备注");
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    v.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
                    v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (uri == null) throw new Exception("无法在「下载」目录创建文件");
                    InputStream is = new FileInputStream(tmp);
                    OutputStream os = getContentResolver().openOutputStream(uri);
                    if (os == null) {
                        is.close();
                        throw new Exception("无法写入导出文件");
                    }
                    try {
                        copyStream(is, os);
                    } finally {
                        is.close();
                        os.close();
                    }
                } else {
                    File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                    if (dir == null) dir = getFilesDir();
                    File dst = new File(dir, name);
                    InputStream is = new FileInputStream(tmp);
                    FileOutputStream os = new FileOutputStream(dst);
                    try {
                        copyStream(is, os);
                    } finally {
                        is.close();
                        os.close();
                    }
                }
            } catch (Exception e) {
                err = e.getMessage() == null ? "导出失败" : e.getMessage();
            } finally {
                try {
                    if (tmp.exists()) tmp.delete();
                } catch (Exception ignored) {}
            }
            final String em = err;
            final int en = exported;
            ui.post(() -> {
                if (em != null) toast("导出备注包失败：" + em);
                else toast("已导出备注包到「下载」：" + name + "（" + en + " 条备注、" + imgN + " 张图片）");
            });
        }).start();
    }

    private static void copyStream(InputStream is, OutputStream os) throws Exception {
        byte[] buf = new byte[16384];
        int len;
        while ((len = is.read(buf)) > 0) os.write(buf, 0, len);
        os.flush();
    }

    /** 选择备注包（ZIP）导入：按 UID 合并文字与图片，不动粉丝名单 */
    private void askImportNotesPack() {
        if (refreshing || syncRunning || loginRunning) {
            toast("请等待当前任务结束");
            return;
        }
        confirm("导入备注(含图)",
                "从备注包（ZIP）恢复备注文字与图片。\n按 UID 合并：包里有的备注会覆盖文字和图片，包里没有的备注保留不动；不影响粉丝名单、快照与登录状态。",
                "选择文件", () -> {
                    try {
                        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        it.addCategory(Intent.CATEGORY_OPENABLE);
                        it.setType("*/*");
                        startActivityForResult(it, REQ_IMPORT_NOTES);
                    } catch (Exception e) {
                        toast("无法打开文件选择器：" + e.getMessage());
                    }
                });
    }

    /** 后台线程读取备注包并导入（ZIP 可能较大，避免卡界面） */
    private void importNotesPackFrom(final Uri uri) {
        toast("正在导入备注包…");
        new Thread(() -> {
            NotePack.Result r;
            try {
                r = NotePack.importFrom(store, () -> getContentResolver().openInputStream(uri));
            } catch (Exception e) {
                r = new NotePack.Result();
                r.error = e.getMessage() == null ? "读取失败" : e.getMessage();
            }
            final NotePack.Result fr = r;
            ui.post(() -> {
                if (fr.error != null && !fr.error.isEmpty()) {
                    toast("导入备注包失败：" + fr.error);
                    return;
                }
                if (tab == 2) fillFans(); else refreshTab();
                updateNav();
                toast("已导入 " + fr.notes + " 条备注" + (fr.images > 0 ? "、" + fr.images + " 张图片" : "")
                        + (fr.skipped > 0 ? "（跳过 " + fr.skipped + " 项无效内容）" : ""));
            });
        }).start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_NOTE_IMAGES) {
            onNoteImagesPicked(resultCode, data);
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == REQ_IMPORT_NOTES) {
            importNotesPackFrom(data.getData());
            return;
        }
        if (requestCode != REQ_IMPORT) return;
        try {
            InputStream is = getContentResolver().openInputStream(data.getData());
            if (is == null) {
                toast("导入失败：无法读取文件");
                return;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int len, total = 0;
            while ((len = is.read(buf)) > 0) {
                total += len;
                if (total > 8 * 1024 * 1024) break;
                bos.write(buf, 0, len);
            }
            is.close();
            String text = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            Store.ImportResult r = store.importFansCsv(text);
            if (r.count == 0) {
                toast("没有解析到有效的粉丝记录（请确认文件包含 uid 列）");
                return;
            }
            if (tab != 2) switchTab(2); else refreshTab();
            updateNav();
            String summary = "已导入 " + r.count + " 位粉丝" + (r.notes > 0 ? "、" + r.notes + " 条备注" : "")
                    + (r.skipped > 0 ? "（跳过 " + r.skipped + " 行无 uid）" : "");
            toast(summary + "（可点「刷新资料」按 UID 刷新昵称与头像）");
        } catch (Exception e) {
            toast("导入失败：" + e.getMessage());
        }
    }

    /* ---------------- 缓存检查与清理 ---------------- */

    private static long dirSize(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        File[] fs = f.listFiles();
        if (fs == null) return 0;
        long s = 0;
        for (File c : fs) s += dirSize(c);
        return s;
    }

    private static String fmtSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    /** 缓存大小：cacheDir（内置浏览器 HTTP 缓存、代码缓存等临时文件；不含登录态与业务数据） */
    private long cacheBytes() {
        return dirSize(getCacheDir());
    }

    /** 清理内置浏览器磁盘缓存（HTTP 缓存）；Cookie、localStorage、快照、备注都不受影响 */
    private void clearWebCache() {
        try {
            engine.getWebView().clearCache(true);
        } catch (Exception ignored) {}
    }

    /** 缓存超过阈值时自动清理：后台算大小，主线程清缓存 */
    private void maybeTrimCache() {
        new Thread(() -> {
            final long size = cacheBytes();
            if (size <= CACHE_TRIM_BYTES) return;
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                clearWebCache();
            });
        }).start();
    }

    private void askClearCache() {
        if (cacheClearing) return;
        final long size = cacheBytes();
        confirm("清理缓存",
                "当前缓存约 " + fmtSize(size) + "（内置浏览器的网页缓存与临时文件）。\n清理不会影响登录状态、粉丝快照、取关记录与备注图片。",
                "清理", this::doClearCache);
    }

    private void doClearCache() {
        if (cacheClearing) return;
        cacheClearing = true;
        final long before = cacheBytes();
        clearWebCache();
        new Thread(() -> {
            // 清掉导出遗留的临时文件
            try {
                File tmp = new File(getCacheDir(), "notes_export.zip");
                if (tmp.exists()) tmp.delete();
            } catch (Exception ignored) {}
            final long after = cacheBytes();
            ui.post(() -> {
                cacheClearing = false;
                if (tab == 3) switchTab(3); else refreshTab();
                toast("缓存已清理：" + fmtSize(before) + " → " + fmtSize(after));
            });
        }).start();
    }

    /** 手动刷新：按 UID 刷新当前快照全部粉丝的昵称、抖音号、头像 */
    private void startRefresh() {
        if (refreshing || syncRunning || loginRunning) return;
        Store.Snapshot last = store.latest();
        if (last == null || last.fans.isEmpty()) {
            toast("还没有粉丝列表，先同步一次");
            return;
        }
        if (store.isDemo() || !store.isLoggedIn()) {
            toast("请先扫码登录抖音，才能按 UID 刷新资料");
            return;
        }
        refreshing = true;
        webTitle.setText("刷新粉丝资料");
        webStatus.setText("正在打开抖音，准备按 UID 刷新…");
        webProgress.setVisibility(View.VISIBLE);
        webProgress.setIndeterminate(true);
        webProgress.setProgress(0);
        qrPanel.setVisibility(View.GONE);
        webLayer.setVisibility(View.VISIBLE);
        engine.startProfileRefresh(last.fans, this);
    }

    private void doLogout() {
        store.logout();
        try {
            CookieManager.getInstance().removeAllCookies(null);
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {}
        // 退出登录时一并清掉抖音网页的本地存储（localStorage / IndexedDB 等）与网页缓存，避免换号后残留累积
        try {
            WebStorage.getInstance().deleteAllData();
        } catch (Exception ignored) {}
        try {
            WebViewDatabase.getInstance(this).clearFormData();
        } catch (Exception ignored) {}
        try {
            engine.getWebView().clearCache(true);
            engine.getWebView().clearHistory();
        } catch (Exception ignored) {}
        refreshTab();
        updateNav();
        toast("已退出登录");
    }

    private void askDemo() {
        confirm("生成演示数据",
                "将清空当前全部快照、取关记录与登录状态，并生成一套本地合成的演示数据（不会访问抖音）。",
                "生成", () -> {
                    DemoData.seed(store);
                    switchTab(0);
                    updateNav();
                    toast("已生成演示数据");
                });
    }

    private void doClearAll() {
        // 只清快照与记录，保留登录态（WebView Cookie 与账号信息都不动）
        store.clearAll(true);
        refreshTab();
        updateNav();
        toast("已清空快照与记录（登录已保留）");
    }

    /* ================================================================ */
    /* 小工具                                                            */
    /* ================================================================ */

    private void confirm(String title, String msg, String ok, final Runnable onOk) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(msg)
                .setNegativeButton("取消", null)
                .setPositiveButton(ok, (d, w) -> onOk.run())
                .show();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private LinearLayout.LayoutParams flp(float topDp, float bottomDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.topMargin = dp(topDp);
        p.bottomMargin = dp(bottomDp);
        return p;
    }

    static String rel(long t) {
        if (t <= 0) return "—";
        long d = System.currentTimeMillis() - t;
        if (d < 60000L) return "刚刚";
        if (d < 3600000L) return Math.max(1, Math.round(d / 60000.0)) + " 分钟前";
        if (d < 86400000L) return (d / 3600000L) + " 小时前";
        if (d < 7 * 86400000L) return (d / 86400000L) + " 天前";
        return new SimpleDateFormat("M月d日", Locale.CHINA).format(new Date(t));
    }

    static String dateTime(long t) {
        if (t <= 0) return "—";
        return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(t));
    }

    private String stamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
    }
}
