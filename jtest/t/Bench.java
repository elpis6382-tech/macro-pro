package com.chiro.macropro;
import android.graphics.Rect;
import java.util.*;
public class Bench {
  public static void main(String[] a) {
    int W = 2340, H = 1080; int[] px = new int[W * H]; Random r = new Random(5);
    // 게임 같은 화면: 넓은 단색 바탕 + 네모 버튼 여러 개 + 약간의 잡음
    for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) px[y * W + x] = 0xFF000000 | ((y / 4) << 8) | 0x203040;
    for (int k = 0; k < 60; k++) { int bx = r.nextInt(W - 200), by = r.nextInt(H - 150), c = r.nextInt(0xFFFFFF);
      for (int y = by; y < by + 120; y++) for (int x = bx; x < bx + 180; x++) px[y * W + x] = 0xFF000000 | (c + ((x * 7 + y * 3) & 0x1F));
    }
    for (int i = 0; i < px.length; i += 3) px[i] ^= r.nextInt(8);
    int tw = 160, th = 110; int[] tpl = new int[tw * th];
    int sx = 1900, sy = 700;
    for (int y = 0; y < th; y++) for (int x = 0; x < tw; x++) tpl[y * tw + x] = px[(sy + y) * W + sx + x];
    Finder.Tpl t = Finder.fromPixels(tw, th, tpl);
    Shot s = new Shot(W, H, px);
    for (int rep = 0; rep < 2; rep++) {
      long t0 = System.nanoTime(); Finder.Best b = Finder.best(s, t, new Rect(0, 0, W, H), 25); long t1 = System.nanoTime();
      Object f = Finder.findImage(s, t, new Rect(0, 0, W, H), 80, 25); long t2 = System.nanoTime();
      System.out.println("best " + b.pct + "% @" + b.x + "," + b.y + " other " + b.other + "% " + (t1 - t0) / 1000000 + "ms · find " + f + " " + (t2 - t1) / 1000000 + "ms");
    }
  }
}
