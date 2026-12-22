package com.chiro.macropro;
import android.graphics.Point;
import android.graphics.Rect;
import java.util.*;
public class Tst5 {
  static int fails = 0;
  static void check(boolean ok, String n) { System.out.println((ok ? "  OK   " : "  FAIL ") + n); if (!ok) fails++; }
  static Act act(String t) { Act a = new Act(); a.type = t; return a; }
  public static void main(String[] args) throws Exception {
    java.io.File d = new java.io.File("/tmp/mp_tst5"); d.mkdirs(); Store.dir = d; Store.s.logRuns = false;
    int W = 400, H = 300; int[] px = new int[W * H]; Random rnd = new Random(7);
    for (int i = 0; i < px.length; i++) px[i] = 0xFF000000 | rnd.nextInt(0xFFFFFF);
    int[] tpl = new int[40 * 30];
    for (int y = 0; y < 30; y++) for (int x = 0; x < 40; x++) tpl[y * 40 + x] = px[(100 + y) * W + 150 + x];
    Finder.Tpl t = Finder.fromPixels(40, 30, tpl);
    Shot s = new Shot(W, H, px);
    long t0 = System.nanoTime();
    Finder.Best b = Finder.best(s, t, new Rect(0, 0, W, H), 10);
    check(b != null && b.pct == 100 && b.x == 170 && b.y == 115 && b.other < 60, "가장 비슷한 곳 100% " + (b == null ? null : b.x + "," + b.y + " 다른 곳 " + b.other + "%") + " " + (System.nanoTime() - t0) / 1000000 + "ms");
    // 그림 자리의 15%를 망가뜨리면 85% 근처
    int[] px2 = px.clone(); Random r2 = new Random(1);
    for (int y = 0; y < 30; y++) for (int x = 0; x < 40; x++) if (r2.nextInt(100) < 15) px2[(100 + y) * W + 150 + x] = 0xFF000000 | ((px2[(100 + y) * W + 150 + x] + 0x808080) & 0xFFFFFF);
    Shot s2 = new Shot(W, H, px2);
    Finder.Best b2 = Finder.best(s2, t, new Rect(0, 0, W, H), 10);
    check(b2 != null && b2.pct >= 80 && b2.pct <= 90 && Math.abs(b2.x - 170) <= 1 && Math.abs(b2.y - 115) <= 1, "망가진 그림 점수 " + (b2 == null ? null : b2.pct + "% @" + b2.x + "," + b2.y));
    check(Finder.findImage(s2, t, new Rect(0, 0, W, H), 95, 10) == null, "95%면 못 찾음");
    check(Finder.findImage(s2, t, new Rect(0, 0, W, H), Math.max(50, b2.pct - 3), 10) != null, "알려준 %로 낮추면 찾음 (" + (b2.pct - 3) + "%)");
    // 영역 밖이면 없음
    check(Finder.best(s, t, new Rect(0, 0, 30, 20), 10) == null, "영역이 그림보다 작으면 없음");
    // 그림 여러 장
    Act a = act(T.IMAGE); a.path = "/x/a.png"; a.more = "/x/b.png\n\n/x/c.png\n/x/a.png";
    check(a.imgs().equals(Arrays.asList("/x/a.png", "/x/b.png", "/x/c.png")), "그림 목록 " + a.imgs());
    a.setImgs(Arrays.asList("/x/c.png", "/x/a.png")); check(a.path.equals("/x/c.png") && a.more.equals("/x/a.png"), "그림 목록 저장");
    Act back = (Act) Store.fromJson(new Act(), Store.toJson(a)); check(back.imgs().size() == 2, "저장 후 불러오기");
    a.setImgs(new ArrayList<>()); check(a.path.isEmpty() && a.more.isEmpty() && a.imgs().isEmpty(), "그림 다 빼기");
    // 실행: 첫 그림은 화면에 없고 두 번째 그림이 있으면 두 번째를 누름
    int[] other = new int[40 * 30]; Random r3 = new Random(99); for (int i = 0; i < other.length; i++) other[i] = 0xFF000000 | r3.nextInt(0xFFFFFF);
    java.io.File f1 = java.io.File.createTempFile("oth", ".png"), f2 = java.io.File.createTempFile("tpl", ".png"); f1.deleteOnExit(); f2.deleteOnExit();
    Finder.Tpl to = Finder.fromPixels(40, 30, other); to.time = f1.lastModified(); Finder.cache.put(f1.getPath(), to);
    t.time = f2.lastModified(); Finder.cache.put(f2.getPath(), t);
    Tst.FakeHost h = new Tst.FakeHost(); h.screen = s;
    Macro m = new Macro();
    Act im = act(T.IMAGE); im.setImgs(Arrays.asList(f1.getPath(), f2.getPath())); im.thr = 90; im.tol = 10; im.clickFound = true; m.acts.add(im);
    Tst.run(h, m);
    check(h.log.size() == 1 && h.log.get(0).startsWith("tap 170,115"), "하나라도 보이면 찾아서 터치 " + h.log);
    // 둘 다 없으면 못 찾음
    h = new Tst.FakeHost(); h.screen = s; m = new Macro();
    Act im2 = act(T.IMAGE); im2.setImgs(Arrays.asList(f1.getPath())); im2.thr = 90; im2.clickFound = true; m.acts.add(im2);
    Tst.run(h, m);
    check(h.log.isEmpty(), "없는 그림만 있으면 안 누름");
    System.out.println(fails == 0 ? "전부 통과" : "실패 " + fails);
    System.exit(fails);
  }
}
