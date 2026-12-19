package com.chiro.macropro;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class Svc extends AccessibilityService implements Host {
    static volatile Svc I;
    static Runnable onChange; // 앱 화면 새로고침용

    interface PickCb { void done(int x, int y, int color); }
    interface CropCb { void done(String path, Rect r); }

    Handler main;
    WindowManager wm;
    final ExecutorService exec = Executors.newSingleThreadExecutor();
    volatile Runner runner;
    volatile String fg = "";
    final Random rnd = new Random();
    int SW, SH;


    @Override protected void onServiceConnected() {
        I = this;
        main = new Handler(Looper.getMainLooper());
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        Ui.init(this);
        Store.load(this);
        Ui.theme(this);
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        SW = dm.widthPixels; SH = dm.heightPixels;
        if (Store.s.panel) showPanel();
        startWatcher();
        changed();
        toast("매크로 PRO 연결됨 ✔");
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || e.getPackageName() == null) return;
        String p = e.getPackageName().toString();
        if (p.equals(getPackageName()) || p.equals("com.android.systemui")) return;
        fg = p;
    }

    @Override public void onInterrupt() { }

    @Override public void onConfigurationChanged(android.content.res.Configuration cfg) {
        super.onConfigurationChanged(cfg);
        try {
            DisplayMetrics dm = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(dm);
            SW = dm.widthPixels; SH = dm.heightPixels;
            if (panel != null) restyle();
        } catch (Exception ignored) { }
    }

    @Override public boolean onUnbind(Intent i) {
        stopAll();
        removeAll();
        I = null;
        changed();
        return super.onUnbind(i);
    }

    @Override public void onDestroy() { I = null; removeAll(); super.onDestroy(); }

    void changed() { Runnable r = onChange; if (r != null) main.post(r); }
    void toast(String s) { main.post(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show()); }

    // ===================== 입력 =====================
    private boolean gesture(GestureDescription g, long dur) {
        CountDownLatch l = new CountDownLatch(1);
        final boolean[] ok = {false};
        boolean sent = dispatchGesture(g, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription d) { ok[0] = true; l.countDown(); }
            @Override public void onCancelled(GestureDescription d) { l.countDown(); }
        }, main);
        if (!sent) return false;
        try { l.await(dur + 2000, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { }
        return ok[0];
    }

    static GestureDescription tapG(int x, int y, int hold) {
        Path p = new Path(); p.moveTo(Math.max(0, x), Math.max(0, y));
        return new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, Math.max(1, hold))).build();
    }

    static GestureDescription pathG(int[] xs, int[] ys, int ms) {
        Path p = new Path();
        p.moveTo(Math.max(0, xs[0]), Math.max(0, ys[0]));
        for (int i = 1; i < xs.length; i++) p.lineTo(Math.max(0, xs[i]), Math.max(0, ys[i]));
        long d = Math.max(10, Math.min(ms, GestureDescription.getMaxGestureDuration() - 100));
        return new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, d)).build();
    }

    @Override public boolean tap(int x, int y, int hold) { return gesture(tapG(x, y, hold), hold); }
    @Override public boolean path(int[] xs, int[] ys, int ms) { return gesture(pathG(xs, ys, ms), ms); }
    @Override public void global(int id) { performGlobalAction(id); }

    @Override public boolean launch(String pkg) {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) { toast("앱을 못 찾았어요: " + pkg); return false; }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (Exception e) { toast("앱 실행 실패"); return false; }
    }

    @Override public boolean setText(String t, boolean append) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo n = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (n == null || !n.isEditable()) n = findEditable(root);
            if (n == null) { toast("글자를 넣을 입력칸이 없어요"); return false; }
            String cur = "";
            if (append && n.getText() != null && !n.isShowingHintText()) cur = n.getText().toString();
            Bundle b = new Bundle();
            b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, cur + t);
            return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        } catch (Exception e) { return false; }
    }

    private AccessibilityNodeInfo findEditable(AccessibilityNodeInfo n) {
        if (n == null) return null;
        if (n.isEditable()) return n;
        for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo r = findEditable(n.getChild(i)); if (r != null) return r; }
        return null;
    }

    @SuppressLint("MissingPermission")
    @Override public void notifyUser(String text, boolean vibrate) {
        if (vibrate) {
            try {
                Vibrator v = Build.VERSION.SDK_INT >= 31 ? ((VibratorManager) getSystemService(VIBRATOR_MANAGER_SERVICE)).getDefaultVibrator() : (Vibrator) getSystemService(VIBRATOR_SERVICE);
                v.vibrate(VibrationEffect.createOneShot(350, VibrationEffect.DEFAULT_AMPLITUDE));
            } catch (Exception ignored) { }
        }
        if (text != null && !text.isEmpty()) toast(text);
    }

    @Override public String fgPkg() { return fg; }

    private volatile long lastStepUi;
    @Override public void step(Runner r, int idx) {
        long now = System.currentTimeMillis();
        if (now - lastStepUi < 150) return;
        lastStepUi = now;
        main.post(this::updatePanel);
    }

    @Override public void finished(Runner r) {
        main.post(() -> { if (runner == r) runner = null; if (panel != null) buildBar(); changed(); });
    }

    // ===================== 화면 캡처 =====================
    private long lastShot;
    @Override public Shot shot() { return shot(false); }

    synchronized Shot shot(boolean keep) {
        for (int attempt = 0; attempt < 3; attempt++) {
            long wait = 360 - (System.currentTimeMillis() - lastShot);
            if (wait > 0) try { Thread.sleep(wait); } catch (InterruptedException e) { return null; }
            CountDownLatch l = new CountDownLatch(1);
            final Shot[] out = {null};
            final int[] err = {0};
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, exec, new TakeScreenshotCallback() {
                    @Override public void onSuccess(ScreenshotResult r) {
                        try {
                            HardwareBuffer hb = r.getHardwareBuffer();
                            Bitmap hw = Bitmap.wrapHardwareBuffer(hb, r.getColorSpace());
                            Bitmap sw = hw.copy(Bitmap.Config.ARGB_8888, false);
                            hw.recycle(); hb.close();
                            out[0] = new Shot(sw);
                            if (!keep) sw.recycle();
                        } catch (Throwable ignored) { }
                        l.countDown();
                    }
                    @Override public void onFailure(int code) { err[0] = code; l.countDown(); }
                });
            } catch (Throwable t) { return null; }
            try { l.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { return null; }
            lastShot = System.currentTimeMillis();
            if (out[0] != null) return out[0];
            if (err[0] != 3) break; // 3 = 너무 빨리 찍음 → 다시
        }
        return null;
    }

    // ===================== 실행 =====================
    void startMacro(Macro m) {
        if (m == null) { toast("매크로가 없어요"); return; }
        if (m.acts.isEmpty()) { toast("동작이 비어 있어요"); return; }
        if (rec != null) stopRecord();
        Runner old = runner;
        if (old != null) { old.stop(); old.join(500); }
        Runner r = new Runner(this, m);
        runner = r;
        r.start();
        if (panel != null) buildBar(); changed();
    }
    void stopMacro() { Runner r = runner; if (r != null) r.stop(); }
    boolean running() { Runner r = runner; return r != null && r.alive; }
    void toggleSelected() { if (running()) stopMacro(); else startMacro(Store.selected()); }
    void stopAll() { stopMacro(); stopPoints(); }

    // ===================== 도구 막대 + 번호 과녁 =====================
    WindowManager.LayoutParams overlayLp(int w, int h, boolean touch) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | (touch ? 0 : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE), PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        return lp;
    }

    WindowManager.LayoutParams fullLp(boolean touch) {
        WindowManager.LayoutParams lp = overlayLp(SW, SH, touch);
        lp.x = 0; lp.y = 0;
        return lp;
    }

    LinearLayout panel; WindowManager.LayoutParams plp;
    Ico pPlay, pEye; TextView pState;
    View tEditor;
    LinesView lines; WindowManager.LayoutParams llp;
    final List<TView> tviews = new ArrayList<>();
    boolean targetsHidden, compact;
    View bubble; // (예전 호환용, 안 씀)

    boolean barShown() { return panel != null; }

    // 직접 그리는 흑백 아이콘
    static class Ico extends View {
        String kind; boolean ring; int fg, bg;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Ico(Context c, String kind, boolean ring) { super(c); this.kind = kind; this.ring = ring; fg = Ui.TEXT; bg = Ui.BG; setClickable(true); }
        void set(String k) { kind = k; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2, r = Math.min(w, h) * 0.36f;
            float sw = Math.max(2f, Math.min(w, h) * 0.07f);
            if (isPressed()) { p.setStyle(Paint.Style.FILL); p.setColor((fg & 0x00FFFFFF) | 0x22000000); c.drawCircle(cx, cy, Math.min(w, h) * 0.48f, p); }
            p.setColor(fg); p.setStrokeWidth(sw); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
            boolean circ = ring && (kind.equals("play") || kind.equals("stop") || kind.equals("pause") || kind.equals("plus") || kind.equals("minus") || kind.equals("rec"));
            if (circ) { p.setStyle(Paint.Style.STROKE); c.drawCircle(cx, cy, r, p); }
            float k = circ ? r * 0.5f : r * 0.72f;
            Path path = new Path();
            switch (kind) {
                case "play":
                    p.setStyle(Paint.Style.FILL);
                    path.moveTo(cx - k * 0.55f, cy - k * 0.8f); path.lineTo(cx - k * 0.55f, cy + k * 0.8f); path.lineTo(cx + k * 0.85f, cy); path.close();
                    c.drawPath(path, p); break;
                case "stop":
                    p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(new RectF(cx - k * 0.62f, cy - k * 0.62f, cx + k * 0.62f, cy + k * 0.62f), k * 0.15f, k * 0.15f, p); break;
                case "rec":
                    p.setStyle(Paint.Style.FILL); c.drawCircle(cx, cy, k * 0.6f, p); break;
                case "pause":
                    p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(new RectF(cx - k * 0.6f, cy - k * 0.7f, cx - k * 0.18f, cy + k * 0.7f), k * 0.1f, k * 0.1f, p);
                    c.drawRoundRect(new RectF(cx + k * 0.18f, cy - k * 0.7f, cx + k * 0.6f, cy + k * 0.7f), k * 0.1f, k * 0.1f, p); break;
                case "curve": {
                    p.setStyle(Paint.Style.STROKE);
                    path.moveTo(cx - k * 0.9f, cy + k * 0.5f);
                    path.cubicTo(cx - k * 0.5f, cy - k * 1.1f, cx + k * 0.1f, cy + k * 1.0f, cx + k * 0.8f, cy - k * 0.55f);
                    c.drawPath(path, p);
                    c.drawLine(cx + k * 0.8f, cy - k * 0.55f, cx + k * 0.35f, cy - k * 0.6f, p);
                    c.drawLine(cx + k * 0.8f, cy - k * 0.55f, cx + k * 0.78f, cy - k * 0.1f, p);
                    break;
                }
                case "pinch": {
                    p.setStyle(Paint.Style.STROKE);
                    float a1 = k * 0.25f, a2 = k * 0.9f, ah = k * 0.35f;
                    c.drawLine(cx - a1, cy - a1, cx - a2, cy - a2, p); c.drawLine(cx + a1, cy + a1, cx + a2, cy + a2, p);
                    c.drawLine(cx - a2, cy - a2, cx - a2 + ah, cy - a2, p); c.drawLine(cx - a2, cy - a2, cx - a2, cy - a2 + ah, p);
                    c.drawLine(cx + a2, cy + a2, cx + a2 - ah, cy + a2, p); c.drawLine(cx + a2, cy + a2, cx + a2, cy + a2 - ah, p);
                    break;
                }
                case "list":
                    p.setStyle(Paint.Style.FILL);
                    for (int i = -1; i <= 1; i++) c.drawCircle(cx - k * 0.7f, cy + i * k * 0.55f, sw * 0.8f, p);
                    p.setStyle(Paint.Style.STROKE);
                    for (int i = -1; i <= 1; i++) c.drawLine(cx - k * 0.3f, cy + i * k * 0.55f, cx + k * 0.85f, cy + i * k * 0.55f, p);
                    break;
                case "folder":
                    p.setStyle(Paint.Style.STROKE);
                    path.moveTo(cx - k * 0.85f, cy + k * 0.7f); path.lineTo(cx - k * 0.85f, cy - k * 0.65f); path.lineTo(cx - k * 0.25f, cy - k * 0.65f);
                    path.lineTo(cx - k * 0.05f, cy - k * 0.4f); path.lineTo(cx + k * 0.85f, cy - k * 0.4f); path.lineTo(cx + k * 0.85f, cy + k * 0.7f); path.close();
                    c.drawPath(path, p); break;
                case "plus":
                    p.setStyle(Paint.Style.STROKE);
                    c.drawLine(cx - k * 0.8f, cy, cx + k * 0.8f, cy, p); c.drawLine(cx, cy - k * 0.8f, cx, cy + k * 0.8f, p); break;
                case "minus":
                    p.setStyle(Paint.Style.STROKE); c.drawLine(cx - k * 0.8f, cy, cx + k * 0.8f, cy, p); break;
                case "swipe": {
                    p.setStyle(Paint.Style.STROKE);
                    float x1 = cx - k * 0.7f, y1 = cy + k * 0.75f, x2 = cx + k * 0.7f, y2 = cy - k * 0.75f;
                    c.drawCircle(x1, y1, k * 0.22f, p);
                    c.drawLine(x1 + k * 0.16f, y1 - k * 0.16f, x2, y2, p);
                    c.drawLine(x2, y2, x2 - k * 0.5f, y2, p); c.drawLine(x2, y2, x2, y2 + k * 0.5f, p);
                    break;
                }
                case "gear": {
                    p.setStyle(Paint.Style.STROKE);
                    c.drawCircle(cx, cy, k * 0.32f, p);
                    float ro = k * 0.95f, ri = k * 0.68f;
                    for (int i = 0; i < 8; i++) {
                        double a1 = Math.PI * 2 * i / 8 - 0.2, a2 = a1 + 0.4, a3 = Math.PI * 2 * (i + 1) / 8 - 0.2;
                        if (i == 0) path.moveTo((float) (cx + ri * Math.cos(a1)), (float) (cy + ri * Math.sin(a1)));
                        path.lineTo((float) (cx + ro * Math.cos(a1 + 0.06)), (float) (cy + ro * Math.sin(a1 + 0.06)));
                        path.lineTo((float) (cx + ro * Math.cos(a2 - 0.06)), (float) (cy + ro * Math.sin(a2 - 0.06)));
                        path.lineTo((float) (cx + ri * Math.cos(a2)), (float) (cy + ri * Math.sin(a2)));
                        path.lineTo((float) (cx + ri * Math.cos(a3)), (float) (cy + ri * Math.sin(a3)));
                    }
                    path.close(); c.drawPath(path, p); break;
                }
                case "eye": case "eyeoff": {
                    p.setStyle(Paint.Style.STROKE);
                    path.moveTo(cx - k, cy); path.quadTo(cx, cy - k * 1.1f, cx + k, cy); path.quadTo(cx, cy + k * 1.1f, cx - k, cy);
                    c.drawPath(path, p);
                    p.setStyle(Paint.Style.FILL); c.drawCircle(cx, cy, k * 0.28f, p);
                    if (kind.equals("eyeoff")) {
                        p.setStyle(Paint.Style.STROKE);
                        p.setColor(bg); p.setStrokeWidth(sw * 2.4f); c.drawLine(cx - k * 0.85f, cy - k * 0.85f, cx + k * 0.85f, cy + k * 0.85f, p);
                        p.setColor(fg); p.setStrokeWidth(sw); c.drawLine(cx - k * 0.85f, cy - k * 0.85f, cx + k * 0.85f, cy + k * 0.85f, p);
                    }
                    break;
                }
                case "menu":
                    p.setStyle(Paint.Style.STROKE);
                    c.drawLine(cx - k * 0.8f, cy - k * 0.25f, cx + k * 0.8f, cy - k * 0.25f, p); c.drawLine(cx - k * 0.8f, cy + k * 0.25f, cx + k * 0.8f, cy + k * 0.25f, p); break;
                case "close":
                    p.setStyle(Paint.Style.STROKE);
                    c.drawLine(cx - k * 0.7f, cy - k * 0.7f, cx + k * 0.7f, cy + k * 0.7f, p); c.drawLine(cx + k * 0.7f, cy - k * 0.7f, cx - k * 0.7f, cy + k * 0.7f, p); break;
                case "save":
                    p.setStyle(Paint.Style.STROKE);
                    c.drawRoundRect(new RectF(cx - k * 0.8f, cy - k * 0.8f, cx + k * 0.8f, cy + k * 0.8f), k * 0.15f, k * 0.15f, p);
                    c.drawRect(cx - k * 0.42f, cy - k * 0.8f, cx + k * 0.42f, cy - k * 0.3f, p);
                    c.drawRect(cx - k * 0.5f, cy + k * 0.15f, cx + k * 0.5f, cy + k * 0.8f, p); break;
            }
        }
    }

    int btnPx() { int s = Store.s.barSize; return Ui.dp(s == 0 ? 34 : s == 2 ? 50 : 42); }

    void showPanel() {
        if (wm == null) return;
        compact = Store.s.barLayout >= 2;
        buildBar();
        showTargets();
        Store.s.panel = true; Store.save();
        updatePanel(); changed();
    }

    static final String[] BAR_ALL = {"add", "swipe", "curve", "pinch", "minus", "rec", "save", "list", "gear", "eye", "menu"};
    static final String[] BAR_NAMES = {"＋ 터치 추가 (길게: 종류 고르기)", "스와이프 추가", "곡선 그리기", "핀치 확대·축소 추가", "－ 마지막 과녁 지우기", "● 녹화해서 과녁 만들기", "💾 저장 · 불러오기", "과녁 목록 편집", "⚙ 설정 열기", "👁 과녁 숨기기", "≡ 간단히 접기"};
    TextView pInfo; Ico pPause;
    final Handler tick = new Handler(Looper.getMainLooper());
    final Runnable ticker = new Runnable() { public void run() { updatePanel(); if (active()) tick.postDelayed(this, 500); } };
    boolean active() { return pointsOn || running() || rec != null; }

    void buildBar() {
        int px = -1, py = -1;
        if (panel != null) { px = plp.x; py = plp.y; removeView(panel); panel = null; }
        Ui.theme(this);
        Settings s = Store.s;
        boolean vertical = s.barLayout == 0 || s.barLayout == 2;
        boolean ring = s.barLook == 0;
        Context c = this;
        pInfo = null; pPause = null; pState = null;
        panel = new LinearLayout(c);
        panel.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        panel.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(Ui.dp(8));
        if (ring) { bg.setColor(Ui.BG); bg.setStroke(Ui.dp(1.5f), Ui.TEXT); }
        else bg.setColor((Ui.BG & 0x00FFFFFF) | 0xB4000000);
        panel.setBackground(bg);
        int pad = Ui.dp(3);
        panel.setPadding(pad, pad, pad, pad);
        int b = btnPx();
        pPlay = ico("play", ring);
        pEye = ico(targetsHidden ? "eyeoff" : "eye", ring);
        List<View> items = new ArrayList<>();
        if (active()) {
            // 실행 표시줄
            if (pointsOn) { pPause = ico(paused ? "play" : "pause", ring); items.add(pPause); tapDrag(pPause, this::togglePause, null); }
            Ico stop = ico("stop", ring); items.add(stop); tapDrag(stop, this::playPressed, null);
            pInfo = Ui.text(c, "", vertical ? 10 : 11, Ui.TEXT, true);
            pInfo.setGravity(Gravity.CENTER);
            pInfo.setPadding(Ui.dp(3), Ui.dp(2), Ui.dp(5), Ui.dp(2));
            items.add(pInfo);
            for (View v : items) {
                if (v == pInfo) panel.addView(v, new LinearLayout.LayoutParams(vertical ? Math.max(b, Ui.dp(52)) : -2, vertical ? -2 : b));
                else panel.addView(v, new LinearLayout.LayoutParams(b, b));
            }
            tapDrag(pInfo, null, null);
            finishBar(px, py, b);
            tick.removeCallbacks(ticker); tick.post(ticker);
            return;
        }
        items.add(pPlay);
        if (!compact) {
            if (vertical) { pState = Ui.text(c, "", 9, Ui.SUB, true); pState.setGravity(Gravity.CENTER); items.add(pState); }
            java.util.Set<String> want = new java.util.HashSet<>(java.util.Arrays.asList((s.barItems == null ? "" : s.barItems).split(",")));
            for (String id : BAR_ALL) {
                if (!want.contains(id)) continue;
                Ico ic;
                switch (id) {
                    case "add": ic = ico("plus", ring); tapDrag(ic, () -> addKind("tap"), this::openAddMenu); break;
                    case "swipe": ic = ico("swipe", ring); tapDrag(ic, () -> addKind("swipe"), null); break;
                    case "curve": ic = ico("curve", ring); tapDrag(ic, () -> addKind("curve"), null); break;
                    case "pinch": ic = ico("pinch", ring); tapDrag(ic, () -> addKind("pinchOut"), null); break;
                    case "minus": ic = ico("minus", ring); tapDrag(ic, this::removeLastTarget, null); break;
                    case "rec": ic = ico("rec", ring); tapDrag(ic, this::startRecordTargets, null); break;
                    case "save": ic = ico("save", ring); tapDrag(ic, this::openSaveDialog, null); break;
                    case "list": ic = ico("list", ring); tapDrag(ic, () -> openApp("targets"), null); break;
                    case "gear": ic = ico("gear", ring); tapDrag(ic, () -> openApp("points"), null); break;
                    case "eye": ic = pEye; tapDrag(ic, () -> { targetsHidden = !targetsHidden; pEye.set(targetsHidden ? "eyeoff" : "eye"); applyTargetVisibility(); }, null); break;
                    case "menu": ic = ico("menu", ring); tapDrag(ic, () -> { compact = true; buildBar(); toast("간단히 접었어요. ▶를 길게 누르면 다시 펼쳐져요"); }, null); break;
                    default: continue;
                }
                items.add(ic);
            }
        }
        Ico close = ico("close", ring);
        items.add(close);
        tapDrag(pPlay, this::playPressed, () -> { if (compact) { compact = false; buildBar(); } });
        tapDrag(close, this::closeBar, null);
        for (View v : items) {
            if (v == pState) panel.addView(v, new LinearLayout.LayoutParams(b, -2));
            else panel.addView(v, new LinearLayout.LayoutParams(b, b));
        }
        finishBar(px, py, b);
    }

    void finishBar(int px, int py, int b) {
        Settings s = Store.s;
        showExtra();
        panel.setAlpha(Math.max(0.2f, s.barAlpha / 100f));
        plp = overlayLp(-2, -2, true);
        plp.x = px >= 0 ? px : (s.panelX > 0 ? s.panelX : SW - b - Ui.dp(16));
        plp.y = py >= 0 ? py : (s.panelY > 0 ? s.panelY : SH / 3);
        wm.addView(panel, plp);
        updatePanel();
    }

    Ico ico(String k, boolean ring) { return new Ico(this, k, ring); }

    // 누르면 동작, 끌면 막대 이동, (길게 누르면 다른 동작)
    @SuppressLint("ClickableViewAccessibility")
    void tapDrag(View v, Runnable onTap, Runnable onLong) {
        final float[] st = new float[4];
        final boolean[] moved = {false}, longed = {false};
        final Handler lh = new Handler(Looper.getMainLooper());
        v.setOnTouchListener((vv, e) -> {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    st[0] = e.getRawX(); st[1] = e.getRawY(); st[2] = plp.x; st[3] = plp.y; moved[0] = false; longed[0] = false;
                    vv.setPressed(true); vv.invalidate();
                    if (onLong != null) lh.postDelayed(() -> { if (!moved[0]) { longed[0] = true; vv.setPressed(false); vv.invalidate(); onLong.run(); } }, 500);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - st[0], dy = e.getRawY() - st[1];
                    if (!moved[0] && Math.abs(dx) + Math.abs(dy) > Ui.dp(8)) { moved[0] = true; lh.removeCallbacksAndMessages(null); vv.setPressed(false); vv.invalidate(); }
                    if (moved[0] && panel != null) { plp.x = (int) (st[2] + dx); plp.y = (int) (st[3] + dy); try { wm.updateViewLayout(panel, plp); } catch (Exception ignored) { } }
                    return true;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    lh.removeCallbacksAndMessages(null);
                    vv.setPressed(false); vv.invalidate();
                    if (moved[0]) { snap(); Store.s.panelX = plp.x; Store.s.panelY = plp.y; Store.save(); }
                    else if (!longed[0] && e.getAction() == MotionEvent.ACTION_UP && onTap != null) onTap.run();
                    return true;
            }
            return false;
        });
    }

    void snap() {
        if (!Store.s.snapEdge || panel == null) return;
        int w = panel.getWidth();
        plp.x = plp.x + w / 2 < SW / 2 ? 0 : SW - w;
        try { wm.updateViewLayout(panel, plp); } catch (Exception ignored) { }
    }

    void playPressed() {
        if (rec != null) { stopRecord(); return; }
        if (running() || pointsOn) { stopAll(); return; }
        startPoints();
    }

    void hidePanel() { closeBar(); }

    // 따로 떠 있는 시작 버튼
    Ico extra; WindowManager.LayoutParams elp;
    void showExtra() {
        if (extra != null) { removeView(extra); extra = null; }
        if (!Store.s.extraStart || panel == null) return;
        Ui.theme(this);
        Ico e = new Ico(this, active() ? "stop" : "play", true);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL); g.setColor(Ui.BG); g.setStroke(Ui.dp(1.5f), Ui.TEXT);
        e.setBackground(g);
        int sz = btnPx() + Ui.dp(6);
        elp = overlayLp(sz, sz, true);
        elp.x = Store.s.extraX >= 0 ? Store.s.extraX : SW / 2 - sz / 2; elp.y = Store.s.extraY >= 0 ? Store.s.extraY : SH - sz * 3;
        final float[] st = new float[4]; final boolean[] mv = {false};
        e.setOnTouchListener((v, ev) -> {
            switch (ev.getAction()) {
                case MotionEvent.ACTION_DOWN: st[0] = ev.getRawX(); st[1] = ev.getRawY(); st[2] = elp.x; st[3] = elp.y; mv[0] = false; v.setPressed(true); v.invalidate(); return true;
                case MotionEvent.ACTION_MOVE:
                    if (!mv[0] && Math.hypot(ev.getRawX() - st[0], ev.getRawY() - st[1]) > Ui.dp(8)) mv[0] = true;
                    if (mv[0]) { elp.x = (int) (st[2] + ev.getRawX() - st[0]); elp.y = (int) (st[3] + ev.getRawY() - st[1]); try { wm.updateViewLayout(v, elp); } catch (Exception ignored) { } }
                    return true;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false); v.invalidate();
                    if (mv[0]) { Store.s.extraX = elp.x; Store.s.extraY = elp.y; Store.save(); }
                    else if (ev.getAction() == MotionEvent.ACTION_UP) playPressed();
                    return true;
            }
            return false;
        });
        e.setAlpha(Math.max(0.2f, Store.s.barAlpha / 100f));
        extra = e;
        wm.addView(e, elp);
    }

    void closeBar() {
        stopAll();
        if (extra != null) { removeView(extra); extra = null; }
        if (panel != null) { removeView(panel); panel = null; }
        removeTargets();
        closeEditor();
        Store.s.panel = false; Store.save();
        changed();
    }

    // 테마·모양이 바뀌면 다시 그리기
    void restyle() {
        if (panel == null) return;
        Ui.theme(this);
        compact = Store.s.barLayout >= 2;
        buildBar();
        showTargets();
    }

    void updatePanel() {
        if (panel == null) return;
        boolean on = running() || pointsOn;
        // 상태가 바뀌었으면 막대 다시 만들기
        if ((pInfo != null) != active()) { buildBar(); return; }
        if (pInfo != null) {
            boolean v = Store.s.barLayout == 0 || Store.s.barLayout == 2;
            String sep = v ? "\n" : " · ";
            String t;
            if (rec != null) t = "녹화" + sep + recActs.size() + "개";
            else if (pointsOn) {
                if (countdown > 0) t = countdown + "초" + sep + "뒤 시작";
                else {
                    long el = paused ? pausedAt - runStart - pausedTotal : System.currentTimeMillis() - runStart - pausedTotal;
                    t = pointIdx + "/" + pointTotal + sep + (pointCycle + 1) + (Store.s.stopMode == 1 ? "/" + Store.s.pRepeat : "") + "회" + (Store.s.showTimer ? sep + clock(el) : "") + (paused ? sep + "일시정지" : "");
                }
            } else { Runner r = runner; t = "고급" + sep + (r == null ? 0 : r.pass) + "회"; }
            pInfo.setText(t);
            if (pPause != null) pPause.set(paused ? "play" : "pause");
        }
        if (pInfo != null) { }
        else if (rec != null) { pPlay.set("stop"); if (pState != null) pState.setText("녹화 " + recActs.size()); }
        else {
            pPlay.set(on ? "stop" : "play");
            Runner r = runner;
            if (pState != null) {
                if (pointsOn) pState.setText(pointCycle + (Store.s.pRepeat > 0 ? "/" + Store.s.pRepeat : "") + "회");
                else if (r != null && r.alive) pState.setText("고급");
                else pState.setText(Store.cur.acts.size() + "개");
            }
        }
        boolean keep = Store.s.keepOn && (on || rec != null);
        int f = plp.flags;
        plp.flags = keep ? (f | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) : (f & ~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (f != plp.flags) try { wm.updateViewLayout(panel, plp); } catch (Exception ignored) { }
    }

    static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        return String.format(Locale.KOREA, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
    }

    void openApp() { openApp(null); }
    void openApp(String page) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        if (page != null) i.putExtra("page", page);
        startActivity(i);
    }

    void setPanelVisible(boolean v) {
        int vis = v ? View.VISIBLE : View.INVISIBLE;
        if (panel != null) panel.setVisibility(vis);
        if (extra != null) extra.setVisibility(vis);
        if (tEditor != null) tEditor.setVisibility(vis);
        for (TView t : tviews) t.setVisibility(v && !targetsHidden ? View.VISIBLE : View.INVISIBLE);
        if (lines != null) lines.setVisibility(v && !targetsHidden ? View.VISIBLE : View.INVISIBLE);
    }

    void removeAll() {
        if (panel != null) { removeView(panel); panel = null; }
        removeTargets(); closeEditor();
        removeView(picker); picker = null;
        removeView(cropper); cropper = null;
        removeView(recView); recView = null; rec = null;
        if (extra != null) { removeView(extra); extra = null; }
        if (curveView != null) { removeView(curveView); curveView = null; }
    }
    void removeView(View v) { if (v != null) try { wm.removeView(v); } catch (Exception ignored) { } }

    void barToTop() { if (panel != null) { try { wm.removeView(panel); wm.addView(panel, plp); } catch (Exception ignored) { } } }

    // ---------- 과녁 ----------
    static int ringPx() { int s = Store.s.targetSize; return Ui.dp(s == 0 ? 22 : s == 2 ? 40 : 30); }
    static int tickPx() { return Ui.dp(7); }
    static int tSize() { return ringPx() + tickPx() * 2; }

    void showTargets() {
        removeTargets();
        lines = new LinesView(this);
        llp = fullLp(false);
        wm.addView(lines, llp);
        for (Act a : Store.cur.acts) addTViews(a);
        renumber();
        applyTargetVisibility();
        barToTop();
    }

    void removeTargets() {
        for (TView t : tviews) removeView(t);
        tviews.clear();
        if (lines != null) { removeView(lines); lines = null; }
    }

    void addTView(Act a, boolean end) {
        TView t = new TView(this, a, end);
        int s = tSize();
        t.lp = overlayLp(s, s, !pointsOn);
        t.lp.x = (end ? a.x2 : a.x) - s / 2; t.lp.y = (end ? a.y2 : a.y) - s / 2;
        wm.addView(t, t.lp);
        tviews.add(t);
    }

    void renumber() {
        List<Act> acts = Store.cur.acts;
        for (TView t : tviews) { t.idx = acts.indexOf(t.a) + 1; t.invalidate(); }
        if (lines != null) lines.invalidate();
        updatePanel();
    }

    void applyTargetVisibility() {
        float al = Math.max(0.15f, Store.s.targetAlpha / 100f);
        for (TView t : tviews) t.setAlpha(al);
        if (lines != null) lines.setAlpha(al);
        for (TView t : tviews) t.setVisibility(targetsHidden ? View.INVISIBLE : View.VISIBLE);
        if (lines != null) lines.setVisibility(targetsHidden ? View.INVISIBLE : View.VISIBLE);
    }

    void setTargetsTouch(boolean touch) {
        for (TView t : tviews) {
            if (touch) t.lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE; else t.lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { wm.updateViewLayout(t, t.lp); } catch (Exception ignored) { }
        }
    }

    void addTarget(boolean swipe) { addKind(swipe ? "swipe" : "tap"); }

    void addKind(String kind) {
        if (pointsOn) { toast("실행 중에는 추가할 수 없어요"); return; }
        closeEditor();
        if (kind.equals("curve")) { startCurveDraw(); return; }
        if (targetsHidden) { targetsHidden = false; if (pEye != null) pEye.set("eye"); applyTargetVisibility(); }
        Act a = new Act();
        int n = Store.cur.acts.size();
        int off = (n % 6) * Ui.dp(22);
        a.x = SW / 2 - Ui.dp(50) + off; a.y = SH / 2 + off; a.count = 1; a.ms = 0; a.type = T.TAP;
        switch (kind) {
            case "double": a.mode = 1; break;
            case "long": a.mode = 2; a.hold = 1000; break;
            case "back": a.mode = 3; break;
            case "home": a.mode = 4; break;
            case "notif": a.mode = 5; break;
            case "app": a.mode = 6; break;
            case "swipe": a.type = T.SWIPE; a.y = SH * 62 / 100; a.x2 = a.x; a.y2 = SH * 40 / 100; break;
            case "pinchOut": case "pinchIn": a.type = T.PINCH; a.x = SW / 2; a.y = SH / 2; a.x2 = Ui.dp(130); a.mode = kind.equals("pinchIn") ? 1 : 0; break;
        }
        Store.cur.acts.add(a);
        addTViews(a);
        renumber();
        barToTop();
        Store.save(); changed();
        if (a.mode == 6 && T.TAP.equals(a.type)) { pickAppFor(a); return; }
        if (n == 0) toast("과녁을 끌어서 누를 곳에 놓으세요 · " + (Store.s.tapToEdit ? "누르면" : "길게 누르면") + " 하나씩 설정");
    }

    void addTViews(Act a) {
        addTView(a, false);
        if (T.SWIPE.equals(a.type) && a.mode != 1) addTView(a, true);
    }

    void pickAppFor(Act a) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        i.putExtra("pickApp", Store.cur.acts.indexOf(a));
        startActivity(i);
    }

    // ＋ 길게 누르기: 종류 고르기
    void openAddMenu() {
        closeEditor();
        Ui.theme(this);
        Context c = this;
        LinearLayout box = Ui.vbox(c);
        box.setBackground(Ui.roundStroke(Ui.BG, 14, Ui.TEXT));
        box.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(10));
        box.addView(Ui.text(c, "어떤 동작을 추가할까요?", 16, Ui.TEXT, true), Ui.lpm(-1, -2, 0, 0, 0, 6));
        String[][] it = {{"tap", "터치"}, {"double", "두 번 터치"}, {"long", "길게 누르기"}, {"swipe", "스와이프"}, {"curve", "곡선 그리기"},
                {"pinchOut", "핀치 확대"}, {"pinchIn", "핀치 축소"}, {"back", "뒤로 버튼"}, {"home", "홈 버튼"}, {"notif", "알림창 열기"}, {"app", "앱 실행"}};
        LinearLayout row = null;
        for (int i = 0; i < it.length; i++) {
            if (i % 2 == 0) { row = Ui.hbox(c); box.addView(row); }
            final String k = it[i][0];
            TextView b = Ui.btn(c, it[i][1], Ui.PANEL);
            b.setTextSize(13);
            b.setOnClickListener(v -> { closeEditor(); addKind(k); });
            row.addView(b, Ui.weight(1));
        }
        row.addView(new View(c), Ui.weight(1));
        TextView cancel = Ui.btn(c, "닫기", Ui.ACC);
        cancel.setOnClickListener(v -> closeEditor());
        box.addView(cancel, Ui.lpm(-1, -2, 3, 8, 3, 0));
        WindowManager.LayoutParams lp = overlayLp(Math.min(SW - Ui.dp(24), Ui.dp(330)), -2, true);
        lp.x = (SW - lp.width) / 2; lp.y = SH / 5;
        tEditor = box;
        wm.addView(box, lp);
    }

    // 곡선 그리기
    View curveView;
    void startCurveDraw() {
        if (curveView != null) return;
        View v = new View(this) {
            final List<int[]> pts = new ArrayList<>();
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            long t0, last;
            @Override protected void onDraw(Canvas c) {
                c.drawColor((Ui.BG & 0x00FFFFFF) | 0x33000000);
                int[] loc = new int[2]; getLocationOnScreen(loc);
                p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
                for (int pass = 0; pass < 2; pass++) {
                    p.setColor(pass == 0 ? (Ui.BG & 0x00FFFFFF) | 0xCC000000 : Ui.TEXT); p.setStrokeWidth(Ui.dp(pass == 0 ? 6 : 2.5f));
                    for (int i = 1; i < pts.size(); i++) c.drawLine(pts.get(i - 1)[0] - loc[0], pts.get(i - 1)[1] - loc[1], pts.get(i)[0] - loc[0], pts.get(i)[1] - loc[1], p);
                }
                String hint = "손가락으로 따라갈 길을 그리세요  (취소: 이 글자)";
                p.setStyle(Paint.Style.FILL); p.setTextSize(Ui.dp(14)); p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                float tw = p.measureText(hint), cx = getWidth() / 2f, top = Ui.dp(90);
                p.setColor(Ui.BG); c.drawRoundRect(new RectF(cx - tw / 2 - Ui.dp(14), top, cx + tw / 2 + Ui.dp(14), top + Ui.dp(40)), Ui.dp(10), Ui.dp(10), p);
                p.setColor(Ui.TEXT); c.drawText(hint, cx - tw / 2, top + Ui.dp(26), p);
            }
            @SuppressLint("ClickableViewAccessibility")
            @Override public boolean onTouchEvent(MotionEvent e) {
                int x = (int) e.getRawX(), y = (int) e.getRawY();
                long t = System.currentTimeMillis();
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        int[] loc = new int[2]; getLocationOnScreen(loc);
                        if (y - loc[1] > Ui.dp(90) && y - loc[1] < Ui.dp(130)) { removeView(this); curveView = null; setPanelVisible(true); return true; }
                        pts.clear(); pts.add(new int[]{x, y}); t0 = t; last = t; break;
                    case MotionEvent.ACTION_MOVE:
                        int[] l = pts.get(pts.size() - 1);
                        if (t - last >= 12 && Math.hypot(x - l[0], y - l[1]) >= Ui.dp(4)) { pts.add(new int[]{x, y}); last = t; invalidate(); }
                        break;
                    case MotionEvent.ACTION_UP:
                        pts.add(new int[]{x, y});
                        removeView(this); curveView = null; setPanelVisible(true);
                        if (pts.size() < 3) { toast("너무 짧아요. 다시 그려 주세요"); return true; }
                        Act a = new Act();
                        a.type = T.SWIPE; a.mode = 1; a.count = 1;
                        StringBuilder sb = new StringBuilder();
                        int n = pts.size(), step = Math.max(1, n / 80);
                        for (int i = 0; i < n; i += step) sb.append(pts.get(i)[0]).append(',').append(pts.get(i)[1]).append(';');
                        sb.append(x).append(',').append(y);
                        a.text = sb.toString();
                        a.x = pts.get(0)[0]; a.y = pts.get(0)[1]; a.x2 = x; a.y2 = y;
                        a.hold = (int) Math.max(150, Math.min(55000, t - t0));
                        Store.cur.acts.add(a);
                        addTViews(a); renumber(); barToTop(); Store.save(); changed();
                        toast("곡선을 만들었어요 (" + a.hold + "ms). 동그라미를 끌면 통째로 옮겨져요");
                        break;
                }
                return true;
            }
        };
        curveView = v;
        setPanelVisible(false);
        wm.addView(v, fullLp(true));
    }

    void removeLastTarget() {
        if (pointsOn) { toast("실행 중에는 지울 수 없어요"); return; }
        List<Act> acts = Store.cur.acts;
        if (acts.isEmpty()) { toast("지울 과녁이 없어요"); return; }
        removeTargetAct(acts.get(acts.size() - 1));
    }

    void removeTargetAct(Act a) {
        Store.cur.acts.remove(a);
        for (int i = tviews.size() - 1; i >= 0; i--) if (tviews.get(i).a == a) { removeView(tviews.get(i)); tviews.remove(i); }
        renumber(); Store.save(); changed();
    }

    void quickSave() {
        Macro cur = Store.cur;
        if (cur.acts.isEmpty()) { toast("저장할 과녁이 없어요"); return; }
        Macro target = cur.name == null || cur.name.isEmpty() ? null : Store.findSet(cur.name);
        if (target == null) {
            target = new Macro(); target.name = "설정 " + (Store.sets.size() + 1);
            Store.sets.add(target); cur.name = target.name;
        }
        target.acts = new ArrayList<>();
        for (Act a : cur.acts) target.acts.add(a.copy());
        Store.save(); changed();
        toast("「" + target.name + "」에 저장했어요");
    }

    // 다시 불러오기 (앱에서 설정값 불러올 때)
    void reloadTargets() { if (panel != null) showTargets(); updatePanel(); }

    class TView extends View {
        final Act a; final boolean end; int idx; WindowManager.LayoutParams lp;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Handler lh = new Handler(Looper.getMainLooper());
        float sx, sy; int ox, oy; boolean moved, longed;
        int ax, ay, ax2, ay2; String atext;
        TView(Context c, Act a, boolean end) { super(c); this.a = a; this.end = end; }
        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = ringPx() / 2f, t = tickPx();
            int fg = Ui.TEXT, halo = (Ui.BG & 0x00FFFFFF) | 0xCC000000;
            for (int pass = 0; pass < 2; pass++) {
                p.setStyle(Paint.Style.STROKE);
                p.setColor(pass == 0 ? halo : fg);
                p.setStrokeWidth(pass == 0 ? Ui.dp(3.6f) : Ui.dp(1.5f));
                p.setPathEffect(end && pass == 1 ? new android.graphics.DashPathEffect(new float[]{Ui.dp(3), Ui.dp(2.5f)}, 0) : null);
                int kind = T.TAP.equals(a.type) ? a.mode : 0;
                if (kind >= 3) c.drawRoundRect(new RectF(cx - r, cy - r, cx + r, cy + r), r * 0.35f, r * 0.35f, p);
                else c.drawCircle(cx, cy, r, p);
                if (kind == 1) c.drawCircle(cx, cy, r - Ui.dp(3.2f), p);
                if (kind == 2 && pass == 1) { p.setStrokeWidth(Ui.dp(3)); c.drawCircle(cx, cy, r, p); p.setStrokeWidth(Ui.dp(1.5f)); }
                p.setPathEffect(null);
                c.drawLine(cx, cy - r - t + Ui.dp(1), cx, cy - r + Ui.dp(3), p);
                c.drawLine(cx, cy + r - Ui.dp(3), cx, cy + r + t - Ui.dp(1), p);
                c.drawLine(cx - r - t + Ui.dp(1), cy, cx - r + Ui.dp(3), cy, p);
                c.drawLine(cx + r - Ui.dp(3), cy, cx + r + t - Ui.dp(1), cy, p);
            }
            String s = String.valueOf(idx);
            if (T.TAP.equals(a.type) && a.mode >= 3) s = a.mode == 3 ? "◀" : a.mode == 4 ? "⌂" : a.mode == 5 ? "▼" : "▣";
            p.setTextSize(r * (s.length() > 1 ? 0.95f : 1.2f));
            p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            float tw = p.measureText(s), ty = cy + p.getTextSize() * 0.36f;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Ui.dp(3)); p.setColor(halo); c.drawText(s, cx - tw / 2, ty, p);
            p.setStyle(Paint.Style.FILL); p.setColor(fg); c.drawText(s, cx - tw / 2, ty, p);
            if (T.PINCH.equals(a.type)) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Ui.dp(1.4f)); p.setColor(fg);
                float q = r * 0.95f, hh = r * 0.35f;
                boolean out = a.mode == 0;
                float tipA = out ? q : r * 0.4f;
                c.drawLine(cx + r * 0.4f, cy - r * 0.4f, cx + q, cy - q, p);
                c.drawLine(cx + tipA, cy - tipA, cx + tipA - (out ? hh : -hh), cy - tipA, p);
                c.drawLine(cx + tipA, cy - tipA, cx + tipA, cy - tipA + (out ? hh : -hh), p);
            }
            if (!end && a.multi) {
                p.setTextSize(Ui.dp(9)); String k = "+";
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Ui.dp(2.5f)); p.setColor(halo); c.drawText(k, cx - r - Ui.dp(2), cy - r * 0.45f, p);
                p.setStyle(Paint.Style.FILL); p.setColor(fg); c.drawText(k, cx - r - Ui.dp(2), cy - r * 0.45f, p);
            }
            if (!end && a.count > 1) {
                p.setTextSize(Ui.dp(9)); String k = "×" + a.count;
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Ui.dp(2.5f)); p.setColor(halo); c.drawText(k, cx + r * 0.55f, cy - r * 0.55f, p);
                p.setStyle(Paint.Style.FILL); p.setColor(fg); c.drawText(k, cx + r * 0.55f, cy - r * 0.55f, p);
            }
        }
        boolean curve() { return T.SWIPE.equals(a.type) && a.mode == 1 && a.text != null && a.text.contains(";"); }
        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    sx = e.getRawX(); sy = e.getRawY(); ox = lp.x; oy = lp.y; moved = false; longed = false;
                    ax = a.x; ay = a.y; ax2 = a.x2; ay2 = a.y2; atext = a.text;
                    if (!Store.s.tapToEdit) lh.postDelayed(() -> { if (!moved) { longed = true; openEditor(a); } }, 450);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!moved && Math.hypot(e.getRawX() - sx, e.getRawY() - sy) > Ui.dp(6)) { moved = true; lh.removeCallbacksAndMessages(null); }
                    if (moved && !longed) {
                        lp.x = (int) (ox + e.getRawX() - sx); lp.y = (int) (oy + e.getRawY() - sy);
                        try { wm.updateViewLayout(this, lp); } catch (Exception ignored) { }
                        int s = tSize();
                        if (end) { a.x2 = lp.x + s / 2; a.y2 = lp.y + s / 2; } else { a.x = lp.x + s / 2; a.y = lp.y + s / 2; }
                        if (curve()) { int dx = a.x - ax, dy = a.y - ay; a.x2 = ax2 + dx; a.y2 = ay2 + dy; a.text = Points.shift(atext, dx, dy); }
                        if (lines != null) lines.invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    lh.removeCallbacksAndMessages(null);
                    if (moved) {
                        int[] loc = new int[2]; getLocationOnScreen(loc);
                        int cx = loc[0] + getWidth() / 2, cy = loc[1] + getHeight() / 2;
                        if (end) { a.x2 = cx; a.y2 = cy; } else { a.x = cx; a.y = cy; }
                        if (curve()) { int dx = a.x - ax, dy = a.y - ay; a.x2 = ax2 + dx; a.y2 = ay2 + dy; a.text = Points.shift(atext, dx, dy); }
                        Store.save(); changed();
                        if (lines != null) lines.invalidate();
                    } else if (!longed && Store.s.tapToEdit && e.getAction() == MotionEvent.ACTION_UP) openEditor(a);
                    return true;
            }
            return false;
        }
    }

    // 스와이프 화살표
    class LinesView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        LinesView(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            int[] loc = new int[2]; getLocationOnScreen(loc);
            p.setStrokeCap(Paint.Cap.ROUND);
            int halo = (Ui.BG & 0x00FFFFFF) | 0xCC000000;
            for (Act a : Store.cur.acts) {
                if (T.PINCH.equals(a.type)) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setPathEffect(new android.graphics.DashPathEffect(new float[]{Ui.dp(4), Ui.dp(4)}, 0));
                    for (int pass = 0; pass < 2; pass++) { p.setColor(pass == 0 ? halo : Ui.TEXT); p.setStrokeWidth(pass == 0 ? Ui.dp(3.5f) : Ui.dp(1.3f)); c.drawCircle(a.x - loc[0], a.y - loc[1], a.x2, p); }
                    p.setPathEffect(null);
                    continue;
                }
                if (!T.SWIPE.equals(a.type)) continue;
                if (a.mode == 1 && a.text != null && a.text.contains(";")) {
                    int[][] pp = Runner.parsePath(a);
                    int n = pp[0].length;
                    for (int pass = 0; pass < 2; pass++) {
                        p.setColor(pass == 0 ? halo : Ui.TEXT); p.setStrokeWidth(pass == 0 ? Ui.dp(4) : Ui.dp(1.6f));
                        for (int i = 1; i < n; i++) c.drawLine(pp[0][i - 1] - loc[0], pp[1][i - 1] - loc[1], pp[0][i] - loc[0], pp[1][i] - loc[1], p);
                        if (n >= 2) {
                            float ex = pp[0][n - 1] - loc[0], ey = pp[1][n - 1] - loc[1];
                            int bi = Math.max(0, n - 4);
                            double ang = Math.atan2(ey - (pp[1][bi] - loc[1]), ex - (pp[0][bi] - loc[0]));
                            float hh = Ui.dp(9);
                            c.drawLine(ex, ey, (float) (ex - hh * Math.cos(ang - 0.5)), (float) (ey - hh * Math.sin(ang - 0.5)), p);
                            c.drawLine(ex, ey, (float) (ex - hh * Math.cos(ang + 0.5)), (float) (ey - hh * Math.sin(ang + 0.5)), p);
                        }
                    }
                    continue;
                }
                float x1 = a.x - loc[0], y1 = a.y - loc[1], x2 = a.x2 - loc[0], y2 = a.y2 - loc[1];
                double ang = Math.atan2(y2 - y1, x2 - x1), r = ringPx() / 2.0 + Ui.dp(2);
                if (Math.hypot(x2 - x1, y2 - y1) < r * 2) continue;
                float sx = (float) (x1 + Math.cos(ang) * r), sy = (float) (y1 + Math.sin(ang) * r);
                float ex = (float) (x2 - Math.cos(ang) * r), ey = (float) (y2 - Math.sin(ang) * r);
                float h = Ui.dp(9);
                for (int pass = 0; pass < 2; pass++) {
                    p.setColor(pass == 0 ? halo : Ui.TEXT);
                    p.setStrokeWidth(pass == 0 ? Ui.dp(4) : Ui.dp(1.6f));
                    c.drawLine(sx, sy, ex, ey, p);
                    c.drawLine(ex, ey, (float) (ex - h * Math.cos(ang - 0.5)), (float) (ey - h * Math.sin(ang - 0.5)), p);
                    c.drawLine(ex, ey, (float) (ex - h * Math.cos(ang + 0.5)), (float) (ey - h * Math.sin(ang + 0.5)), p);
                }
            }
        }
    }

    // ---------- 과녁 하나 설정 (길게 누르기) ----------
    void openEditor(Act a) {
        closeEditor();
        Ui.theme(this);
        Context c = this;
        Settings s = Store.s;
        boolean sw = T.SWIPE.equals(a.type);
        LinearLayout box = Ui.vbox(c);
        box.setBackground(Ui.roundStroke(Ui.BG, 14, Ui.TEXT));
        box.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(12));
        int idx = Store.cur.acts.indexOf(a) + 1;
        box.addView(Ui.text(c, idx + "번 " + (sw ? "스와이프" : "터치") + " 설정", 16, Ui.TEXT, true));
        box.addView(Ui.sub(c, "0 = 기본값 (앱의 「설정」 값)"));
        boolean pinch = T.PINCH.equals(a.type);
        if (!sw && !pinch) {
            String[] kinds = {"터치", "두 번", "길게", "뒤로", "홈", "알림창", "앱 실행"};
            LinearLayout k1 = Ui.hbox(c), k2 = Ui.hbox(c), k3 = Ui.hbox(c);
            for (int i = 0; i < kinds.length; i++) {
                final int k = i;
                TextView kb = Ui.btn(c, kinds[i], a.mode == i ? Ui.ACC : Ui.BG);
                kb.setTextSize(13);
                kb.setOnClickListener(v -> { a.mode = k; if (k == 2 && a.hold == 0) a.hold = 1000; Store.save(); renumber(); closeEditor(); if (k == 6) pickAppFor(a); else openEditor(a); });
                (i < 3 ? k1 : i < 6 ? k2 : k3).addView(kb, Ui.weight(1));
            }
            k3.addView(new View(c), Ui.weight(2));
            box.addView(Ui.text(c, "동작 종류", 13, Ui.SUB, false), Ui.lpm(-1, -2, 0, 8, 0, 2));
            box.addView(k1); box.addView(k2); box.addView(k3);
            if (a.mode == 6) {
                TextView ap = Ui.btn(c, a.pkg == null || a.pkg.isEmpty() ? "📱 앱 고르기" : "📱 " + (a.text == null || a.text.isEmpty() ? a.pkg : a.text) + "  (바꾸기)", Ui.PANEL);
                ap.setOnClickListener(v -> { closeEditor(); pickAppFor(a); });
                box.addView(ap, Ui.lpm(-1, -2, 0, 6, 0, 0));
            }
        }
        if (pinch) {
            box.addView(Ui.text(c, "방향", 13, Ui.SUB, false), Ui.lpm(-1, -2, 0, 8, 0, 2));
            LinearLayout pr = Ui.hbox(c);
            String[] pn = {"확대 (벌리기)", "축소 (오므리기)"};
            for (int i = 0; i < 2; i++) {
                final int k = i;
                TextView kb = Ui.btn(c, pn[i], a.mode == i ? Ui.ACC : Ui.BG); kb.setTextSize(13);
                kb.setOnClickListener(v -> { a.mode = k; Store.save(); renumber(); closeEditor(); openEditor(a); });
                pr.addView(kb, Ui.weight(1));
            }
            box.addView(pr);
            Ui.NumBox rad = Ui.num(c, a.x2, Ui.dp(40), Math.max(SW, SH), Ui.dp(10), 170);
            rad.onChange = () -> { a.x2 = rad.value; Store.save(); if (lines != null) lines.invalidate(); };
            box.addView(Ui.row(c, "손가락 벌리는 거리 px (점선 원)", rad));
        }
        if (sw && a.mode == 1) box.addView(Ui.sub(c, "곡선: 그린 길 그대로 따라가요. 동그라미를 끌면 통째로 옮겨져요."), Ui.lpm(-1, -2, 0, 6, 0, 0));
        boolean pos = sw || pinch || a.mode <= 2;
        Ui.NumBox hold = Ui.num(c, a.hold, 0, 59000, sw ? 50 : 10, 170);
        Ui.NumBox wait = Ui.num(c, a.wait, 0, 3600000, 50, 170);
        Ui.NumBox rnd2 = Ui.num(c, a.rand, 0, 600000, 10, 170);
        Ui.NumBox cnt = Ui.num(c, Math.max(1, a.count), 1, 10000, 1, 170);
        if (pos) box.addView(Ui.row(c, (sw ? "움직이는 시간" : pinch ? "핀치 시간" : "누르는 시간") + " ms (0 = 기본 " + (sw ? s.swipeMs : pinch ? 400 : a.mode == 2 ? 1000 : s.clickHold) + ")", hold));
        box.addView(Ui.row(c, "다음 동작까지 대기 ms (0 = 기본 " + s.clickInterval + ")", wait));
        box.addView(Ui.row(c, "대기 랜덤 추가 ms", rnd2));
        box.addView(Ui.row(c, "이 과녁 반복 횟수", cnt));
        if (idx > 1 && Points.positional(a)) {
            android.widget.Switch mt = Ui.sw(c, a.multi);
            mt.setOnCheckedChangeListener((v, b) -> { a.multi = b; Store.save(); renumber(); changed(); });
            LinearLayout mr = Ui.hbox(c);
            LinearLayout mtx = Ui.vbox(c);
            mtx.addView(Ui.text(c, "앞 과녁과 동시에 (여러 손가락)", 14, Ui.TEXT, true));
            mtx.addView(Ui.sub(c, (idx - 1) + "번과 같은 순간에 함께 눌러요"));
            mr.addView(mtx, new LinearLayout.LayoutParams(0, -2, 1)); mr.addView(mt);
            box.addView(mr, Ui.lpm(-1, -2, 0, 8, 0, 0));
        }
        LinearLayout btns = Ui.hbox(c);
        TextView del = Ui.btn(c, "삭제", Ui.PANEL), up = Ui.btn(c, "순서 ↑", Ui.PANEL), ok = Ui.btn(c, "닫기", Ui.ACC);
        btns.addView(del, Ui.weight(1)); btns.addView(up, Ui.weight(1)); btns.addView(ok, Ui.weight(1));
        box.addView(btns, Ui.lpm(-1, -2, 0, 10, 0, 0));
        Runnable commit = () -> { a.hold = hold.value; a.wait = wait.value; a.rand = rnd2.value; a.count = cnt.value; Store.save(); renumber(); changed(); };
        hold.onChange = commit; wait.onChange = commit; rnd2.onChange = commit; cnt.onChange = commit;
        ok.setOnClickListener(v -> closeEditor());
        del.setOnClickListener(v -> { closeEditor(); removeTargetAct(a); });
        up.setOnClickListener(v -> {
            List<Act> acts = Store.cur.acts; int i = acts.indexOf(a);
            if (i > 0) { acts.remove(i); acts.add(i - 1, a); Store.save(); renumber(); changed(); }
            closeEditor(); openEditor(a);
        });
        ScrollView sv = new ScrollView(c);
        sv.addView(box);
        WindowManager.LayoutParams lp = overlayLp(Math.min(SW - Ui.dp(24), Ui.dp(340)), -2, true);
        lp.x = (SW - lp.width) / 2; lp.y = SH / 6;
        box.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        if (box.getMeasuredHeight() > SH * 7 / 10) lp.height = SH * 7 / 10;
        tEditor = sv;
        wm.addView(sv, lp);
    }

    // ---------- 막대에서 저장 (이름 정하기) ----------
    void openSaveDialog() {
        closeEditor();
        Ui.theme(this);
        Context c = this;
        Macro cur = Store.cur;
        LinearLayout box = Ui.vbox(c);
        box.setBackground(Ui.roundStroke(Ui.BG, 14, Ui.TEXT));
        box.setPadding(Ui.dp(18), Ui.dp(16), Ui.dp(18), Ui.dp(12));
        box.addView(Ui.text(c, "설정 저장", 17, Ui.TEXT, true));
        box.addView(Ui.sub(c, cur.acts.isEmpty() ? "저장할 과녁이 없어요. 불러오기만 할 수 있어요." : "이름을 정해 주세요. 같은 이름이 있으면 덮어써요."));
        boolean loaded = cur.name != null && !cur.name.isEmpty() && Store.findSet(cur.name) != null;
        android.widget.EditText name = Ui.edit(c, loaded ? cur.name : "설정 " + (Store.sets.size() + 1), "이름");
        box.addView(name, Ui.lpm(-1, -2, 0, 10, 0, 6));
        LinearLayout btns = Ui.hbox(c);
        TextView cancel = Ui.btn(c, "취소", Ui.BG), save = Ui.btn(c, "저장", Ui.ACC);
        btns.addView(cancel, Ui.weight(1)); btns.addView(save, Ui.weight(1.4f));
        box.addView(btns);
        Runnable label = () -> save.setText(Store.findSet(name.getText().toString().trim()) != null ? "덮어쓰기" : "새로 저장");
        label.run();
        name.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence q, int x, int y, int z) { }
            public void onTextChanged(CharSequence q, int x, int y, int z) { }
            public void afterTextChanged(android.text.Editable q) { label.run(); }
        });
        cancel.setOnClickListener(v -> closeEditor());
        save.setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            if (n.isEmpty()) { toast("이름을 넣어 주세요"); return; }
            if (cur.acts.isEmpty()) { toast("저장할 과녁이 없어요"); return; }
            Macro t = Store.findSet(n);
            if (t == null) { t = new Macro(); t.name = n; Store.sets.add(t); }
            t.acts = new ArrayList<>();
            for (Act a : cur.acts) t.acts.add(a.copy());
            cur.name = n;
            Store.save(); changed();
            closeEditor();
            toast("「" + n + "」 저장했어요");
        });
        if (!Store.sets.isEmpty()) {
            box.addView(Ui.text(c, "저장된 설정 불러오기", 13, Ui.SUB, true), Ui.lpm(-1, -2, 0, 14, 0, 4));
            for (Macro m : new ArrayList<>(Store.sets)) {
                int tp = 0, sp = 0; for (Act a : m.acts) if (T.SWIPE.equals(a.type)) sp++; else tp++;
                TextView row = Ui.btn(c, (m.name.equals(cur.name) ? "● " : "") + m.name + "   ·  터치 " + tp + " / 스와이프 " + sp, Ui.PANEL);
                row.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
                row.setTextSize(13);
                row.setOnClickListener(v -> {
                    if (pointsOn) { toast("멈춘 뒤에 불러올 수 있어요"); return; }
                    Store.cur = m.copy(); Store.save();
                    closeEditor(); showTargets(); updatePanel(); changed();
                    toast("「" + m.name + "」 불러왔어요");
                });
                box.addView(row, Ui.lpm(-1, -2, 0, 2, 0, 2));
            }
        }
        ScrollView sv = new ScrollView(c);
        sv.addView(box);
        WindowManager.LayoutParams lp = overlayLp(Math.min(SW - Ui.dp(24), Ui.dp(340)), -2, true);
        lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;   // 키보드 쓰기
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE;
        lp.x = (SW - lp.width) / 2; lp.y = SH / 8;
        box.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        if (box.getMeasuredHeight() > SH * 6 / 10) lp.height = SH * 6 / 10;
        tEditor = sv;
        wm.addView(sv, lp);
        name.requestFocus();
        name.selectAll();
    }
    void closeEditor() { if (tEditor != null) { removeView(tEditor); tEditor = null; } }

    // ---------- 과녁 실행 ----------
    volatile boolean pointsOn, paused; volatile int pointCycle, pointIdx, pointTotal, countdown;
    volatile long runStart, pausedAt, pausedTotal;
    Thread pointTh;

    void togglePause() {
        if (!pointsOn) return;
        if (paused) { pausedTotal += System.currentTimeMillis() - pausedAt; paused = false; setTargetsTouch(false); }
        else { pausedAt = System.currentTimeMillis(); paused = true; }
        updatePanel();
    }

    boolean callActive() {
        try {
            int m = ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).getMode();
            return m == android.media.AudioManager.MODE_RINGTONE || m == android.media.AudioManager.MODE_IN_CALL || m == android.media.AudioManager.MODE_IN_COMMUNICATION;
        } catch (Exception e) { return false; }
    }

    // 일시정지·시간 제한·전화 오면 멈추기를 보면서 기다리기. false = 멈춤
    boolean nap(long ms) throws InterruptedException {
        Settings s = Store.s;
        long left = Math.max(0, ms);
        do {
            if (!pointsOn) return false;
            if (s.stopOnCall && callActive()) { toast("전화가 와서 멈췄어요"); return false; }
            if (paused) { Thread.sleep(80); continue; }
            if (s.stopMode == 2 && countdown == 0 && System.currentTimeMillis() - runStart - pausedTotal >= s.stopSec * 1000L) return false;
            long st = Math.min(left, 40);
            if (st > 0) Thread.sleep(st);
            left -= st;
        } while (left > 0 || paused);
        return pointsOn;
    }

    void startPoints() {
        List<Act> acts = new ArrayList<>(Store.cur.acts);
        if (acts.isEmpty()) { toast("＋를 눌러 누를 곳(과녁)을 먼저 추가하세요"); return; }
        stopMacro();
        closeEditor();
        Settings s0 = Store.s;
        pointsOn = true; paused = false; pointCycle = 0; pointIdx = 0; pointTotal = acts.size(); pausedTotal = 0;
        countdown = Math.max(0, s0.startDelay);
        runStart = System.currentTimeMillis();
        setTargetsTouch(false);
        buildBar(); changed();
        pointTh = new Thread(() -> {
            Settings s = Store.s;
            try {
                while (countdown > 0 && pointsOn) { main.post(this::updatePanel); Thread.sleep(1000); countdown--; }
                countdown = 0;
                runStart = System.currentTimeMillis(); pausedTotal = 0;
                main.post(this::updatePanel);
                int first = Math.max(0, Math.min(acts.size() - 1, s.startAt - 1));
                List<int[]> groups = Points.groups(acts);
                outer:
                while (pointsOn) {
                    for (int[] gr : groups) {
                        if (pointCycle == 0 && gr[1] < first) continue;
                        Act a = acts.get(gr[0]), last = acts.get(gr[1]);
                        pointIdx = gr[0] + 1;
                        int n = Math.max(1, a.count);
                        for (int k = 0; k < n; k++) {
                            if (!nap(0)) break outer;
                            if (gr[0] == gr[1]) doPoint(a, s); else doGroup(acts.subList(gr[0], gr[1] + 1), s);
                            long w = (last.wait > 0 ? last.wait : s.clickInterval) + (s.clickRand > 0 ? rnd.nextInt(s.clickRand + 1) : 0) + (last.rand > 0 ? rnd.nextInt(last.rand + 1) : 0);
                            if (!nap(Math.max(1, w))) break outer;
                        }
                    }
                    pointCycle++;
                    main.post(this::updatePanel);
                    if (s.stopMode == 1 && s.pRepeat > 0 && pointCycle >= s.pRepeat) break;
                    if (s.loopDelay > 0 && !nap(s.loopDelay)) break;
                }
            } catch (InterruptedException ignored) { }
            pointsOn = false; paused = false; countdown = 0;
            main.post(() -> { setTargetsTouch(true); buildBar(); changed(); });
        }, "points");
        pointTh.start();
    }

    void doPoint(Act a, Settings s) {
        if (T.TAP.equals(a.type)) {
            switch (a.mode) {
                case 3: performGlobalAction(GLOBAL_ACTION_BACK); return;
                case 4: performGlobalAction(GLOBAL_ACTION_HOME); return;
                case 5: performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS); return;
                case 6: if (a.pkg != null && !a.pkg.isEmpty()) launch(a.pkg); return;
            }
        }
        if (T.TAP.equals(a.type) && a.mode == 1) {
            int j = s.clickJitter, dx = j > 0 ? rnd.nextInt(j * 2 + 1) - j : 0, dy = j > 0 ? rnd.nextInt(j * 2 + 1) - j : 0;
            int h = Math.min(60, Points.holdOf(a, s, 0));
            tap(a.x + dx, a.y + dy, h);
            try { Thread.sleep(70); } catch (InterruptedException ignored) { }
            tap(a.x + dx, a.y + dy, h);
            return;
        }
        doGroup(java.util.Collections.singletonList(a), s);
    }

    // 여러 과녁을 한 번에 (여러 손가락)
    void doGroup(List<Act> list, Settings s) {
        GestureDescription.Builder b = new GestureDescription.Builder();
        int max = 0, count = 0, limit = GestureDescription.getMaxStrokeCount();
        long cap = GestureDescription.getMaxGestureDuration() - 100;
        for (Act a : list) {
            int j = s.clickJitter, dx = j > 0 ? rnd.nextInt(j * 2 + 1) - j : 0, dy = j > 0 ? rnd.nextInt(j * 2 + 1) - j : 0;
            int hr = s.holdRand > 0 ? rnd.nextInt(s.holdRand + 1) : 0;
            for (Points.Stroke st : Points.strokes(a, s, dx, dy, hr, Ui.D)) {
                if (count >= limit) break;
                Path p = new Path();
                p.moveTo(Math.max(0, st.xs[0]), Math.max(0, st.ys[0]));
                for (int i = 1; i < st.xs.length; i++) p.lineTo(Math.max(0, st.xs[i]), Math.max(0, st.ys[i]));
                if (st.xs.length == 1) p.lineTo(Math.max(0, st.xs[0]) + 0.5f, Math.max(0, st.ys[0]));
                long d = Math.max(1, Math.min(st.ms, cap));
                b.addStroke(new GestureDescription.StrokeDescription(p, 0, d));
                max = (int) Math.max(max, d); count++;
            }
        }
        if (count > 0) gesture(b.build(), max);
    }

    void stopPoints() { pointsOn = false; paused = false; if (pointTh != null) pointTh.interrupt(); }

    // ===================== 좌표 따기 =====================
    View picker;
    void pick(PickCb cb) {
        if (picker != null) return;
        closeEditor();
        PickView v = new PickView(this);
        v.cb = cb;
        picker = v;
        wm.addView(v, fullLp(true));
        setPanelVisible(false);
    }

    class PickView extends View {
        PickCb cb; float fx = -1, fy = -1;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        PickView(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            c.drawColor(0x22000000);
            p.setTextSize(Ui.dp(15)); p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            String hint = fx < 0 ? "원하는 위치를 누르세요  (취소: 이 글자 누르기)" : "손을 떼면 이 위치로 정해져요";
            float tw = p.measureText(hint);
            int[] loc = new int[2]; getLocationOnScreen(loc);
            float cx = getWidth() / 2f, top = Ui.dp(90);
            p.setColor((Ui.BG & 0x00FFFFFF) | 0xEE000000); c.drawRoundRect(new RectF(cx - tw / 2 - Ui.dp(16), top, cx + tw / 2 + Ui.dp(16), top + Ui.dp(44)), Ui.dp(12), Ui.dp(12), p);
            p.setColor(Ui.TEXT); c.drawText(hint, cx - tw / 2, top + Ui.dp(28), p);
            if (fx >= 0) {
                float x = fx - loc[0], y = fy - loc[1];
                p.setColor(Ui.TEXT); p.setStrokeWidth(Ui.dp(2));
                c.drawLine(x - Ui.dp(40), y, x - Ui.dp(8), y, p); c.drawLine(x + Ui.dp(8), y, x + Ui.dp(40), y, p);
                c.drawLine(x, y - Ui.dp(40), x, y - Ui.dp(8), p); c.drawLine(x, y + Ui.dp(8), x, y + Ui.dp(40), p);
                String s = (int) fx + ", " + (int) fy;
                p.setTextSize(Ui.dp(14));
                float w = p.measureText(s);
                float ty = y > Ui.dp(120) ? y - Ui.dp(56) : y + Ui.dp(48);
                p.setColor(0xEE000000); c.drawRoundRect(new RectF(x - w / 2 - Ui.dp(8), ty - Ui.dp(20), x + w / 2 + Ui.dp(8), ty + Ui.dp(8)), Ui.dp(6), Ui.dp(6), p);
                p.setColor(Color.WHITE); c.drawText(s, x - w / 2, ty, p);
            }
        }
        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            float rx = e.getRawX(), ry = e.getRawY();
            if (e.getAction() == MotionEvent.ACTION_DOWN && fx < 0) {
                int[] loc = new int[2]; getLocationOnScreen(loc);
                float yy = ry - loc[1];
                if (yy > Ui.dp(90) && yy < Ui.dp(134) && Math.abs(rx - loc[0] - getWidth() / 2f) < Ui.dp(180)) { finish(false); return true; }
            }
            fx = rx; fy = ry; invalidate();
            if (e.getAction() == MotionEvent.ACTION_UP) finish(true);
            return true;
        }
        void finish(boolean ok) {
            removeView(this); picker = null;
            if (!ok) { setPanelVisible(true); return; }
            final int x = Math.round(fx), y = Math.round(fy);
            new Thread(() -> {
                try { Thread.sleep(250); } catch (InterruptedException ignored) { }
                Shot s = shot();
                int col = s == null ? 0 : s.at(x, y);
                main.post(() -> { setPanelVisible(true); if (cb != null) cb.done(x, y, col); });
            }).start();
        }
    }

    // ===================== 영역 고르기 / 그림 자르기 =====================
    View cropper;
    void crop(boolean save, CropCb cb) {
        if (cropper != null) return;
        closeEditor();
        setPanelVisible(false);
        new Thread(() -> {
            try { Thread.sleep(450); } catch (InterruptedException ignored) { }
            Shot s = shot(true);
            main.post(() -> {
                if (s == null || s.bmp == null) { setPanelVisible(true); toast("화면을 못 찍었어요"); if (cb != null) cb.done(null, null); return; }
                CropView v = new CropView(this, s.bmp, save, cb);
                cropper = v;
                wm.addView(v, fullLp(true));
            });
        }).start();
    }

    class CropView extends FrameLayout {
        final Bitmap bmp; final boolean save; final CropCb cb;
        float ax, ay, bx, by; boolean has;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final LinearLayout bar;
        CropView(Context c, Bitmap b, boolean save, CropCb cb) {
            super(c);
            bmp = b; this.save = save; this.cb = cb;
            setWillNotDraw(false);
            bar = Ui.hbox(c);
            bar.setBackground(Ui.roundStroke(Ui.BG, 14, Ui.TEXT));
            bar.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
            TextView ok = Ui.btn(c, save ? "✔ 저장" : "✔ 이 영역", Ui.ACC);
            TextView again = Ui.btn(c, "다시", Ui.LINE);
            TextView no = Ui.btn(c, "✕ 취소", Ui.LINE);
            bar.addView(ok, Ui.lpm(-2, -2, 4, 0, 4, 0)); bar.addView(again, Ui.lpm(-2, -2, 4, 0, 4, 0)); bar.addView(no, Ui.lpm(-2, -2, 4, 0, 4, 0));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            lp.bottomMargin = Ui.dp(70);
            addView(bar, lp);
            bar.setVisibility(GONE);
            ok.setOnClickListener(v -> done(true));
            again.setOnClickListener(v -> { has = false; bar.setVisibility(GONE); invalidate(); });
            no.setOnClickListener(v -> done(false));
        }
        Rect sel() {
            return new Rect((int) Math.min(ax, bx), (int) Math.min(ay, by), (int) Math.max(ax, bx), (int) Math.max(ay, by));
        }
        @Override protected void onDraw(Canvas c) {
            int[] loc = new int[2]; getLocationOnScreen(loc);
            c.save(); c.translate(-loc[0], -loc[1]);
            c.drawBitmap(bmp, 0, 0, null);
            p.setColor(0x88000000);
            Rect r = sel();
            if (has || (ax != bx)) {
                c.save(); c.clipOutRect(r); c.drawRect(0, 0, bmp.getWidth(), bmp.getHeight(), p); c.restore();
                p.setColor(Ui.ACC); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Ui.dp(2)); c.drawRect(r, p); p.setStyle(Paint.Style.FILL);
                p.setColor(Color.WHITE); p.setTextSize(Ui.dp(13));
                c.drawText(r.width() + " × " + r.height(), r.left, Math.max(Ui.dp(14), r.top - Ui.dp(6)), p);
            } else c.drawRect(0, 0, bmp.getWidth(), bmp.getHeight(), p);
            c.restore();
            if (!has) {
                String hint = save ? "찾을 그림 부분을 손가락으로 드래그하세요" : "찾을 영역을 드래그하세요";
                p.setTextSize(Ui.dp(15)); p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                float tw = p.measureText(hint), cx = getWidth() / 2f, top = Ui.dp(90);
                p.setColor((Ui.BG & 0x00FFFFFF) | 0xEE000000); c.drawRoundRect(new RectF(cx - tw / 2 - Ui.dp(16), top, cx + tw / 2 + Ui.dp(16), top + Ui.dp(44)), Ui.dp(12), Ui.dp(12), p);
                p.setColor(Ui.TEXT); c.drawText(hint, cx - tw / 2, top + Ui.dp(28), p);
            }
        }
        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (has) return true;
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN: ax = bx = e.getRawX(); ay = by = e.getRawY(); break;
                case MotionEvent.ACTION_MOVE: bx = e.getRawX(); by = e.getRawY(); break;
                case MotionEvent.ACTION_UP:
                    bx = e.getRawX(); by = e.getRawY();
                    Rect r = sel();
                    if (r.width() > Ui.dp(6) && r.height() > Ui.dp(6)) { has = true; bar.setVisibility(VISIBLE); }
                    else { ax = bx; ay = by; }
                    break;
            }
            invalidate();
            return true;
        }
        void done(boolean ok) {
            removeView(this); cropper = null;
            setPanelVisible(true);
            String path = null; Rect r = null;
            if (ok) {
                r = sel();
                r.intersect(0, 0, bmp.getWidth(), bmp.getHeight());
                if (save && r.width() > 0 && r.height() > 0) {
                    try {
                        Bitmap part = Bitmap.createBitmap(bmp, r.left, r.top, r.width(), r.height());
                        File f = new File(Store.imageDir(), "img_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA).format(new Date()) + ".png");
                        try (FileOutputStream o = new FileOutputStream(f)) { part.compress(Bitmap.CompressFormat.PNG, 100, o); }
                        part.recycle();
                        path = f.getAbsolutePath();
                    } catch (Exception e) { toast("저장 실패"); }
                }
            }
            bmp.recycle();
            if (cb != null) cb.done(path, ok ? r : null);
        }
    }

    // ===================== 녹화 =====================
    View recView; WindowManager.LayoutParams rlp;
    Macro rec;
    final List<Act> recActs = new ArrayList<>();
    long lastUp;

    boolean recTargets;
    void startRecordTargets() {
        if (pointsOn) { toast("실행 중에는 녹화할 수 없어요"); return; }
        closeEditor();
        recTargets = true;
        for (TView t : tviews) t.setVisibility(View.INVISIBLE);
        if (lines != null) lines.setVisibility(View.INVISIBLE);
        startRecord(Store.cur);
        toast("녹화 시작! 평소처럼 터치·스와이프하세요. 끝내려면 막대의 ■");
    }

    void startRecord(Macro m) {
        if (m == null) { m = new Macro(); m.name = "녹화 " + (Store.macros.size() + 1); Store.macros.add(m); Store.s.selected = Store.macros.size() - 1; }
        stopMacro(); stopPoints();
        rec = m; recActs.clear(); lastUp = 0;
        RecView v = new RecView(this);
        recView = v;
        rlp = fullLp(true);
        wm.addView(v, rlp);
        // 막대를 녹화막 위로 (■로 끝내기)
        if (panel == null) showPanel(); else buildBar();
        barToTop();
        updatePanel();
        if (!recTargets) toast("녹화 시작! 평소처럼 터치하세요. 끝내려면 막대의 ■");
    }

    void stopRecord() {
        removeView(recView); recView = null;
        Macro m = rec; rec = null;
        if (recTargets) {
            recTargets = false;
            List<Act> t = Points.fromRecording(recActs);
            Store.cur.acts.addAll(t);
            Store.save();
            showTargets();
            toast("녹화 끝: 과녁 " + t.size() + "개 추가");
            recActs.clear();
            if (panel != null) buildBar(); changed();
            return;
        }
        if (m != null && !recActs.isEmpty()) { m.acts.addAll(recActs); Store.save(); }
        toast("녹화 끝: " + recActs.size() + "개 동작 추가");
        recActs.clear();
        if (panel != null) buildBar(); changed();
    }

    class RecView extends View {
        final List<int[]> pts = new ArrayList<>();
        long down, lastPt;
        float maxD;
        boolean busy;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        RecView(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            p.setColor((Ui.TEXT & 0x00FFFFFF) | 0x0A000000); c.drawRect(0, 0, getWidth(), getHeight(), p);
            p.setColor(Ui.TEXT); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Ui.dp(3));
            c.drawRect(Ui.dp(1), Ui.dp(1), getWidth() - Ui.dp(1), getHeight() - Ui.dp(1), p);
            p.setStyle(Paint.Style.FILL);
            if (pts.size() > 1) {
                int[] loc = new int[2]; getLocationOnScreen(loc);
                p.setColor((Ui.TEXT & 0x00FFFFFF) | 0x99000000); p.setStrokeWidth(Ui.dp(4));
                for (int i = 1; i < pts.size(); i++) c.drawLine(pts.get(i - 1)[0] - loc[0], pts.get(i - 1)[1] - loc[1], pts.get(i)[0] - loc[0], pts.get(i)[1] - loc[1], p);
            }
        }
        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (busy) return true;
            int x = (int) e.getRawX(), y = (int) e.getRawY();
            long t = System.currentTimeMillis();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pts.clear(); pts.add(new int[]{x, y}); down = t; lastPt = t; maxD = 0;
                    if (lastUp > 0) {
                        long gap = t - lastUp;
                        if (gap >= Store.s.recMin) { Act d = new Act(); d.type = T.DELAY; d.ms = (int) Math.min(gap, 3600000); recActs.add(d); }
                    }
                    break;
                case MotionEvent.ACTION_MOVE: {
                    int[] f = pts.get(0);
                    maxD = Math.max(maxD, (float) Math.hypot(x - f[0], y - f[1]));
                    int[] l = pts.get(pts.size() - 1);
                    if (t - lastPt >= 16 && Math.hypot(x - l[0], y - l[1]) >= Ui.dp(3)) { pts.add(new int[]{x, y}); lastPt = t; invalidate(); }
                    break;
                }
                case MotionEvent.ACTION_UP: {
                    pts.add(new int[]{x, y});
                    int dur = (int) Math.max(1, t - down);
                    Act a = new Act();
                    int[] f = pts.get(0);
                    if (maxD < Ui.dp(12)) {
                        if (dur < 450) { a.type = T.TAP; a.x = f[0]; a.y = f[1]; a.count = 1; }
                        else { a.type = T.LONG; a.x = f[0]; a.y = f[1]; a.ms = dur; }
                    } else {
                        a.type = T.SWIPE; a.x = f[0]; a.y = f[1]; a.x2 = x; a.y2 = y; a.ms = Math.max(60, dur);
                        StringBuilder sb = new StringBuilder();
                        int n = pts.size(), stepN = Math.max(1, n / 60);
                        for (int i = 0; i < n; i += stepN) sb.append(pts.get(i)[0]).append(',').append(pts.get(i)[1]).append(';');
                        sb.append(x).append(',').append(y);
                        a.text = sb.toString();
                    }
                    recActs.add(a);
                    updatePanel();
                    replay(a);
                    break;
                }
                case MotionEvent.ACTION_CANCEL: pts.clear(); break;
            }
            return true;
        }
        // 녹화한 터치를 진짜 앱에도 전달
        void replay(Act a) {
            busy = true;
            rlp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { wm.updateViewLayout(this, rlp); } catch (Exception ignored) { }
            GestureDescription g;
            int dur;
            if (T.SWIPE.equals(a.type)) { int[][] pp = Runner.parsePath(a); g = pathG(pp[0], pp[1], a.ms); dur = a.ms; }
            else { dur = T.LONG.equals(a.type) ? a.ms : 40; g = tapG(a.x, a.y, dur); }
            final View self = this;
            Runnable back = () -> {
                busy = false; pts.clear(); invalidate();
                lastUp = System.currentTimeMillis();
                if (recView != self) return;
                rlp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                try { wm.updateViewLayout(self, rlp); } catch (Exception ignored) { }
            };
            main.postDelayed(() -> {
                boolean ok = dispatchGesture(g, new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription d) { main.postDelayed(back, 60); }
                    @Override public void onCancelled(GestureDescription d) { main.postDelayed(back, 60); }
                }, main);
                if (!ok) back.run();
            }, 40);
        }
    }

    // ===================== 자동 시작 감시 =====================
    final HashMap<Macro, Long> lastTrig = new HashMap<>();
    void startWatcher() {
        Thread t = new Thread(() -> {
            int tick = 0;
            while (I == this) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                tick++;
                if (!Store.s.watch || running() || rec != null || pointsOn) continue;
                try {
                    String hm = new SimpleDateFormat("HH:mm", Locale.KOREA).format(new Date());
                    Shot shot = null;
                    for (Macro m : new ArrayList<>(Store.macros)) {
                        if (!m.enabled || m.trig == 0) continue;
                        Long lt = lastTrig.get(m);
                        long now = System.currentTimeMillis();
                        if (lt != null && now - lt < (m.trig == 1 ? 61000 : 3000)) continue;
                        boolean go = false;
                        if (m.trig == 1) go = hm.equals(m.trigTime == null ? "" : m.trigTime.trim());
                        else if (tick % 2 == 0) {
                            if (shot == null) shot = shot();
                            if (shot == null) continue;
                            if (m.trig == 2) go = Finder.near(shot.at(m.tx, m.ty), m.trgb, m.ttol);
                            else if (m.trig == 3) go = Finder.findImage(shot, Finder.load(m.tpath), new Rect(0, 0, shot.w, shot.h), m.tthr, 30) != null;
                        }
                        if (go) {
                            lastTrig.put(m, now);
                            main.post(() -> { toast("⏰ 자동 시작: " + m.name); startMacro(m); });
                            break;
                        }
                    }
                } catch (Throwable ignored) { }
            }
        }, "watch");
        t.setDaemon(true);
        t.start();
    }
}
