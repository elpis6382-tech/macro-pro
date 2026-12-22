package com.chiro.macropro;

import android.graphics.Point;
import android.graphics.Rect;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// 글자 찾기: 읽은 낱말에서 원하는 글자를 찾는 부분 (글자를 읽는 일은 Reader = MlOcr)
final class Ocr {
    static final class Word {
        final String text; final Rect r; final int line;
        Word(String text, Rect r, int line) { this.text = text; this.r = r; this.line = line; }
    }
    interface Reader { List<Word> read(Shot s, Rect area) throws Exception; }

    static Reader reader;
    static volatile String err;                                   // 마지막 오류 (없으면 null)
    static volatile List<String> lastLines = new ArrayList<>();   // 마지막 시험에서 읽은 줄들

    // 띄어쓰기·대소문자는 무시
    static String norm(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); if (!Character.isWhitespace(c) && c != '\u00A0') b.append(c); }
        return b.toString().toLowerCase(Locale.ROOT);
    }

    // mode 0 = 들어 있으면, 1 = 줄 전체가 똑같으면. 찾은 글자의 네모를 돌려줌
    static Rect match(List<Word> words, String text, int mode) {
        String want = norm(text);
        if (want.isEmpty()) return null;
        int i = 0;
        while (i < words.size()) {
            int j = i;
            while (j < words.size() && words.get(j).line == words.get(i).line) j++;
            StringBuilder all = new StringBuilder();
            List<Integer> owner = new ArrayList<>();
            for (int k = i; k < j; k++) { String n = norm(words.get(k).text); all.append(n); for (int c = 0; c < n.length(); c++) owner.add(k); }
            int at = mode == 1 ? (all.toString().equals(want) ? 0 : -1) : all.indexOf(want);
            if (at >= 0) {
                int a = owner.get(at), b = owner.get(at + want.length() - 1);
                Rect f = words.get(a).r;
                int l = f.left, t = f.top, r = f.right, bt = f.bottom;
                for (int k = a + 1; k <= b; k++) {
                    Rect q = words.get(k).r;
                    l = Math.min(l, q.left); t = Math.min(t, q.top); r = Math.max(r, q.right); bt = Math.max(bt, q.bottom);
                }
                return new Rect(l, t, r, bt);
            }
            i = j;
        }
        return null;
    }

    static List<Word> read(Shot s, Rect area) {
        Reader rd = reader;
        if (rd == null) { err = "글자 인식을 쓸 수 없어요"; return new ArrayList<>(); }
        try { List<Word> w = rd.read(s, area); err = null; return w; }
        catch (Throwable e) { err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(); return new ArrayList<>(); }
    }

    static Point find(Shot s, Rect area, String text, int mode) {
        if (norm(text).isEmpty()) return null;
        Rect r = match(read(s, area), text, mode);
        return r == null ? null : new Point((r.left + r.right) / 2, (r.top + r.bottom) / 2);
    }

    static List<String> lines(List<Word> words) {
        List<String> out = new ArrayList<>();
        int line = Integer.MIN_VALUE;
        for (Word w : words) {
            if (w.line != line) { out.add(w.text); line = w.line; }
            else out.set(out.size() - 1, out.get(out.size() - 1) + " " + w.text);
        }
        return out;
    }
}
