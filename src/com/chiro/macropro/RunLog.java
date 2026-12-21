package com.chiro.macropro;

import android.graphics.Bitmap;

import org.json.JSONArray;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

// 실행 한 번의 기록
final class RunRec {
    public String at = "";      // yyyy-MM-dd HH:mm:ss
    public String name = "";
    public int kind;            // 0 고급 매크로 1 과녁
    public int ms;              // 걸린 시간
    public int passes, finds, misses;
    public int res;             // 0 끝까지 1 직접 멈춤 2 조건으로 멈춤 3 문제
    public String detail = "", shot = "";
}

final class RunLog {
    static final int MAX = 300, MAX_SHOTS = 40;
    private static List<RunRec> items;

    static String now() { return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.KOREA).format(new Date()); }
    static String stamp(long t) { return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.KOREA).format(new Date(t)); }

    static File dir() { File d = new File(Store.dir, "logs"); d.mkdirs(); return d; }

    private static void load() {
        if (items != null) return;
        items = new ArrayList<>();
        if (Store.dir == null) return;
        try {
            File f = new File(dir(), "runs.json");
            if (!f.exists()) return;
            byte[] b = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) { int o = 0; while (o < b.length) { int r = in.read(b, o, b.length - o); if (r < 0) break; o += r; } }
            JSONArray a = new JSONArray(new String(b, StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) items.add((RunRec) Store.fromJson(new RunRec(), a.getJSONObject(i)));
        } catch (Exception ignored) { }
    }

    private static void save() {
        if (Store.dir == null) return;
        try {
            JSONArray a = new JSONArray();
            for (RunRec r : items) a.put(Store.toJson(r));
            File tmp = new File(dir(), "runs.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(a.toString().getBytes(StandardCharsets.UTF_8)); }
            tmp.renameTo(new File(dir(), "runs.json"));
        } catch (Exception ignored) { }
    }

    static synchronized List<RunRec> all() { load(); return new ArrayList<>(items); }

    static synchronized void add(RunRec r) {
        load();
        items.add(r);
        while (items.size() > MAX) items.remove(0);
        save();
    }

    static synchronized void clear() {
        load();
        items.clear();
        save();
        File[] fs = dir().listFiles();
        if (fs != null) for (File f : fs) if (f.getName().startsWith("shot_")) f.delete();
    }

    // 멈춘 순간 화면을 작게 저장. 파일 이름 반환
    static String shot(Shot s) {
        if (s == null || s.bmp == null || Store.dir == null) return "";
        try {
            float k = Math.min(1f, 720f / Math.max(1, s.w));
            Bitmap small = Bitmap.createScaledBitmap(s.bmp, Math.max(1, (int) (s.w * k)), Math.max(1, (int) (s.h * k)), true);
            String name = "shot_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.KOREA).format(new Date()) + ".jpg";
            try (FileOutputStream out = new FileOutputStream(new File(dir(), name))) { small.compress(Bitmap.CompressFormat.JPEG, 80, out); }
            if (small != s.bmp) small.recycle();
            File[] fs = dir().listFiles((d, n) -> n.startsWith("shot_"));
            if (fs != null && fs.length > MAX_SHOTS) {
                Arrays.sort(fs, (x, y) -> x.getName().compareTo(y.getName()));
                for (int i = 0; i < fs.length - MAX_SHOTS; i++) fs[i].delete();
            }
            return name;
        } catch (Throwable e) { return ""; }
    }

    static File shotFile(RunRec r) { return r.shot == null || r.shot.isEmpty() ? null : new File(dir(), r.shot); }

    static String resName(int r) {
        switch (r) { case 0: return "끝까지 함"; case 1: return "직접 멈춤"; case 2: return "조건으로 멈춤"; default: return "문제로 멈춤"; }
    }

    static String dur(long ms) {
        long s = Math.max(0, ms / 1000);
        if (s >= 3600) return (s / 3600) + "시간 " + (s % 3600 / 60) + "분";
        if (s >= 60) return (s / 60) + "분 " + (s % 60) + "초";
        if (ms < 10000) return String.format(Locale.KOREA, "%.1f초", ms / 1000.0);
        return s + "초";
    }
}
