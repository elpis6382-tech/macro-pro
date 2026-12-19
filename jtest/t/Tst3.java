package com.chiro.macropro;
import java.util.*;
public class Tst3 {
  static int fails = 0;
  static void check(boolean ok, String n) { System.out.println((ok ? "  OK   " : "  FAIL ") + n); if (!ok) fails++; }
  static Act tap(int x, int y) { Act a = new Act(); a.type = T.TAP; a.x = x; a.y = y; return a; }
  public static void main(String[] x) {
    Settings s = new Settings();
    // 묶음
    List<Act> l = new ArrayList<>();
    l.add(tap(1,1)); Act b = tap(2,2); b.multi = true; l.add(b); Act c = tap(3,3); c.multi = true; l.add(c);
    Act back = tap(0,0); back.mode = 3; back.multi = true; l.add(back);
    l.add(tap(4,4)); Act sw = new Act(); sw.type = T.SWIPE; sw.multi = true; l.add(sw);
    List<int[]> g = Points.groups(l);
    String gs = ""; for (int[] q : g) gs += "[" + q[0] + "-" + q[1] + "]";
    check(gs.equals("[0-2][3-3][4-5]"), "동시 묶음 " + gs + " (뒤로 버튼은 못 묶음)");
    Act first = tap(5,5); first.multi = true; check(Points.groups(Arrays.asList(first)).size() == 1, "첫 과녁의 동시 표시는 무시");
    // 핀치
    Act p = new Act(); p.type = T.PINCH; p.x = 500; p.y = 800; p.x2 = 300; p.mode = 0;
    List<Points.Stroke> st = Points.strokes(p, s, 0, 0, 0, 3f);
    Points.Stroke s1 = st.get(0), s2 = st.get(1);
    double d0 = Math.hypot(s1.xs[0] - s2.xs[0], s1.ys[0] - s2.ys[0]), d1 = Math.hypot(s1.xs[1] - s2.xs[1], s1.ys[1] - s2.ys[1]);
    check(st.size() == 2 && d1 > d0 * 3 && s1.ms == 400, "핀치 확대: 두 손가락이 벌어짐 (" + (int) d0 + " → " + (int) d1 + ")");
    p.mode = 1; st = Points.strokes(p, s, 0, 0, 0, 3f);
    d0 = Math.hypot(st.get(0).xs[0] - st.get(1).xs[0], 0); d1 = Math.hypot(st.get(0).xs[1] - st.get(1).xs[1], 0);
    check(d1 < d0, "핀치 축소: 오므려짐");
    // 길게, 기본 시간
    Act lg = tap(1,1); lg.mode = 2; check(Points.holdOf(lg, s, 0) == 1000, "길게 기본 1초");
    s.clickHold = 25; check(Points.holdOf(tap(1,1), s, 5) == 30, "터치 시간 + 랜덤");
    // 녹화 → 과녁
    List<Act> rec = new ArrayList<>();
    Act r1 = new Act(); r1.type = T.TAP; r1.x = 10; r1.y = 20; rec.add(r1);
    Act d = new Act(); d.type = T.DELAY; d.ms = 700; rec.add(d);
    Act r2 = new Act(); r2.type = T.LONG; r2.x = 30; r2.y = 40; r2.ms = 1500; rec.add(r2);
    Act d2 = new Act(); d2.type = T.DELAY; d2.ms = 300; rec.add(d2);
    Act r3 = new Act(); r3.type = T.SWIPE; r3.x = 0; r3.y = 0; r3.x2 = 100; r3.y2 = 0; r3.ms = 400; r3.text = "0,0;50,1;100,0"; rec.add(r3);
    Act r4 = new Act(); r4.type = T.SWIPE; r4.x = 0; r4.y = 0; r4.x2 = 100; r4.y2 = 0; r4.ms = 600; r4.text = "0,0;30,80;60,-60;100,0"; rec.add(r4);
    List<Act> t = Points.fromRecording(rec);
    check(t.size() == 4 && t.get(0).wait == 700 && t.get(1).mode == 2 && t.get(1).hold == 1500 && t.get(1).wait == 300, "녹화: 터치·길게·대기");
    check(t.get(2).mode == 0 && t.get(2).text.isEmpty() && t.get(3).mode == 1 && t.get(3).text.contains(";"), "녹화: 직선은 스와이프, 구불구불은 곡선");
    // 곡선 옮기기
    check(Points.shift("1,2;3,4", 10, -1).equals("11,1;13,3"), "곡선 통째로 옮기기");
    // 곡선 실행 경로
    st = Points.strokes(t.get(3), s, 5, 5, 0, 3f);
    check(st.get(0).xs.length == 4 && st.get(0).xs[0] == 5 && st.get(0).ms == 600, "곡선 그대로 따라감");
    System.out.println(fails == 0 ? "\n전부 통과" : "\n실패 " + fails); System.exit(fails);
  }
}
