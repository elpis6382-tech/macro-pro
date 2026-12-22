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
                if ("macros".equals(op)) { StringBuilder sb = new StringBuilder(); for (Macro m : Store.macros) sb.append("[").append(m.name).append("] ").append(m.acts.size()).append("줄  "); Log.i("MPDBG", "macros: " + sb); return; }
                if ("run".equals(op)) { final String nm = i.getStringExtra("name"); final int ix = i.getIntExtra("idx", -1); svc.main.post(() -> { Macro mm = ix >= 0 && ix < Store.macros.size() ? Store.macros.get(ix) : null; for (Macro m : Store.macros) if (m.name.equals(nm)) mm = m; Log.i("MPDBG", "run " + nm + " " + (mm != null)); if (mm != null) svc.startMacro(mm); }); return; }
                if ("stop".equals(op)) { svc.main.post(svc::stopAll); Log.i("MPDBG", "stop"); return; }
                if ("dump".equals(op)) {
                    final String nm = i.getStringExtra("name"); final int ix = i.getIntExtra("idx", -1);
                    for (int q = 0; q < Store.macros.size(); q++) { Macro m = Store.macros.get(q); if (q == ix || m.name.equals(nm)) for (int k = 0; k < m.acts.size(); k++) { Act a = m.acts.get(k);
                        Log.i("MPDBG", (k + 1) + " " + a.type + " path=" + a.path + " thr=" + a.thr + " tol=" + a.tol + " to=" + a.timeout + " click=" + a.clickFound + " ok=" + a.okDo + "/" + a.okLabel + " fail=" + a.failDo + "/" + a.failLabel + " lbl=" + a.label + " cnt=" + a.count + " reg=" + a.rx1 + "," + a.ry1 + "," + a.rx2 + "," + a.ry2 + " off=" + a.off + " only=" + m.onlyPkg); } }
                    return;
                }
                if ("cp".equals(op) && img != null) { try { byte[] bs = java.nio.file.Files.readAllBytes(new File(Store.imageDir(), img).toPath()); File dst = new File(svc.getExternalFilesDir(null), "t_" + img); dst.delete(); try (FileOutputStream o = new FileOutputStream(dst)) { o.write(bs); } Log.i("MPDBG", "cp " + img + " " + bs.length); } catch (Exception e) { Log.e("MPDBG", "cp", e); } return; }
                if ("setthr".equals(op)) { final int ix = i.getIntExtra("idx", 0), ln = i.getIntExtra("line", -1), v = i.getIntExtra("val", 80); svc.main.post(() -> { Macro m = Store.macros.get(ix); Act a = m.acts.get(ln - 1); Log.i("MPDBG", "setthr " + ln + " " + a.thr + " -> " + v); a.thr = v; Store.save(); }); return; }
                if ("set".equals(op)) { final int ix = i.getIntExtra("idx", 0), ln = i.getIntExtra("line", -1), v = i.getIntExtra("val", 0); final String fld = i.getStringExtra("f"); svc.main.post(() -> { Act a = Store.macros.get(ix).acts.get(ln - 1);
                    if ("failDo".equals(fld)) a.failDo = v; else if ("timeout".equals(fld)) a.timeout = v; else if ("okDo".equals(fld)) a.okDo = v; else if ("thr".equals(fld)) a.thr = v;
                    Log.i("MPDBG", "set " + ln + " " + fld + "=" + v); Store.save(); }); return; }
                if ("test".equals(op)) { final int ix = i.getIntExtra("idx", 0), ln = i.getIntExtra("line", 1); svc.main.post(() -> { Act a = Store.macros.get(ix).acts.get(ln - 1).copy(); svc.testFind(a, () -> Log.i("MPDBG", "test done thr=" + a.thr)); }); return; }
                if ("testgo".equals(op)) { svc.main.post(() -> { if (svc.testBar != null) svc.testBar.findViewWithTag("go").performClick(); }); return; }
                if ("alert".equals(op)) { svc.alertEnd("「시험」 조건 때문에 멈췄어요", "3번 줄 그림을 못 찾음 · 1분 2초 · 5회"); return; }
                if ("awake".equals(op)) { svc.main.post(() -> Log.i("MPDBG", "awake=" + svc.awakeOn() + " running=" + svc.running())); return; }
                if ("more".equals(op)) { final int ix = i.getIntExtra("idx", 0), ln = i.getIntExtra("line", 1); final String add = i.getStringExtra("add"); svc.main.post(() -> { Act a = Store.macros.get(ix).acts.get(ln - 1); java.util.List<String> l = a.imgs(); if (add == null || add.isEmpty()) { while (l.size() > 1) l.remove(1); } else l.add(1, new File(Store.imageDir(), add).getAbsolutePath()); a.setImgs(l); Store.save(); Log.i("MPDBG", "more " + a.imgs()); }); return; }
                if ("rec".equals(op)) { svc.main.post(svc::startRecordTargets); return; }
                if ("recstop".equals(op)) { svc.main.post(() -> { try { svc.cancelRecord(); } catch (Throwable t) { Log.e("MPDBG", "recstop", t); } }); return; }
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
