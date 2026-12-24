package com.chiro.macropro;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class T {
    static final String TAP = "tap", LONG = "long", SWIPE = "swipe", DELAY = "delay", COLOR = "color", IMAGE = "image",
            LOOP = "loop", LOOPEND = "loopend", LABEL = "label", GOTO = "goto", CALL = "call", STOP = "stop",
            GLOBAL = "global", APP = "app", TEXT = "text", NOTIFY = "notify", COMMENT = "comment", PINCH = "pinch", OCR = "ocr";

    static final String[][] GROUPS = {
            {"터치", TAP, LONG, SWIPE},
            {"대기·조건", DELAY, COLOR, IMAGE, OCR},
            {"흐름", LOOP, LOOPEND, LABEL, GOTO, CALL, STOP},
            {"폰 기능", GLOBAL, APP, TEXT, NOTIFY, COMMENT},
    };

    static String name(String t) {
        switch (t) {
            case TAP: return "터치";
            case LONG: return "길게 누르기";
            case SWIPE: return "스와이프·드래그";
            case DELAY: return "대기";
            case COLOR: return "색 찾기";
            case IMAGE: return "이미지 찾기";
            case OCR: return "글자 찾기";
            case LOOP: return "반복 시작";
            case LOOPEND: return "반복 끝";
            case LABEL: return "라벨(표시)";
            case GOTO: return "라벨로 이동";
            case CALL: return "다른 매크로 실행";
            case STOP: return "매크로 정지";
            case GLOBAL: return "폰 버튼 (뒤로·홈 등)";
            case APP: return "앱 실행";
            case TEXT: return "글자 입력";
            case NOTIFY: return "진동·알림";
            case COMMENT: return "메모";
        }
        return t;
    }

    static final String[] GLOBAL_NAMES = {"뒤로 가기", "홈", "최근 앱", "알림창 열기", "빠른 설정 열기", "전원 메뉴", "화면 잠금", "스크린샷"};
    static final int[] GLOBAL_IDS = {1, 2, 3, 4, 5, 6, 8, 9};
}

class Act {
    public boolean rapid = false;      // 찾으면 다음 화면을 볼 때까지 계속 누르기 (캐릭터 칸처럼)
    public String type = T.TAP;
    public int x = 540, y = 1200, x2 = 540, y2 = 600;
    public int ms = 100, rand = 0, count = 1;
    public int rgb = 0, tol = 10, thr = 90;
    public int rx1 = -1, ry1 = -1, rx2 = -1, ry2 = -1;
    public int timeout = 0;
    public boolean clickFound = false;
    public int offX = 0, offY = 0;
    public int okDo = 0, failDo = 0;
    public String okLabel = "", failLabel = "";
    public int okN = 1, failN = 1;   // 몇 번째 찾았을 때 / 몇 번 연속 못 찾았을 때 위 동작 (1 = 매번)
    public String label = "", text = "", path = "", pkg = "";
    public int mode = 0;
    public int jitter = 0;
    public int hold = 0, wait = 0;
    public boolean multi = false;
    public int start = 0;   // 동시 동작에서 늦게 시작 (ms)
    public boolean off = false;
    public int match = 0;      // 글자 찾기: 0 들어 있으면 1 줄 전체가 똑같으면
    public String more = "";   // 그림 찾기: 더 넣은 그림들 (줄바꿈으로 나눔) — 이 중 하나라도 보이면 찾은 것

    // 그림 찾기에 쓰는 그림 전부 (첫 그림 + 더 넣은 그림)
    java.util.List<String> imgs() {
        java.util.List<String> l = new java.util.ArrayList<>();
        if (path != null && !path.isEmpty()) l.add(path);
        if (more != null) for (String x : more.split("\n")) { x = x.trim(); if (!x.isEmpty() && !l.contains(x)) l.add(x); }
        return l;
    }
    void setImgs(java.util.List<String> l) {
        path = l.isEmpty() ? "" : l.get(0);
        StringBuilder b = new StringBuilder();
        for (int i = 1; i < l.size(); i++) { if (b.length() > 0) b.append('\n'); b.append(l.get(i)); }
        more = b.toString();
    }

    Act copy() { return (Act) Store.fromJson(new Act(), Store.toJson(this)); }
    boolean hasRegion() { return rx1 >= 0 && rx2 > rx1 && ry2 > ry1; }
}

class Macro {
    public String name = "새 매크로";
    public boolean enabled = true;
    public int repeat = 1, repeatDelay = 0, speed = 100, jitter = 0;
    public boolean turbo = true;       // 화면 한 장으로 이어지는 찾기 줄들을 한꺼번에
    public String onlyPkg = "", onlyName = "";
    public int trig = 0;
    public String trigTime = "09:00";
    public int tx = 0, ty = 0, trgb = 0, ttol = 10, tthr = 90;
    public String tpath = "";
    public List<Act> acts = new ArrayList<>();

    Macro copy() {
        Macro m = (Macro) Store.fromJson(new Macro(), Store.toJson(this));
        m.acts = new ArrayList<>();
        for (Act a : acts) m.acts.add(a.copy());
        return m;
    }
}

class Settings {
    public int clickInterval = 100, clickRand = 0, clickCount = 0, clickX = 540, clickY = 1200, clickHold = 30;
    public int clickJitter = 0;
    public boolean panel = true, keepOn = true, watch = false;
    public int panelX = 0, panelY = 400;
    public int selected = 0;
    public int recMin = 15;
    public boolean autoUpdate = true;
    public int pRepeat = 0, swipeMs = 300;
    public int theme = 0, barLayout = 0, barLook = 0, barSize = 1, targetSize = 1;
    public int stopMode = 0, stopSec = 600, loopDelay = 0, startDelay = 0, startAt = 1, holdRand = 0;
    public int targetAlpha = 100, barAlpha = 100;
    public boolean snapEdge = false, tapToEdit = false, stopOnCall = true;
    public String barItems = "add,swipe,curve,minus,rec,save,list,gear,eye";
    public int barLevel = 0;
    public boolean showTimer = true, extraStart = false;
    public int extraX = -1, extraY = -1;
    public int lastUpdateCheck = 0;
    public boolean logRuns = true;   // 실행 기록 남기기
    public boolean appOnlyShot = true; // 그림·색 찾을 때 이 앱의 막대·과녁은 빼고 찍기 (안드로이드 14+)
    public int notifyEnd = 1;         // 멈추면 알림: 0 끔 · 1 조건·문제로 멈출 때 · 2 끝날 때도
    public boolean notifAsked = false; // 알림 권한 한 번 물어봤는지
}

final class Store {
    static final List<Macro> macros = new ArrayList<>();
    static final List<Macro> sets = new ArrayList<>();   // 저장된 과녁 설정
    static Macro cur = new Macro();                        // 지금 화면에 놓인 과녁
    static { cur.name = ""; }
    static Settings s = new Settings();
    static boolean loaded;
    static File dir;

    static File imageDir() { File d = new File(dir, "images"); d.mkdirs(); return d; }

    static synchronized void load(Context c) {
        if (loaded) return;
        dir = c.getFilesDir();
        loaded = true;
        macros.clear();
        try {
            File f = new File(dir, "macros.json");
            if (f.exists()) {
                byte[] b = new byte[(int) f.length()];
                try (FileInputStream in = new FileInputStream(f)) { int o = 0; while (o < b.length) { int r = in.read(b, o, b.length - o); if (r < 0) break; o += r; } }
                JSONObject j = new JSONObject(new String(b, StandardCharsets.UTF_8));
                if (j.has("settings")) s = (Settings) fromJson(new Settings(), j.getJSONObject("settings"));
                JSONArray arr = j.optJSONArray("macros");
                if (arr != null) for (int i = 0; i < arr.length(); i++) macros.add(macroFrom(arr.getJSONObject(i)));
                JSONArray st = j.optJSONArray("sets");
                if (st != null) for (int i = 0; i < st.length(); i++) sets.add(macroFrom(st.getJSONObject(i)));
                if (j.has("cur")) cur = macroFrom(j.getJSONObject("cur"));
                return;
            }
        } catch (Exception e) { macros.clear(); }
        sample();
    }

    static Macro macroFrom(JSONObject o) throws Exception {
        Macro m = (Macro) fromJson(new Macro(), o);
        m.acts = new ArrayList<>();
        JSONArray a = o.optJSONArray("acts");
        if (a != null) for (int i = 0; i < a.length(); i++) m.acts.add((Act) fromJson(new Act(), a.getJSONObject(i)));
        return m;
    }

    static JSONObject macroJson(Macro m) {
        JSONObject o = toJson(m);
        try {
            JSONArray a = new JSONArray();
            for (Act x : m.acts) a.put(toJson(x));
            o.put("acts", a);
        } catch (Exception ignored) { }
        return o;
    }

    static synchronized void save() {
        if (dir == null) return;
        try {
            JSONObject j = new JSONObject();
            j.put("settings", toJson(s));
            JSONArray arr = new JSONArray();
            for (Macro m : new ArrayList<>(macros)) arr.put(macroJson(m));
            j.put("macros", arr);
            JSONArray st = new JSONArray();
            for (Macro m : new ArrayList<>(sets)) st.put(macroJson(m));
            j.put("sets", st);
            j.put("cur", macroJson(cur));
            File tmp = new File(dir, "macros.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(j.toString().getBytes(StandardCharsets.UTF_8)); }
            tmp.renameTo(new File(dir, "macros.json"));
        } catch (Exception ignored) { }
    }

    static String exportText(List<Macro> list) {
        try {
            JSONObject j = new JSONObject();
            JSONArray arr = new JSONArray();
            for (Macro m : list) arr.put(macroJson(m));
            j.put("macros", arr);
            return j.toString(1);
        } catch (Exception e) { return ""; }
    }

    static List<Macro> importText(String s) {
        List<Macro> l = new ArrayList<>();
        try {
            JSONObject j = new JSONObject(s.trim());
            JSONArray arr = j.optJSONArray("macros");
            if (arr != null) for (int i = 0; i < arr.length(); i++) l.add(macroFrom(arr.getJSONObject(i)));
            else l.add(macroFrom(j));
        } catch (Exception ignored) { }
        return l;
    }

    static Macro findSet(String name) {
        for (Macro m : sets) if (m.name.equals(name)) return m;
        return null;
    }

    static Macro find(String name) {
        for (Macro m : macros) if (m.name.equals(name)) return m;
        return null;
    }

    static Macro selected() {
        if (macros.isEmpty()) return null;
        if (s.selected < 0 || s.selected >= macros.size()) s.selected = 0;
        return macros.get(s.selected);
    }

    static void sample() {
        Macro m = new Macro();
        m.name = "예시: 화면 가운데 5번 터치";
        Act c = new Act(); c.type = T.COMMENT; c.text = "플로팅 버튼의 ▶로 실행해 보세요. 마음대로 고쳐 쓰면 돼요."; m.acts.add(c);
        Act l = new Act(); l.type = T.LOOP; l.count = 5; m.acts.add(l);
        Act t = new Act(); t.type = T.TAP; t.x = 540; t.y = 1200; m.acts.add(t);
        Act d = new Act(); d.type = T.DELAY; d.ms = 500; d.rand = 100; m.acts.add(d);
        Act e = new Act(); e.type = T.LOOPEND; m.acts.add(e);
        macros.add(m);
    }

    // ---- 공개 필드 ↔ JSON ----
    static JSONObject toJson(Object o) {
        JSONObject j = new JSONObject();
        for (Field f : o.getClass().getFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            try {
                Class<?> t = f.getType();
                if (t == int.class) j.put(f.getName(), f.getInt(o));
                else if (t == boolean.class) j.put(f.getName(), f.getBoolean(o));
                else if (t == String.class) j.put(f.getName(), f.get(o) == null ? "" : f.get(o));
            } catch (Exception ignored) { }
        }
        return j;
    }

    static Object fromJson(Object o, JSONObject j) {
        for (Field f : o.getClass().getFields()) {
            if (Modifier.isStatic(f.getModifiers()) || !j.has(f.getName())) continue;
            try {
                Class<?> t = f.getType();
                if (t == int.class) f.setInt(o, j.getInt(f.getName()));
                else if (t == boolean.class) f.setBoolean(o, j.getBoolean(f.getName()));
                else if (t == String.class) f.set(o, j.getString(f.getName()));
            } catch (Exception ignored) { }
        }
        return o;
    }
}
