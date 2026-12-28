package com.chiro.macropro;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

final class ActEditor {
    final MainActivity a;
    final Macro m;
    Act act;
    final Consumer<Act> onSave;
    AlertDialog dlg;
    LinearLayout body;
    final List<Runnable> commit = new ArrayList<>();
    static final List<String> ORDER = new ArrayList<>();
    static { for (String[] g : T.GROUPS) for (int i = 1; i < g.length; i++) ORDER.add(g[i]); }

    ActEditor(MainActivity a, Macro m, Act src, Consumer<Act> onSave) {
        this.a = a; this.m = m; this.act = src.copy(); this.onSave = onSave;
    }

    void show() {
        LinearLayout root = Ui.vbox(a);
        root.setPadding(Ui.dp(18), Ui.dp(16), Ui.dp(18), Ui.dp(6));
        String[] names = new String[ORDER.size()];
        for (int i = 0; i < names.length; i++) names[i] = T.name(ORDER.get(i));
        Spinner type = Ui.spinner(a, names, Math.max(0, ORDER.indexOf(act.type)));
        root.addView(Ui.row(a, "동작 종류", type), Ui.lpm(-1, -2, 0, 0, 0, 6));
        body = Ui.vbox(a);
        ScrollView sv = new ScrollView(a);
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        type.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            boolean first = true;
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (first) { first = false; return; }
                for (Runnable r : commit) r.run();
                act.type = ORDER.get(pos);
                build();
            }
            public void onNothingSelected(AdapterView<?> p) { }
        });
        build();
        dlg = new AlertDialog.Builder(a, Ui.dlg())
                .setView(root)
                .setPositiveButton("확인", (d, w) -> { for (Runnable r : commit) r.run(); onSave.accept(act); })
                .setNegativeButton("취소", null)
                .create();
        GradientDrawable bg = Ui.round(Ui.BG, 18);
        dlg.setOnShowListener(d -> {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Ui.ACC);
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.SUB);
        });
        dlg.show();
        dlg.getWindow().setBackgroundDrawable(bg);
        dlg.getWindow().setLayout((int) (a.getResources().getDisplayMetrics().widthPixels * 0.94), (int) (a.getResources().getDisplayMetrics().heightPixels * 0.86));
        dlg.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
    }

    // ---------- 도우미 ----------
    void add(View v) { body.addView(v, Ui.lpm(-1, -2, 0, 4, 0, 4)); }
    void info(String s, int color) { TextView t = Ui.text(a, s, 12, color, false); t.setPadding(0, Ui.dp(2), 0, Ui.dp(4)); add(t); }
    void info(String s) { info(s, Ui.SUB); }

    Ui.NumBox num(int v, int min, int max, int step, int w, Consumer<Integer> set) {
        Ui.NumBox n = Ui.num(a, v, min, max, step, w);
        commit.add(() -> set.accept(n.get()));
        return n;
    }
    EditText edit(String v, String hint, Consumer<String> set) {
        EditText e = Ui.edit(a, v == null ? "" : v, hint);
        e.setLayoutParams(Ui.lpm(-1, -2, 0, 2, 0, 2));
        commit.add(() -> set.accept(e.getText().toString()));
        return e;
    }
    Spinner spin(String[] items, int sel, Consumer<Integer> set) {
        Spinner s = Ui.spinner(a, items, sel);
        commit.add(() -> set.accept(Math.max(0, s.getSelectedItemPosition())));
        return s;
    }
    Switch sw(boolean v, Consumer<Boolean> set) {
        Switch s = Ui.sw(a, v);
        commit.add(() -> set.accept(s.isChecked()));
        return s;
    }

    List<String> labels() {
        List<String> l = new ArrayList<>();
        for (Act x : m.acts) if (T.LABEL.equals(x.type) && x.label != null && !x.label.isEmpty() && !l.contains(x.label)) l.add(x.label);
        return l;
    }

    // 좌표 두 칸 + 따기
    void point(String label, int x, int y, Consumer<int[]> set, Consumer<Integer> onColor) {
        Ui.NumBox nx = Ui.num(a, x, 0, 9999, 1, 130), ny = Ui.num(a, y, 0, 9999, 1, 130);
        TextView pk = Ui.btn(a, "🎯 화면에서 따기", Ui.ACC);
        pk.setOnClickListener(v -> a.pickPoint((px, py, c) -> { nx.set(px); ny.set(py); if (onColor != null) onColor.accept(c); }));
        LinearLayout r = Ui.row(a, label, Ui.text(a, "X", 14, Ui.TEXT, true), nx, Ui.text(a, "Y", 14, Ui.TEXT, true), ny);
        add(r);
        add(Ui.row(a, null, pk));
        commit.add(() -> set.accept(new int[]{nx.get(), ny.get()}));
    }

    // 그림 찾기: 그림 여러 장 (이 중 하나라도 보이면 찾은 것)
    void imageList() {
        List<String> imgs = act.imgs();
        LinearLayout strip = Ui.hbox(a);
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(a);
        hs.addView(strip);
        for (int i = 0; i < imgs.size(); i++) {
            final int idx = i;
            String path = imgs.get(i);
            LinearLayout cell = Ui.vbox(a);
            cell.setBackground(Ui.round(Ui.PANEL2, 8));
            cell.setPadding(Ui.dp(4), Ui.dp(4), Ui.dp(4), Ui.dp(4));
            ImageView pv = new ImageView(a);
            pv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (new File(path).exists()) pv.setImageBitmap(BitmapFactory.decodeFile(path));
            cell.addView(pv, Ui.lp(Ui.dp(92), Ui.dp(72)));
            TextView n = Ui.text(a, (idx + 1) + (new File(path).exists() ? "" : " (파일 없음)"), 12, Ui.SUB, true);
            n.setGravity(android.view.Gravity.CENTER);
            cell.addView(n, Ui.lp(-1, -2));
            cell.setOnClickListener(v -> {
                List<String> opts = new ArrayList<>();
                if (idx > 0) opts.add("맨 앞으로 (먼저 찾기)");
                opts.add("이 그림 빼기");
                new AlertDialog.Builder(a, Ui.dlgAlert()).setTitle((idx + 1) + "번째 그림")
                        .setItems(opts.toArray(new String[0]), (d, w) -> {
                            for (Runnable r : commit) r.run();
                            List<String> l = act.imgs();
                            String o = opts.get(w);
                            if (o.startsWith("맨 앞")) { l.remove(idx); l.add(0, path); }
                            else l.remove(idx);
                            act.setImgs(l); build();
                        }).setNegativeButton("취소", null).show();
            });
            strip.addView(cell, Ui.lpm(-2, -2, 0, 0, 6, 0));
        }
        add(Ui.row(a, imgs.isEmpty() ? "찾을 그림" : "찾을 그림 " + imgs.size() + "장", Ui.text(a, imgs.isEmpty() ? "아직 없어요" : imgs.size() > 1 ? "이 중 하나라도 보이면 찾음" : fileName(act.path), 13, Ui.TEXT, true)));
        if (!imgs.isEmpty()) body.addView(hs, Ui.lpm(-1, -2, 0, 4, 0, 4));
        Consumer<String> addImg = p -> {
            if (p == null || p.isEmpty()) return;
            for (Runnable r : commit) r.run();
            List<String> l = act.imgs();
            if (!l.contains(p)) l.add(p);
            act.setImgs(l); build();
        };
        TextView cut = Ui.btn(a, imgs.isEmpty() ? "✂ 화면에서 자르기" : "✂ 한 장 더 자르기", Ui.ACC);
        cut.setOnClickListener(v -> a.cropImage(addImg));
        TextView choose = Ui.btn(a, imgs.isEmpty() ? "📁 저장된 그림" : "📁 저장된 그림 더하기", Ui.LINE);
        choose.setOnClickListener(v -> {
            File[] fs = Store.imageDir().listFiles((d, nm) -> nm.endsWith(".png"));
            if (fs == null || fs.length == 0) { Toast.makeText(a, "저장된 그림이 없어요", Toast.LENGTH_SHORT).show(); return; }
            List<File> l = new ArrayList<>(); Collections.addAll(l, fs);
            Collections.sort(l, (p, q) -> Long.compare(q.lastModified(), p.lastModified()));
            String[] ns = new String[l.size()];
            for (int i = 0; i < ns.length; i++) ns[i] = l.get(i).getName();
            new AlertDialog.Builder(a, Ui.dlgAlert()).setTitle("그림 고르기")
                    .setItems(ns, (d, w) -> addImg.accept(l.get(w).getAbsolutePath())).setNegativeButton("취소", null).show();
        });
        add(Ui.row(a, null, cut, choose));
        if (imgs.size() == 1) info("그림을 여러 장 넣으면 그중 하나라도 보일 때 찾은 걸로 해요. (앞 그림부터 찾아요)");
    }

    void region() {
        TextView lab = Ui.text(a, regText(), 14, Ui.TEXT, true);
        TextView pick = Ui.btn(a, "▭ 영역 고르기", Ui.LINE), all = Ui.btn(a, "전체 화면", Ui.LINE);
        pick.setOnClickListener(v -> a.pickRegion(r -> { if (r != null) { act.rx1 = r.left; act.ry1 = r.top; act.rx2 = r.right; act.ry2 = r.bottom; lab.setText(regText()); } }));
        all.setOnClickListener(v -> { act.rx1 = act.ry1 = act.rx2 = act.ry2 = -1; lab.setText(regText()); });
        add(Ui.row(a, "찾을 영역", lab));
        add(Ui.row(a, null, pick, all));
    }
    String regText() { return act.hasRegion() ? "(" + act.rx1 + "," + act.ry1 + ") ~ (" + act.rx2 + "," + act.ry2 + ")" : "전체 화면"; }

    void timeout() {
        add(Ui.row(a, "기다리는 시간 (ms, 0 = 한 번만 확인)", num(act.timeout, 0, 3600000, 500, 190, v -> act.timeout = v)));
    }

    void clickFound() {
        add(Ui.row(a, "찾으면 그 위치 터치", sw(act.clickFound, v -> act.clickFound = v),
                spin(new String[]{"한 번", "두 번 (더블)"}, act.mode == 3 ? 1 : 0, v -> act.mode = v == 1 ? 3 : 0)));
        add(Ui.row(a, "계속 누르기 (캐릭터 칸처럼 빨리 여러 번)", sw(act.rapid, v -> act.rapid = v)));
        add(Ui.row(a, "터치 위치 보정 (px)", Ui.text(a, "X", 14, Ui.TEXT, true), num(act.offX, -2000, 2000, 1, 120, v -> act.offX = v),
                Ui.text(a, "Y", 14, Ui.TEXT, true), num(act.offY, -2000, 2000, 1, 120, v -> act.offY = v)));
    }

    void branches() {
        String[] dos = {"다음 줄로 계속", "라벨로 이동", "매크로 정지"};
        List<String> ls = labels();
        String hint = ls.isEmpty() ? "라벨 이름" : "라벨: " + String.join(", ", ls);
        Spinner ok = spin(dos, act.okDo, v -> act.okDo = v);
        EditText okl = edit(act.okLabel, hint, v -> act.okLabel = v.trim());
        Spinner fail = spin(dos, act.failDo, v -> act.failDo = v);
        EditText fl = edit(act.failLabel, hint, v -> act.failLabel = v.trim());
        add(Ui.row(a, "찾았을 때", ok)); add(okl);
        add(Ui.row(a, "못 찾았을 때", fail)); add(fl);
        AdapterView.OnItemSelectedListener u = new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                okl.setVisibility(ok.getSelectedItemPosition() == 1 ? View.VISIBLE : View.GONE);
                fl.setVisibility(fail.getSelectedItemPosition() == 1 ? View.VISIBLE : View.GONE);
            }
            public void onNothingSelected(AdapterView<?> p) { }
        };
        ok.setOnItemSelectedListener(u); fail.setOnItemSelectedListener(u);
        okl.setVisibility(act.okDo == 1 ? View.VISIBLE : View.GONE);
        fl.setVisibility(act.failDo == 1 ? View.VISIBLE : View.GONE);
        add(Ui.row(a, "찾은 횟수", num(Math.max(1, act.okN), 1, 1000000, 1, 120, v -> act.okN = v), Ui.text(a, "번째마다 위 동작", 13, Ui.SUB, false)));
        add(Ui.row(a, "못 찾은 횟수", num(Math.max(1, act.failN), 1, 1000000, 1, 120, v -> act.failN = v), Ui.text(a, "번 연속이면 위 동작", 13, Ui.SUB, false)));
        info("라벨로 이동: 같은 매크로 안의 「라벨」 줄로 건너뛰어요. 조건에 따라 다른 동작을 하게 만들 때 써요.");
        info("횟수 예) 찾은 횟수 10 + 「매크로 정지」 → 10번째 찾으면 멈춤. 못 찾은 횟수 3 + 「라벨로 이동」 → 3번 연속 못 찾으면 그 라벨로. 1이면 매번이에요.");
    }

    // ---------- 종류별 ----------
    void build() {
        commit.clear();
        body.removeAllViews();
        switch (act.type) {
            case T.TAP:
                point("터치할 위치", act.x, act.y, p -> { act.x = p[0]; act.y = p[1]; }, null);
                add(Ui.row(a, "횟수", num(Math.max(1, act.count), 1, 100000, 1, 150, v -> act.count = v)));
                add(Ui.row(a, "여러 번일 때 간격 (ms)", num(act.ms, 10, 600000, 10, 170, v -> act.ms = v)));
                add(Ui.row(a, "위치 흔들림 ±px (사람처럼)", num(act.jitter, 0, 300, 1, 150, v -> act.jitter = v)));
                break;
            case T.LONG:
                point("누를 위치", act.x, act.y, p -> { act.x = p[0]; act.y = p[1]; }, null);
                add(Ui.row(a, "누르고 있는 시간 (ms)", num(Math.max(100, act.ms), 100, 59000, 100, 170, v -> act.ms = v)));
                add(Ui.row(a, "위치 흔들림 ±px", num(act.jitter, 0, 300, 1, 150, v -> act.jitter = v)));
                break;
            case T.SWIPE:
                point("시작 위치", act.x, act.y, p -> { act.x = p[0]; act.y = p[1]; }, null);
                point("끝 위치", act.x2, act.y2, p -> { act.x2 = p[0]; act.y2 = p[1]; }, null);
                add(Ui.row(a, "걸리는 시간 (ms, 길면 천천히·드래그)", num(Math.max(50, act.ms), 50, 59000, 50, 170, v -> act.ms = v)));
                if (act.text != null && act.text.contains(";")) {
                    add(Ui.row(a, "녹화한 경로 그대로 쓰기", sw(true, v -> { if (!v) act.text = ""; })));
                    info("끄면 시작→끝 직선으로 바뀌어요.");
                }
                break;
            case T.DELAY:
                add(Ui.row(a, "기다릴 시간 (ms, 1000 = 1초)", num(act.ms, 0, 86400000, 100, 200, v -> act.ms = v)));
                add(Ui.row(a, "랜덤으로 더 (0 ~ 이 값 ms)", num(act.rand, 0, 3600000, 50, 200, v -> act.rand = v)));
                info("랜덤을 넣으면 매번 조금씩 달라져서 사람이 하는 것처럼 보여요.");
                break;
            case T.COLOR: {
                View swatch = new View(a);
                swatch.setBackground(Ui.roundStroke(0xFF000000 | act.rgb, 8, Ui.LINE));
                EditText hex = edit(Desc.hex(act.rgb), "#RRGGBB", v -> { try { act.rgb = Integer.parseInt(v.trim().replace("#", ""), 16) & 0xFFFFFF; } catch (Exception ignored) { } });
                hex.setLayoutParams(Ui.lpm(Ui.dp(130), -2, 0, 2, 8, 2));
                hex.addTextChangedListener(new android.text.TextWatcher() {
                    public void beforeTextChanged(CharSequence s, int x, int y, int z) { }
                    public void onTextChanged(CharSequence s, int x, int y, int z) { }
                    public void afterTextChanged(android.text.Editable s) { try { int c = Integer.parseInt(s.toString().trim().replace("#", ""), 16); swatch.setBackground(Ui.roundStroke(0xFF000000 | c, 8, Ui.LINE)); } catch (Exception ignored) { } }
                });
                point("확인할 위치", act.x, act.y, p -> { act.x = p[0]; act.y = p[1]; }, c -> hex.setText(Desc.hex(c)));
                swatch.setLayoutParams(Ui.lpm(Ui.dp(44), Ui.dp(36), 0, 2, 8, 2));
                add(Ui.row(a, "찾을 색 (위치를 따면 색도 같이 들어가요)", swatch, hex));
                add(Ui.row(a, "허용 오차 (0 = 완전히 같은 색)", num(act.tol, 0, 255, 1, 150, v -> act.tol = v)));
                region();
                info("영역을 고르면 그 안 어디든 이 색이 있으면 찾은 걸로 쳐요. 전체 화면이면 위 「확인할 위치」 한 점만 봐요.");
                timeout(); clickFound(); branches();
                break;
            }
            case T.IMAGE: {
                imageList();
                add(Ui.row(a, "일치율 % (낮추면 덜 비슷해도 찾음)", num(act.thr, 50, 100, 1, 150, v -> act.thr = v)));
                add(Ui.row(a, "색 오차 (밝기가 조금 달라도 찾게)", num(act.tol, 0, 120, 1, 150, v -> act.tol = v)));
                region();
                info("영역을 좁히면 훨씬 빨리 찾아요.");
                TextView test = Ui.btn(a, "🔍 지금 화면에서 찾기 시험", Ui.ACC);
                test.setOnClickListener(v -> {
                    for (Runnable r : commit) r.run();
                    if (act.imgs().isEmpty()) { Toast.makeText(a, "먼저 찾을 그림을 넣어 주세요", Toast.LENGTH_SHORT).show(); return; }
                    a.testImage(act, () -> build());
                });
                add(Ui.row(a, null, test));
                info("게임 화면에서 이 그림이 몇 % 맞는지, 어디서 찾는지 보여 줘요. 일치율을 몇으로 할지 정할 때 쓰세요.");
                timeout(); clickFound(); branches();
                break;
            }
            case T.OCR: {
                EditText want = edit(act.text, "예: 보상 받기", v -> act.text = v.trim());
                add(Ui.row(a, "찾을 글자", want));
                if (!Ocr.lastLines.isEmpty()) {
                    TextView pickLine = Ui.btn(a, "📋 읽은 글자에서 고르기", Ui.LINE);
                    pickLine.setOnClickListener(v -> {
                        String[] ls = Ocr.lastLines.toArray(new String[0]);
                        new AlertDialog.Builder(a, Ui.dlgAlert()).setTitle("읽은 글자").setItems(ls, (d, w) -> want.setText(ls[w])).setNegativeButton("취소", null).show();
                    });
                    add(Ui.row(a, null, pickLine));
                }
                add(Ui.row(a, "비교 방법", spin(new String[]{"이 글자가 들어 있으면", "줄 전체가 똑같으면"}, Math.min(1, act.match), v -> act.match = v)));
                region();
                TextView test = Ui.btn(a, "📖 지금 화면에서 읽어보기", Ui.ACC);
                test.setOnClickListener(v -> { for (Runnable r : commit) r.run(); a.testImage(act, () -> build()); });
                add(Ui.row(a, null, test));
                info("한국어와 영어를 읽어요. 띄어쓰기와 대소문자는 무시해요. 영역을 좁히면 더 빠르고 정확해요. 꾸민 글씨는 잘못 읽을 수 있으니 먼저 읽어보세요.");
                timeout(); clickFound(); branches();
                break;
            }
            case T.LOOP:
                add(Ui.row(a, "반복 횟수 (0 = 무한)", num(act.count, 0, 1000000, 1, 160, v -> act.count = v)));
                info("「반복 시작」과 「반복 끝」 사이의 줄들을 이 횟수만큼 되풀이해요. 안에 또 반복을 넣어도 돼요.");
                break;
            case T.LOOPEND: info("바로 위 「반복 시작」으로 돌아가요. 설정할 건 없어요."); break;
            case T.LABEL:
                add(Ui.row(a, "라벨 이름", edit(act.label, "예: 처음", v -> act.label = v.trim())));
                info("「라벨로 이동」이나 색·이미지 찾기 결과로 이 줄로 건너올 수 있어요.");
                break;
            case T.GOTO: {
                List<String> ls = labels();
                add(Ui.row(a, "이동할 라벨", edit(act.label, ls.isEmpty() ? "라벨 이름" : "라벨: " + String.join(", ", ls), v -> act.label = v.trim())));
                break;
            }
            case T.CALL: {
                List<String> names = new ArrayList<>();
                for (Macro x : Store.macros) if (x != m) names.add(x.name);
                if (names.isEmpty()) { info("다른 매크로가 없어요. 먼저 만들어 주세요.", Ui.WARN); break; }
                int sel = Math.max(0, names.indexOf(act.text));
                add(Ui.row(a, "실행할 매크로", spin(names.toArray(new String[0]), sel, v -> act.text = names.get(v))));
                info("그 매크로의 동작을 여기서 실행하고, 끝나면 다음 줄로 이어가요.");
                break;
            }
            case T.STOP: info("이 줄에 오면 매크로가 끝나요 (반복도 멈춰요)."); break;
            case T.GLOBAL:
                add(Ui.row(a, "누를 버튼", spin(T.GLOBAL_NAMES, act.mode, v -> act.mode = v)));
                break;
            case T.APP: {
                TextView name = Ui.text(a, act.pkg == null || act.pkg.isEmpty() ? "아직 안 골랐어요" : (act.text.isEmpty() ? act.pkg : act.text), 15, Ui.TEXT, true);
                TextView choose = Ui.btn(a, "📱 앱 고르기", Ui.ACC);
                choose.setOnClickListener(v -> chooseApp((pkg, label) -> { act.pkg = pkg; act.text = label; name.setText(label); }));
                add(Ui.row(a, "실행할 앱", name));
                add(Ui.row(a, null, choose));
                add(Ui.row(a, "켜진 뒤 기다리기 (ms)", num(Math.max(300, act.ms), 300, 60000, 500, 170, v -> act.ms = v)));
                break;
            }
            case T.TEXT:
                EditText t = edit(act.text, "넣을 글자", v -> act.text = v);
                t.setSingleLine(false); t.setMinLines(2);
                add(Ui.row(a, "글자", t));
                add(Ui.row(a, "방식", spin(new String[]{"입력칸 내용을 이 글자로 바꾸기", "원래 내용 뒤에 이어 쓰기"}, act.mode, v -> act.mode = v)));
                info("지금 선택된 입력칸(채팅창 등)에 글자를 넣어요. 게임 화면처럼 입력칸이 없는 곳에서는 안 돼요.");
                break;
            case T.NOTIFY:
                add(Ui.row(a, "방식", spin(new String[]{"진동 + 알림 글자", "알림 글자만"}, act.mode, v -> act.mode = v)));
                add(Ui.row(a, "알림 글자", edit(act.text, "예: 끝났어요!", v -> act.text = v)));
                break;
            case T.COMMENT: {
                EditText c = edit(act.text, "설명", v -> act.text = v);
                c.setSingleLine(false); c.setMinLines(2);
                add(Ui.row(a, "메모 (실행에는 영향 없음)", c));
                break;
            }
        }
        add(Ui.row(a, "이 줄 건너뛰기", sw(act.off, v -> act.off = v)));
    }

    static String fileName(String p) { return p == null || p.isEmpty() ? "아직 없어요" : p.substring(p.lastIndexOf('/') + 1); }

    interface AppCb { void done(String pkg, String label); }

    void chooseApp(AppCb cb) {
        PackageManager pm = a.getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN); i.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list = pm.queryIntentActivities(i, 0);
        List<String[]> apps = new ArrayList<>();
        for (ResolveInfo r : list) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(a.getPackageName())) continue;
            apps.add(new String[]{String.valueOf(r.loadLabel(pm)), pkg});
        }
        Collections.sort(apps, (p, q) -> p[0].compareTo(q[0]));
        String[] ns = new String[apps.size()];
        for (int k = 0; k < ns.length; k++) ns[k] = apps.get(k)[0];
        appDialog(a, "앱 고르기", apps, cb, null);
    }

    interface Cancel { void run(); }
    // 검색되는 앱 목록 (아이콘 + 이름) · 취소 버튼
    static void appDialog(android.app.Activity a, String title, List<String[]> apps, AppCb cb, Cancel onCancel) {
        PackageManager pm = a.getPackageManager();
        LinearLayout box = Ui.vbox(a);
        box.setPadding(Ui.dp(16), Ui.dp(4), Ui.dp(16), 0);
        EditText q = new EditText(a);
        q.setHint("앱 이름 찾기");
        q.setSingleLine(true);
        q.setTextColor(Ui.TEXT); q.setHintTextColor(Ui.SUB);
        box.addView(q, Ui.lp(-1, -2));
        android.widget.ListView lv = new android.widget.ListView(a);
        lv.setDivider(null);
        box.addView(lv, Ui.lp(-1, Ui.dp(380)));
        final List<String[]> shown = new ArrayList<>(apps);
        final AlertDialog[] dd = new AlertDialog[1];
        final boolean[] picked = {false};
        android.widget.BaseAdapter ad = new android.widget.BaseAdapter() {
            public int getCount() { return shown.size(); }
            public Object getItem(int i) { return shown.get(i); }
            public long getItemId(int i) { return i; }
            public android.view.View getView(int i, android.view.View cv, android.view.ViewGroup parent) {
                LinearLayout r = Ui.hbox(a);
                r.setPadding(Ui.dp(4), Ui.dp(8), Ui.dp(4), Ui.dp(8));
                android.widget.ImageView iv = new android.widget.ImageView(a);
                try { iv.setImageDrawable(pm.getApplicationIcon(shown.get(i)[1])); } catch (Exception ignored) { }
                r.addView(iv, Ui.lp(Ui.dp(32), Ui.dp(32)));
                TextView t = Ui.text(a, shown.get(i)[0], 15, Ui.TEXT, false);
                r.addView(t, Ui.lpm(-1, -2, 12, 0, 0, 0));
                return r;
            }
        };
        lv.setAdapter(ad);
        q.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int af) { }
            public void onTextChanged(CharSequence s, int st, int b, int c) { }
            public void afterTextChanged(android.text.Editable e) {
                String k = e.toString().trim().toLowerCase();
                shown.clear();
                for (String[] p : apps) if (k.isEmpty() || p[0].toLowerCase().contains(k)) shown.add(p);
                ad.notifyDataSetChanged();
            }
        });
        lv.setOnItemClickListener((p, v, i, id) -> { picked[0] = true; String[] x = shown.get(i); dd[0].dismiss(); cb.done(x[1], x[0]); });
        dd[0] = new AlertDialog.Builder(a, Ui.dlgAlert()).setTitle(title).setView(box)
                .setNegativeButton("취소", null).create();
        dd[0].setOnDismissListener(x -> { if (!picked[0] && onCancel != null) onCancel.run(); });
        dd[0].show();
    }

    static List<String[]> launcherApps(android.app.Activity a) {
        PackageManager pm = a.getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN); i.addCategory(Intent.CATEGORY_LAUNCHER);
        List<String[]> apps = new ArrayList<>();
        for (ResolveInfo r : pm.queryIntentActivities(i, 0)) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(a.getPackageName())) continue;
            boolean dup = false; for (String[] x : apps) if (x[1].equals(pkg)) { dup = true; break; }
            if (!dup) apps.add(new String[]{String.valueOf(r.loadLabel(pm)), pkg});
        }
        Collections.sort(apps, (p, q) -> p[0].compareTo(q[0]));
        return apps;
    }

    static void numInput(EditText e) { e.setInputType(InputType.TYPE_CLASS_NUMBER); }
}
