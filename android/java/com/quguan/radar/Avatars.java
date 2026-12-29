package com.quguan.radar;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 粉丝头像：从抖音 CDN（avatar_thumb.url_list[0]）下载真实头像，圆形裁剪 + 内存 LRU 缓存；
 * 没有 URL / 下载失败时保留首字渐变头像兜底。
 */
public class Avatars {

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value == null ? 0 : value.getByteCount();
        }
    };

    /**
     * 构建一个头像 View（sizeDp 正方形）：
     * 有 url 时异步加载真实圆形头像；加载中/失败/无 url 时显示首字渐变头像。
     */
    public static View view(Context c, String url, String name, int sizeDp) {
        final int px = Ui.dp(c, sizeDp);
        FrameLayout box = new FrameLayout(c);
        box.setLayoutParams(new FrameLayout.LayoutParams(px, px));

        final TextView fb = Ui.avatar(c, name == null ? "" : name, sizeDp);
        box.addView(fb, new FrameLayout.LayoutParams(px, px));

        final String u = url == null ? "" : url.trim();
        if (u.isEmpty()) return box;

        final ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setVisibility(View.GONE);
        box.addView(iv, new FrameLayout.LayoutParams(px, px));

        Bitmap hit = CACHE.get(u);
        if (hit != null) {
            iv.setImageBitmap(hit);
            iv.setVisibility(View.VISIBLE);
            fb.setVisibility(View.GONE);
            return box;
        }

        box.setTag(u);
        final Context app = c.getApplicationContext();
        POOL.execute(() -> {
            final Bitmap bmp = downloadCircle(u, px <= 0 ? 96 : px);
            if (bmp == null) return;
            CACHE.put(u, bmp);
            MAIN.post(() -> {
                if (!u.equals(String.valueOf(box.getTag()))) return;
                iv.setImageBitmap(bmp);
                iv.setVisibility(View.VISIBLE);
                fb.setVisibility(View.GONE);
            });
        });
        return box;
    }

    private static Bitmap downloadCircle(String url, int sizePx) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "image/*,*/*;q=0.8");
            if (conn.getResponseCode() != 200) return null;
            InputStream is = conn.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 1024 * 1024) break; // 头像图不会这么大
            }
            is.close();
            byte[] data = bo.toByteArray();
            if (data.length == 0) return null;
            Bitmap src = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (src == null) return null;
            Bitmap out = circle(src, sizePx);
            if (out != src) src.recycle();
            return out;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 居中裁剪成正方形 → 圆形（BitmapShader） */
    private static Bitmap circle(Bitmap src, int sizePx) {
        int w = src.getWidth(), h = src.getHeight();
        if (w <= 0 || h <= 0) return null;
        int side = Math.min(w, h);
        Bitmap sq = src;
        if (w != h) {
            sq = Bitmap.createBitmap(src, (w - side) / 2, (h - side) / 2, side, side);
        }
        Bitmap out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        BitmapShader sh = new BitmapShader(sq, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        float scale = sizePx * 1f / side;
        m.setScale(scale, scale);
        sh.setLocalMatrix(m);
        p.setShader(sh);
        cv.drawCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f, p);
        if (sq != src) sq.recycle();
        return out;
    }
}
