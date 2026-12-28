package com.chiro.macropro;

import android.graphics.Point;
import android.graphics.Rect;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

interface Host {
    boolean tap(int x, int y, int holdMs);
    boolean path(int[] xs, int[] ys, int ms);
    Shot shot();
    void global(int id);
    boolean launch(String pkg);
    boolean setText(String t, boolean append);
    void notifyUser(String text, boolean vibrate);
    String fgPkg();
    void step(Runner r, int idx);
    void finished(Runner r);
    boolean group(List<Act> acts);
    boolean taps(List<int[]> pts);      // 여러 자리를 한 동작으로 이어서 누르기
}

final class Runner implements Runnable {
    final Macro m;
    final Host h;
    private final CountDownLatch stopL = new CountDownLatch(1);
    volatile boolean alive;
    volatile String now = "";
    volatile int line;            // 지금 몇 번째 줄 (막대에 보여 주기)
    volatile boolean seeking;     // 그림·색 찾는 중
    private final java.util.TreeMap<Integer, Integer> lineMiss = new java.util.TreeMap<>();
    volatile int pass = 0;
    private final Random rnd = new Random();
    private Thread th;
    private int steps;
    // 실행 기록
    private int resKind = -1, finds, misses;
    private String resDetail = "", resShot = "";
    private final HashMap<Act, Integer> okCnt = new HashMap<>(), failCnt = new HashMap<>();

    Runner(Host h, Macro m) { this.h = h; this.m = m; }
    volatile long startedAt, endedAt;
    int result() { return resKind; }          // 0 끝까지 1 직접 멈춤 2 조건으로 멈춤 3 문제
    String resultText() { return resDetail; }

    private void end(int kind, String detail, boolean shot) {
        if (resKind >= 0) return;
        resKind = kind; resDetail = detail == null ? "" : detail;
        if (shot && Store.s.logRuns) resShot = RunLog.shot(h.shot());
    }

    void start() { alive = true; th = new Thread(this, "macro"); th.start(); }
    void stop() { stopL.countDown(); }
    boolean stopped() { return stopL.getCount() == 0; }
    void join(long ms) { try { if (th != null) th.join(ms); } catch (InterruptedException ignored) { } }

    private boolean waitMs(long ms) {
        if (ms <= 0) return !stopped();
        try { return !stopL.await(ms, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { return false; }
    }
    private int scale(int ms) { return m.speed <= 0 ? ms : (int) ((long) ms * 100 / m.speed); }
    private boolean waitScaled(int ms) { return waitMs(scale(ms)); }

    @Override public void run() {
        long started = System.currentTimeMillis();
        startedAt = started;
        try {
            while (!stopped()) {
                pass++;
                if (!exec(m.acts, 0)) break;
                if (m.repeat > 0 && pass >= m.repeat) break;
                if (!waitScaled(Math.max(1, m.repeatDelay))) break;
            }
        } catch (Throwable e) {
            end(3, "오류: " + e, false);
        } finally {
            if (resKind < 0) end(stopped() ? 1 : 0, stopped() && line > 0 ? "멈출 때 " + line + "번 줄 (" + T.name(m.acts.get(Math.min(m.acts.size() - 1, line - 1)).type) + ")" : "", false);
            if (!lineMiss.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (java.util.Map.Entry<Integer, Integer> e : lineMiss.entrySet()) { if (sb.length() > 0) sb.append(", "); sb.append(e.getKey()).append("번 줄 ").append(e.getValue()).append("번"); }
                resDetail = (resDetail.isEmpty() ? "" : resDetail + "\n") + "못 찾은 줄: " + sb;
            }
            try {
                if (Store.s.logRuns) {
                    RunRec r = new RunRec();
                    r.at = RunLog.stamp(started); r.name = m.name; r.kind = 0;
                    r.ms = (int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - started);
                    r.passes = pass; r.finds = finds; r.misses = misses; r.res = resKind; r.detail = resDetail; r.shot = resShot;
                    RunLog.add(r);
                }
            } catch (Throwable ignored) { }
            endedAt = System.currentTimeMillis();
            alive = false;
            h.finished(this);
        }
    }

    private boolean appOk() {
        if (m.onlyPkg == null || m.onlyPkg.isEmpty()) return true;
        while (!m.onlyPkg.equals(h.fgPkg())) {
            now = "앱 기다리는 중";
            if (Dbg.ON) android.util.Log.i("MPDBG", "앱 기다리는 중: " + m.onlyPkg + " 지금 " + h.fgPkg());
            if (!waitMs(300)) return false;
        }
        return true;
    }

    private int jit(int v, Act a) {
        int j = Math.max(a.jitter, m.jitter);
        return j <= 0 ? v : v + rnd.nextInt(j * 2 + 1) - j;
    }

    // false = 정지
    boolean exec(List<Act> acts, int depth) {
        HashMap<String, Integer> labels = new HashMap<>();
        for (int i = 0; i < acts.size(); i++) {
            Act a = acts.get(i);
            if (T.LABEL.equals(a.type) && a.label != null && !a.label.isEmpty() && !labels.containsKey(a.label)) labels.put(a.label, i);
        }
        ArrayDeque<int[]> loops = new ArrayDeque<>();

        for (int i = 0; i < acts.size(); i++) {
            if (stopped()) return false;
            Act a = acts.get(i);
            if (a.off) continue;
            if (!appOk()) return false;
            if (++steps % 300 == 0 && !waitMs(1)) return false;
            now = (i + 1) + ". " + T.name(a.type);
            if (Dbg.ON && depth == 0) android.util.Log.i("MPDBG", "▶ " + (i + 1) + "번 줄 " + T.name(a.type) + (a.label != null && !a.label.isEmpty() ? " [" + a.label + "]" : ""));
            if (depth == 0) { line = i + 1; h.step(this, i); }

            // 여러 손가락 동시 동작 (녹화로 생김)
            if ((T.TAP.equals(a.type) || T.LONG.equals(a.type) || T.SWIPE.equals(a.type)) && i + 1 < acts.size() && acts.get(i + 1).multi) {
                int j = i;
                while (j + 1 < acts.size() && acts.get(j + 1).multi && !acts.get(j + 1).off) {
                    String t2 = acts.get(j + 1).type;
                    if (!(T.TAP.equals(t2) || T.LONG.equals(t2) || T.SWIPE.equals(t2))) break;
                    j++;
                }
                if (j > i) { h.group(new java.util.ArrayList<>(acts.subList(i, j + 1))); i = j; continue; }
            }
            int res = -1;
            // 화면을 바꿀 수 있는 동작 뒤에는 새로 찍어서 보기
            if (!(T.COLOR.equals(a.type) || T.IMAGE.equals(a.type) || T.OCR.equals(a.type) || T.TAP.equals(a.type) || T.LABEL.equals(a.type) || T.GOTO.equals(a.type) || T.LOOP.equals(a.type) || T.LOOPEND.equals(a.type) || T.DELAY.equals(a.type) && scale(a.ms) < 50)) dropFrame();
            curAct = a;
            switch (a.type) {
                case T.TAP: {
                    int n = Math.max(1, a.count);
                    for (int k = 0; k < n; k++) {
                        h.tap(jit(a.x, a), jit(a.y, a), 40);
                        if (stopped()) return false;
                        if (k < n - 1 && !waitScaled(Math.max(10, a.ms))) return false;
                    }
                    break;
                }
                case T.LONG:
                    h.tap(jit(a.x, a), jit(a.y, a), Math.max(100, a.ms));
                    break;
                case T.SWIPE: {
                    int[][] p = parsePath(a);
                    h.path(p[0], p[1], Math.max(50, a.ms));
                    break;
                }
                case T.DELAY: {
                    int ms = a.ms + (a.rand > 0 ? rnd.nextInt(a.rand + 1) : 0);
                    now = (i + 1) + ". 대기 " + ms + "ms";
                    if (!waitScaled(ms)) return false;
                    break;
                }
                case T.COLOR: res = doColor(a) ? 1 : 0; if (stopped()) return false; break;
                case T.IMAGE: res = doImage(a) ? 1 : 0; if (stopped()) return false; break;
                case T.OCR: res = doOcr(a) ? 1 : 0; if (stopped()) return false; break;
                case T.LOOP:
                    if (!loops.isEmpty() && loops.peek()[0] == i) loops.pop();
                    loops.push(new int[]{i, a.count <= 0 ? -1 : a.count});
                    break;
                case T.LOOPEND:
                    if (!loops.isEmpty()) {
                        int[] top = loops.peek();
                        if (top[1] == -1) i = top[0];
                        else { top[1]--; if (top[1] > 0) i = top[0]; else loops.pop(); }
                    }
                    break;
                case T.GOTO: { Integer j = labels.get(a.label); if (j != null) i = j; break; }
                case T.CALL: {
                    Macro sub = Store.find(a.text);
                    if (sub != null && sub != m && depth < 6) { if (!exec(sub.acts, depth + 1)) return false; }
                    break;
                }
                case T.STOP: end(0, (i + 1) + "번 줄 「매크로 정지」에서 끝남", false); return false;
                case T.GLOBAL: {
                    int idx = Math.max(0, Math.min(T.GLOBAL_IDS.length - 1, a.mode));
                    h.global(T.GLOBAL_IDS[idx]);
                    if (!waitMs(300)) return false;
                    break;
                }
                case T.APP:
                    h.launch(a.pkg);
                    if (!waitMs(Math.max(300, a.ms))) return false;
                    break;
                case T.TEXT: h.setText(a.text, a.mode == 1); if (!waitMs(150)) return false; break;
                case T.NOTIFY: h.notifyUser(a.text, a.mode == 0); break;
                default: break;
            }

            if (res >= 0) {
                int act = res == 1 ? a.okDo : a.failDo;
                String lb = res == 1 ? a.okLabel : a.failLabel;
                // 횟수 조건: 찾은 횟수(누적) / 연속으로 못 찾은 횟수가 정한 만큼 돼야 위 동작
                String cnt = "";
                if (res == 1) {
                    finds++; failCnt.put(a, 0);
                    Integer c0 = okCnt.get(a); int c = (c0 == null ? 0 : c0) + 1;
                    if (act != 0 && a.okN > 1) { if (c < a.okN) { act = 0; okCnt.put(a, c); } else { okCnt.put(a, 0); cnt = " (" + a.okN + "번째)"; } }
                    else okCnt.put(a, c);
                } else {
                    misses++;
                    if (depth == 0) { Integer lm = lineMiss.get(i + 1); lineMiss.put(i + 1, lm == null ? 1 : lm + 1); }
                    Integer c0 = failCnt.get(a); int c = (c0 == null ? 0 : c0) + 1;
                    if (act != 0 && a.failN > 1) { if (c < a.failN) { act = 0; failCnt.put(a, c); } else { failCnt.put(a, 0); cnt = " (" + a.failN + "번 연속)"; } }
                    else failCnt.put(a, c);
                }
                if (act == 2) {
                    String what = T.IMAGE.equals(a.type) ? "그림을" : T.OCR.equals(a.type) ? "글자를" : "색을";
                    end(2, (i + 1) + "번 줄 「" + T.name(a.type) + "」: " + what + " " + (res == 1 ? "찾아서" : "못 찾아서") + cnt + " 멈춤", res == 0);
                    return false;
                }
                if (act == 1) { Integer j = labels.get(lb); if (j != null) i = j; }
            }
        }
        return true;
    }

    static int[][] parsePath(Act a) {
        if (a.text != null && a.text.contains(";")) {
            String[] parts = a.text.split(";");
            int[] xs = new int[parts.length], ys = new int[parts.length];
            int n = 0;
            for (String p : parts) {
                String[] xy = p.split(",");
                if (xy.length != 2) continue;
                try { xs[n] = Integer.parseInt(xy[0].trim()); ys[n] = Integer.parseInt(xy[1].trim()); n++; } catch (Exception ignored) { }
            }
            if (n >= 2) {
                int[] x2 = new int[n], y2 = new int[n];
                System.arraycopy(xs, 0, x2, 0, n); System.arraycopy(ys, 0, y2, 0, n);
                return new int[][]{x2, y2};
            }
        }
        return new int[][]{{a.x, a.x2}, {a.y, a.y2}};
    }

    private interface Check { Point run(Shot s); }

    private Point poll(int timeout, Check c) {
        seeking = true;
        try { return poll0(timeout, c); } finally { seeking = false; }
    }

    // ---- 빠르게 찾기: 화면 찍기는 안드로이드가 0.36초에 한 번만 허락해서, 줄마다 새로 찍으면 「속도」를 아무리 올려도 느림 ----
    private Shot frame; private long frameAt;
    private final java.util.IdentityHashMap<Act, Boolean> used = new java.util.IdentityHashMap<>();   // 이 화면을 이미 본 줄
    private final List<int[]> hot = new java.util.ArrayList<>();                                       // 계속 누를 자리
    private final HashMap<String, Point> lastHit = new HashMap<>();
    private Act curAct;

    private Shot fresh() {
        // 다음 화면을 찍을 수 있을 때까지 노는 대신 찾은 자리를 계속 누름
        while (!hot.isEmpty() && !stopped() && System.currentTimeMillis() - frameAt < 330) if (!h.taps(hot)) break;
        hot.clear(); used.clear();
        frame = h.shot(); frameAt = System.currentTimeMillis();
        return frame;
    }
    private void dropFrame() { frame = null; hot.clear(); }
    private Shot see() {
        Act a = curAct;
        boolean ok = m.turbo && a != null && frame != null && System.currentTimeMillis() - frameAt < 600 && !used.containsKey(a);
        Shot s = ok ? frame : fresh();
        if (a != null) used.put(a, true);
        return s;
    }

    private Point poll0(int timeout, Check c) {
        long end = System.currentTimeMillis() + Math.max(0, timeout);
        while (!stopped()) {
            Shot s = see();
            if (s != null) { Point p = c.run(s); if (p != null) return p; }
            if (timeout <= 0 || System.currentTimeMillis() >= end) return null;
            if (!waitMs(50)) return null;
        }
        return null;
    }

    private void clickAt(Act a, Point p) {
        h.tap(p.x + a.offX, p.y + a.offY, 40);
        if (a.rapid) hot.add(new int[]{p.x + a.offX, p.y + a.offY});
        if (a.mode == 3) { waitMs(80); h.tap(p.x + a.offX, p.y + a.offY, 40); }
    }

    private boolean doColor(Act a) {
        Point p = poll(a.timeout, s -> {
            if (a.hasRegion()) return Finder.findColor(s, Finder.area(s, a.rx1, a.ry1, a.rx2, a.ry2), a.rgb, a.tol);
            return Finder.near(s.at(a.x, a.y), a.rgb, a.tol) ? new Point(a.x, a.y) : null;
        });
        if (p != null && a.clickFound) clickAt(a, p);
        return p != null;
    }

    private boolean ocrWarned;
    private boolean doOcr(Act a) {
        Point p = poll(a.timeout, s -> Ocr.find(s, Finder.area(s, a.rx1, a.ry1, a.rx2, a.ry2), a.text, a.match));
        if (Ocr.err != null && !ocrWarned) { ocrWarned = true; h.notifyUser("글자 찾기 오류: " + Ocr.err, false); }
        if (p != null && a.clickFound) clickAt(a, p);
        if (Dbg.ON) android.util.Log.i("MPDBG", "줄 " + line + " 글자 " + a.text + " → " + (p == null ? "못 찾음" : p.x + "," + p.y));
        return p != null;
    }

    private boolean doImage(Act a) {
        // 그림을 여러 장 넣었으면 앞 그림부터 찾아서 하나라도 보이면 찾은 것
        java.util.List<String> ps = a.imgs();
        java.util.List<Finder.Tpl> ts = new java.util.ArrayList<>();
        for (String p : ps) { Finder.Tpl t = Finder.load(p); if (t != null) ts.add(t); }
        if (ts.isEmpty()) { if (Dbg.ON) android.util.Log.i("MPDBG", "줄 " + line + " 그림 파일 없음: " + a.path); return false; }
        final int[] which = {-1};
        Point p = poll(a.timeout, s -> {
            Rect r = Finder.area(s, a.rx1, a.ry1, a.rx2, a.ry2);
            for (int i = 0; i < ts.size(); i++) {
                // 지난번에 찾은 자리부터 (화면 전체를 뒤지지 않아서 훨씬 빠름)
                Finder.Tpl t = ts.get(i); String key = ps.get(0) + "#" + i + "#" + s.w; Point old = m.turbo ? lastHit.get(key) : null, q = null;
                if (old != null) {
                    int x0 = old.x - t.w / 2 - 6, y0 = old.y - t.h / 2 - 6;
                    Rect n = new Rect(Math.max(r.left, x0), Math.max(r.top, y0), Math.min(r.right, x0 + t.w + 13), Math.min(r.bottom, y0 + t.h + 13));
                    if (n.right - n.left >= t.w && n.bottom - n.top >= t.h) q = Finder.findImage(s, t, n, a.thr, a.tol);
                }
                if (q == null) q = Finder.findImage(s, t, r, a.thr, a.tol);
                if (q != null) { which[0] = i; lastHit.put(key, q); return q; }
            }
            return null;
        });
        if (p != null && a.clickFound) clickAt(a, p);
        if (Dbg.ON) android.util.Log.i("MPDBG", "줄 " + line + " 이미지 " + ts.size() + "장 → " + (p == null ? "못 찾음" : (which[0] + 1) + "번째 그림 " + p.x + "," + p.y + (a.clickFound ? " 터치" : "")));
        return p != null;
    }
}
