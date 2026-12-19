package com.chiro.macropro;
import java.io.*; import java.nio.file.*; import java.util.*;
public class Tst2 {
  static int fails = 0;
  static void check(boolean ok, String n) { System.out.println((ok ? "  OK   " : "  FAIL ") + n); if (!ok) fails++; }
  static String clean(String s) { return s == null ? "0" : s.trim().replaceAll("^[vV]", "").replaceAll("[^0-9.].*$", ""); }
  static int num(String s) { try { return Integer.parseInt(s); } catch (Exception e) { return 0; } }
  static int compare(String x, String y) { String[] p = clean(x).split("\\."), q = clean(y).split("\\.");
    for (int i = 0; i < Math.max(p.length, q.length); i++) { int a = i < p.length ? num(p[i]) : 0, b = i < q.length ? num(q[i]) : 0; if (a != b) return Integer.compare(a, b); } return 0; }
  public static void main(String[] a) throws Exception {
    File phoneA = Files.createTempDirectory("A").toFile(), phoneB = Files.createTempDirectory("B").toFile();
    File png = new File(phoneA, "img_btn.png"); Files.write(png.toPath(), new byte[]{1,2,3,4,5,6,7,8,9});
    Macro m = new Macro(); m.name = "버튼 누르기"; m.trig = 3; m.tpath = png.getPath();
    Act im = new Act(); im.type = T.IMAGE; im.path = png.getPath(); im.thr = 88; m.acts.add(im);
    Act tp = new Act(); tp.type = T.TAP; tp.x = 11; tp.y = 22; m.acts.add(tp);
    String file = Backup.build(Arrays.asList(m), true);
    check(file.contains("\"images\"") && file.contains("img_btn.png"), "내보낸 파일에 그림 포함");
    // 다른 폰(B)에 같은 이름의 다른 그림이 이미 있음
    Files.write(new File(phoneB, "img_btn.png").toPath(), new byte[]{9,9,9});
    Backup.Result r = Backup.parse(file, phoneB);
    Macro b = r.macros.get(0);
    check(r.macros.size() == 1 && b.name.equals("버튼 누르기") && b.acts.size() == 2 && b.acts.get(0).thr == 88 && b.acts.get(1).y == 22, "불러오기: 이름·동작·값 그대로");
    File got = new File(b.acts.get(0).path);
    check(got.getParentFile().equals(phoneB) && !got.getName().equals("img_btn.png") && Arrays.equals(Files.readAllBytes(got.toPath()), new byte[]{1,2,3,4,5,6,7,8,9}), "그림 이름이 겹치면 새 이름으로 저장 (" + got.getName() + ")");
    check(b.tpath.equals(b.acts.get(0).path), "자동 시작 그림 경로도 바뀜");
    check(r.images == 1, "그림 1개");
    // 다시 불러오면 같은 그림 재사용
    Backup.Result r2 = Backup.parse(file, phoneB);
    check(r2.macros.get(0).acts.get(0).path.equals(b.acts.get(0).path), "같은 그림은 또 만들지 않음");
    // 그림 없이 (글로 복사)
    String text = Backup.build(Arrays.asList(m), false);
    check(!text.contains("\"images\"") && Backup.parse(text, null).macros.size() == 1, "글로 복사 → 불러오기");
    // BOM 붙은 파일, 엉뚱한 파일
    check(Backup.parse("\uFEFF" + file, phoneB).macros.size() == 1, "BOM 붙은 파일");
    check(Backup.parse("안녕하세요", phoneB).macros.isEmpty() && Backup.parse("{\"a\":1}", phoneB).macros.isEmpty(), "매크로 파일이 아니면 빈 결과");
    // 버전 비교
    check(compare("v1.2", "1.1") > 0 && compare("v1.10", "1.9") > 0 && compare("v1.1", "1.1") == 0 && compare("1.0", "1.1") < 0 && compare("v2", "1.9.9") > 0 && compare("v1.1-beta", "1.1") == 0, "버전 비교");
    System.out.println(fails == 0 ? "\n전부 통과" : "\n실패 " + fails); System.exit(fails);
  }
}
