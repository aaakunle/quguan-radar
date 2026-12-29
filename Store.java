package com.quguan.radar;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * 本地数据层：全部数据保存在 App 私有目录 files/state.json 中（不上传任何服务器）。
 * 负责：登录用户、粉丝快照、快照对比（取关 / 新粉）、记录筛选，以及 CSV 导出。
 */
public class Store {

    private static final String TAG = "Store";
    private static final int MAX_SNAPSHOTS = 15;
    private static final int MAX_CHANGES = 3000;

    private static Store INSTANCE;

    /* ---------------- 数据模型 ---------------- */

    public static class Fan {
        public String secUid = "";
        public String uid = "";
        public String nickname = "";
        public String uniqueId = "";
        /** 头像 URL（avatar_thumb.url_list[0]） */
        public String avatar = "";
        /** 平台隐藏账号是否已通过 uid 补全资料 */
        public boolean resolved = false;
        /** true = 平台隐藏（被抖音标为风险/下沉，不在公开列表展示，只有 uid） */
        public boolean hidden = false;
    }

    public static class Change {
        public String id = "";
        public String type = "";       // unfollow | follow
        public String key = "";
        public String secUid = "";
        public String uid = "";
        public String nickname = "";
        public String uniqueId = "";
        public String avatar = "";
        public boolean hidden = false;
        public String dedupeKey = "";
        public String snapshotId = "";
        public long detectedAt = 0;
        public long lastSeenAt = 0;
        public boolean star = false;
        public boolean ack = false;
    }

    public static class Snapshot {
        public String id = "";
        public String source = "";
        public long takenAt = 0;
        public int count = 0;
        /** true = 新口径快照（含平台隐藏粉丝）；旧版本保存的快照为 false，不能直接与新口径对比 */
        public boolean full = false;
        public List<Fan> fans = new ArrayList<>();
    }

    public static class User {
        public String secUid = "";
        public String nickname = "";
        public String uniqueId = "";
    }

    public static class DiffResult {
        public final int count;
        public final int unfollowed;
        public final int followed;
        public final boolean hasBaseline;

        public DiffResult(int count, int unfollowed, int followed, boolean hasBaseline) {
            this.count = count;
            this.unfollowed = unfollowed;
            this.followed = followed;
            this.hasBaseline = hasBaseline;
        }
    }

    public static class ImportResult {
        public int count = 0;
        public int notes = 0;
        public int skipped = 0;
    }

    /** 粉丝备注：文字 + 多张图片（图片文件保存在 files/notes/ 下，state.json 只记录文件名） */
    public static class Note {
        public String text = "";
        public List<String> images = new ArrayList<>();

        public boolean isEmpty() {
            return nz(text).isEmpty() && images.isEmpty();
        }
    }

    /** 导出备注包时的一条备注（附带粉丝昵称 / 抖音号，方便在包外阅读） */
    public static class NoteExport {
        public String uid = "";
        public String nickname = "";
        public String uniqueId = "";
        public String text = "";
        public List<String> images = new ArrayList<>();
    }

    public static class NotePackResult {
        public int notes = 0;
        public int images = 0;
    }

    public static class Stats {
        public int fanCount = 0;
        public int visibleCount = 0;   // 公开列表里的粉丝
        public int hiddenCount = 0;    // 平台隐藏（sink_risk）的粉丝
        public int snapshotCount = 0;
        public int unfollowTotal = 0;
        public int unfollowUnread = 0;
        public int unfollowStarred = 0;
        public int followTotal = 0;
        public int followUnread = 0;
        public long lastSyncAt = 0;
        public List<Snapshot> history = new ArrayList<>();
    }

    /* ---------------- 状态 ---------------- */

    private final File file;
    /** 备注图片目录：files/notes/ */
    private final File notesDir;
    private final Random rnd = new Random();

    private User user = null;
    private long loginAt = 0;
    private boolean demo = false;
    private long lastSyncAt = 0;
    private String lastError = "";
    private final List<Snapshot> snapshots = new ArrayList<>();
    private final List<Change> changes = new ArrayList<>();
    /** 粉丝备注：key = noteKey(fan)（uid，缺 uid 时用 sec_uid），文字 + 图片文件名列表；同步/导入/刷新资料后仍保留 */
    private final Map<String, Note> notes = new LinkedHashMap<>();

    private Store(Context ctx) {
        file = new File(ctx.getFilesDir(), "state.json");
        notesDir = new File(ctx.getFilesDir(), "notes");
        load();
        cleanupOrphanNoteImages(); // 清理异常退出 / 取消编辑遗留的未引用图片
    }

    public static synchronized Store get(Context ctx) {
        if (INSTANCE == null) INSTANCE = new Store(ctx.getApplicationContext());
        return INSTANCE;
    }

    /* ---------------- 账号 ---------------- */

    public synchronized boolean isLoggedIn() {
        return user != null && !nz(user.secUid).isEmpty();
    }

    public synchronized User getUser() {
        return user;
    }

    public synchronized long getLoginAt() {
        return loginAt;
    }

    public synchronized void setUser(User u) {
        user = u;
        loginAt = u == null ? 0 : System.currentTimeMillis();
        save();
    }

    public synchronized void logout() {
        user = null;
        loginAt = 0;
        save();
    }

    public synchronized boolean isDemo() {
        return demo;
    }

    public synchronized void setDemo(boolean v) {
        demo = v;
        save();
    }

    public synchronized long getLastSyncAt() {
        return lastSyncAt;
    }

    public synchronized String getLastError() {
        return lastError;
    }

    public synchronized void setLastError(String msg) {
        lastError = msg == null ? "" : msg;
        save();
    }

    /* ---------------- 快照与对比 ---------------- */

    public synchronized Snapshot latest() {
        return snapshots.isEmpty() ? null : snapshots.get(snapshots.size() - 1);
    }

    public synchronized List<Snapshot> history() {
        return new ArrayList<>(snapshots);
    }

    /**
     * 保存一份粉丝快照，并与上一份快照对比，产出取关 / 新粉变更记录。
     */
    public synchronized DiffResult saveSnapshot(List<Fan> input, long takenAt, String source) {
        LinkedHashMap<String, Fan> map = new LinkedHashMap<>();
        if (input != null) {
            for (Fan f : input) {
                if (f == null) continue;
                String k = keyOf(f);
                if (!map.containsKey(k)) map.put(k, f);
            }
        }

        Snapshot snap = new Snapshot();
        snap.id = genId("snap");
        snap.takenAt = takenAt;
        snap.source = source == null ? "" : source;
        snap.full = true; // 新口径：包含公开粉丝 + 平台隐藏粉丝
        snap.fans = new ArrayList<>(map.values());
        snap.count = snap.fans.size();

        Snapshot prev = latest();
        // 旧版本保存的快照没有「平台隐藏粉丝」，与新口径不可比：丢弃旧历史，本次直接作为新基线
        if (prev != null && !prev.full) {
            snapshots.clear();
            changes.clear();
            prev = null;
        }
        snapshots.add(snap);
        while (snapshots.size() > MAX_SNAPSHOTS) snapshots.remove(0);

        int unfollowed = 0;
        int followed = 0;

        if (prev != null) {
            Map<String, Fan> pm = new HashMap<>();
            for (Fan f : prev.fans) pm.put(keyOf(f), f);

            Set<String> existing = new HashSet<>();
            for (Change c : changes) {
                if (c.dedupeKey != null && !c.dedupeKey.isEmpty()) existing.add(c.dedupeKey);
            }

            // 上次在、这次不在 → 取关
            for (Map.Entry<String, Fan> e : pm.entrySet()) {
                if (!map.containsKey(e.getKey())) {
                    if (addChange("unfollow", e.getValue(), prev, snap, takenAt, prev.takenAt, existing)) unfollowed++;
                }
            }
            // 这次在、上次不在 → 新粉
            for (Map.Entry<String, Fan> e : map.entrySet()) {
                if (!pm.containsKey(e.getKey())) {
                    if (addChange("follow", e.getValue(), prev, snap, takenAt, 0, existing)) followed++;
                }
            }
            while (changes.size() > MAX_CHANGES) changes.remove(0);
        }

        lastSyncAt = takenAt;
        lastError = "";
        save();
        return new DiffResult(snap.count, unfollowed, followed, prev != null);
    }

    private boolean addChange(String type, Fan f, Snapshot prev, Snapshot curr, long detectedAt, long lastSeenAt, Set<String> existing) {
        if (f == null) return false;
        String key = keyOf(f);
        String dk = prev.id + ">" + curr.id + "|" + type + "|" + key;
        if (existing.contains(dk)) return false;
        existing.add(dk);

        Change c = new Change();
        c.id = genId("chg");
        c.type = type;
        c.key = key;
        c.secUid = nz(f.secUid);
        c.uid = nz(f.uid);
        c.nickname = nz(f.nickname);
        c.uniqueId = nz(f.uniqueId);
        c.avatar = nz(f.avatar);
        c.hidden = f.hidden;
        c.detectedAt = detectedAt;
        c.lastSeenAt = lastSeenAt;
        c.dedupeKey = dk;
        c.snapshotId = curr.id;
        changes.add(c);
        return true;
    }

    /**
     * 粉丝唯一键（快照对比唯一依据）：只用不可变的 uid（公开粉丝与平台隐藏粉丝共用同一 uid 空间，
     * 同一账号在两种状态间切换也不会被误判为「取关 + 新粉」）；缺 uid 时退回同样不可变的 sec_uid。
     * 昵称、抖音号随时可改，绝不参与匹配（仅用于显示 / 搜索）。hook.js 保证每位粉丝都有 uid 或 secUid。
     */
    public static String keyOf(Fan f) {
        if (f == null) return "x:";
        if (!nz(f.uid).isEmpty()) return "u:" + f.uid;
        if (!nz(f.secUid).isEmpty()) return "s:" + f.secUid;
        return "x:unknown";
    }

    /* ---------------- 粉丝备注（文字 + 多张图片） ---------------- */

    /** 备注键：优先 uid（与快照对比键一致，不受昵称/抖音号变化影响），缺 uid 时退回 sec_uid */
    public static String noteKey(Fan f) {
        if (f == null) return "";
        if (!nz(f.uid).isEmpty()) return nz(f.uid);
        return nz(f.secUid);
    }

    public synchronized String getNote(String key) {
        Note n = key == null ? null : notes.get(key);
        return n == null ? "" : nz(n.text);
    }

    /** 备注图片文件名列表（保存在 files/notes/ 下），返回副本 */
    public synchronized List<String> getNoteImages(String key) {
        Note n = key == null ? null : notes.get(key);
        if (n == null) return new ArrayList<>();
        return new ArrayList<>(n.images);
    }

    public synchronized int noteImageCount(String key) {
        Note n = key == null ? null : notes.get(key);
        return n == null ? 0 : n.images.size();
    }

    public synchronized String noteOf(Fan f) {
        return getNote(noteKey(f));
    }

    public synchronized int noteImageCountOf(Fan f) {
        return noteImageCount(noteKey(f));
    }

    /** 保存纯文字备注（保留已有图片；文字为空表示清除整条备注，连同图片文件一起删除） */
    public synchronized void setNote(String key, String note) {
        if (key == null || key.isEmpty()) return;
        String v = note == null ? "" : note.trim();
        Note old = notes.get(key);
        if (v.isEmpty()) {
            removeNoteFiles(old);
            notes.remove(key);
        } else {
            Note n = new Note();
            n.text = v;
            if (old != null) n.images.addAll(old.images);
            notes.put(key, n);
        }
        save();
    }

    /**
     * 保存备注（文字 + 图片文件名列表）；只保存在本机，按 uid 关联，不影响取关对比。
     * 被移除的旧图片文件会立即删除；文字与图片都为空时删除整条备注。
     */
    public synchronized void setNote(String key, String text, List<String> images) {
        if (key == null || key.isEmpty()) return;
        String t = text == null ? "" : text.trim();
        List<String> imgs = new ArrayList<>();
        if (images != null) {
            for (String s : images) {
                String name = baseName(s);
                if (!name.isEmpty() && !imgs.contains(name) && new File(notesDir, name).isFile()) imgs.add(name);
            }
        }
        Note old = notes.get(key);
        if (old != null) {
            for (String f : old.images) {
                if (!imgs.contains(f)) deleteQuietly(new File(notesDir, f));
            }
        }
        if (t.isEmpty() && imgs.isEmpty()) {
            notes.remove(key);
        } else {
            Note n = new Note();
            n.text = t;
            n.images = imgs;
            notes.put(key, n);
        }
        save();
    }

    /** 有内容的备注条数（纯文字或纯图片都算） */
    public synchronized int noteCount() {
        int n = 0;
        for (Note x : notes.values()) if (x != null && !x.isEmpty()) n++;
        return n;
    }

    public synchronized int noteImageTotal() {
        int n = 0;
        for (Note x : notes.values()) if (x != null) n += x.images.size();
        return n;
    }

    /** 备注图片目录（files/notes/），不存在时创建 */
    public File notesDir() {
        if (!notesDir.exists()) notesDir.mkdirs();
        return notesDir;
    }

    /** 生成一个新的备注图片文件名（安全字符、不会与已有文件冲突） */
    public synchronized String newNoteImageName(String key, int seq, String ext) {
        String k = safeFilePart(key);
        String e = (ext == null ? "" : ext.toLowerCase(Locale.ROOT)).replaceAll("[^a-z0-9]", "");
        if (e.isEmpty()) e = "jpg";
        if (e.length() > 5) e = e.substring(0, 5);
        return k + "_" + Long.toString(System.currentTimeMillis(), 36) + "_" + seq + "_"
                + Integer.toString(rnd.nextInt(1296), 36) + "." + e;
    }

    /** 删除一张尚未保存进备注的图片文件（取消编辑时用） */
    public void deleteNoteImage(String name) {
        String b = baseName(name);
        if (b.isEmpty()) return;
        deleteQuietly(new File(notesDir, b));
    }

    /** 删除 notes 目录里没有被任何备注引用的图片（异常退出 / 取消编辑的残留） */
    public synchronized void cleanupOrphanNoteImages() {
        try {
            if (!notesDir.isDirectory()) return;
            Set<String> used = new HashSet<>();
            for (Note n : notes.values()) if (n != null) used.addAll(n.images);
            File[] fs = notesDir.listFiles();
            if (fs == null) return;
            for (File f : fs) {
                if (f.isFile() && !used.contains(f.getName())) deleteQuietly(f);
            }
        } catch (Exception ignored) {}
    }

    /** 导出用：全部有内容的备注（图片只保留磁盘上真实存在的文件） */
    public synchronized List<NoteExport> exportNotes() {
        Map<String, Fan> byUid = new HashMap<>();
        Snapshot last = latest();
        if (last != null) {
            for (Fan f : last.fans) if (!nz(f.uid).isEmpty()) byUid.put(f.uid, f);
        }
        List<NoteExport> out = new ArrayList<>();
        for (Map.Entry<String, Note> e : notes.entrySet()) {
            Note n = e.getValue();
            if (n == null) continue;
            NoteExport x = new NoteExport();
            x.uid = nz(e.getKey());
            x.text = nz(n.text);
            Fan f = byUid.get(e.getKey());
            if (f != null) {
                x.nickname = nz(f.nickname);
                x.uniqueId = nz(f.uniqueId);
            }
            for (String img : n.images) {
                if (new File(notesDir, img).isFile()) x.images.add(img);
            }
            if (x.text.isEmpty() && x.images.isEmpty()) continue;
            out.add(x);
        }
        return out;
    }

    /**
     * 应用从备注包导入的备注：按 uid 合并（覆盖这些 uid 的文字与图片，包里没有的备注保留）。
     * 被替换掉的旧图片文件会删除；最后清理一次孤立图片并保存。
     */
    public synchronized NotePackResult applyNotePack(Map<String, Note> incoming) {
        NotePackResult r = new NotePackResult();
        if (incoming == null || incoming.isEmpty()) return r;
        for (Map.Entry<String, Note> e : incoming.entrySet()) {
            String uid = e.getKey();
            Note nn = e.getValue();
            if (uid == null || uid.isEmpty() || nn == null || nn.isEmpty()) continue;
            Note old = notes.get(uid);
            if (old != null) {
                for (String img : old.images) {
                    if (!nn.images.contains(img)) deleteQuietly(new File(notesDir, img));
                }
            }
            notes.put(uid, nn);
            r.notes++;
            r.images += nn.images.size();
        }
        cleanupOrphanNoteImages();
        save();
        return r;
    }

    private void removeNoteFiles(Note n) {
        if (n == null) return;
        for (String img : n.images) deleteQuietly(new File(notesDir, img));
    }

    private void deleteAllNoteFiles() {
        try {
            File[] fs = notesDir.listFiles();
            if (fs == null) return;
            for (File f : fs) if (f.isFile()) deleteQuietly(f);
        } catch (Exception ignored) {}
    }

    private static void deleteQuietly(File f) {
        try {
            if (f != null && f.exists()) f.delete();
        } catch (Exception ignored) {}
    }

    /** 文件名安全化：只保留字母数字下划线连字符 */
    static String safeFilePart(String s) {
        String k = nz(s).replaceAll("[^A-Za-z0-9_-]", "_");
        if (k.isEmpty()) k = "u";
        return k.length() > 40 ? k.substring(0, 40) : k;
    }

    /** 只取文件名部分，拒绝路径分隔符与 ..（防目录穿越） */
    static String baseName(String name) {
        if (name == null) return "";
        int i = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        String b = i >= 0 ? name.substring(i + 1) : name;
        b = b.trim();
        if (b.isEmpty() || b.equals(".") || b.equals("..") || b.contains("..")) return "";
        return b;
    }

    /* ---------------- 查询 ---------------- */

    public synchronized List<Change> listChanges(String type, String filter, String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<Change> out = new ArrayList<>();
        for (Change c : changes) {
            if (!type.equals(c.type)) continue;
            if ("unread".equals(filter) && c.ack) continue;
            if ("starred".equals(filter) && !c.star) continue;
            if (!q.isEmpty()) {
                String n = nz(c.nickname).toLowerCase(Locale.ROOT);
                String u = nz(c.uniqueId).toLowerCase(Locale.ROOT);
                String s = nz(c.secUid).toLowerCase(Locale.ROOT);
                if (!n.contains(q) && !u.contains(q) && !s.contains(q)) continue;
            }
            out.add(c);
        }
        Collections.sort(out, new Comparator<Change>() {
            @Override
            public int compare(Change a, Change b) {
                if (a.detectedAt == b.detectedAt) return 0;
                return a.detectedAt < b.detectedAt ? 1 : -1;
            }
        });
        return out;
    }

    public synchronized boolean setStar(String id, boolean star) {
        for (Change c : changes) {
            if (c.id.equals(id)) {
                c.star = star;
                save();
                return true;
            }
        }
        return false;
    }

    public synchronized boolean setAck(String id, boolean ack) {
        for (Change c : changes) {
            if (c.id.equals(id)) {
                c.ack = ack;
                save();
                return true;
            }
        }
        return false;
    }

    public synchronized int ackAll(String type) {
        int n = 0;
        for (Change c : changes) {
            if (c.type.equals(type) && !c.ack) {
                c.ack = true;
                n++;
            }
        }
        if (n > 0) save();
        return n;
    }

    /** 最新一份快照里、属于「本次新增」的粉丝 key 集合 */
    public synchronized Set<String> latestFollowKeys() {
        Set<String> out = new HashSet<>();
        Snapshot last = latest();
        if (last == null) return out;
        for (Change c : changes) {
            if ("follow".equals(c.type) && last.id.equals(c.snapshotId) && c.key != null) out.add(c.key);
        }
        return out;
    }

    public synchronized Stats stats() {
        Stats s = new Stats();
        Snapshot last = latest();
        s.fanCount = last == null ? 0 : last.count;
        if (last != null) {
            for (Fan f : last.fans) {
                if (f.hidden) s.hiddenCount++;
                else s.visibleCount++;
            }
        }
        s.snapshotCount = snapshots.size();
        s.history = new ArrayList<>(snapshots);
        for (Change c : changes) {
            if ("unfollow".equals(c.type)) {
                s.unfollowTotal++;
                if (!c.ack) s.unfollowUnread++;
                if (c.star) s.unfollowStarred++;
            } else if ("follow".equals(c.type)) {
                s.followTotal++;
                if (!c.ack) s.followUnread++;
            }
        }
        s.lastSyncAt = lastSyncAt;
        return s;
    }

    /* ---------------- 清空 ---------------- */

    public synchronized void clearAll(boolean keepUser) {
        User u = keepUser ? user : null;
        long la = keepUser ? loginAt : 0;
        snapshots.clear();
        changes.clear();
        lastSyncAt = 0;
        lastError = "";
        demo = false;
        user = u;
        loginAt = la;
        if (!keepUser) {
            notes.clear();
            deleteAllNoteFiles();
        }
        save();
    }

    /** 只清空快照与变更记录，保留登录状态（用于重建基线） */
    public synchronized void resetHistory() {
        snapshots.clear();
        changes.clear();
        lastSyncAt = 0;
        lastError = "";
        save();
    }

    /* ---------------- 粉丝列表导入 / 资料刷新 ---------------- */

    /** 解析 CSV（支持 UTF-8 BOM、CRLF、引号包裹、字段内逗号/换行） */
    static List<List<String>> parseCsv(String text) {
        List<List<String>> rows = new ArrayList<>();
        if (text == null) return rows;
        if (text.length() > 0 && text.charAt(0) == '\ufeff') text = text.substring(1);
        List<String> row = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQ = false;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char ch = text.charAt(i);
            if (inQ) {
                if (ch == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') { cur.append('"'); i++; }
                    else inQ = false;
                } else cur.append(ch);
            } else if (ch == '"') {
                inQ = true;
            } else if (ch == ',') {
                row.add(cur.toString());
                cur.setLength(0);
            } else if (ch == '\r' || ch == '\n') {
                if (ch == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') i++;
                row.add(cur.toString());
                cur.setLength(0);
                if (!(row.size() == 1 && row.get(0).trim().isEmpty())) rows.add(row);
                row = new ArrayList<>();
            } else {
                cur.append(ch);
            }
        }
        if (cur.length() > 0 || !row.isEmpty()) {
            row.add(cur.toString());
            if (!(row.size() == 1 && row.get(0).trim().isEmpty())) rows.add(row);
        }
        return rows;
    }

    /**
     * 导入粉丝列表 CSV（列：昵称,备注,uid,抖音号；有表头时按表头名识别列，列顺序可变）。
     * 行为：用文件中的名单重建当前粉丝列表（作为新基线，不产生取关记录）；备注按 uid 写入；
     * 返回导入的粉丝数、备注数、跳过行数。头像与最新昵称随后由界面按 uid 从抖音刷新。
     */
    public synchronized ImportResult importFansCsv(String text) {
        ImportResult r = new ImportResult();
        List<List<String>> rows = parseCsv(text);
        if (rows.isEmpty()) return r;

        int iNick = 0, iNote = 1, iUid = 2, iUnique = 3;
        int start = 0;
        // 表头识别
        List<String> h = rows.get(0);
        int hNick = -1, hNote = -1, hUid = -1, hUnique = -1;
        for (int i = 0; i < h.size(); i++) {
            String c = h.get(i) == null ? "" : h.get(i).trim().toLowerCase(Locale.ROOT);
            if (c.isEmpty()) continue;
            if (c.equals("uid") || c.contains("uid") || c.equals("user_id") || c.equals("用户id")) hUid = i;
            else if (c.contains("备注") || c.equals("note") || c.equals("remark")) hNote = i;
            else if (c.contains("昵称") || c.contains("nick") || c.contains("name")) hNick = i;
            else if (c.contains("抖音号") || c.contains("unique") || c.contains("short_id") || c.contains("shortid")) hUnique = i;
        }
        if (hUid >= 0) {
            start = 1;
            iUid = hUid;
            iNick = hNick;
            iNote = hNote;
            iUnique = hUnique;
        }

        LinkedHashMap<String, Fan> map = new LinkedHashMap<>();
        Map<String, String> noteMap = new LinkedHashMap<>();
        for (int k = start; k < rows.size(); k++) {
            List<String> c = rows.get(k);
            String uid = cell(c, iUid);
            String nick = cell(c, iNick);
            String uniq = cell(c, iUnique);
            String note = cell(c, iNote);
            if (uid.isEmpty()) {
                if (!nick.isEmpty() || !uniq.isEmpty()) r.skipped++;
                continue;
            }
            String key = "u:" + uid;
            if (map.containsKey(key)) {
                if (!note.isEmpty()) noteMap.put(uid, note);
                continue;
            }
            Fan f = new Fan();
            f.uid = uid;
            f.nickname = nick;
            f.uniqueId = uniq;
            map.put(key, f);
            if (!note.isEmpty()) noteMap.put(uid, note);
        }
        if (map.isEmpty()) return r;

        // 以导入名单重建当前快照（基线，不做差异对比，避免误报取关）
        snapshots.clear();
        Snapshot snap = new Snapshot();
        snap.id = genId("snap");
        snap.takenAt = System.currentTimeMillis();
        snap.source = "import";
        snap.full = true;
        snap.fans = new ArrayList<>(map.values());
        snap.count = snap.fans.size();
        snapshots.add(snap);
        // CSV 的「备注」列只含文字：写入文字时保留该 uid 已有多图备注里的图片
        for (Map.Entry<String, String> e : noteMap.entrySet()) {
            Note cur = notes.get(e.getKey());
            if (cur == null) cur = new Note();
            cur.text = e.getValue();
            notes.put(e.getKey(), cur);
        }
        lastSyncAt = snap.takenAt;
        lastError = "";
        save();
        r.count = snap.count;
        r.notes = noteMap.size();
        return r;
    }

    private static String cell(List<String> row, int idx) {
        if (row == null || idx < 0 || idx >= row.size()) return "";
        String s = row.get(idx);
        return s == null ? "" : s.trim();
    }

    /**
     * 把按 uid 刷新到的资料（{uid: {nickname, uniqueId, secUid, avatar}}）写回最新快照。
     * 返回成功更新的粉丝数。
     */
    public synchronized int applyProfileUpdates(String profileJson) {
        Snapshot last = latest();
        if (last == null || profileJson == null || profileJson.trim().isEmpty()) return 0;
        int n = 0;
        try {
            JSONObject o = new JSONObject(profileJson);
            Map<String, JSONObject> byUid = new HashMap<>();
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String uid = it.next();
                JSONObject p = o.optJSONObject(uid);
                if (p != null) byUid.put(uid, p);
            }
            for (Fan f : last.fans) {
                JSONObject p = byUid.get(nz(f.uid));
                if (p == null) continue;
                String nn = p.optString("nickname", "");
                if (!nn.isEmpty()) f.nickname = nn;
                String un = p.optString("uniqueId", "");
                if (!un.isEmpty() && !"0".equals(un)) f.uniqueId = un;
                String su = p.optString("secUid", "");
                if (!su.isEmpty()) f.secUid = su;
                String av = p.optString("avatar", "");
                if (!av.isEmpty()) f.avatar = av;
                if (f.hidden) f.resolved = true;
                n++;
            }
        } catch (Exception ignored) {}
        if (n > 0) save();
        return n;
    }

    /* ---------------- CSV ---------------- */

    public synchronized String csv(String what) {
        StringBuilder sb = new StringBuilder();
        sb.append('\ufeff');

        if ("fans".equals(what)) {
            // 导出格式与导入格式一致，便于导出 → 导入往返：昵称,备注,uid,抖音号
            sb.append("昵称,备注,uid,抖音号\r\n");
            Snapshot last = latest();
            if (last != null) {
                for (Fan f : last.fans) {
                    sb.append(q(f.nickname)).append(',')
                            .append(q(noteOf(f))).append(',')
                            .append(q(f.uid)).append(',')
                            .append(q(f.uniqueId)).append("\r\n");
                }
            }
            return sb.toString();
        }

        String type = "follow".equals(what) ? "follow" : "unfollow";
        sb.append("昵称,抖音号,sec_uid,uid,状态,检测到时间,上次仍在时间,已读,星标\r\n");
        for (Change c : listChanges(type, "all", "")) {
            sb.append(q(c.nickname)).append(',')
                    .append(q(c.uniqueId)).append(',')
                    .append(q(c.secUid)).append(',')
                    .append(q(c.uid)).append(',')
                    .append(c.hidden ? "平台隐藏" : "公开").append(',')
                    .append(q(fmtTime(c.detectedAt))).append(',')
                    .append(q(c.lastSeenAt > 0 ? fmtTime(c.lastSeenAt) : "")).append(',')
                    .append(c.ack ? "是" : "否").append(',')
                    .append(c.star ? "是" : "否").append("\r\n");
        }
        return sb.toString();
    }

    private static String q(String s) {
        return "\"" + nz(s).replace("\"", "\"\"") + "\"";
    }

    private static String fmtTime(long t) {
        if (t <= 0) return "";
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(t));
    }

    /* ---------------- 持久化 ---------------- */

    public synchronized void save() {
        try {
            JSONObject o = new JSONObject();

            if (user != null) {
                JSONObject u = new JSONObject();
                u.put("secUid", nz(user.secUid));
                u.put("nickname", nz(user.nickname));
                u.put("uniqueId", nz(user.uniqueId));
                o.put("user", u);
            } else {
                o.put("user", JSONObject.NULL);
            }
            o.put("loginAt", loginAt);
            o.put("demo", demo);
            o.put("lastSyncAt", lastSyncAt);
            o.put("lastError", nz(lastError));

            JSONObject no = new JSONObject();
            for (Map.Entry<String, Note> e : notes.entrySet()) {
                Note n = e.getValue();
                if (n == null || n.isEmpty()) continue;
                JSONObject x = new JSONObject();
                x.put("t", nz(n.text));
                JSONArray ia = new JSONArray();
                for (String img : n.images) ia.put(img);
                x.put("i", ia);
                no.put(e.getKey(), x);
            }
            o.put("notes", no);

            JSONArray ca = new JSONArray();
            for (Change c : changes) {
                JSONObject x = new JSONObject();
                x.put("id", c.id);
                x.put("type", c.type);
                x.put("key", c.key);
                x.put("secUid", nz(c.secUid));
                x.put("uid", nz(c.uid));
                x.put("nickname", nz(c.nickname));
                x.put("uniqueId", nz(c.uniqueId));
                x.put("avatar", nz(c.avatar));
                x.put("hidden", c.hidden);
                x.put("dedupeKey", nz(c.dedupeKey));
                x.put("snapshotId", nz(c.snapshotId));
                x.put("detectedAt", c.detectedAt);
                x.put("lastSeenAt", c.lastSeenAt);
                x.put("star", c.star);
                x.put("ack", c.ack);
                ca.put(x);
            }
            o.put("changes", ca);

            JSONArray sa = new JSONArray();
            for (Snapshot s : snapshots) {
                JSONObject x = new JSONObject();
                x.put("id", s.id);
                x.put("takenAt", s.takenAt);
                x.put("source", nz(s.source));
                x.put("full", s.full);
                JSONArray fa = new JSONArray();
                for (Fan f : s.fans) {
                    JSONObject y = new JSONObject();
                    y.put("s", nz(f.secUid));
                    y.put("u", nz(f.uid));
                    y.put("n", nz(f.nickname));
                    y.put("i", nz(f.uniqueId));
                    y.put("a", nz(f.avatar));
                    y.put("r", f.resolved);
                    y.put("h", f.hidden);
                    fa.put(y);
                }
                x.put("fans", fa);
                sa.put(x);
            }
            o.put("snapshots", sa);

            byte[] data = o.toString().getBytes(StandardCharsets.UTF_8);
            File tmp = new File(file.getParentFile(), "state.json.tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            fos.write(data);
            fos.flush();
            fos.close();
            if (!tmp.renameTo(file)) {
                tmp.delete();
                FileOutputStream f2 = new FileOutputStream(file);
                f2.write(data);
                f2.flush();
                f2.close();
            }
        } catch (Exception e) {
            Log.w(TAG, "save failed: " + e.getMessage());
        }
    }

    private void load() {
        if (!file.exists()) return;
        try {
            byte[] buf = new byte[(int) file.length()];
            RandomAccessFile raf = new RandomAccessFile(file, "r");
            raf.readFully(buf);
            raf.close();

            JSONObject o = new JSONObject(new String(buf, StandardCharsets.UTF_8));

            JSONObject u = o.optJSONObject("user");
            if (u != null) {
                User x = new User();
                x.secUid = u.optString("secUid", "");
                x.nickname = u.optString("nickname", "");
                x.uniqueId = u.optString("uniqueId", "");
                user = x;
            }
            loginAt = o.optLong("loginAt", 0);
            demo = o.optBoolean("demo", false);
            lastSyncAt = o.optLong("lastSyncAt", 0);
            lastError = o.optString("lastError", "");

            JSONObject no = o.optJSONObject("notes");
            if (no != null) {
                java.util.Iterator<String> it = no.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    Object raw = no.opt(k);
                    Note n = new Note();
                    if (raw instanceof String) {
                        // 兼容 v1.5.x：备注是纯文字字符串
                        n.text = ((String) raw).trim();
                    } else if (raw instanceof JSONObject) {
                        JSONObject x = (JSONObject) raw;
                        n.text = nz(x.optString("t", "")).trim();
                        JSONArray ia = x.optJSONArray("i");
                        if (ia != null) {
                            for (int j = 0; j < ia.length(); j++) {
                                String b = baseName(ia.optString(j, ""));
                                if (!b.isEmpty() && !n.images.contains(b) && new File(notesDir, b).isFile()) n.images.add(b);
                            }
                        }
                    }
                    if (!n.isEmpty()) notes.put(k, n);
                }
            }

            JSONArray ca = o.optJSONArray("changes");
            if (ca != null) {
                for (int i = 0; i < ca.length(); i++) {
                    JSONObject x = ca.optJSONObject(i);
                    if (x == null) continue;
                    Change c = new Change();
                    c.id = x.optString("id", "");
                    c.type = x.optString("type", "");
                    c.key = x.optString("key", "");
                    c.secUid = x.optString("secUid", "");
                    c.uid = x.optString("uid", "");
                    c.nickname = x.optString("nickname", "");
                    c.uniqueId = x.optString("uniqueId", "");
                    c.avatar = x.optString("avatar", "");
                    c.hidden = x.optBoolean("hidden", false);
                    c.dedupeKey = x.optString("dedupeKey", "");
                    c.snapshotId = x.optString("snapshotId", "");
                    c.detectedAt = x.optLong("detectedAt", 0);
                    c.lastSeenAt = x.optLong("lastSeenAt", 0);
                    c.star = x.optBoolean("star", false);
                    c.ack = x.optBoolean("ack", false);
                    changes.add(c);
                }
            }

            JSONArray sa = o.optJSONArray("snapshots");
            if (sa != null) {
                for (int i = 0; i < sa.length(); i++) {
                    JSONObject x = sa.optJSONObject(i);
                    if (x == null) continue;
                    Snapshot s = new Snapshot();
                    s.id = x.optString("id", "");
                    s.takenAt = x.optLong("takenAt", 0);
                    s.source = x.optString("source", "");
                    s.full = x.optBoolean("full", false);
                    JSONArray fa = x.optJSONArray("fans");
                    if (fa != null) {
                        for (int j = 0; j < fa.length(); j++) {
                            JSONObject y = fa.optJSONObject(j);
                            if (y == null) continue;
                            Fan f = new Fan();
                            f.secUid = y.optString("s", "");
                            f.uid = y.optString("u", "");
                            f.nickname = y.optString("n", "");
                            f.uniqueId = y.optString("i", "");
                            f.avatar = y.optString("a", "");
                            f.resolved = y.optBoolean("r", false);
                            f.hidden = y.optBoolean("h", false);
                            s.fans.add(f);
                        }
                    }
                    s.count = s.fans.size();
                    snapshots.add(s);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "load failed: " + e.getMessage());
        }
    }

    /* ---------------- 小工具 ---------------- */

    private String genId(String prefix) {
        return prefix + "_" + Long.toString(System.currentTimeMillis(), 36) + Integer.toString(rnd.nextInt(46656), 36);
    }

    static String nz(String s) {
        return s == null ? "" : s;
    }
}
