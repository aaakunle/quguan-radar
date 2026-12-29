package com.quguan.radar;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 备注包（ZIP）：把全部粉丝备注的文字 + 图片一起打包导出 / 导入。
 *
 * 包结构：
 *   notes.json            备注清单（uid、昵称、抖音号、文字、图片路径列表）
 *   images/&lt;文件名&gt;      原始图片字节
 *
 * 导入规则：按 uid 合并——备注包里有的 uid 用包里的文字与图片覆盖，包里没有的备注保持不动；
 * 只读取 notes.json 里明确列出的图片，限制单张大小 / 总大小 / 图片格式，失败时清理已写出的文件。
 */
public class NotePack {

    public interface InputStreamSupplier {
        InputStream open() throws IOException;
    }

    public static class Result {
        public int notes = 0;
        public int images = 0;
        public int skipped = 0;
        public String error = "";
    }

    static final String META = "notes.json";
    static final String DIR = "images/";
    static final long MAX_META = 4L * 1024 * 1024;
    static final long MAX_IMAGE = 20L * 1024 * 1024;
    static final long MAX_TOTAL = 600L * 1024 * 1024;
    static final int MAX_IMAGES_PER_NOTE = 20;

    private NotePack() {}

    /** 导出备注包到输出流；返回导出的备注条数（0 表示没有备注可导出） */
    public static int exportTo(Store store, OutputStream os) throws IOException {
        List<Store.NoteExport> list = store.exportNotes();
        if (list.isEmpty()) return 0;

        JSONObject meta = new JSONObject();
        JSONArray arr = new JSONArray();
        List<String[]> files = new ArrayList<>(); // [包内路径, 磁盘文件名]
        try {
            meta.put("app", "quguan-radar");
            meta.put("type", "notes");
            meta.put("version", 1);
            meta.put("exportedAt", System.currentTimeMillis());
            for (Store.NoteExport x : list) {
                JSONObject n = new JSONObject();
                n.put("uid", x.uid);
                n.put("nickname", x.nickname);
                n.put("uniqueId", x.uniqueId);
                n.put("text", x.text);
                JSONArray imgs = new JSONArray();
                for (String f : x.images) {
                    imgs.put(DIR + f);
                    files.add(new String[]{DIR + f, f});
                }
                n.put("images", imgs);
                arr.put(n);
            }
            meta.put("notes", arr);
        } catch (Exception e) {
            throw new IOException("生成备注包失败：" + e.getMessage());
        }

        ZipOutputStream zos = new ZipOutputStream(os, StandardCharsets.UTF_8);
        zos.setLevel(6);
        zos.putNextEntry(new ZipEntry(META));
        zos.write(meta.toString().getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();

        File dir = store.notesDir();
        byte[] buf = new byte[16384];
        for (String[] f : files) {
            File src = new File(dir, f[1]);
            if (!src.isFile()) continue;
            zos.putNextEntry(new ZipEntry(f[0]));
            FileInputStream fis = new FileInputStream(src);
            try {
                int n;
                while ((n = fis.read(buf)) > 0) zos.write(buf, 0, n);
            } finally {
                fis.close();
            }
            zos.closeEntry();
        }
        zos.finish();
        zos.flush();
        return list.size();
    }

    /** 从 ZIP 备注包导入；按 uid 合并，覆盖同名 uid 的文字与图片 */
    public static Result importFrom(Store store, InputStreamSupplier sup) {
        Result r = new Result();
        JSONObject meta = null;

        // 第一遍：读 notes.json
        ZipInputStream zis = null;
        try {
            zis = new ZipInputStream(new BufferedInputStream(sup.open()), StandardCharsets.UTF_8);
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if (!e.isDirectory() && META.equals(e.getName())) {
                    byte[] b = readLimited(zis, MAX_META);
                    if (b == null) {
                        r.error = "备注包说明文件过大";
                        return r;
                    }
                    meta = new JSONObject(new String(b, StandardCharsets.UTF_8));
                    break;
                }
            }
        } catch (Exception ex) {
            r.error = "不是有效的备注包（无法读取 ZIP）";
            return r;
        } finally {
            closeQuietly(zis);
        }

        if (meta == null) {
            r.error = "不是有效的备注包（缺少 notes.json）";
            return r;
        }
        if (!"notes".equals(meta.optString("type", ""))) {
            r.error = "不是取关雷达的备注包";
            return r;
        }

        // 解析清单：uid → 文字 / 图片路径
        LinkedHashMap<String, String> texts = new LinkedHashMap<>();
        LinkedHashMap<String, List<String>> paths = new LinkedHashMap<>();
        JSONArray arr = meta.optJSONArray("notes");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject n = arr.optJSONObject(i);
                if (n == null) {
                    r.skipped++;
                    continue;
                }
                String uid = Store.nz(n.optString("uid", "")).trim();
                if (uid.isEmpty() || uid.length() > 200) {
                    r.skipped++;
                    continue;
                }
                String text = Store.nz(n.optString("text", "")).trim();
                List<String> imgs = new ArrayList<>();
                JSONArray ia = n.optJSONArray("images");
                if (ia != null) {
                    for (int j = 0; j < ia.length() && imgs.size() < MAX_IMAGES_PER_NOTE; j++) {
                        String p = Store.nz(ia.optString(j, "")).trim();
                        if (!p.startsWith(DIR) || p.contains("..") || p.length() > 200) continue;
                        if (!imgs.contains(p)) imgs.add(p);
                    }
                }
                if (text.isEmpty() && imgs.isEmpty()) {
                    r.skipped++;
                    continue;
                }
                texts.put(uid, text);
                paths.put(uid, imgs);
            }
        }
        if (texts.isEmpty()) {
            r.error = "备注包里没有可导入的备注";
            return r;
        }

        // 图片路径 → 引用它的 uid 列表（同图被多条备注引用时各自存一份，互不影响）
        Map<String, List<String>> wantedBy = new HashMap<>();
        for (Map.Entry<String, List<String>> e : paths.entrySet()) {
            for (String p : e.getValue()) {
                List<String> us = wantedBy.get(p);
                if (us == null) {
                    us = new ArrayList<>();
                    wantedBy.put(p, us);
                }
                us.add(e.getKey());
            }
        }

        // 第二遍：读取清单里列出的图片，写入 App 私有备注图片目录（用新文件名，不覆盖现有文件）
        Map<String, Map<String, String>> newNames = new HashMap<>(); // uid → (包内路径 → 新文件名)
        List<String> written = new ArrayList<>();
        long total = 0;
        try {
            zis = new ZipInputStream(new BufferedInputStream(sup.open()), StandardCharsets.UTF_8);
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String name = e.getName();
                List<String> uids = wantedBy.get(name);
                if (uids == null) continue;
                if (e.getSize() > MAX_IMAGE) {
                    r.skipped += uids.size();
                    continue;
                }
                byte[] data = readLimited(zis, MAX_IMAGE);
                if (data == null || data.length == 0 || !looksLikeImage(data)) {
                    r.skipped += uids.size();
                    continue;
                }
                total += (long) data.length * uids.size();
                if (total > MAX_TOTAL) {
                    cleanupFiles(store, written);
                    r.error = "备注包过大（图片总大小超过限制）";
                    return r;
                }
                String ext = extFromData(data);
                for (String uid : uids) {
                    String newName = store.newNoteImageName(uid, written.size(), ext);
                    if (writeFile(new File(store.notesDir(), newName), data)) {
                        written.add(newName);
                        Map<String, String> m = newNames.get(uid);
                        if (m == null) {
                            m = new HashMap<>();
                            newNames.put(uid, m);
                        }
                        m.put(name, newName);
                    }
                }
            }
        } catch (Exception ex) {
            cleanupFiles(store, written);
            r.error = "读取备注包图片失败";
            return r;
        } finally {
            closeQuietly(zis);
        }

        // 组装最终备注，清理没有被采用的图片
        LinkedHashMap<String, Store.Note> incoming = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : texts.entrySet()) {
            String uid = e.getKey();
            Store.Note note = new Store.Note();
            note.text = e.getValue();
            Map<String, String> nm = newNames.get(uid);
            List<String> ps = paths.get(uid);
            if (nm != null && ps != null) {
                for (String p : ps) {
                    String f = nm.get(p);
                    if (f != null) note.images.add(f);
                }
            }
            if (note.isEmpty()) {
                r.skipped++;
                continue;
            }
            incoming.put(uid, note);
        }
        Set<String> usedFiles = new HashSet<>();
        for (Store.Note n : incoming.values()) usedFiles.addAll(n.images);
        for (String f : written) {
            if (!usedFiles.contains(f)) store.deleteNoteImage(f);
        }
        if (incoming.isEmpty()) {
            r.error = "备注包里没有可导入的备注";
            return r;
        }

        Store.NotePackResult pr = store.applyNotePack(incoming);
        r.notes = pr.notes;
        r.images = pr.images;
        return r;
    }

    /* ---------------- 小工具 ---------------- */

    private static byte[] readLimited(InputStream in, long max) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > max) return null;
            bo.write(buf, 0, n);
        }
        return bo.toByteArray();
    }

    private static boolean looksLikeImage(byte[] d) {
        if (d == null || d.length < 12) return false;
        int b0 = d[0] & 0xFF, b1 = d[1] & 0xFF;
        if (b0 == 0xFF && b1 == 0xD8) return true; // JPEG
        if (b0 == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') return true; // PNG
        if (d[0] == 'G' && d[1] == 'I' && d[2] == 'F') return true; // GIF
        if (d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F'
                && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P') return true; // WEBP
        return false;
    }

    private static String extFromData(byte[] d) {
        int b0 = d[0] & 0xFF, b1 = d[1] & 0xFF;
        if (b0 == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') return "png";
        if (d[0] == 'G' && d[1] == 'I' && d[2] == 'F') return "gif";
        if (d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F') return "webp";
        return "jpg";
    }

    private static boolean writeFile(File out, byte[] data) {
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(out);
            fos.write(data);
            fos.flush();
            return true;
        } catch (Exception e) {
            try {
                if (fos != null) fos.close();
            } catch (Exception ignored) {}
            try {
                if (out.exists()) out.delete();
            } catch (Exception ignored) {}
            return false;
        } finally {
            try {
                if (fos != null) fos.close();
            } catch (Exception ignored) {}
        }
    }

    private static void cleanupFiles(Store store, List<String> names) {
        for (String f : names) store.deleteNoteImage(f);
    }

    private static void closeQuietly(InputStream in) {
        try {
            if (in != null) in.close();
        } catch (Exception ignored) {}
    }
}
