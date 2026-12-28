package com.chiro.macropro;
import java.util.*; import android.graphics.*;
// 냥코처럼 캐릭터 4칸을 색으로 찾아 누르는 매크로가 얼마나 빨라졌는지
public class Tst7 { static int fails;
  static class H extends Tst.FakeHost { long last; int shots; public Shot shot() { long w = 360 - (System.currentTimeMillis() - last); try { if (w > 0) Thread.sleep(w); Thread.sleep(50); } catch (Exception e) {} last = System.currentTimeMillis(); shots++; return screen; }
    public boolean tap(int x, int y, int h) { super.tap(x, y, h); try { Thread.sleep(55); } catch (Exception e) {} return true; } }
  static int go(boolean turbo, boolean rapid, int speed) throws Exception { H h = new H(); int W = 400, HH = 200; int[] px = new int[W * HH]; for (int i = 0; i < 4; i++) for (int y = 0; y < 20; y++) for (int x = 0; x < 20; x++) px[(150 + y) * W + 50 + i * 80 + x] = 0x110000 * (i + 1) + 50; h.screen = new Shot(W, HH, px);
    Macro m = new Macro(); m.repeat = 0; m.turbo = turbo; m.speed = speed; for (int i = 0; i < 4; i++) { Act a = Tst.act(T.COLOR); a.rx1 = 0; a.ry1 = 0; a.rx2 = W; a.ry2 = HH; a.rgb = 0x110000 * (i + 1) + 50; a.tol = 2; a.timeout = 0; a.clickFound = true; a.rapid = rapid; m.acts.add(a); }
    Runner r = new Runner(h, m); r.start(); Thread.sleep(6000); r.stop(); r.join(1000); int n = 0, bad = 0; for (String s : h.log) { if (s.startsWith("tap") || s.startsWith("hot")) n++; }
    System.out.printf("  한꺼번에 %s, 계속 누르기 %s, 속도 %d%% → 초당 %.1f번 (칸마다 %.1f번), 화면 %d장%n", turbo, rapid, speed, n / 6.0, n / 24.0, h.shots); return n; }
  public static void main(String[] a) throws Exception { int old = go(false, false, 100), old9 = go(false, false, 900), t = go(true, false, 100), k = go(true, true, 100);
    boolean ok = old9 < old * 1.15 && t > old * 2 && k > old * 4; System.out.println(ok ? "  OK   빨라짐" : "  FAIL"); 
    // 화면을 바꾸는 동작 뒤에는 새 화면을 봐야 함
    H h = new H(); int[] px = new int[100]; px[55] = 0x123456; h.screen = new Shot(10, 10, px); Macro m = new Macro(); for (int i = 0; i < 3; i++) { Act c = Tst.act(T.COLOR); c.x = 5; c.y = 5; c.rgb = 0x123456; c.timeout = 0; m.acts.add(c); if (i == 0) { Act d = Tst.act(T.DELAY); d.ms = 100; m.acts.add(d); } } Runner r = new Runner(h, m); r.start(); r.join(5000); System.out.println(h.shots == 2 ? "  OK   대기 뒤에는 새로 찍고, 붙은 줄은 같은 화면" : "  FAIL 화면 " + h.shots); System.exit(0); } }
