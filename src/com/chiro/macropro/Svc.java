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
import android.graphics.Point;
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
        Crash.install(this);
        I = this;
        Dbg.install(this);
        Ocr.reader = MlOcr::read;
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

    void changed() { main.post(this::syncAwake); Runnable r = onChange; if (r != null) main.post(r); }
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

    // 냥코대전쟁은 손가락을 1초에 30번만 살펴봄. 떼고 있는 시간이 그 사이(33ms)보다 짧으면 「계속 누르고 있음」으로 보고 0.2초에 한 번만 받아서,
    // 속도를 올릴수록 오히려 느려짐 (치로 영상 2026-12-28에서 잼). 그래서 냥코에서는 누르는 것도 떼는 것도 40ms쯤은 되게 함
    private volatile long upAt;
    private boolean slowEyes() { String p = fg; return p != null && p.startsWith("jp.co.ponos.battlecats"); }
    private void breathe() { long w = 36 - (android.os.SystemClock.uptimeMillis() - upAt); if (w > 0 && slowEyes()) try { Thread.sleep(w); } catch (InterruptedException ignored) { } }
    @Override public boolean tap(int x, int y, int hold) { breathe(); if (slowEyes()) hold = Math.max(40, hold); boolean ok = gesture(tapG(x, y, hold), hold); upAt = android.os.SystemClock.uptimeMillis(); if (ok) touches++; return ok; }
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

    // 지금 맨 앞 앱: 화면 바뀜 알림만 기다리면, 게임을 먼저 켜 둔 상태에선 계속 빈칸이라 「앱 기다리는 중」에서 멈춤 → 직접 확인
    private long fgAt;
    @Override public String fgPkg() {
        long now = System.currentTimeMillis();
        if (fg.isEmpty() || now - fgAt > 700) {
            fgAt = now;
            try {
                for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                    if (w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                    if (!w.isActive() && !w.isFocused()) continue;
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r != null && r.getPackageName() != null) {
                        String p = r.getPackageName().toString();
                        if (!p.equals(getPackageName())) fg = p;
                        break;
                    }
                }
            } catch (Throwable ignored) { }
        }
        return fg;
    }

    private volatile long lastStepUi;
    @Override public void step(Runner r, int idx) {
        long now = System.currentTimeMillis();
        if (now - lastStepUi < 150) return;
        lastStepUi = now;
        main.post(this::updatePanel);
    }

    @Override public void finished(Runner r) {
        lastPass = r.pass; lastMs = Math.max(0, r.endedAt - r.startedAt);
        main.post(() -> { if (runner == r) runner = null; if (panel != null) buildBar(); changed(); });
        int k = r.result();
        if (k == 2 || k == 3 || (k == 0 && Store.s.notifyEnd == 2)) {
            if (Store.s.notifyEnd <= 0) return;
            String head = k == 0 ? "끝까지 다 돌았어요" : k == 2 ? "조건 때문에 멈췄어요" : "문제가 생겨 멈췄어요";
            String d = r.resultText() == null ? "" : r.resultText().split("\n")[0];
            long el = Math.max(0, r.endedAt - r.startedAt);
            alertEnd("「" + r.m.name + "」 " + head, (d.isEmpty() ? "" : d + " · ") + RunLog.dur((int) Math.min(Integer.MAX_VALUE, el)) + " · " + r.pass + "회");
        }
    }

    // ===================== 멈추면 알림 =====================
    static final String CH_END = "end";
    private int notifId = 100;
    void alertEnd(String title, String text) {
        notifyUser(null, true);
        boolean sent = false;
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm.getNotificationChannel(CH_END) == null) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(CH_END, "매크로가 멈췄을 때", android.app.NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("매크로가 조건이나 문제로 멈추면 알려요");
                ch.enableVibration(true);
                ch.setVibrationPattern(new long[]{0, 300, 150, 300});
                nm.createNotificationChannel(ch);
            }
            if (nm.areNotificationsEnabled()) {
                Intent i = new Intent(this, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                i.putExtra("page", "history");
                android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this, 1, i, android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
                android.app.Notification n = new android.app.Notification.Builder(this, CH_END)
                        .setSmallIcon(R.drawable.ic_notif)
                        .setContentTitle(title).setContentText(text)
                        .setStyle(new android.app.Notification.BigTextStyle().bigText(text))
                        .setContentIntent(pi).setAutoCancel(true)
                        .setCategory(android.app.Notification.CATEGORY_STATUS)
                        .build();
                nm.notify(notifId++, n);
                sent = true;
            }
        } catch (Throwable ignored) { }
        if (!sent) toast(title + "\n" + text);
    }

    // ===================== 실행 중 화면 켜 두기 =====================
    // 도구 막대를 숨기거나 꺼 둬도 화면이 안 꺼지게, 보이지 않는 1픽셀 창에 「화면 켜 두기」를 걸어 둠
    private View awake;
    boolean awakeOn() { return awake != null; }
    void syncAwake() {
        boolean want = Store.s.keepOn && (running() || pointsOn || rec != null);
        if (want == (awake != null)) return;
        if (want) {
            View v = new View(this);
            v.setBackgroundColor(0x01000000);
            WindowManager.LayoutParams lp = overlayLp(1, 1, false);
            lp.flags |= WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
            try { wm.addView(v, lp); awake = v; } catch (Exception ignored) { }
        } else { removeView(awake); awake = null; }
    }

    volatile int touches;    // 이번 실행에서 누른 횟수
    @Override public boolean taps(List<int[]> pts) {
        breathe(); GestureDescription.Builder b = new GestureDescription.Builder(); int at = 0, n = 0; boolean slow = slowEyes();
        for (int[] q : pts) {
            if (n >= GestureDescription.getMaxStrokeCount()) break;
            Path p = new Path(); p.moveTo(Math.max(0, q[0]), Math.max(0, q[1]));
            b.addStroke(new GestureDescription.StrokeDescription(p, at, slow ? 40 : 34)); at += slow ? 80 : 40; n++;
        }
        if (n == 0) return false;
        boolean ok = gesture(b.build(), at); upAt = android.os.SystemClock.uptimeMillis(); if (ok) touches += n; return ok;
    }

    // ===================== 화면 캡처 =====================
    private long lastShot;
    @Override public Shot shot() { return shot(false); }

    // 이 앱의 막대·과녁이 찍히지 않게, 안드로이드 14 이상에서는 맨 앞 앱 창만 찍어서 화면 크기 그림에 붙이기
    static volatile String lastShotMode = "";
    Shot shotApp() {
        if (Build.VERSION.SDK_INT < 34) return null;
        android.view.accessibility.AccessibilityWindowInfo pick = null;
        long best = -1;
        try {
            for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                Rect b = new Rect(); w.getBoundsInScreen(b);
                long area = (long) b.width() * b.height() + (w.isActive() || w.isFocused() ? 1L << 40 : 0);
                if (area > best) { best = area; pick = w; }
            }
        } catch (Throwable t) { return null; }
        if (pick == null) return null;
        final Rect wb = new Rect(); pick.getBoundsInScreen(wb);
        Rect disp = wm.getMaximumWindowMetrics().getBounds();
        final int W = disp.width(), H = disp.height();
        CountDownLatch l = new CountDownLatch(1);
        final Shot[] out = {null};
        final int[] err = {0};
        try {
            takeScreenshotOfWindow(pick.getId(), exec, new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult r) {
                    try {
                        HardwareBuffer hb = r.getHardwareBuffer();
                        Bitmap hw = Bitmap.wrapHardwareBuffer(hb, r.getColorSpace());
                        Bitmap sw = hw.copy(Bitmap.Config.ARGB_8888, false);
                        hw.recycle(); hb.close();
                        int[] px = new int[W * H];
                        int x0 = Math.max(0, wb.left), y0 = Math.max(0, wb.top);
                        int cw = Math.min(sw.getWidth(), W - x0), ch = Math.min(sw.getHeight(), H - y0);
                        if (cw > 0 && ch > 0) sw.getPixels(px, y0 * W + x0, W, 0, 0, cw, ch);
                        sw.recycle();
                        if (l.getCount() > 0) out[0] = new Shot(W, H, px);
                    } catch (Throwable ignored) { }
                    l.countDown();
                }
                @Override public void onFailure(int code) { err[0] = code; l.countDown(); }
            });
        } catch (Throwable t) { return null; }
        try { l.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { return null; }
        lastShot = System.currentTimeMillis();
        lastShotMode = out[0] != null ? "window " + wb.toShortString() : "window fail " + err[0];
        l.countDown(); Shot s = out[0]; out[0] = null; return s;
    }

    synchronized Shot shot(boolean keep) {
        if (!keep && Store.s.appOnlyShot) {
            long wait = 360 - (System.currentTimeMillis() - lastShot);
            if (wait > 0) try { Thread.sleep(wait); } catch (InterruptedException e) { return null; }
            Shot s = shotApp();
            if (s != null) return s;
        }
        lastShotMode = "full";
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
                            Shot s = new Shot(sw); if (!keep) sw.recycle();
                            if (l.getCount() > 0) out[0] = s;
                        } catch (OutOfMemoryError e) { err[0] = 3; System.gc(); } catch (Throwable ignored) { }     // 메모리가 모자라면 비우고 다시
                        l.countDown();
                    }
                    @Override public void onFailure(int code) { err[0] = code; l.countDown(); }
                });
            } catch (Throwable t) { return null; }
            try { l.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { return null; }
            lastShot = System.currentTimeMillis();
            // 콜백은 안드로이드가 한참 뒤에야 놓아줌. 사진(한 장에 10MB)까지 같이 붙들려 메모리가 꽉 차지 않게 비워 둠
            l.countDown(); Shot s = out[0]; out[0] = null; if (s != null) return s;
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
        runner = r; lastRunner = r; lastAdv = true; touches = 0;
        r.start();
        // 막대가 꺼져 있어도 켜자마자 상태 카드가 보이게
        if (panel == null) showPanel(); else buildBar(); changed();
    }
    Runner lastRunner; boolean lastAdv;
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
        // 화면 크기를 숫자로 박으면 세로에서 시작해 가로로 돌렸을 때 반만 덮어서 빨간 테두리에 세로줄이 생김 → 늘 화면 가득
        WindowManager.LayoutParams lp = overlayLp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, touch);
        lp.x = 0; lp.y = 0;
        return lp;
    }

    LinearLayout panel; WindowManager.LayoutParams plp;
    Ico pPlay, pEye; TextView pState;
    View tEditor;
    LinesView lines; WindowManager.LayoutParams llp;
    final List<TView> tviews = new ArrayList<>();
    boolean targetsHidden;
    View bubble; // (예전 호환용, 안 씀)

    boolean barShown() { return panel != null; }

    // 머티리얼 아이콘 (흑백)
    static class Ico extends View {
        String kind; boolean ring; int fg, bg;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float scale = 0.74f;
        Ico(Context c, String kind, boolean ring) { super(c); this.kind = kind; this.ring = ring; fg = Ui.TEXT; bg = Ui.BG; setClickable(true); }
        void set(String k) { kind = k; invalidate(); }
        static int res(String k, boolean ring) {
            switch (k) {
                case "play": return ring ? R.drawable.ic_play_ring : R.drawable.ic_play;
                case "stop": return ring ? R.drawable.ic_stop_ring : R.drawable.ic_stop;
                case "pause": return ring ? R.drawable.ic_pause_ring : R.drawable.ic_pause;
                case "plus": return R.drawable.ic_target;
                case "minus": return ring ? R.drawable.ic_minus_ring : R.drawable.ic_minus;
                case "swipe": return R.drawable.ic_swipe;
                case "curve": return R.drawable.ic_curve;
                case "pinch": return R.drawable.ic_pinch;
                case "rec": return R.drawable.ic_rec;
                case "save": return R.drawable.ic_save;
                case "list": return R.drawable.ic_list;
                case "gear": return R.drawable.ic_gear;
                case "eye": return R.drawable.ic_eye;
                case "eyeoff": return R.drawable.ic_eyeoff;
                case "down": return R.drawable.ic_down;
                case "up": return R.drawable.ic_up;
                case "left": return R.drawable.ic_left;
                case "right": return R.drawable.ic_right;
                case "close": return R.drawable.ic_close;
                case "home": return R.drawable.ic_home;
                case "back": return R.drawable.ic_back;
                case "notif": return R.drawable.ic_notif;
                case "apps": return R.drawable.ic_apps;
                case "delete": return R.drawable.ic_delete;
                case "check": return R.drawable.ic_check;
                case "undo": return R.drawable.ic_undo;
                case "photo": return R.drawable.ic_photo;
                case "crop": return R.drawable.ic_crop;
                case "repeat": return R.drawable.ic_repeat;
                case "route": return R.drawable.ic_route;
                case "timer": return R.drawable.ic_timer;
            }
            return 0;
        }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (isPressed()) { p.setStyle(Paint.Style.FILL); p.setColor((fg & 0x00FFFFFF) | 0x26000000); c.drawCircle(w / 2, h / 2, Math.min(w, h) * 0.47f, p); }
            int id = res(kind, ring);
            if (id == 0) return;
            android.graphics.drawable.Drawable d = getContext().getDrawable(id);
            if (d == null) return;
            d = d.mutate();
            d.setTint(fg);
            int s = (int) (Math.min(w, h) * scale);
            int l = (int) ((w - s) / 2), t = (int) ((h - s) / 2);
            d.setBounds(l, t, l + s, t + s);
            d.draw(c);
        }
    }

    int btnPx() { int s = Store.s.barSize; return Ui.dp(s == 0 ? 34 : s == 2 ? 50 : 42); }

    int level; // 0 전체, 1 주요, 2 시작만

    void showPanel() {
        if (wm == null) return;
        Settings s = Store.s;
        if (s.barLayout >= 2) { s.barLevel = 2; s.barLayout -= 2; Store.save(); }
        level = Math.max(0, Math.min(2, s.barLevel));
        buildBar();
        showTargets();
        s.panel = true; Store.save();
        updatePanel(); changed();
    }

    static final String[] BAR_ALL = {"add", "swipe", "curve", "pinch", "minus", "rec", "save", "list", "gear", "eye"};
    static final String[] BAR_NAMES = {"◉ 과녁 추가 (길게: 종류 고르기)", "스와이프 추가", "곡선 그리기", "핀치 확대·축소 추가", "－ 마지막 과녁 지우기", "녹화해서 과녁 만들기", "저장 · 불러오기", "과녁 목록 편집", "설정 열기", "과녁 숨기기 / 보이기"};
    TextView pInfo; Ico pPause;
    TextView rLoop, rStep, rTime, rTouch;   // 실행 중 상태 카드
    final Handler tick = new Handler(Looper.getMainLooper());
    final Runnable ticker = new Runnable() { public void run() { updatePanel(); if (active()) tick.postDelayed(this, 500); } };
    boolean active() { return pointsOn || running() || rec != null; }
    boolean vertical() { return Store.s.barLayout % 2 == 0; }

    void setLevel(int l) {
        l = Math.max(0, Math.min(2, l));
        if (l == level) return;
        level = l;
        buildBar();
        if (l == 2) toast("시작 버튼만 남겼어요. ▶를 길게 누르면 다시 펼쳐져요");
    }

    void buildBar() {
        int px = -1, py = -1, ow = 0, oh = 0;
        if (panel != null) { px = plp.x; py = plp.y; ow = panel.getWidth(); oh = panel.getHeight(); removeView(panel); panel = null; }
        Ui.theme(this);
        Settings s = Store.s;
        boolean vertical = vertical();
        boolean ring = s.barLook == 0;
        Context c = this;
        pInfo = null; pPause = null; pState = null; rLoop = rStep = rTime = rTouch = null;
        panel = new LinearLayout(c);
        panel.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        panel.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(Ui.dp(10));
        if (ring) { bg.setColor(Ui.BG); bg.setStroke(Ui.dp(1.5f), Ui.TEXT); }
        else bg.setColor((Ui.BG & 0x00FFFFFF) | 0xB4000000);
        panel.setBackground(bg);
        int pad = Ui.dp(3);
        panel.setPadding(pad, pad, pad, pad);
        int b = btnPx();
        pPlay = ico("play", ring);
        pEye = ico(targetsHidden ? "eyeoff" : "eye", ring);
        List<View> items = new ArrayList<>();
        if (pointsOn || running()) {
            // 실행 중(과녁·고급 매크로): 끄기 스위치 | 일시정지 | 반복 횟수 · 진행 · 터치 수 / 걸린 시간
            panel.setOrientation(LinearLayout.HORIZONTAL);
            panel.setPadding(Ui.dp(6), Ui.dp(4), Ui.dp(10), Ui.dp(4));
            Tog stop = new Tog(c, true); quickStop(stop);
            if (pointsOn) { pPause = ico(paused ? "play" : "pause", ring); tapDrag(pPause, this::togglePause, null); }
            int bb = Math.max(b, Ui.dp(40));
            panel.addView(stop, new LinearLayout.LayoutParams(Ui.dp(52), bb));
            panel.addView(runDivider(), new LinearLayout.LayoutParams(Ui.dp(1), bb * 6 / 10));
            if (pPause != null) {
                panel.addView(pPause, new LinearLayout.LayoutParams(bb, bb));
                panel.addView(runDivider(), new LinearLayout.LayoutParams(Ui.dp(1), bb * 6 / 10));
            }
            LinearLayout info = Ui.vbox(c);
            info.setPadding(Ui.dp(8), 0, 0, 0);
            LinearLayout top = Ui.hbox(c);
            top.setGravity(Gravity.CENTER_VERTICAL);
            Ico ir = ico("repeat", false); ir.setClickable(false);
            top.addView(ir, Ui.lp(Ui.dp(18), Ui.dp(18)));
            rLoop = Ui.text(c, "1", 13, Ui.TEXT, true);
            top.addView(rLoop, Ui.lpm(-2, -2, 3, 0, 8, 0));
            View sep = runDivider();
            top.addView(sep, new LinearLayout.LayoutParams(Ui.dp(1), Ui.dp(14)));
            Ico is = ico("route", false); is.setClickable(false);
            LinearLayout.LayoutParams isl = Ui.lpm(0, 0, 8, 0, 0, 0); isl.width = Ui.dp(18); isl.height = Ui.dp(18);
            top.addView(is, isl);
            rStep = Ui.text(c, "0 / 0", 13, Ui.TEXT, true);
            top.addView(rStep, Ui.lpm(-2, -2, 3, 0, 0, 0));
            rTouch = Ui.text(c, "터치 0", 13, Ui.TEXT, true); top.addView(rTouch, Ui.lpm(-2, -2, 10, 0, 0, 0));
            info.addView(top, new LinearLayout.LayoutParams(-2, -2));
            rTime = Ui.text(c, "00:00:00", 22, Ui.TEXT, true);
            rTime.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD));
            rTime.setIncludeFontPadding(false);
            info.addView(rTime, Ui.lpm(-2, -2, 0, 2, 0, 0));
            panel.addView(info, new LinearLayout.LayoutParams(-2, -2));
            tapDrag(info, null, null);
            finishBar(px, py, ow, oh);
            tick.removeCallbacks(ticker); tick.post(ticker);
            return;
        }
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
            finishBar(px, py, ow, oh);
            tick.removeCallbacks(ticker); tick.post(ticker);
            return;
        }
        // 켜기 스위치 + 횟수·시간은 켜기 전부터 늘 보임 (끈 뒤에는 방금 한 기록)
        Tog tog = new Tog(c, false); items.add(tog);
        pState = Ui.text(c, "", 10, Ui.SUB, true); pState.setGravity(Gravity.CENTER); items.add(pState);
        tapDrag(pState, null, null);
        tapDrag(tog, this::playPressed, () -> { if (level > 0) { setLevel(0); } });
        if (level < 2) {
            List<String> ids = new ArrayList<>();
            if (level == 0) {
                java.util.Set<String> want = new java.util.HashSet<>(java.util.Arrays.asList((s.barItems == null ? "" : s.barItems).split(",")));
                for (String id : BAR_ALL) if (want.contains(id)) ids.add(id);
            } else { ids.add("add"); ids.add("eye"); }
            for (String id : ids) {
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
                    default: continue;
                }
                items.add(ic);
            }
            Ico fold = ico(vertical ? "down" : "left", ring);
            tapDrag(fold, () -> setLevel(level + 1), () -> setLevel(2));
            items.add(fold);
            Ico close = ico("close", ring);
            tapDrag(close, this::closeBar, null);
            items.add(close);
        }
        // 가로 화면 등에서 막대가 화면보다 길면 단추를 줄여서 다 보이게
        {
            int limit = (vertical ? SH : SW) - Ui.dp(24);
            int need = items.size() * b + Ui.dp(24);
            if (need > limit) b = Math.max(Ui.dp(26), (limit - Ui.dp(24)) / Math.max(1, items.size()));
        }
        for (View v : items) {
            if (v == pState) panel.addView(v, new LinearLayout.LayoutParams(Math.max(b, Ui.dp(56)), -2));
            else if (v instanceof Tog) panel.addView(v, new LinearLayout.LayoutParams(Math.max(b, Ui.dp(52)), Math.max(Ui.dp(32), b)));
            else panel.addView(v, new LinearLayout.LayoutParams(b, b));
        }
        finishBar(px, py, ow, oh);
    }

    int lastPass; long lastMs;          // 방금 끝난 실행의 횟수·시간
    // 빠르게 누르는 중에는 떼는 신호가 끊길 수 있어서, 끄기는 닿는 순간 바로
    @SuppressLint("ClickableViewAccessibility")
    void quickStop(View v) { v.setOnTouchListener((q, e) -> { if (e.getAction() == MotionEvent.ACTION_DOWN) stopAll(); return true; }); }
    // 켜짐/꺼짐 스위치
    static class Tog extends View {
        final boolean on; final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Tog(Context c, boolean on) { super(c); this.on = on; setContentDescription(on ? "끄기" : "켜기"); }
        @Override protected void onDraw(Canvas c) {
            float h = Ui.dp(24), w = Ui.dp(44), x = (getWidth() - w) / 2f, y = (getHeight() - h) / 2f; RectF r = new RectF(x, y, x + w, y + h);
            p.setStyle(Paint.Style.FILL); p.setColor(on ? Ui.TEXT : Ui.PANEL); c.drawRoundRect(r, h / 2, h / 2, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Ui.dp(2)); p.setColor(Ui.TEXT); r.inset(Ui.dp(1), Ui.dp(1)); c.drawRoundRect(r, h / 2, h / 2, p);
            p.setStyle(Paint.Style.FILL); p.setColor(on ? Ui.BG : Ui.TEXT); c.drawCircle(on ? x + w - h / 2 : x + h / 2, y + h / 2, Ui.dp(7), p);
        }
    }

    View runDivider() {
        View v = new View(this);
        v.setBackgroundColor(Ui.LINE);
        return v;
    }

    void finishBar(int px, int py, int ow, int oh) {
        Settings s = Store.s;
        showExtra();
        panel.setAlpha(Math.max(0.2f, s.barAlpha / 100f));
        plp = overlayLp(-2, -2, true);
        plp.x = px >= 0 ? px : (s.panelX > 0 ? s.panelX : SW - btnPx() - Ui.dp(16));
        plp.y = py >= 0 ? py : (s.panelY > 0 ? s.panelY : SH / 3);
        wm.addView(panel, plp);
        final int fpx = px, fow = ow, foh = oh;
        // 크기가 바뀌어도 화면 안에 두기 (오른쪽·아래에 붙어 있었으면 그쪽 끝을 유지)
        panel.post(() -> {
            if (panel == null) return;
            int w = panel.getWidth(), h = panel.getHeight();
            if (w == 0 || h == 0) { panel.measure(0, 0); w = panel.getMeasuredWidth(); h = panel.getMeasuredHeight(); }   // 아직 안 그려졌으면 직접 재기
            if (fpx >= 0 && fow > 0) {
                if (fpx + fow / 2 > SW / 2) plp.x = fpx + fow - w;
                if (plp.y + foh / 2 > SH / 2 && !vertical() && foh > 0) plp.y = plp.y + foh - h;
            }
            plp.x = Math.max(0, Math.min(SW - w, plp.x)); plp.y = Math.max(0, Math.min(SH - h, plp.y));
            try { wm.updateViewLayout(panel, plp); } catch (Exception ignored) { }   // 계산한 자리로 꼭 옮기기 (안 옮기면 카드가 화면 밖으로 잘림)
            Store.s.panelX = plp.x; Store.s.panelY = plp.y;
        });
        // 숫자가 길어져 카드가 넓어져도 화면 안에
        final View me = panel;
        panel.addOnLayoutChangeListener((v, l, t, rr, b, ol, ot, or, ob) -> { if (ol != or && rr - l > or - ol) v.post(() -> { if (panel == me) clampBar(); }); });
        updatePanel();
    }

    // 막대가 화면 밖으로 안 나가게
    void clampBar() {
        if (panel == null) return;
        int w = Math.max(1, panel.getWidth()), h = Math.max(1, panel.getHeight());
        int nx = Math.max(0, Math.min(SW - w, plp.x)), ny = Math.max(0, Math.min(SH - h, plp.y));
        if (nx != plp.x || ny != plp.y) { plp.x = nx; plp.y = ny; try { wm.updateViewLayout(panel, plp); } catch (Exception ignored) { } }
        Store.s.panelX = plp.x; Store.s.panelY = plp.y;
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
                    if (moved[0] && panel != null) {
                        int w = panel.getWidth(), h = panel.getHeight();
                        plp.x = Math.max(0, Math.min(SW - w, (int) (st[2] + dx)));
                        plp.y = Math.max(0, Math.min(SH - h, (int) (st[3] + dy)));
                        try { wm.updateViewLayout(panel, plp); } catch (Exception ignored) { }
                    }
                    return true;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    lh.removeCallbacksAndMessages(null);
                    vv.setPressed(false); vv.invalidate();
                    if (moved[0]) { snap(); clampBar(); Store.save(); }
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
        // 방금 고급 매크로를 썼거나 과녁이 없으면, 스위치로 그 고급 매크로를 켬
        Macro adv = lastRunner != null && Store.macros.contains(lastRunner.m) ? lastRunner.m : Store.cur.acts.isEmpty() ? Store.selected() : null;
        if (adv != null && !adv.acts.isEmpty() && (lastAdv || Store.cur.acts.isEmpty())) { startMacro(adv); return; }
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
        elp.x = Math.max(0, Math.min(SW - sz, elp.x)); elp.y = Math.max(0, Math.min(SH - sz, elp.y));
        final float[] st = new float[4]; final boolean[] mv = {false};
        e.setOnTouchListener((v, ev) -> {
            switch (ev.getAction()) {
                case MotionEvent.ACTION_DOWN: st[0] = ev.getRawX(); st[1] = ev.getRawY(); st[2] = elp.x; st[3] = elp.y; mv[0] = false; v.setPressed(true); v.invalidate(); return true;
                case MotionEvent.ACTION_MOVE:
                    if (!mv[0] && Math.hypot(ev.getRawX() - st[0], ev.getRawY() - st[1]) > Ui.dp(8)) mv[0] = true;
                    if (mv[0]) { elp.x = Math.max(0, Math.min(SW - sz, (int) (st[2] + ev.getRawX() - st[0]))); elp.y = Math.max(0, Math.min(SH - sz, (int) (st[3] + ev.getRawY() - st[1]))); try { wm.updateViewLayout(v, elp); } catch (Exception ignored) { } }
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
        level = Math.max(0, Math.min(2, Store.s.barLevel));
        buildBar();
        showTargets();
    }

    void updatePanel() {
        if (panel == null) return;
        boolean on = running() || pointsOn;
        // 상태가 바뀌었으면 막대 다시 만들기
        boolean shownRun = pInfo != null || rTime != null;
        if (shownRun != active() || (rTime != null) != (pointsOn || running())) { buildBar(); return; }
        if (rTouch != null) rTouch.setText("터치 " + String.format(Locale.KOREA, "%,d", touches));
        if (rTime != null && !pointsOn) {
            Runner q = lastRunner;
            if (q != null) {
                rLoop.setText(q.pass + (q.m.repeat > 0 ? "/" + q.m.repeat : ""));
                rStep.setText(q.line + "번 줄 / " + q.m.acts.size());
                rTime.setText(clock(q.startedAt > 0 ? System.currentTimeMillis() - q.startedAt : 0));
            }
        } else if (rTime != null) {
            long el = paused ? pausedAt - runStart - pausedTotal : System.currentTimeMillis() - runStart - pausedTotal;
            rLoop.setText((pointCycle + 1) + (Store.s.stopMode == 1 ? "/" + Store.s.pRepeat : ""));
            rStep.setText(pointIdx + " / " + pointTotal);
            rTime.setText(countdown > 0 ? countdown + "초 뒤" : clock(el));
            rTime.setAlpha(paused ? 0.5f : 1f);
            if (pPause != null) pPause.set(paused ? "play" : "pause");
        }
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
            } else { Runner r = runner; t = "고급" + sep + (r == null ? 0 : r.pass) + "회" + (r != null && r.line > 0 ? sep + r.line + "번 줄" + (r.seeking ? " 찾는 중" : "") : ""); }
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
                else if (r != null && r.alive) pState.setText(r.line > 0 ? r.line + "번" + (r.seeking ? "🔍" : "") : "고급");
                else pState.setText((lastAdv || Store.cur.acts.isEmpty() && !Store.macros.isEmpty() ? "꺼짐·고급\n" : "꺼짐\n") + lastPass + "회\n" + clock(lastMs));
            }
        }
        boolean keep = Store.s.keepOn && (on || rec != null);
        int f = plp.flags;
        plp.flags = keep ? (f | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) : (f & ~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (f != plp.flags) try { wm.updateViewLayout(panel, plp); } catch (Exception ignored) { }
        syncAwake();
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
        removeView(camBar); camBar = null;
        removeView(testBar); removeView(testView); removeView(testCard); testBar = testView = testCard = null;
        removeView(awake); awake = null;
        removeView(recView); recView = null; rec = null;
        recRemoveTools();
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
            case "app": pickNewApp(a); return;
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

    // 앱 실행 과녁: 앱을 먼저 고르고, 고른 경우에만 추가
    Act pendingApp;
    void pickNewApp(Act a) {
        a.mode = 6;
        pendingApp = a;
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        i.putExtra("newApp", true);
        startActivity(i);
    }
    void newAppChosen(String pkg, String label) {
        Act a = pendingApp; pendingApp = null;
        if (a == null || pkg == null) return;
        a.pkg = pkg; a.text = label;
        Store.cur.acts.add(a);
        addTViews(a);
        renumber(); barToTop();
        Store.save(); changed();
        toast("「" + label + "」 실행 과녁을 추가했어요");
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
        box.setBackground(Ui.roundStroke(Ui.BG, 16, Ui.TEXT));
        box.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(12), Ui.dp(10));
        box.addView(Ui.text(c, "어떤 과녁을 추가할까요?", 16, Ui.TEXT, true), Ui.lpm(-1, -2, 4, 0, 0, 2));
        String[][][] groups = {
                {{"누르기"}, {"tap", "plus", "터치"}, {"double", "plus", "두 번 터치"}, {"long", "plus", "길게 누르기"}},
                {{"움직이기"}, {"swipe", "swipe", "스와이프"}, {"curve", "curve", "곡선 그리기"}, {"pinchOut", "pinch", "핀치 확대"}, {"pinchIn", "pinch", "핀치 축소"}},
                {{"버튼 · 앱"}, {"back", "back", "뒤로"}, {"home", "home", "홈"}, {"notif", "notif", "알림창"}, {"app", "apps", "앱 실행"}}};
        for (String[][] g : groups) {
            box.addView(Ui.text(c, g[0][0], 12, Ui.SUB, true), Ui.lpm(-1, -2, 4, 10, 0, 2));
            LinearLayout row = null;
            int cols = 2;
            for (int i = 1; i < g.length; i++) {
                if ((i - 1) % cols == 0) { row = Ui.hbox(c); box.addView(row, Ui.lp(-1, -2)); }
                final String k = g[i][0];
                LinearLayout b = Ui.hbox(c);
                b.setBackground(Ui.roundStroke(Ui.PANEL, 12, Ui.LINE));
                b.setPadding(Ui.dp(8), Ui.dp(7), Ui.dp(8), Ui.dp(7));
                Ico ic = new Ico(c, g[i][1], false); ic.setClickable(false);
                b.addView(ic, Ui.lp(Ui.dp(24), Ui.dp(24)));
                TextView tv = Ui.text(c, g[i][2], 13, Ui.TEXT, true);
                tv.setSingleLine(true);
                b.addView(tv, Ui.lpm(-2, -2, 6, 0, 0, 0));
                b.setClickable(true);
                b.setOnClickListener(v -> { closeEditor(); addKind(k); });
                row.addView(b, Ui.weight(1));
            }
            // 줄을 다 채우지 못하면 빈 칸(높이 0)으로 맞추기
            int left = (g.length - 1) % cols;
            if (left != 0) for (int j = left; j < cols; j++) row.addView(new android.widget.Space(c), Ui.weight(1));
        }
        TextView cancel = Ui.btn(c, "취소", Ui.ACC);
        cancel.setOnClickListener(v -> closeEditor());
        box.addView(cancel, Ui.lpm(-1, -2, 3, 12, 3, 0));
        WindowManager.LayoutParams lp = overlayLp(Math.min(SW - Ui.dp(24), Ui.dp(340)), -2, true);
        lp.flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        box.setOnTouchListener((v, e) -> { if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) { closeEditor(); return true; } return false; });
        lp.x = (SW - lp.width) / 2; lp.y = SH / 6;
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
                String hint = "손가락으로 따라갈 길을 그리세요    ✕ 취소";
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
                        int ts = tSize();
                        lp.x = Math.max(-ts / 2, Math.min(SW - ts / 2, (int) (ox + e.getRawX() - sx))); lp.y = Math.max(-ts / 2, Math.min(SH - ts / 2, (int) (oy + e.getRawY() - sy)));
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
    // 과녁 설정창 「취소」용: 열 때 모습을 기억
    Act editSnap, editSnapAct;
    static void copyInto(Act from, Act to) {
        for (java.lang.reflect.Field f : Act.class.getFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || java.lang.reflect.Modifier.isFinal(f.getModifiers())) continue;
            try { f.set(to, f.get(from)); } catch (Exception ignored) { }
        }
    }

    void openEditor(Act a) {
        if (editSnapAct != a) { editSnapAct = a; editSnap = a.copy(); }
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
        TextView del = Ui.btn(c, "삭제", Ui.PANEL), up = Ui.btn(c, "순서 ↑", Ui.PANEL);
        btns.addView(del, Ui.weight(1)); btns.addView(up, Ui.weight(1));
        box.addView(btns, Ui.lpm(-1, -2, 0, 10, 0, 0));
        LinearLayout btns2 = Ui.hbox(c);
        TextView no = Ui.btn(c, "취소", Ui.PANEL), ok = Ui.btn(c, "확인", Ui.ACC);
        btns2.addView(no, Ui.weight(1)); btns2.addView(ok, Ui.weight(1));
        box.addView(btns2, Ui.lpm(-1, -2, 0, 2, 0, 0));
        no.setOnClickListener(v -> {
            if (editSnap != null && editSnapAct == a) { copyInto(editSnap, a); Store.save(); }
            editSnap = null; editSnapAct = null;
            closeEditor(); reloadTargets(); changed();
        });
        Runnable commit = () -> { a.hold = hold.value; a.wait = wait.value; a.rand = rnd2.value; a.count = cnt.value; Store.save(); renumber(); changed(); };
        hold.onChange = commit; wait.onChange = commit; rnd2.onChange = commit; cnt.onChange = commit;
        ok.setOnClickListener(v -> { editSnap = null; editSnapAct = null; closeEditor(); });
        del.setOnClickListener(v -> { editSnap = null; editSnapAct = null; closeEditor(); removeTargetAct(a); });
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
        stopMacro(); lastAdv = false;
        closeEditor();
        Settings s0 = Store.s;
        pointsOn = true; paused = false; pointCycle = 0; pointIdx = 0; pointTotal = acts.size(); pausedTotal = 0; touches = 0;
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
            try {
                if (s.logRuns) {
                    long el = (paused ? pausedAt : System.currentTimeMillis()) - runStart - pausedTotal;
                    boolean done = (s.stopMode == 1 && s.pRepeat > 0 && pointCycle >= s.pRepeat) || (s.stopMode == 2 && el >= s.stopSec * 1000L);
                    RunRec r = new RunRec();
                    r.at = RunLog.stamp(runStart); r.kind = 1;
                    r.name = "과녁" + (Store.cur.name == null || Store.cur.name.isEmpty() ? "" : ": " + Store.cur.name) + " (" + acts.size() + "개)";
                    r.ms = (int) Math.max(0, Math.min(Integer.MAX_VALUE, el)); r.passes = pointCycle; r.res = done ? 0 : 1;
                    RunLog.add(r);
                }
            } catch (Throwable ignored) { }
            try {
                long el2 = (paused ? pausedAt : System.currentTimeMillis()) - runStart - pausedTotal;
                boolean done2 = (s.stopMode == 1 && s.pRepeat > 0 && pointCycle >= s.pRepeat) || (s.stopMode == 2 && el2 >= s.stopSec * 1000L);
                if (done2 && s.notifyEnd == 2) alertEnd("과녁 실행이 끝났어요", RunLog.dur((int) Math.max(0, Math.min(Integer.MAX_VALUE, el2))) + " · " + pointCycle + "회");
            } catch (Throwable ignored) { }
            lastPass = pointCycle; lastMs = Math.max(0, (paused ? pausedAt : System.currentTimeMillis()) - runStart - pausedTotal);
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
        if (count > 0 && gesture(b.build(), max)) touches += list.size();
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
    View cropper, camBar;

    // 1단계: 찍을 화면으로 가서 「찍기」 누르기
    void crop(boolean save, CropCb cb) {
        if (cropper != null || camBar != null) return;
        closeEditor();
        Ui.theme(this);
        setPanelVisible(false);
        LinearLayout bar = Ui.hbox(this);
        bar.setBackground(Ui.roundStroke(Ui.BG, 26, Ui.TEXT));
        bar.setPadding(Ui.dp(8), Ui.dp(6), Ui.dp(8), Ui.dp(6));
        Ico cam = new Ico(this, "photo", true);
        TextView t = Ui.text(this, save ? "이 화면 찍기" : "영역 고르기", 15, Ui.TEXT, true);
        t.setPadding(Ui.dp(4), 0, Ui.dp(10), 0);
        TextView x = Ui.btn(this, "취소", Ui.PANEL);
        x.setPadding(Ui.dp(12), Ui.dp(6), Ui.dp(12), Ui.dp(6));
        Ui.noShrink(t); Ui.noShrink(x);   // 떠 있는 창은 좁게 재서 글자가 「취:」처럼 잘릴 수 있음
        bar.addView(cam, Ui.lp(Ui.dp(40), Ui.dp(40)));
        bar.addView(t);
        bar.addView(x, Ui.lpm(-2, -2, 2, 0, 2, 0));
        LinearLayout box = Ui.vbox(this);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.addView(bar, Ui.lp(-2, -2));   // 기본값(가득 채우기)이면 아래 안내 글 너비에 맞춰 줄어들어 「취소」가 잘림
        TextView hint = Ui.text(this, "찍고 싶은 화면을 띄운 다음 누르세요", 12, Ui.TEXT, true);
        hint.setBackground(Ui.round((Ui.BG & 0x00FFFFFF) | 0xDD000000, 10));
        hint.setPadding(Ui.dp(10), Ui.dp(4), Ui.dp(10), Ui.dp(4));
        box.addView(hint, Ui.lpm(-2, -2, 0, 6, 0, 0));
        WindowManager.LayoutParams lp = overlayLp(-2, -2, true);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL; lp.x = 0; lp.y = Ui.dp(70);
        camBar = box;
        View.OnClickListener go = v -> {
            removeView(camBar); camBar = null;
            new Thread(() -> {
                try { Thread.sleep(300); } catch (InterruptedException ignored) { }
                Shot s = shot(true);
                main.post(() -> {
                    if (s == null || s.bmp == null) { setPanelVisible(true); toast("화면을 못 찍었어요. 다시 해 주세요"); if (cb != null) cb.done(null, null); return; }
                    CropView cv = new CropView(this, s.bmp, save, cb);
                    cropper = cv;
                    wm.addView(cv, fullLp(true));
                });
            }).start();
        };
        cam.setOnClickListener(go); t.setOnClickListener(go);
        x.setOnClickListener(v -> { removeView(camBar); camBar = null; setPanelVisible(true); if (cb != null) cb.done(null, null); });
        // 떠 있는 창은 안드로이드가 좁게 재서 「취소」가 「취」로 잘림 → 직접 재서 너비를 정해 주기
        box.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        lp.width = Math.min(SW, box.getMeasuredWidth());
        wm.addView(box, lp);
        if (Dbg.ON) box.post(() -> android.util.Log.i("MPDBG", "cam box=" + box.getWidth() + " bar=" + bar.getWidth() + " cam=" + cam.getWidth() + " t=" + t.getWidth() + "/" + t.getMeasuredWidth()
                + " x=" + x.getWidth() + " min=" + x.getMinWidth() + " text=" + x.getPaint().measureText("취소") + " ts=" + x.getTextSize() + " str=[" + x.getText() + "] lines=" + x.getLineCount() + " h=" + x.getHeight()));
    }

    // ===================== 그림 찾기 시험 =====================
    // 이 화면에서 그림이 몇 % 맞는지, 지금 설정으로 찾는지 바로 보여 주기
    View testBar, testView, testCard;
    void testFind(Act act, Runnable done) {
        if (testBar != null || testView != null || cropper != null || camBar != null) return;
        closeEditor();
        Ui.theme(this);
        setPanelVisible(false);
        showTestBar(act, done);
    }

    private void showTestBar(Act act, Runnable done) {
        LinearLayout bar = Ui.hbox(this);
        bar.setBackground(Ui.roundStroke(Ui.BG, 26, Ui.TEXT));
        bar.setPadding(Ui.dp(8), Ui.dp(6), Ui.dp(8), Ui.dp(6));
        Ico ic = new Ico(this, "eye", true);
        TextView t = Ui.text(this, T.OCR.equals(act.type) ? "여기서 읽어보기" : "여기서 찾기 시험", 15, Ui.TEXT, true);
        t.setPadding(Ui.dp(4), 0, Ui.dp(10), 0);
        TextView x = Ui.btn(this, "취소", Ui.PANEL);
        x.setPadding(Ui.dp(12), Ui.dp(6), Ui.dp(12), Ui.dp(6));
        Ui.noShrink(t); Ui.noShrink(x);
        bar.addView(ic, Ui.lp(Ui.dp(40), Ui.dp(40)));
        bar.addView(t);
        bar.addView(x, Ui.lpm(-2, -2, 2, 0, 2, 0));
        LinearLayout box = Ui.vbox(this);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.addView(bar, Ui.lp(-2, -2));
        TextView hint = Ui.text(this, T.OCR.equals(act.type) ? "글자를 읽을 화면을 띄운 다음 누르세요" : "그림을 찾을 화면을 띄운 다음 누르세요", 12, Ui.TEXT, true);
        hint.setBackground(Ui.round((Ui.BG & 0x00FFFFFF) | 0xDD000000, 10));
        hint.setPadding(Ui.dp(10), Ui.dp(4), Ui.dp(10), Ui.dp(4));
        box.addView(hint, Ui.lpm(-2, -2, 0, 6, 0, 0));
        WindowManager.LayoutParams lp = overlayLp(-2, -2, true);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL; lp.x = 0; lp.y = Ui.dp(70);
        testBar = box;
        View.OnClickListener go = v -> {
            removeView(testBar); testBar = null;
            toast(T.OCR.equals(act.type) ? "읽는 중…" : "찾는 중…");
            new Thread(() -> {
                try { Thread.sleep(300); } catch (InterruptedException ignored) { }
                Shot s = shot(false);
                main.post(() -> {
                    if (s == null) { setPanelVisible(true); toast("화면을 못 찍었어요. 다시 해 주세요"); done.run(); return; }
                    showTestResult(act, s, done);
                });
            }).start();
        };
        ic.setOnClickListener(go); t.setOnClickListener(go); t.setTag("go");
        x.setOnClickListener(v -> { removeView(testBar); testBar = null; setPanelVisible(true); done.run(); });
        box.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        lp.width = Math.min(screenW(), box.getMeasuredWidth());
        wm.addView(box, lp);
    }

    int screenW() { try { return wm.getCurrentWindowMetrics().getBounds().width(); } catch (Throwable e) { return SW; } }
    int screenH() { try { return wm.getCurrentWindowMetrics().getBounds().height(); } catch (Throwable e) { return SH; } }

    static final class TestRes { int w, h; boolean missing, found; Point at; Finder.Best best; long ms; }

    // 한 장마다: 지금 설정으로 찾는지 + 가장 비슷한 곳 몇 %
    static List<TestRes> evalTest(Act act, Shot s) {
        List<TestRes> out = new ArrayList<>();
        Rect r = Finder.area(s, act.rx1, act.ry1, act.rx2, act.ry2);
        for (String p : act.imgs()) {
            TestRes tr = new TestRes();
            Finder.Tpl t = Finder.load(p);
            if (t == null) { tr.missing = true; out.add(tr); continue; }
            tr.w = t.w; tr.h = t.h;
            long t0 = System.currentTimeMillis();
            android.graphics.Point f = Finder.findImage(s, t, r, act.thr, act.tol);
            tr.ms = System.currentTimeMillis() - t0;
            tr.found = f != null;
            if (f != null) tr.at = new Point(f.x, f.y);
            tr.best = Finder.best(s, t, r, act.tol);
            out.add(tr);
        }
        return out;
    }

    // 못 찾았을 때 몇 %로 낮추면 찾는지 (실제 찾기로 확인)
    static int suggestThr(Act act, Shot s, int top) {
        Rect r = Finder.area(s, act.rx1, act.ry1, act.rx2, act.ry2);
        List<Finder.Tpl> ts = new ArrayList<>();
        for (String p : act.imgs()) { Finder.Tpl t = Finder.load(p); if (t != null) ts.add(t); }
        for (int thr = Math.min(act.thr - 1, top - 2); thr >= Math.max(50, top - 12); thr -= 2)
            for (Finder.Tpl t : ts) if (Finder.findImage(s, t, r, thr, act.tol) != null) return thr;
        return -1;
    }

    // 찾기는 오래 걸릴 수 있어서 따로 돌리고, 다 되면 화면에 그리기
    private void showTestResult(Act act, Shot s, Runnable done) {
        removeView(testView); removeView(testCard); testView = testCard = null;
        if (T.OCR.equals(act.type)) {
            new Thread(() -> {
                long t0 = System.currentTimeMillis();
                List<Ocr.Word> ws = Ocr.read(s, Finder.area(s, act.rx1, act.ry1, act.rx2, act.ry2));
                String er = Ocr.err; long ms = System.currentTimeMillis() - t0;
                Ocr.lastLines = Ocr.lines(ws);
                main.post(() -> drawOcrResult(act, ws, er, ms, done));
            }, "ocr").start();
            return;
        }
        new Thread(() -> {
            List<TestRes> res = evalTest(act, s);
            boolean anyFound = false; int top = 0;
            for (TestRes tr : res) { if (tr.found) anyFound = true; if (tr.best != null) top = Math.max(top, tr.best.pct); }
            int sug = anyFound || top < 52 ? -1 : suggestThr(act, s, top);
            main.post(() -> drawTestResult(act, s, res, sug, done));
        }, "test").start();
    }

    private void drawTestResult(Act act, Shot s, List<TestRes> res, int sug, Runnable done) {
        boolean anyFound = false; int top = 0, other = 0; long ms = 0;
        for (TestRes tr : res) {
            if (tr.found) anyFound = true;
            if (tr.best != null) { top = Math.max(top, tr.best.pct); other = Math.max(other, tr.best.other); }
            ms += tr.ms;
        }
        // 화면 위에 표시 (터치는 그대로 통과)
        View marks = new View(this) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c) {
                p.setStyle(Paint.Style.STROKE);
                if (act.hasRegion()) {
                    p.setColor(0xCCFFFFFF); p.setStrokeWidth(Ui.dp(2));
                    p.setPathEffect(new android.graphics.DashPathEffect(new float[]{Ui.dp(8), Ui.dp(6)}, 0));
                    c.drawRect(act.rx1, act.ry1, act.rx2, act.ry2, p);
                    p.setPathEffect(null);
                }
                p.setTextSize(Ui.dp(14)); p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                for (int i = 0; i < res.size(); i++) {
                    TestRes tr = res.get(i);
                    Point at = tr.found ? tr.at : tr.best == null ? null : tr.best.center();
                    if (at == null) continue;
                    int col = tr.found ? 0xFF2ECC71 : 0xFFFF9800;
                    float l = at.x - tr.w / 2f, tp = at.y - tr.h / 2f;
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Ui.dp(3)); p.setColor(col);
                    c.drawRect(l, tp, l + tr.w, tp + tr.h, p);
                    String lab = (res.size() > 1 ? (i + 1) + " " : "") + (tr.best == null ? "" : tr.best.pct + "%") + (tr.found ? " ✔" : "");
                    float tw = p.measureText(lab);
                    p.setStyle(Paint.Style.FILL); p.setColor(col);
                    float ly = tp - Ui.dp(22) < 0 ? tp + tr.h : tp - Ui.dp(22);
                    c.drawRect(l, ly, l + tw + Ui.dp(10), ly + Ui.dp(22), p);
                    p.setColor(0xFF000000);
                    c.drawText(lab, l + Ui.dp(5), ly + Ui.dp(16), p);
                }
            }
        };
        testView = marks;
        wm.addView(marks, fullLp(false));

        // 결과 카드
        LinearLayout card = Ui.vbox(this);
        card.setBackground(Ui.roundStroke(Ui.BG, 16, Ui.TEXT));
        card.setPadding(Ui.dp(14), Ui.dp(10), Ui.dp(14), Ui.dp(10));
        card.addView(Ui.text(this, anyFound ? "✔ 지금 설정으로 찾아요" : "✖ 지금 설정으로는 못 찾아요", 16, anyFound ? Ui.GOOD : Ui.WARN, true));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < res.size(); i++) {
            TestRes tr = res.get(i);
            if (sb.length() > 0) sb.append('\n');
            if (res.size() > 1) sb.append(i + 1).append("번 그림: ");
            if (tr.missing) { sb.append("그림 파일이 없어요"); continue; }
            sb.append(tr.found ? "찾음 · " : "못 찾음 · ").append("가장 비슷한 곳 ").append(tr.best == null ? 0 : tr.best.pct).append("%");
        }
        sb.append("\n설정 일치율 ").append(act.thr).append("% · 찾는 데 ").append(ms < 1000 ? ms + "ms" : String.format(Locale.KOREA, "%.1f초", ms / 1000.0));
        if (other > 0) sb.append("\n다른 곳 중 가장 비슷한 곳 ").append(other).append("%");
        card.addView(Ui.text(this, sb.toString(), 13, Ui.TEXT, false), Ui.lpm(-1, -2, 0, 4, 0, 0));
        String tip = null;
        if (anyFound && other >= act.thr - 3) tip = "다른 곳도 " + other + "%라서 엉뚱한 곳을 찾을 수 있어요. 일치율을 " + Math.min(100, other + 5) + "% 이상으로 높이거나 영역을 좁히세요.";
        else if (!anyFound && sug > 0 && sug <= other + 3) tip = sug + "%로 낮추면 찾지만, 다른 곳도 " + other + "%라 헷갈릴 수 있어요. 영역을 좁히는 게 좋아요.";
        else if (!anyFound && sug > 0) tip = sug + "%로 낮추면 이 화면에서 찾아요.";
        else if (!anyFound) tip = "많이 달라요. 그림을 이 화면에서 다시 잘라 보세요.";
        if (tip != null) card.addView(Ui.text(this, tip, 12, Ui.SUB, false), Ui.lpm(-1, -2, 0, 4, 0, 0));
        LinearLayout btns = Ui.hbox(this);
        btns.setGravity(Gravity.END);
        if (sug > 0) {
            TextView set = Ui.btn(this, sug + "%로 바꾸기", Ui.ACC);
            set.setOnClickListener(v -> { act.thr = sug; toast("다시 찾는 중…"); showTestResult(act, s, done); });
            btns.addView(set, Ui.lpm(-2, -2, 0, 0, 6, 0));
        }
        TextView again = Ui.btn(this, "다시 시험", Ui.LINE);
        again.setOnClickListener(v -> { removeView(testView); removeView(testCard); testView = testCard = null; showTestBar(act, done); });
        TextView close = Ui.btn(this, "닫기", Ui.PANEL);
        close.setOnClickListener(v -> { removeView(testView); removeView(testCard); testView = testCard = null; setPanelVisible(true); done.run(); });
        btns.addView(again, Ui.lpm(-2, -2, 0, 0, 6, 0));
        btns.addView(close);
        card.addView(btns, Ui.lpm(-1, -2, 0, 8, 0, 0));
        // 찾은 자리를 가리지 않게: 표시가 위쪽에 있으면 카드는 아래로
        int sh = screenH(), sw = screenW();
        boolean upper = false;
        for (TestRes tr : res) { Point at = tr.found ? tr.at : tr.best == null ? null : tr.best.center(); if (at != null && at.y < sh * 0.45) upper = true; }
        WindowManager.LayoutParams lp = overlayLp(Math.min(sw - Ui.dp(16), Ui.dp(400)), -2, true);
        lp.gravity = (upper ? Gravity.BOTTOM : Gravity.TOP) | Gravity.CENTER_HORIZONTAL; lp.x = 0; lp.y = Ui.dp(upper ? 24 : 40);
        testCard = card;
        wm.addView(card, lp);
        if (Dbg.ON) android.util.Log.i("MPDBG", "시험 " + (anyFound ? "찾음" : "못 찾음") + " top=" + top + " other=" + other + " sug=" + sug + " ms=" + ms);
    }

    // 글자 읽어보기 결과: 읽은 글자마다 네모, 찾는 글자는 초록 네모
    private void drawOcrResult(Act act, List<Ocr.Word> ws, String er, long ms, Runnable done) {
        boolean asked = !Ocr.norm(act.text).isEmpty();
        Rect hit = asked ? Ocr.match(ws, act.text, act.match) : null;
        View marks = new View(this) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Ui.dp(1)); p.setColor(0xFFFF9800);
                for (Ocr.Word w : ws) c.drawRect(w.r, p);
                if (hit != null) { p.setStrokeWidth(Ui.dp(3)); p.setColor(0xFF2ECC71); c.drawRect(hit, p); }
            }
        };
        testView = marks;
        wm.addView(marks, fullLp(false));
        LinearLayout card = Ui.vbox(this);
        card.setBackground(Ui.roundStroke(Ui.BG, 16, Ui.TEXT));
        card.setPadding(Ui.dp(14), Ui.dp(10), Ui.dp(14), Ui.dp(10));
        String head = er != null ? "✖ 글자를 못 읽었어요" : !asked ? "📖 이렇게 읽었어요" : hit != null ? "✔ 「" + act.text + "」 찾았어요" : "✖ 「" + act.text + "」 못 찾았어요";
        card.addView(Ui.text(this, head, 16, er != null || (asked && hit == null) ? Ui.WARN : Ui.GOOD, true));
        List<String> ls = Ocr.lines(ws);
        String body = er != null ? er : ls.isEmpty() ? "읽은 글자가 없어요. 영역을 좁혀서 다시 해 보세요." : String.join("\n", ls);
        TextView tx = Ui.text(this, body, 13, Ui.TEXT, false);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(tx);
        card.addView(sv, Ui.lpm(-1, ls.size() > 6 ? Ui.dp(120) : -2, 0, 4, 0, 0));
        card.addView(Ui.text(this, "읽는 데 " + (ms < 1000 ? ms + "ms" : String.format(Locale.KOREA, "%.1f초", ms / 1000.0)) + " · 「닫기」 후 「읽은 글자에서 고르기」로 골라 넣을 수 있어요", 12, Ui.SUB, false), Ui.lpm(-1, -2, 0, 4, 0, 0));
        LinearLayout btns = Ui.hbox(this);
        btns.setGravity(Gravity.END);
        TextView again = Ui.btn(this, "다시 읽기", Ui.LINE);
        again.setOnClickListener(v -> { removeView(testView); removeView(testCard); testView = testCard = null; showTestBar(act, done); });
        TextView close = Ui.btn(this, "닫기", Ui.PANEL);
        close.setOnClickListener(v -> { removeView(testView); removeView(testCard); testView = testCard = null; setPanelVisible(true); done.run(); });
        btns.addView(again, Ui.lpm(-2, -2, 0, 0, 6, 0));
        btns.addView(close);
        card.addView(btns, Ui.lpm(-1, -2, 0, 8, 0, 0));
        boolean upper = hit != null && hit.centerY() < screenH() * 0.45;
        WindowManager.LayoutParams lp = overlayLp(Math.min(screenW() - Ui.dp(16), Ui.dp(400)), -2, true);
        lp.gravity = (hit == null || upper ? Gravity.BOTTOM : Gravity.TOP) | Gravity.CENTER_HORIZONTAL; lp.x = 0; lp.y = Ui.dp(24);
        testCard = card;
        wm.addView(card, lp);
        if (Dbg.ON) android.util.Log.i("MPDBG", "읽기 " + ms + "ms err=" + er + " hit=" + hit + " " + String.join(" | ", ls));
    }

    // 2단계: 네모 칸 조절 (모서리 끌기 · 가운데 끌어 옮기기 · 돋보기)
    class CropView extends FrameLayout {
        final Bitmap bmp; final boolean save; final CropCb cb;
        final Rect r = new Rect();
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final LinearLayout bar;
        final android.widget.ImageView thumb;
        final TextView size;
        int mode; // 0 없음 1 새로 2 옮기기 3~6 모서리(좌상 우상 좌하 우하)
        float fx = -1, fy = -1, sx, sy; Rect start = new Rect();
        CropView(Context c, Bitmap b, boolean save, CropCb cb) {
            super(c);
            bmp = b; this.save = save; this.cb = cb;
            setWillNotDraw(false);
            int w = b.getWidth(), h = b.getHeight(), s = Math.min(w, h) / 3;
            r.set(w / 2 - s / 2, h / 2 - s / 2, w / 2 + s / 2, h / 2 + s / 2);
            bar = Ui.hbox(c);
            bar.setBackground(Ui.roundStroke(Ui.BG, 16, Ui.TEXT));
            bar.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
            thumb = new android.widget.ImageView(c);
            thumb.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            thumb.setBackground(Ui.roundStroke(Ui.PANEL, 6, Ui.LINE));
            size = Ui.text(c, "", 11, Ui.SUB, true);
            LinearLayout info = Ui.vbox(c); info.setGravity(Gravity.CENTER);
            info.addView(thumb, Ui.lp(Ui.dp(54), Ui.dp(40))); info.addView(size);
            TextView again = Ui.btn(c, "다시 찍기", Ui.BG), no = Ui.btn(c, "취소", Ui.BG), ok = Ui.btn(c, save ? "✔ 사용" : "✔ 이 영역", Ui.ACC);
            for (TextView t : new TextView[]{again, no, ok}) { t.setTextSize(13); t.setPadding(Ui.dp(10), Ui.dp(9), Ui.dp(10), Ui.dp(9)); Ui.noShrink(t); }
            bar.addView(info, Ui.lpm(-2, -2, 0, 0, 6, 0));
            bar.addView(again, Ui.lpm(-2, -2, 2, 0, 2, 0)); bar.addView(no, Ui.lpm(-2, -2, 2, 0, 2, 0)); bar.addView(ok, Ui.lpm(-2, -2, 2, 0, 0, 0));
            addView(bar, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
            placeBar();
            updateThumb();
            ok.setOnClickListener(v -> done(true));
            no.setOnClickListener(v -> done(false));
            again.setOnClickListener(v -> { Svc.this.removeView(this); cropper = null; bmp.recycle(); crop(save, cb); });
        }
        void placeBar() {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bar.getLayoutParams();
            boolean top = r.centerY() > bmp.getHeight() * 0.55f;
            lp.gravity = (top ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL;
            lp.topMargin = top ? Ui.dp(40) : 0; lp.bottomMargin = top ? 0 : Ui.dp(60);
            bar.setLayoutParams(lp);
        }
        void updateThumb() {
            size.setText(r.width() + "×" + r.height());
            try {
                Bitmap old = (thumb.getDrawable() instanceof android.graphics.drawable.BitmapDrawable) ? ((android.graphics.drawable.BitmapDrawable) thumb.getDrawable()).getBitmap() : null;
                thumb.setImageBitmap(Bitmap.createBitmap(bmp, r.left, r.top, Math.max(1, r.width()), Math.max(1, r.height())));
                if (old != null && old != bmp) old.recycle();
            } catch (Exception ignored) { }
        }
        @Override protected void onDraw(Canvas c) {
            if (bmp.isRecycled()) return;
            int[] loc = new int[2]; getLocationOnScreen(loc);
            c.save(); c.translate(-loc[0], -loc[1]);
            c.drawBitmap(bmp, 0, 0, null);
            p.setStyle(Paint.Style.FILL); p.setColor(0x99000000);
            c.save(); c.clipOutRect(r); c.drawRect(0, 0, bmp.getWidth(), bmp.getHeight(), p); c.restore();
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Ui.dp(1.5f)); p.setColor(Color.WHITE);
            c.drawRect(r, p);
            // 3등분 선
            p.setStrokeWidth(Ui.dp(0.7f)); p.setColor(0x88FFFFFF);
            for (int i = 1; i < 3; i++) { float xx = r.left + r.width() * i / 3f, yy = r.top + r.height() * i / 3f; c.drawLine(xx, r.top, xx, r.bottom, p); c.drawLine(r.left, yy, r.right, yy, p); }
            // 모서리 손잡이
            p.setStrokeWidth(Ui.dp(4)); p.setColor(Color.WHITE); p.setStrokeCap(Paint.Cap.SQUARE);
            float L = Math.min(Ui.dp(18), Math.min(r.width(), r.height()) / 2f);
            int[][] cs = {{r.left, r.top, 1, 1}, {r.right, r.top, -1, 1}, {r.left, r.bottom, 1, -1}, {r.right, r.bottom, -1, -1}};
            for (int[] q : cs) { c.drawLine(q[0], q[1], q[0] + q[2] * L, q[1], p); c.drawLine(q[0], q[1], q[0], q[1] + q[3] * L, p); }
            c.restore();
            // 돋보기
            if (fx >= 0 && mode != 0) {
                float R = Ui.dp(62), zoom = 3f;
                float lx = fx - loc[0] < getWidth() / 2f ? getWidth() - R - Ui.dp(16) : R + Ui.dp(16), ly = R + Ui.dp(40);
                c.save();
                Path cp = new Path(); cp.addCircle(lx, ly, R, Path.Direction.CW);
                c.clipPath(cp);
                c.drawColor(Color.BLACK);
                c.translate(lx, ly); c.scale(zoom, zoom); c.translate(-fx, -fy);
                c.drawBitmap(bmp, 0, 0, null);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Ui.dp(1.5f) / zoom); p.setColor(Color.WHITE); c.drawRect(r, p);
                c.restore();
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Ui.dp(2)); p.setColor(Color.WHITE); c.drawCircle(lx, ly, R, p);
                p.setStrokeWidth(Ui.dp(1)); p.setColor(0xFFFF3B30);
                c.drawLine(lx - Ui.dp(10), ly, lx + Ui.dp(10), ly, p); c.drawLine(lx, ly - Ui.dp(10), lx, ly + Ui.dp(10), p);
            }
            if (fx < 0) {
                String hint = "모서리를 끌어 크기 · 가운데를 끌어 옮기기";
                p.setStyle(Paint.Style.FILL); p.setTextSize(Ui.dp(13)); p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                float tw = p.measureText(hint), cx = getWidth() / 2f, top = Ui.dp(36);
                p.setColor(0xDD000000); c.drawRoundRect(new RectF(cx - tw / 2 - Ui.dp(12), top, cx + tw / 2 + Ui.dp(12), top + Ui.dp(32)), Ui.dp(8), Ui.dp(8), p);
                p.setColor(Color.WHITE); c.drawText(hint, cx - tw / 2, top + Ui.dp(21), p);
            }
        }
        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (bmp.isRecycled()) return false;
            float x = e.getRawX(), y = e.getRawY();
            int W = bmp.getWidth(), H = bmp.getHeight(), min = Ui.dp(8);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    float hit = Ui.dp(30);
                    float[][] cs = {{r.left, r.top}, {r.right, r.top}, {r.left, r.bottom}, {r.right, r.bottom}};
                    mode = 1;
                    for (int i = 0; i < 4; i++) if (Math.hypot(x - cs[i][0], y - cs[i][1]) < hit) { mode = 3 + i; break; }
                    if (mode == 1 && r.contains((int) x, (int) y)) mode = 2;
                    sx = x; sy = y; start.set(r); fx = x; fy = y;
                    bar.setVisibility(INVISIBLE);
                    break;
                }
                case MotionEvent.ACTION_MOVE: {
                    fx = x; fy = y;
                    int dx = (int) (x - sx), dy = (int) (y - sy);
                    if (mode == 1) r.set((int) Math.min(sx, x), (int) Math.min(sy, y), (int) Math.max(sx, x), (int) Math.max(sy, y));
                    else if (mode == 2) { r.set(start); r.offset(dx, dy); if (r.left < 0) r.offset(-r.left, 0); if (r.top < 0) r.offset(0, -r.top); if (r.right > W) r.offset(W - r.right, 0); if (r.bottom > H) r.offset(0, H - r.bottom); }
                    else {
                        r.set(start);
                        if (mode == 3 || mode == 5) r.left = Math.min(start.right - min, start.left + dx);
                        if (mode == 4 || mode == 6) r.right = Math.max(start.left + min, start.right + dx);
                        if (mode == 3 || mode == 4) r.top = Math.min(start.bottom - min, start.top + dy);
                        if (mode == 5 || mode == 6) r.bottom = Math.max(start.top + min, start.bottom + dy);
                    }
                    r.intersect(0, 0, W, H);
                    break;
                }
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    if (r.width() < min || r.height() < min) r.set(start);
                    mode = 0; fx = -1; fy = -1;
                    placeBar(); updateThumb();
                    bar.setVisibility(VISIBLE);
                    break;
            }
            invalidate();
            return true;
        }
        void done(boolean ok) {
            if (bmp.isRecycled()) return;   // 두 번 눌림
            Svc.this.removeView(this); cropper = null;   // FrameLayout.removeView가 아니라 화면에서 떼기
            setPanelVisible(true);
            String path = null; Rect out = null;
            if (ok) {
                out = new Rect(r);
                if (save && out.width() > 0 && out.height() > 0) {
                    try {
                        Bitmap part = Bitmap.createBitmap(bmp, out.left, out.top, out.width(), out.height());
                        File f = new File(Store.imageDir(), "img_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA).format(new Date()) + ".png");
                        try (FileOutputStream o = new FileOutputStream(f)) { part.compress(Bitmap.CompressFormat.PNG, 100, o); }
                        part.recycle();
                        path = f.getAbsolutePath();
                    } catch (Exception e) { toast("저장 실패"); }
                }
            }
            bmp.recycle();
            if (cb != null) cb.done(path, out);
        }
    }

    // ===================== 녹화 =====================
    View recView; WindowManager.LayoutParams rlp;
    Macro rec;
    final List<Act> recActs = new ArrayList<>();
    long lastUp;
    boolean recTargets, recPaused, recMarks = true;
    LinearLayout recTools; WindowManager.LayoutParams rtlp;
    LinearLayout recDone; WindowManager.LayoutParams rdlp;
    TextView recCount; Ico recPauseIco, recEyeIco;

    void startRecordTargets() {
        if (pointsOn) { toast("실행 중에는 녹화할 수 없어요"); return; }
        closeEditor();
        recTargets = true;
        startRecord(Store.cur);
    }

    void startRecord(Macro m) {
        if (m == null) { m = new Macro(); m.name = "녹화 " + (Store.macros.size() + 1); Store.macros.add(m); Store.s.selected = Store.macros.size() - 1; }
        stopMacro(); stopPoints();
        Ui.theme(this);
        rec = m; recActs.clear(); lastUp = 0; recPaused = false; recMarks = true;
        if (panel != null) panel.setVisibility(View.GONE);
        if (extra != null) extra.setVisibility(View.GONE);
        for (TView t : tviews) t.setVisibility(View.INVISIBLE);
        if (lines != null) lines.setVisibility(View.INVISIBLE);
        RecView v = new RecView(this);
        recView = v;
        rlp = fullLp(true);
        wm.addView(v, rlp);
        buildRecTools();
        toast("녹화 시작! 평소처럼 조작하세요. 끝나면 「완료」");
        changed();
    }

    void buildRecTools() {
        boolean ring = Store.s.barLook == 0;
        int b = btnPx();
        // 완료 버튼
        recDone = Ui.hbox(this);
        recDone.setBackground(Ui.round(Ui.ACC, 24));
        recDone.setPadding(Ui.dp(8), Ui.dp(4), Ui.dp(14), Ui.dp(4));
        Ico ck = new Ico(this, "check", false); ck.fg = Ui.ON_ACC; ck.setClickable(false);
        LinearLayout tx = Ui.vbox(this);
        TextView dn = Ui.text(this, "완료", 15, Ui.ON_ACC, true);
        recCount = Ui.text(this, "0개", 10, Ui.ON_ACC, false);
        tx.addView(dn); tx.addView(recCount);
        recDone.addView(ck, Ui.lp(Ui.dp(36), Ui.dp(36))); recDone.addView(tx);
        rdlp = overlayLp(-2, -2, true);
        rdlp.x = Ui.dp(16); rdlp.y = Ui.dp(60);
        winDrag(recDone, recDone, rdlp, this::stopRecord);
        wm.addView(recDone, rdlp);
        // 도구 막대
        recTools = Ui.vbox(this);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(Ui.dp(10));
        if (ring) { bg.setColor(Ui.BG); bg.setStroke(Ui.dp(1.5f), Ui.TEXT); } else bg.setColor((Ui.BG & 0x00FFFFFF) | 0xB4000000);
        recTools.setBackground(bg);
        recTools.setPadding(Ui.dp(3), Ui.dp(3), Ui.dp(3), Ui.dp(3));
        rtlp = overlayLp(-2, -2, true);
        rtlp.x = Ui.dp(8); rtlp.y = SH / 3;
        String[][] tools = {{"home", "홈"}, {"back", "뒤로"}, {"notif", "알림창"}, {"apps", "앱 실행"}, {"eye", "표시"}, {"undo", "되돌리기"}, {"pause", "일시정지"}, {"close", "녹화 취소"}};
        for (String[] t : tools) {
            Ico ic = new Ico(this, t[0], false);
            if (t[0].equals("eye")) recEyeIco = ic;
            if (t[0].equals("pause")) recPauseIco = ic;
            Runnable tap, lng = null;
            switch (t[0]) {
                case "home": tap = () -> recSystem(1, GLOBAL_ACTION_HOME); break;
                case "back": tap = () -> recSystem(0, GLOBAL_ACTION_BACK); break;
                case "notif": tap = () -> recSystem(3, GLOBAL_ACTION_NOTIFICATIONS); break;
                case "apps": tap = this::recChooseApp; break;
                case "eye": tap = () -> { recMarks = !recMarks; recEyeIco.set(recMarks ? "eye" : "eyeoff"); if (recView != null) recView.invalidate(); }; break;
                case "undo": tap = this::recUndo; lng = () -> { recActs.clear(); lastUp = 0; recUpdate(); toast("녹화한 동작을 모두 지웠어요"); }; break;
                case "close": tap = this::cancelRecord; break;
                default: tap = this::recTogglePause;
            }
            winDrag(ic, recTools, rtlp, tap, lng);
            recTools.addView(ic, new LinearLayout.LayoutParams(b, b));
        }
        wm.addView(recTools, rtlp);
    }

    void recRemoveTools() {
        if (recTools != null) { removeView(recTools); recTools = null; }
        if (recDone != null) { removeView(recDone); recDone = null; }
    }

    void recGap() {
        long now = System.currentTimeMillis();
        if (lastUp > 0) { long gap = now - lastUp; if (gap >= Store.s.recMin) { Act d = new Act(); d.type = T.DELAY; d.ms = (int) Math.min(gap, 3600000); recActs.add(d); } }
    }

    void recSystem(int globalIdx, int action) {
        if (recPaused) { toast("일시정지 중이에요"); return; }
        recGap();
        Act a = new Act(); a.type = T.GLOBAL; a.mode = globalIdx; recActs.add(a);
        performGlobalAction(action);
        lastUp = System.currentTimeMillis();
        recUpdate();
    }

    void recChooseApp() {
        if (recPaused) { toast("일시정지 중이에요"); return; }
        setRecTouch(false);
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        i.putExtra("recApp", true);
        startActivity(i);
    }

    // 앱에서 고른 결과
    void recAddApp(String pkg, String label) {
        setRecTouch(!recPaused);
        if (rec == null || pkg == null) return;
        recGap();
        Act a = new Act(); a.type = T.APP; a.pkg = pkg; a.text = label; a.ms = 1500; recActs.add(a);
        launch(pkg);
        lastUp = System.currentTimeMillis();
        recUpdate();
    }
    void recAppCancel() { setRecTouch(!recPaused); }

    void recUndo() {
        while (!recActs.isEmpty() && T.DELAY.equals(recActs.get(recActs.size() - 1).type)) recActs.remove(recActs.size() - 1);
        if (recActs.isEmpty()) { toast("지울 동작이 없어요"); return; }
        while (!recActs.isEmpty()) {
            Act a = recActs.remove(recActs.size() - 1);
            if (!a.multi) break;
        }
        while (!recActs.isEmpty() && T.DELAY.equals(recActs.get(recActs.size() - 1).type)) recActs.remove(recActs.size() - 1);
        lastUp = System.currentTimeMillis();
        recUpdate();
    }

    void recTogglePause() {
        recPaused = !recPaused;
        if (!recPaused) lastUp = lastUp > 0 ? System.currentTimeMillis() : 0;
        recPauseIco.set(recPaused ? "play" : "pause");
        setRecTouch(!recPaused);
        toast(recPaused ? "녹화 일시정지: 지금은 기록하지 않아요" : "녹화 다시 시작");
        if (recView != null) recView.invalidate();
    }

    void setRecTouch(boolean touch) {
        if (recView == null) return;
        if (touch) rlp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE; else rlp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try { wm.updateViewLayout(recView, rlp); } catch (Exception ignored) { }
    }

    int recGestureCount() { int n = 0; for (Act a : recActs) if (!T.DELAY.equals(a.type) && !a.multi) n++; return n; }
    void recUpdate() { if (recCount != null) recCount.setText(recGestureCount() + "개"); if (recView != null) recView.invalidate(); }

    // 막대·버튼 끌어서 옮기기 (화면 안에서만)
    @SuppressLint("ClickableViewAccessibility")
    void winDrag(View handle, View win, WindowManager.LayoutParams lp, Runnable onTap) { winDrag(handle, win, lp, onTap, null); }
    @SuppressLint("ClickableViewAccessibility")
    void winDrag(View handle, View win, WindowManager.LayoutParams lp, Runnable onTap, Runnable onLong) {
        final float[] st = new float[4];
        final boolean[] moved = {false}, longed = {false};
        final Handler lh = new Handler(Looper.getMainLooper());
        handle.setOnTouchListener((v, e) -> {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    st[0] = e.getRawX(); st[1] = e.getRawY(); st[2] = lp.x; st[3] = lp.y; moved[0] = false; longed[0] = false; v.setPressed(true); v.invalidate();
                    if (onLong != null) lh.postDelayed(() -> { if (!moved[0]) { longed[0] = true; v.setPressed(false); v.invalidate(); onLong.run(); } }, 500);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - st[0], dy = e.getRawY() - st[1];
                    if (!moved[0] && Math.abs(dx) + Math.abs(dy) > Ui.dp(8)) { moved[0] = true; lh.removeCallbacksAndMessages(null); v.setPressed(false); v.invalidate(); }
                    if (moved[0]) {
                        lp.x = Math.max(0, Math.min(SW - win.getWidth(), (int) (st[2] + dx)));
                        lp.y = Math.max(0, Math.min(SH - win.getHeight(), (int) (st[3] + dy)));
                        try { wm.updateViewLayout(win, lp); } catch (Exception ignored) { }
                    }
                    return true;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    lh.removeCallbacksAndMessages(null);
                    v.setPressed(false); v.invalidate();
                    if (!moved[0] && !longed[0] && e.getAction() == MotionEvent.ACTION_UP && onTap != null) onTap.run();
                    return true;
            }
            return false;
        });
    }

    // 녹화 취소: 기록한 동작을 버리고 끝내기
    void cancelRecord() {
        recActs.clear();
        recTargets = false;
        Macro m = rec;
        rec = null;
        removeView(recView); recView = null;
        recRemoveTools();
        if (panel != null) panel.setVisibility(View.VISIBLE);
        if (extra != null) extra.setVisibility(View.VISIBLE);
        applyTargetVisibility();
        toast("녹화를 취소했어요");
        if (panel != null) buildBar(); changed();
    }

    void stopRecord() {
        removeView(recView); recView = null;
        recRemoveTools();
        Macro m = rec; rec = null;
        while (!recActs.isEmpty() && T.DELAY.equals(recActs.get(recActs.size() - 1).type)) recActs.remove(recActs.size() - 1);
        if (panel != null) panel.setVisibility(View.VISIBLE);
        if (extra != null) extra.setVisibility(View.VISIBLE);
        if (recTargets) {
            recTargets = false;
            List<Act> t = Points.fromRecording(recActs, Ui.dp(40), SH / 4);
            Store.cur.acts.addAll(t);
            Store.save();
            if (panel == null) showPanel(); else showTargets();
            toast("녹화 끝: 과녁 " + t.size() + "개 추가");
            recActs.clear();
            if (panel != null) buildBar(); changed();
            return;
        }
        applyTargetVisibility();
        if (m != null && !recActs.isEmpty()) { m.acts.addAll(recActs); Store.save(); }
        toast("녹화 끝: " + recGestureCount() + "개 동작 추가");
        recActs.clear();
        if (panel != null) buildBar(); changed();
    }

    class RecView extends View {
        final class Ptr { final List<int[]> pts = new ArrayList<>(); long down, up, last; float maxD; }
        final android.util.SparseArray<Ptr> live = new android.util.SparseArray<>();
        final List<Ptr> done = new ArrayList<>();
        long gDown;
        boolean busy;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        RecView(Context c) { super(c); }

        @Override protected void onDraw(Canvas c) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Ui.dp(3)); p.setColor(recPaused ? Ui.SUB : 0xFFFF3B30);
            c.drawRect(Ui.dp(1.5f), Ui.dp(1.5f), getWidth() - Ui.dp(1.5f), getHeight() - Ui.dp(1.5f), p);
            int[] loc = new int[2]; getLocationOnScreen(loc);
            int halo = (Ui.BG & 0x00FFFFFF) | 0xCC000000;
            if (recMarks) {
                int n = 0;
                for (Act a : recActs) {
                    if (T.DELAY.equals(a.type) || T.GLOBAL.equals(a.type) || T.APP.equals(a.type)) { if (!T.DELAY.equals(a.type) && !a.multi) n++; continue; }
                    if (!a.multi) n++;
                    for (int pass = 0; pass < 2; pass++) {
                        p.setStyle(Paint.Style.STROKE); p.setColor(pass == 0 ? halo : Ui.TEXT); p.setStrokeWidth(pass == 0 ? Ui.dp(3.5f) : Ui.dp(1.4f));
                        if (T.SWIPE.equals(a.type)) {
                            int[][] pp = Runner.parsePath(a);
                            for (int i = 1; i < pp[0].length; i++) c.drawLine(pp[0][i - 1] - loc[0], pp[1][i - 1] - loc[1], pp[0][i] - loc[0], pp[1][i] - loc[1], p);
                        }
                        c.drawCircle(a.x - loc[0], a.y - loc[1], Ui.dp(T.LONG.equals(a.type) ? 13 : 11), p);
                    }
                    p.setStyle(Paint.Style.FILL); p.setTextSize(Ui.dp(11)); p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                    String s = String.valueOf(n); float tw = p.measureText(s);
                    p.setColor(Ui.TEXT); c.drawText(s, a.x - loc[0] - tw / 2, a.y - loc[1] + Ui.dp(4), p);
                }
            }
            // 지금 그리는 손가락
            p.setStyle(Paint.Style.STROKE); p.setColor(Ui.TEXT); p.setStrokeWidth(Ui.dp(3));
            for (int k = 0; k < live.size(); k++) {
                List<int[]> pts = live.valueAt(k).pts;
                for (int i = 1; i < pts.size(); i++) c.drawLine(pts.get(i - 1)[0] - loc[0], pts.get(i - 1)[1] - loc[1], pts.get(i)[0] - loc[0], pts.get(i)[1] - loc[1], p);
            }
            if (recPaused) {
                String s = "일시정지 중 · 녹화하지 않아요";
                p.setStyle(Paint.Style.FILL); p.setTextSize(Ui.dp(14)); float tw = p.measureText(s), cx = getWidth() / 2f;
                p.setColor(Ui.BG); c.drawRoundRect(new RectF(cx - tw / 2 - Ui.dp(12), Ui.dp(120), cx + tw / 2 + Ui.dp(12), Ui.dp(152)), Ui.dp(8), Ui.dp(8), p);
                p.setColor(Ui.TEXT); c.drawText(s, cx - tw / 2, Ui.dp(141), p);
            }
        }

        void addPtr(MotionEvent e, int idx, long t) {
            Ptr q = new Ptr(); q.down = t; q.last = t;
            q.pts.add(new int[]{(int) rawX(e, idx), (int) rawY(e, idx)});
            live.put(e.getPointerId(idx), q);
        }
        float rawX(MotionEvent e, int i) { return Build.VERSION.SDK_INT >= 29 ? e.getRawX(i) : e.getX(i) + (e.getRawX() - e.getX()); }
        float rawY(MotionEvent e, int i) { return Build.VERSION.SDK_INT >= 29 ? e.getRawY(i) : e.getY(i) + (e.getRawY() - e.getY()); }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (busy || recPaused) return true;
            long t = System.currentTimeMillis();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    live.clear(); done.clear(); gDown = t;
                    recGap();
                    addPtr(e, 0, t);
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (live.size() < 9) addPtr(e, e.getActionIndex(), t);
                    break;
                case MotionEvent.ACTION_MOVE:
                    for (int i = 0; i < e.getPointerCount(); i++) {
                        Ptr q = live.get(e.getPointerId(i));
                        if (q == null) continue;
                        int x = (int) rawX(e, i), y = (int) rawY(e, i);
                        int[] f = q.pts.get(0), l = q.pts.get(q.pts.size() - 1);
                        q.maxD = Math.max(q.maxD, (float) Math.hypot(x - f[0], y - f[1]));
                        if (t - q.last >= 16 && Math.hypot(x - l[0], y - l[1]) >= Ui.dp(3)) { q.pts.add(new int[]{x, y}); q.last = t; }
                    }
                    invalidate();
                    break;
                case MotionEvent.ACTION_POINTER_UP: {
                    int i = e.getActionIndex();
                    Ptr q = live.get(e.getPointerId(i));
                    if (q != null) { q.pts.add(new int[]{(int) rawX(e, i), (int) rawY(e, i)}); q.up = t; done.add(q); live.remove(e.getPointerId(i)); }
                    break;
                }
                case MotionEvent.ACTION_UP: {
                    Ptr q = live.get(e.getPointerId(0));
                    if (q != null) { q.pts.add(new int[]{(int) e.getRawX(), (int) e.getRawY()}); q.up = t; done.add(q); }
                    live.clear();
                    finishGesture();
                    break;
                }
                case MotionEvent.ACTION_CANCEL: live.clear(); done.clear(); break;
            }
            return true;
        }

        void finishGesture() {
            if (done.isEmpty()) return;
            java.util.Collections.sort(done, (a, b) -> Long.compare(a.down, b.down));
            List<Act> made = new ArrayList<>();
            for (int k = 0; k < done.size(); k++) {
                Ptr q = done.get(k);
                int dur = (int) Math.max(1, q.up - q.down);
                int[] f = q.pts.get(0), l = q.pts.get(q.pts.size() - 1);
                Act a = new Act();
                a.multi = k > 0; a.start = (int) (q.down - gDown);
                if (q.maxD < Ui.dp(12)) {
                    if (dur < 450) { a.type = T.TAP; a.x = f[0]; a.y = f[1]; a.count = 1; a.ms = 40; }
                    else { a.type = T.LONG; a.x = f[0]; a.y = f[1]; a.ms = dur; }
                } else {
                    a.type = T.SWIPE; a.x = f[0]; a.y = f[1]; a.x2 = l[0]; a.y2 = l[1]; a.ms = Math.max(60, dur);
                    StringBuilder sb = new StringBuilder();
                    int n = q.pts.size(), step = Math.max(1, n / 60);
                    for (int i = 0; i < n; i += step) sb.append(q.pts.get(i)[0]).append(',').append(q.pts.get(i)[1]).append(';');
                    sb.append(l[0]).append(',').append(l[1]);
                    a.text = sb.toString();
                }
                made.add(a);
            }
            done.clear();
            recActs.addAll(made);
            recUpdate();
            replay(made);
        }

        // 녹화한 동작을 진짜 앱에도 그대로 전달 (여러 손가락 포함)
        void replay(List<Act> made) {
            busy = true;
            rlp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { wm.updateViewLayout(this, rlp); } catch (Exception ignored) { }
            GestureDescription.Builder gb = new GestureDescription.Builder();
            long cap = GestureDescription.getMaxGestureDuration() - 100;
            int n = 0;
            for (Act a : made) {
                if (n >= GestureDescription.getMaxStrokeCount()) break;
                Points.Stroke st = Points.strokeAdv(a);
                Path path = new Path();
                path.moveTo(Math.max(0, st.xs[0]), Math.max(0, st.ys[0]));
                for (int i = 1; i < st.xs.length; i++) path.lineTo(Math.max(0, st.xs[i]), Math.max(0, st.ys[i]));
                long s0 = Math.min(st.start, cap - 10), d = Math.max(1, Math.min(st.ms, cap - s0));
                gb.addStroke(new GestureDescription.StrokeDescription(path, s0, d));
                n++;
            }
            final View self = this;
            Runnable back = () -> {
                busy = false; invalidate();
                lastUp = System.currentTimeMillis();
                if (recView != self) return;
                setRecTouch(!recPaused);
            };
            main.postDelayed(() -> {
                boolean ok;
                try {
                    ok = dispatchGesture(gb.build(), new GestureResultCallback() {
                        @Override public void onCompleted(GestureDescription d) { main.postDelayed(back, 60); }
                        @Override public void onCancelled(GestureDescription d) { main.postDelayed(back, 60); }
                    }, main);
                } catch (Exception ex) { ok = false; }
                if (!ok) back.run();
            }, 40);
        }
    }

    // 고급 매크로에서 동시 동작
    @Override public boolean group(List<Act> list) {
        GestureDescription.Builder gb = new GestureDescription.Builder();
        long cap = GestureDescription.getMaxGestureDuration() - 100, max = 0;
        int n = 0;
        for (Act a : list) {
            if (n >= GestureDescription.getMaxStrokeCount()) break;
            Points.Stroke st = Points.strokeAdv(a);
            Path path = new Path();
            path.moveTo(Math.max(0, st.xs[0]), Math.max(0, st.ys[0]));
            for (int i = 1; i < st.xs.length; i++) path.lineTo(Math.max(0, st.xs[i]), Math.max(0, st.ys[i]));
            long s0 = Math.min(st.start, cap - 10), d = Math.max(1, Math.min(st.ms, cap - s0));
            gb.addStroke(new GestureDescription.StrokeDescription(path, s0, d));
            max = Math.max(max, s0 + d); n++;
        }
        return n > 0 && gesture(gb.build(), max);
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
