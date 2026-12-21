package com.chiro.macropro;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Point;
import android.graphics.Rect;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;

// 시험용 빌드에서만 켜짐: PC에서 adb로 화면 찍기·그림 찾기를 시험
final class Dbg {
    static final boolean ON = false;

    static void install(Svc svc) {
        if (!ON) return;
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                final String op = i.getStringExtra("op");
                final String mode = i.getStringExtra("mode");
                final String img = i.getStringExtra("img");
                final int thr = i.getIntExtra("thr", 90), tol = i.getIntExtra("tol", 25);
                if ("rm".equals(op) && img != null && img.startsWith("img_")) { boolean ok = new File(Store.imageDir(), img).delete(); Log.i("MPDBG", "rm " + img + " " + ok); return; }
                if ("crop".equals(op)) { svc.main.post(() -> svc.crop(true, (pp, rr) -> Log.i("MPDBG", "crop done " + pp + " " + rr))); return; }
                if ("closebar".equals(op)) { svc.main.post(() -> { if (svc.panel != null) svc.closeBar(); }); return; }
                if ("bar".equals(op)) {
                    final int bx = i.getIntExtra("x", -1), by = i.getIntExtra("y", -1);
                    svc.main.post(() -> {
                        if (svc.panel == null) svc.showPanel();
                        if (bx >= 0 && svc.panel != null) { svc.plp.x = bx; svc.plp.y = by; try { svc.wm.updateViewLayout(svc.panel, svc.plp); } catch (Exception ignored) { } }
                        Log.i("MPDBG", "bar shown at " + (svc.plp == null ? "?" : svc.plp.x + "," + svc.plp.y));
                    });
                    return;
                }
                new Thread(() -> {
                    try {
                        boolean prev = Store.s.appOnlyShot;
                        Store.s.appOnlyShot = !"full".equals(mode);
                        long t0 = System.currentTimeMillis();
                        Shot s = svc.shot(false);
                        long t1 = System.currentTimeMillis();
                        Store.s.appOnlyShot = prev;
                        if (s == null) { Log.i("MPDBG", op + " shot=null mode=" + Svc.lastShotMode); return; }
                        if ("shot".equals(op)) {
                            Bitmap b = Bitmap.createBitmap(s.px, s.w, s.h, Bitmap.Config.ARGB_8888);
                            File f = new File(svc.getExternalFilesDir(null), "dbg_" + (mode == null ? "app" : mode) + ".png");
                            try (FileOutputStream o = new FileOutputStream(f)) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
                            b.recycle();
                            Log.i("MPDBG", "shot " + s.w + "x" + s.h + " " + (t1 - t0) + "ms " + Svc.lastShotMode + " -> " + f);
                        } else if ("find".equals(op)) {
                            Finder.Tpl t = Finder.load(new File(Store.imageDir(), img).getAbsolutePath());
                            long t2 = System.currentTimeMillis();
                            Point p = t == null ? null : Finder.findImage(s, t, new Rect(0, 0, s.w, s.h), thr, tol);
                            Log.i("MPDBG", "find " + img + " tpl=" + (t == null ? "null" : t.w + "x" + t.h) + " thr=" + thr + " tol=" + tol + " -> " + (p == null ? "없음" : p.x + "," + p.y)
                                    + " shot " + (t1 - t0) + "ms find " + (System.currentTimeMillis() - t2) + "ms " + Svc.lastShotMode);
                        } else if ("list".equals(op)) {
                            File[] fs = Store.imageDir().listFiles();
                            StringBuilder sb = new StringBuilder();
                            if (fs != null) for (File f : fs) sb.append(f.getName()).append(' ');
                            Log.i("MPDBG", "images: " + sb);
                        }
                    } catch (Throwable e) { Log.e("MPDBG", op + " 오류", e); }
                }).start();
            }
        };
        IntentFilter f = new IntentFilter("com.chiro.macropro.DBG");
        if (android.os.Build.VERSION.SDK_INT >= 33) svc.registerReceiver(r, f, Context.RECEIVER_EXPORTED);
        else svc.registerReceiver(r, f);
    }
}
