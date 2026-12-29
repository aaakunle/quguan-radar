package com.quguan.radar;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.Base64;

/** 二维码 dataURL → Bitmap，并做最近邻放大（保证放大后依然锐利、可被扫一扫识别） */
public final class QrUtils {

    private QrUtils() {}

    public static Bitmap decode(String dataUrl) {
        try {
            if (dataUrl == null) return null;
            int i = dataUrl.indexOf(',');
            if (i < 0) return null;
            byte[] b = Base64.decode(dataUrl.substring(i + 1), Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(b, 0, b.length);
        } catch (Exception e) {
            return null;
        }
    }

    /** 把 src 以最近邻方式放大/缩小到 contentSize，四周留 margin 白边，输出白底正方形 PNG 位图 */
    public static Bitmap upscale(Bitmap src, int contentSize, int margin) {
        if (src == null) return null;
        try {
            int total = contentSize + margin * 2;
            Bitmap out = Bitmap.createBitmap(total, total, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.drawColor(Color.WHITE);
            Paint p = new Paint();
            p.setFilterBitmap(false);
            p.setAntiAlias(false);
            p.setDither(false);
            c.drawBitmap(src, null, new RectF(margin, margin, margin + contentSize, margin + contentSize), p);
            return out;
        } catch (Exception e) {
            return null;
        }
    }
}
