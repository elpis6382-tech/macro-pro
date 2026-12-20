package com.chiro.macropro;

import java.util.ArrayList;
import java.util.List;

// 과녁 실행 계산 (안드로이드 없이 테스트 가능)
final class Points {
    static final class Stroke { int[] xs, ys; int ms, start; Stroke(int[] x, int[] y, int ms) { xs = x; ys = y; this.ms = ms; } }

    // 화면 위치가 있는 동작 (동시에 묶을 수 있음)
    static boolean positional(Act a) {
        if (T.SWIPE.equals(a.type) || T.PINCH.equals(a.type)) return true;
        return T.TAP.equals(a.type) && a.mode <= 2;
    }

    // [시작, 끝] 묶음. 「앞 과녁과 동시에」가 켜진 과녁은 앞 과녁과 한 번에 실행
    static List<int[]> groups(List<Act> acts) {
        List<int[]> g = new ArrayList<>();
        int n = acts.size(), i = 0;
        while (i < n) {
            int j = i;
            if (positional(acts.get(i)))
                while (j + 1 < n && acts.get(j + 1).multi && positional(acts.get(j + 1)) && j + 1 - i < 9) j++;
            g.add(new int[]{i, j});
            i = j + 1;
        }
        return g;
    }

    static int holdOf(Act a, Settings s, int hr) {
        if (T.SWIPE.equals(a.type)) return Math.max(30, (a.hold > 0 ? a.hold : s.swipeMs) + hr);
        if (T.PINCH.equals(a.type)) return Math.max(100, (a.hold > 0 ? a.hold : 400) + hr);
        if (a.mode == 2) return Math.max(100, (a.hold > 0 ? a.hold : 1000) + hr);
        return Math.max(1, (a.hold > 0 ? a.hold : s.clickHold) + hr);
    }

    // 한 과녁의 손가락 움직임 (dp = 화면 밀도)
    static List<Stroke> strokes(Act a, Settings s, int dx, int dy, int hr, float dp) {
        List<Stroke> l = new ArrayList<>();
        int ms = holdOf(a, s, hr);
        if (T.SWIPE.equals(a.type)) {
            int[][] p = Runner.parsePath(a);
            int[] xs = p[0].clone(), ys = p[1].clone();
            for (int i = 0; i < xs.length; i++) { xs[i] += dx; ys[i] += dy; }
            l.add(new Stroke(xs, ys, ms));
        } else if (T.PINCH.equals(a.type)) {
            int r0 = Math.round(22 * dp), r1 = Math.max(r0 + Math.round(20 * dp), a.x2);
            int from = a.mode == 1 ? r1 : r0, to = a.mode == 1 ? r0 : r1;
            int cx = a.x + dx, cy = a.y + dy;
            double k = Math.sqrt(0.5);
            int f = (int) Math.round(from * k), t = (int) Math.round(to * k);
            l.add(new Stroke(new int[]{cx - f, cx - t}, new int[]{cy - f, cy - t}, ms));
            l.add(new Stroke(new int[]{cx + f, cx + t}, new int[]{cy + f, cy + t}, ms));
        } else {
            l.add(new Stroke(new int[]{a.x + dx}, new int[]{a.y + dy}, ms));
        }
        for (Stroke st : l) st.start = Math.max(0, a.start);
        return l;
    }

    // 고급 매크로 동작(TAP/LONG/SWIPE)의 손가락 움직임
    static Stroke strokeAdv(Act a) {
        Stroke st;
        if (T.SWIPE.equals(a.type)) { int[][] p = Runner.parsePath(a); st = new Stroke(p[0], p[1], Math.max(30, a.ms)); }
        else st = new Stroke(new int[]{a.x}, new int[]{a.y}, T.LONG.equals(a.type) ? Math.max(100, a.ms) : 40);
        st.start = Math.max(0, a.start);
        return st;
    }

    // 녹화한 동작 → 과녁
    static List<Act> fromRecording(List<Act> rec) { return fromRecording(rec, 120, 300); }
    static List<Act> fromRecording(List<Act> rec, int sideX, int sideY) {
        List<Act> out = new ArrayList<>();
        Act prev = null;
        int sys = 0;
        for (Act r : rec) {
            if (T.DELAY.equals(r.type)) { if (prev != null) prev.wait = Math.max(1, r.ms); continue; }
            Act t = new Act();
            t.count = 1; t.ms = 0; t.x = r.x; t.y = r.y; t.multi = r.multi; t.start = r.start;
            if (T.TAP.equals(r.type)) { t.type = T.TAP; t.mode = 0; }
            else if (T.LONG.equals(r.type)) { t.type = T.TAP; t.mode = 2; t.hold = Math.max(100, r.ms); }
            else if (T.SWIPE.equals(r.type)) {
                t.type = T.SWIPE; t.x2 = r.x2; t.y2 = r.y2; t.hold = Math.max(30, r.ms);
                int pts = r.text == null ? 0 : r.text.split(";").length;
                if (pts > 2 && !straight(r)) { t.mode = 1; t.text = r.text; } else { t.mode = 0; t.text = ""; }
            } else if (T.GLOBAL.equals(r.type)) {
                int g = r.mode; // T.GLOBAL_NAMES 순서: 0 뒤로 1 홈 2 최근 3 알림창
                if (g != 0 && g != 1 && g != 3) continue;
                t.type = T.TAP; t.mode = g == 0 ? 3 : g == 1 ? 4 : 5; t.multi = false;
                t.x = sideX; t.y = sideY + (sys++ % 8) * 90;
            } else if (T.APP.equals(r.type)) {
                t.type = T.TAP; t.mode = 6; t.pkg = r.pkg; t.text = r.text; t.multi = false;
                t.x = sideX; t.y = sideY + (sys++ % 8) * 90;
            } else continue;
            out.add(t);
            prev = t;
        }
        return out;
    }

    // 거의 직선이면 직선 스와이프로
    static boolean straight(Act r) {
        int[][] p = Runner.parsePath(r);
        int n = p[0].length;
        double x1 = p[0][0], y1 = p[1][0], x2 = p[0][n - 1], y2 = p[1][n - 1];
        double len = Math.hypot(x2 - x1, y2 - y1);
        if (len < 1) return false;
        double max = 0;
        for (int i = 0; i < n; i++) max = Math.max(max, Math.abs((x2 - x1) * (y1 - p[1][i]) - (x1 - p[0][i]) * (y2 - y1)) / len);
        return max < Math.max(12, len * 0.06);
    }

    // 곡선 통째로 옮기기
    static String shift(String path, int dx, int dy) {
        if (path == null || !path.contains(";")) return path;
        StringBuilder sb = new StringBuilder();
        for (String q : path.split(";")) {
            String[] xy = q.split(",");
            if (xy.length != 2) continue;
            try {
                if (sb.length() > 0) sb.append(';');
                sb.append(Integer.parseInt(xy[0].trim()) + dx).append(',').append(Integer.parseInt(xy[1].trim()) + dy);
            } catch (Exception ignored) { }
        }
        return sb.toString();
    }
}
