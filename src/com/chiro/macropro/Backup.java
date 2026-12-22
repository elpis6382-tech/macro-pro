package com.chiro.macropro;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 매크로 백업 파일 (그림까지 같이 담음)
final class Backup {
    interface B64 { String enc(byte[] b); byte[] dec(String s); }
    static B64 b64 = new B64() {
        public String enc(byte[] b) { return Base64.encodeToString(b, Base64.NO_WRAP); }
        public byte[] dec(String s) { return Base64.decode(s, Base64.DEFAULT); }
    };

    static final class Result {
        final List<Macro> macros = new ArrayList<>();
        int images;
        String kind = "macros";
    }

    static String name(String p) { return p == null ? "" : p.substring(p.lastIndexOf('/') + 1); }

    static String build(List<Macro> list, boolean withImages) { return build(list, withImages, "macros"); }
    static String build(List<Macro> list, boolean withImages, String kind) {
        try {
            JSONObject j = new JSONObject();
            j.put("app", "macropro");
            j.put("kind", kind);
            j.put("format", 1);
            JSONArray arr = new JSONArray();
            Map<String, String> files = new LinkedHashMap<>();
            for (Macro m : list) {
                arr.put(Store.macroJson(m));
                if (!withImages) continue;
                List<String> paths = new ArrayList<>();
                if (m.trig == 3) paths.add(m.tpath);
                for (Act a : m.acts) if (T.IMAGE.equals(a.type)) paths.addAll(a.imgs());
                for (String p : paths) {
                    if (p == null || p.isEmpty() || files.containsKey(name(p))) continue;
                    File f = new File(p);
                    if (!f.exists() || f.length() > 3_000_000) continue;
                    files.put(name(p), b64.enc(read(f)));
                }
            }
            j.put("macros", arr);
            if (!files.isEmpty()) {
                JSONObject im = new JSONObject();
                for (Map.Entry<String, String> e : files.entrySet()) im.put(e.getKey(), e.getValue());
                j.put("images", im);
            }
            return j.toString(1);
        } catch (Exception e) { return ""; }
    }

    static Result parse(String text, File imageDir) {
        Result r = new Result();
        try {
            String s = text == null ? "" : text.trim();
            if (s.startsWith("\uFEFF")) s = s.substring(1);
            JSONObject j = new JSONObject(s);
            r.kind = j.optString("kind", "macros");
            HashMap<String, String> renamed = new HashMap<>();
            JSONObject im = j.optJSONObject("images");
            if (im != null && imageDir != null) {
                imageDir.mkdirs();
                JSONArray names = im.names();
                for (int i = 0; names != null && i < names.length(); i++) {
                    String n = names.getString(i).replace("/", "_").replace("\\", "_");
                    byte[] data = b64.dec(im.getString(names.getString(i)));
                    File f = new File(imageDir, n);
                    if (f.exists() && !Arrays.equals(read(f), data)) {
                        String base = n.endsWith(".png") ? n.substring(0, n.length() - 4) : n;
                        for (int k = 2; k < 1000; k++) {
                            f = new File(imageDir, base + "_" + k + ".png");
                            if (!f.exists() || Arrays.equals(read(f), data)) break;
                        }
                    }
                    if (!f.exists()) try (FileOutputStream o = new FileOutputStream(f)) { o.write(data); }
                    renamed.put(names.getString(i), f.getAbsolutePath());
                    r.images++;
                }
            }
            JSONArray arr = j.optJSONArray("macros");
            if (arr != null) for (int i = 0; i < arr.length(); i++) r.macros.add(Store.macroFrom(arr.getJSONObject(i)));
            else if (j.has("acts")) r.macros.add(Store.macroFrom(j));
            for (Macro m : r.macros) {
                if (m.trig == 3) m.tpath = fix(m.tpath, renamed, imageDir);
                for (Act a : m.acts) if (T.IMAGE.equals(a.type)) {
                    List<String> l = new ArrayList<>();
                    for (String x : a.imgs()) l.add(fix(x, renamed, imageDir));
                    a.setImgs(l);
                }
            }
        } catch (Exception ignored) { }
        return r;
    }

    // 다른 폰에서 온 그림 경로를 이 폰 경로로
    static String fix(String p, Map<String, String> renamed, File imageDir) {
        if (p == null || p.isEmpty()) return p;
        String n = name(p);
        if (renamed.containsKey(n)) return renamed.get(n);
        if (new File(p).exists()) return p;
        if (imageDir != null && new File(imageDir, n).exists()) return new File(imageDir, n).getAbsolutePath();
        return p;
    }

    static byte[] read(File f) throws java.io.IOException {
        byte[] b = new byte[(int) f.length()];
        try (FileInputStream in = new FileInputStream(f)) { int o = 0; while (o < b.length) { int n = in.read(b, o, b.length - o); if (n < 0) break; o += n; } }
        return b;
    }
}
