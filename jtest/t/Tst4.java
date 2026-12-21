package com.chiro.macropro;
import java.util.*;
public class Tst4 {
  static int fails = 0;
  static void check(boolean ok, String n) { System.out.println((ok ? "  OK   " : "  FAIL ") + n); if (!ok) fails++; }
  static Act act(String t) { Act a = new Act(); a.type = t; return a; }
  public static void main(String[] args) throws Exception {
    java.io.File d = new java.io.File("/tmp/mp_tst4"); d.mkdirs();
    for (java.io.File f : new java.io.File(d, "logs").listFiles() == null ? new java.io.File[0] : new java.io.File(d, "logs").listFiles()) f.delete();
    Store.dir = d; Store.s.logRuns = true;
    int[] px = new int[200 * 100]; px[55 * 200 + 77] = 0x123456;
    Tst.FakeHost h = new Tst.FakeHost(); h.screen = new Shot(200, 100, px);
    // 3번째 찾으면 정지
    Macro m = new Macro(); m.name = "cnt-ok";
    m.acts.add(act(T.LOOP)); m.acts.get(0).count = 0;
    Act c = act(T.COLOR); c.x = 77; c.y = 55; c.rgb = 0x123456; c.tol = 0; c.okDo = 2; c.okN = 3; c.clickFound = true; m.acts.add(c);
    m.acts.add(act(T.LOOPEND));
    Tst.run(h, m);
    List<RunRec> all = RunLog.all(); RunRec r = all.get(all.size() - 1);
    check(r.name.equals("cnt-ok") && r.finds == 3 && r.res == 2 && h.log.size() == 3, "3번째 찾으면 정지 (찾음 " + r.finds + ", 터치 " + h.log.size() + ", " + r.detail + ")");
    // 2번 연속 못 찾으면 정지
    Macro m2 = new Macro(); m2.name = "cnt-fail";
    m2.acts.add(act(T.LOOP)); m2.acts.get(0).count = 0;
    Act c2 = act(T.COLOR); c2.x = 10; c2.y = 10; c2.rgb = 0x123456; c2.tol = 0; c2.failDo = 2; c2.failN = 2; m2.acts.add(c2);
    m2.acts.add(act(T.LOOPEND));
    Tst.run(h, m2);
    all = RunLog.all(); r = all.get(all.size() - 1);
    check(r.name.equals("cnt-fail") && r.misses == 2 && r.res == 2 && r.detail.contains("2번 연속"), "2번 연속 못 찾으면 정지 (" + r.misses + ", " + r.detail + ")");
    // 끝까지
    Macro m3 = new Macro(); m3.name = "plain"; m3.repeat = 2; m3.acts.add(act(T.DELAY)); m3.acts.get(0).ms = 10;
    Tst.run(h, m3);
    all = RunLog.all(); r = all.get(all.size() - 1);
    check(r.res == 0 && r.passes == 2, "끝까지 2바퀴 기록");
    // 저장 후 다시 읽기
    java.lang.reflect.Field f = RunLog.class.getDeclaredField("items"); f.setAccessible(true); f.set(null, null);
    check(RunLog.all().size() == 3, "기록 파일 다시 읽기 " + RunLog.all().size());
    System.out.println(fails == 0 ? "전부 통과" : "실패 " + fails);
    System.exit(fails);
  }
}
