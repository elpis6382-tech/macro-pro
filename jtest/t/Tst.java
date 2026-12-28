package com.chiro.macropro;
import android.graphics.*;
import java.util.*;
public class Tst {
  static int fails = 0;
  static void check(boolean ok, String n) { System.out.println((ok ? "  OK   " : "  FAIL ") + n); if (!ok) fails++; }
  static class FakeHost implements Host {
    List<String> log = Collections.synchronizedList(new ArrayList<>());
    Shot screen; String fg = "game";
    public boolean tap(int x, int y, int hold) { log.add("tap " + x + "," + y + "," + hold); return true; }
    public boolean path(int[] xs, int[] ys, int ms) { log.add("path " + xs.length + "pts " + ms); return true; }
    public Shot shot() { try { Thread.sleep(30); } catch (Exception e) {} return screen; }
    public void global(int id) { log.add("global " + id); }
    public boolean launch(String p) { log.add("launch " + p); return true; }
    public boolean setText(String t, boolean a) { log.add("text " + t + " " + a); return true; }
    public void notifyUser(String t, boolean v) { log.add("notify " + t); }
    public String fgPkg() { return fg; }
    public void step(Runner r, int i) { }
    public void finished(Runner r) { }
    public boolean taps(List<int[]> l) { for (int[] q : l) { log.add("hot " + q[0] + "," + q[1]); try { Thread.sleep(40); } catch (Exception e) {} } return true; }
    public boolean group(List<Act> l) { log.add("group " + l.size()); return true; }
  }
  static Act act(String t) { Act a = new Act(); a.type = t; return a; }
  static long run(FakeHost h, Macro m) {
    long t0 = System.currentTimeMillis();
    Runner r = new Runner(h, m); r.start(); r.join(10000); return System.currentTimeMillis() - t0;
  }
  public static void main(String[] args) throws Exception {
    // 반복 + 터치
    FakeHost h = new FakeHost();
    Macro m = new Macro(); m.name = "a";
    Act lp = act(T.LOOP); lp.count = 3; m.acts.add(lp);
    Act tp = act(T.TAP); tp.x = 100; tp.y = 200; m.acts.add(tp);
    Act d = act(T.DELAY); d.ms = 30; m.acts.add(d);
    m.acts.add(act(T.LOOPEND));
    long t = run(h, m);
    check(h.log.size() == 3 && h.log.get(0).equals("tap 100,200,40") && t >= 85 && t < 300, "반복 3번 터치 (" + h.log.size() + "번, " + t + "ms)");
    // 반복 횟수 2 × 겹친 반복 2×2 = 8
    h = new FakeHost(); m = new Macro(); m.repeat = 2;
    Act l1 = act(T.LOOP); l1.count = 2; Act l2 = act(T.LOOP); l2.count = 2;
    m.acts.add(l1); m.acts.add(l2); m.acts.add(act(T.TAP)); m.acts.add(act(T.LOOPEND)); m.acts.add(act(T.LOOPEND));
    run(h, m);
    check(h.log.size() == 8, "겹친 반복 × 매크로 반복 (" + h.log.size() + "번, 8 기대)");
    // 터치 횟수 + 흔들림
    h = new FakeHost(); m = new Macro();
    Act tj = act(T.TAP); tj.count = 50; tj.ms = 10; tj.jitter = 5; tj.x = 500; tj.y = 500; m.acts.add(tj);
    run(h, m);
    boolean within = true, varied = false;
    for (String s : h.log) { String[] p = s.substring(4).split(","); int x = Integer.parseInt(p[0]), y = Integer.parseInt(p[1]); if (Math.abs(x-500) > 5 || Math.abs(y-500) > 5) within = false; if (x != 500) varied = true; }
    check(h.log.size() == 50 && within && varied, "흔들림 ±5 안에서 50번");
    // 라벨 / 정지 / 건너뛰기
    h = new FakeHost(); m = new Macro();
    Act g = act(T.GOTO); g.label = "끝"; m.acts.add(g);
    Act longD = act(T.DELAY); longD.ms = 3000; m.acts.add(longD);
    Act lb = act(T.LABEL); lb.label = "끝"; m.acts.add(lb);
    Act off = act(T.TAP); off.off = true; m.acts.add(off);
    m.acts.add(act(T.STOP)); m.acts.add(act(T.TAP));
    t = run(h, m);
    check(t < 300 && h.log.isEmpty(), "라벨 이동·건너뛰기·정지 (" + t + "ms)");
    // 무한 + 외부 정지
    h = new FakeHost(); m = new Macro(); m.repeat = 0; Act dd = act(T.DELAY); dd.ms = 1000; m.acts.add(dd);
    Runner r = new Runner(h, m); r.start(); Thread.sleep(80); long t0 = System.currentTimeMillis(); r.stop(); r.join(2000);
    check(!r.alive && System.currentTimeMillis() - t0 < 200, "무한 반복 즉시 정지");
    // 속도 200%
    h = new FakeHost(); m = new Macro(); m.speed = 200; Act sd = act(T.DELAY); sd.ms = 200; m.acts.add(sd);
    t = run(h, m);
    check(t >= 95 && t < 200, "속도 200% (" + t + "ms)");
    // 스와이프 경로
    Act sw = act(T.SWIPE); sw.text = "10,10;20,20;30,30;40,40"; int[][] pp = Runner.parsePath(sw);
    check(pp[0].length == 4 && pp[1][3] == 40, "녹화 경로 읽기");
    sw.text = ""; pp = Runner.parsePath(sw); check(pp[0].length == 2, "직선 스와이프");
    // 화면 만들기 (랜덤 노이즈 400x300)
    int W = 400, H = 300; int[] px = new int[W * H]; Random rnd = new Random(3);
    for (int i = 0; i < px.length; i++) px[i] = 0xFF000000 | rnd.nextInt(0xFFFFFF);
    Shot screen = new Shot(W, H, px);
    int[] tpl = new int[40 * 30];
    for (int y = 0; y < 30; y++) for (int x = 0; x < 40; x++) tpl[y * 40 + x] = px[(100 + y) * W + 150 + x];
    Finder.Tpl tp1 = Finder.fromPixels(40, 30, tpl);
    long f0 = System.nanoTime();
    Point p = Finder.findImage(screen, tp1, new Rect(0, 0, W, H), 95, 10);
    check(p != null && p.x == 170 && p.y == 115, "이미지 찾기 " + p + " " + (System.nanoTime() - f0) / 1000000 + "ms");
    check(Finder.findImage(screen, tp1, new Rect(0, 0, 160, 120), 95, 10) == null, "다른 영역에선 못 찾음");
    // 투명 픽셀 무시
    int[] tpl2 = tpl.clone(); for (int i = 0; i < 200; i++) tpl2[i] = 0x00FF00FF;
    check(Finder.findImage(screen, Finder.fromPixels(40, 30, tpl2), new Rect(0, 0, W, H), 98, 5) != null, "투명 부분 무시");
    // 색
    int c = px[55 * W + 77] & 0xFFFFFF;
    Point cp = Finder.findColor(screen, new Rect(70, 50, 90, 60), c, 0);
    check(cp != null && cp.x == 77 && cp.y == 55, "영역에서 색 찾기 " + cp);
    // 이미지 조건 → 분기 → 찾으면 터치
    h = new FakeHost(); h.screen = screen;
    java.io.File ff = java.io.File.createTempFile("tpl", ".png"); ff.deleteOnExit();
    tp1.time = ff.lastModified(); Finder.cache.put(ff.getPath(), tp1);
    m = new Macro();
    Act im = act(T.IMAGE); im.path = ff.getPath(); im.thr = 95; im.tol = 10; im.clickFound = true; im.okDo = 1; im.okLabel = "ok"; m.acts.add(im);
    m.acts.add(act(T.STOP));
    Act lok = act(T.LABEL); lok.label = "ok"; m.acts.add(lok);
    Act after = act(T.GLOBAL); after.mode = 0; m.acts.add(after);
    // Finder.load 는 파일이 없으면 null → 캐시를 바로 쓰도록 우회
    run(h, m);
    check(h.log.size() == 2 && h.log.get(0).equals("tap 170,115,40") && h.log.get(1).equals("global 1"), "이미지 찾으면 터치 + 라벨로 분기 " + h.log);
    // 색 조건 (한 점)
    h = new FakeHost(); h.screen = screen; m = new Macro();
    Act co = act(T.COLOR); co.x = 77; co.y = 55; co.rgb = c; co.tol = 0; co.clickFound = true; co.offX = 3; m.acts.add(co);
    run(h, m);
    check(h.log.size() == 1 && h.log.get(0).equals("tap 80,55,40"), "색 찾고 보정해서 터치 " + h.log);
    // 못 찾으면 timeout 후 정지
    h = new FakeHost(); h.screen = screen; m = new Macro();
    Act cf = act(T.COLOR); cf.x = 1; cf.y = 1; cf.rgb = (px[W + 1] & 0xFFFFFF) ^ 0x808080; cf.tol = 0; cf.timeout = 300; cf.failDo = 2; m.acts.add(cf);
    m.acts.add(act(T.TAP));
    t = run(h, m);
    check(h.log.isEmpty() && t >= 280 && t < 1000, "못 찾으면 300ms 기다리고 정지 (" + t + "ms)");
    // 특정 앱에서만: 다른 앱이면 기다림
    h = new FakeHost(); h.fg = "other"; m = new Macro(); m.onlyPkg = "game"; m.acts.add(act(T.TAP));
    Runner rr = new Runner(h, m); rr.start(); Thread.sleep(400);
    check(h.log.isEmpty() && rr.alive, "다른 앱이면 기다림");
    h.fg = "game"; rr.join(2000);
    check(h.log.size() == 1, "그 앱으로 돌아오면 실행");
    // 저장 형식
    Macro mm = new Macro(); mm.name = "테스트"; mm.repeat = 7; Act a1 = act(T.SWIPE); a1.text = "1,2;3,4"; a1.ms = 999; mm.acts.add(a1);
    String js = Store.exportText(Arrays.asList(mm));
    List<Macro> back = Store.importText(js);
    check(back.size() == 1 && back.get(0).name.equals("테스트") && back.get(0).repeat == 7 && back.get(0).acts.get(0).ms == 999 && back.get(0).acts.get(0).text.equals("1,2;3,4"), "내보내기 → 가져오기");
    Macro cp2 = mm.copy(); cp2.acts.get(0).ms = 1; check(mm.acts.get(0).ms == 999, "복사본은 따로 놀기");
    System.out.println(fails == 0 ? "\n전부 통과" : "\n실패 " + fails);
    System.exit(fails);
  }
}
