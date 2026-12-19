package com.chiro.macropro;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Point;
import android.graphics.Rect;

import java.io.File;
import java.util.HashMap;

// 화면 한 장
final class Shot {
    final int w, h;
    final int[] px;
    final Bitmap bmp;
    Shot(Bitmap b) {
        bmp = b; w = b.getWidth(); h = b.getHeight();
        px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
    }
    // 테스트용
    Shot(int w, int h, int[] px) { this.w = w; this.h = h; this.px = px; bmp = null; }
    int at(int x, int y) {
        if (x < 0 || y < 0 || x >= w || y >= h) return 0;
        return px[y * w + x] & 0xFFFFFF;
    }
}

final class Finder {
    static final class Tpl { long time; int w, h; int[] dx, dy, c, sample; }
    static final HashMap<String, Tpl> cache = new HashMap<>();

    static boolean near(int c, int rgb, int tol) {
        return Math.abs(((c >> 16) & 255) - ((rgb >> 16) & 255)) <= tol
                && Math.abs(((c >> 8) & 255) - ((rgb >> 8) & 255)) <= tol
                && Math.abs((c & 255) - (rgb & 255)) <= tol;
    }

    static Rect area(Shot s, int x1, int y1, int x2, int y2) {
        if (x1 < 0 || y1 < 0 || x2 <= x1 || y2 <= y1) return new Rect(0, 0, s.w, s.h);
        return new Rect(Math.max(0, x1), Math.max(0, y1), Math.min(s.w, x2), Math.min(s.h, y2));
    }

    static Point findColor(Shot s, Rect r, int rgb, int tol) {
        for (int y = r.top; y < r.bottom; y++) {
            int row = y * s.w;
            for (int x = r.left; x < r.right; x++)
                if (near(s.px[row + x], rgb, tol)) return new Point(x, y);
        }
        return null;
    }

    static Tpl load(String path) {
        if (path == null || path.isEmpty()) return null;
        File f = new File(path);
        if (!f.exists()) return null;
        synchronized (cache) {
            Tpl t = cache.get(path);
            if (t != null && t.time == f.lastModified()) return t;
        }
        Bitmap b = BitmapFactory.decodeFile(path);
        if (b == null) return null;
        Tpl t = fromBitmap(b);
        t.time = f.lastModified();
        b.recycle();
        synchronized (cache) { cache.put(path, t); }
        return t;
    }

    static Tpl fromBitmap(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] all = new int[w * h];
        b.getPixels(all, 0, w, 0, 0, w, h);
        return fromPixels(w, h, all);
    }

    static Tpl fromPixels(int w, int h, int[] all) {
        Tpl t = new Tpl(); t.w = w; t.h = h;
        int n = 0;
        for (int p : all) if ((p >>> 24) >= 128) n++;
        t.dx = new int[n]; t.dy = new int[n]; t.c = new int[n];
        int k = 0;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int p = all[y * w + x];
                if ((p >>> 24) < 128) continue;
                t.dx[k] = x; t.dy[k] = y; t.c[k] = p & 0xFFFFFF; k++;
            }
        int sn = Math.min(n, 48);
        t.sample = new int[sn];
        for (int i = 0; i < sn; i++) t.sample[i] = (int) ((long) i * n / sn);
        if (sn > 2) { int m = sn / 2, a = t.sample[0]; t.sample[0] = t.sample[m]; t.sample[m] = a; }
        return t;
    }

    // 찾으면 그림 가운데 좌표
    static Point findImage(Shot s, Tpl t, Rect r, int thr, int tol) {
        if (t == null || t.c.length == 0) return null;
        int n = t.c.length, sn = t.sample.length;
        int sAllow = sn * (100 - thr) / 100, fAllow = n * (100 - thr) / 100;
        int maxY = r.bottom - t.h, maxX = r.right - t.w;
        int[] px = s.px; int W = s.w;
        for (int y = r.top; y <= maxY; y++) {
            for (int x = r.left; x <= maxX; x++) {
                int miss = 0; boolean ok = true;
                for (int k = 0; k < sn; k++) {
                    int i = t.sample[k];
                    if (!near(px[(y + t.dy[i]) * W + x + t.dx[i]], t.c[i], tol)) { if (++miss > sAllow) { ok = false; break; } }
                }
                if (!ok) continue;
                miss = 0;
                for (int i = 0; i < n; i++) {
                    if (!near(px[(y + t.dy[i]) * W + x + t.dx[i]], t.c[i], tol)) { if (++miss > fAllow) { ok = false; break; } }
                }
                if (ok) return new Point(x + t.w / 2, y + t.h / 2);
            }
        }
        return null;
    }
}
