package com.chiro.macropro;
import android.graphics.Rect;
import java.util.*;
public class Tst6 {
  static int fails = 0;
  static void check(boolean ok, String n) { System.out.println((ok ? "  OK   " : "  FAIL ") + n); if (!ok) fails++; }
  static Ocr.Word w(String t, int l, int tp, int r, int b, int line) { return new Ocr.Word(t, new Rect(l, tp, r, b), line); }
  public static void main(String[] a) throws Exception {
    java.io.File d = new java.io.File("/tmp/mp_tst6"); d.mkdirs(); Store.dir = d; Store.s.logRuns = false;
    List<Ocr.Word> ws = Arrays.asList(w("통솔력", 10, 10, 60, 30, 0), w("501", 70, 10, 100, 30, 0), w("보상", 200, 100, 240, 120, 1), w("받기", 250, 100, 290, 124, 1), w("OK", 300, 200, 330, 220, 2));
    Rect r = Ocr.match(ws, "보상받기", 0);
    check(r != null && r.left == 200 && r.right == 290 && r.bottom == 124, "띄어쓰기 달라도 두 낱말 묶어서 찾기");
    check(Ocr.match(ws, "ok", 0) != null, "대소문자 무시");
    check(Ocr.match(ws, "통솔력", 1) == null && Ocr.match(ws, "통솔력 501", 1) != null, "줄 전체가 똑같이");
    check(Ocr.match(ws, "501보상", 0) == null, "다른 줄끼리는 안 이어짐");
    check(Ocr.match(ws, "  ", 0) == null, "빈 글자는 못 찾음");
    check(Ocr.lines(ws).equals(Arrays.asList("통솔력 501", "보상 받기", "OK")), "줄로 묶기 " + Ocr.lines(ws));
    Ocr.reader = (s, area) -> ws;
    Tst.FakeHost h = new Tst.FakeHost(); h.screen = new Shot(400, 300, new int[400 * 300]);
    Macro m = new Macro(); Act o = Tst.act(T.OCR); o.text = "보상 받기"; o.clickFound = true; m.acts.add(o);
    Tst.run(h, m);
    check(h.log.size() == 1 && h.log.get(0).startsWith("tap 245,112"), "찾아서 가운데 터치 " + h.log);
    h = new Tst.FakeHost(); h.screen = new Shot(400, 300, new int[400 * 300]);
    m = new Macro(); o = Tst.act(T.OCR); o.text = "없는글자"; o.clickFound = true; o.failDo = 2; m.acts.add(o); m.acts.add(Tst.act(T.TAP));
    Runner rr = new Runner(h, m); rr.start(); rr.join(5000);
    check(h.log.isEmpty() && rr.result() == 2 && rr.resultText().contains("글자를 못 찾아서"), "못 찾으면 멈춤 " + rr.resultText());
    Ocr.reader = (s, area) -> { throw new Exception("시험 오류"); };
    h = new Tst.FakeHost(); h.screen = new Shot(400, 300, new int[400 * 300]); m = new Macro(); o = Tst.act(T.OCR); o.text = "가"; o.timeout = 200; m.acts.add(o); Tst.run(h, m);
    check(h.log.size() == 1 && h.log.get(0).contains("시험 오류"), "오류는 한 번만 알림 " + h.log);
    Act b = (Act) Store.fromJson(new Act(), Store.toJson(o)); check(b.type.equals("ocr") && b.text.equals("가"), "저장·불러오기");
    System.out.println(fails == 0 ? "전부 통과" : "실패 " + fails); System.exit(fails);
  }
}
