package com.chiro.macropro;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.Consumer;

public class MainActivity extends Activity {
    final Handler h = new Handler(Looper.getMainLooper());
    FrameLayout content;
    TextView status;
    String page = "list";
    Macro editing;
    int scrollY;
    ScrollView curScroll;

    TextView title, backBtn;
    LinearLayout root;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Crash.install(this);
        Ui.init(this);
        Store.load(this);
        Ui.theme(this);
        buildShell();
        String pg = getIntent() == null ? null : getIntent().getStringExtra("page");
        go(pg != null ? pg : "home");
        showCrash();
        handleIntent(getIntent());
        if (Store.s.notifyEnd > 0 && !Store.s.notifAsked) h.postDelayed(() -> askNotif(false), 800);
        int nowH = (int) (System.currentTimeMillis() / 3600000L);
        if (Store.s.autoUpdate && nowH - Store.s.lastUpdateCheck >= 12) h.postDelayed(() -> Updater.check(this, false), 1500);
    }

    void buildShell() {
        Window w = getWindow();
        w.setStatusBarColor(Ui.BG);
        w.setNavigationBarColor(Ui.BG);
        int flags = 0;
        if (!Ui.dark) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        w.getDecorView().setSystemUiVisibility(flags);
        root = Ui.vbox(this);
        root.setBackgroundColor(Ui.BG);
        LinearLayout head = Ui.hbox(this);
        head.setBackgroundColor(Ui.BG);
        head.setPadding(Ui.dp(8), Ui.dp(10), Ui.dp(14), Ui.dp(10));
        backBtn = Ui.text(this, "←", 24, Ui.TEXT, true);
        backBtn.setGravity(Gravity.CENTER);
        backBtn.setOnClickListener(v -> onBackPressed());
        head.addView(backBtn, Ui.lp(Ui.dp(44), Ui.dp(44)));
        title = Ui.text(this, "매크로 PRO", 20, Ui.TEXT, true);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        status = Ui.chip(this, "", Ui.PANEL2);
        head.addView(status);
        root.addView(head);
        View line = new View(this); line.setBackgroundColor(Ui.LINE);
        root.addView(line, Ui.lp(-1, Math.max(1, Ui.dp(0.6f))));
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    // 테마 바꾸면 다시 그리기
    void retheme() {
        Ui.theme(this);
        String pg = page;
        buildShell();
        page = "";
        go(pg);
        if (Svc.I != null) Svc.I.restyle();
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (Store.s.theme == 0) retheme();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i); setIntent(i);
        String pg = i.getStringExtra("page");
        if (pg != null) go(pg);
        handleIntent(i);
    }

    void handleIntent(Intent i) {
        if (i == null) return;
        if (i.getBooleanExtra("recApp", false)) {
            i.removeExtra("recApp");
            h.postDelayed(this::chooseAppForRecording, 200);
            return;
        }
        if (i.getBooleanExtra("newApp", false)) {
            i.removeExtra("newApp");
            h.postDelayed(() -> ActEditor.appDialog(this, "실행할 앱 고르기", ActEditor.launcherApps(this),
                    (pkg, label) -> { moveTaskToBack(true); if (Svc.I != null) Svc.I.newAppChosen(pkg, label); },
                    () -> { moveTaskToBack(true); if (Svc.I != null) Svc.I.newAppChosen(null, null); }), 200);
            return;
        }
        int pa = i.getIntExtra("pickApp", -1);
        if (pa >= 0) {
            i.removeExtra("pickApp");
            if (pa < Store.cur.acts.size()) h.postDelayed(() -> chooseAppFor(Store.cur.acts.get(pa), true), 200);
            return;
        }
        if (Updater.ACTION_INSTALL.equals(i.getAction())) { Updater.onResult(this, i); return; }
        Uri u = null;
        if (Intent.ACTION_VIEW.equals(i.getAction())) u = i.getData();
        else if (Intent.ACTION_SEND.equals(i.getAction())) u = i.getParcelableExtra(Intent.EXTRA_STREAM);
        if (u != null) { importUri(u); i.setAction(Intent.ACTION_MAIN); }
    }

    // ===================== 파일 내보내기·불러오기 =====================
    static final int REQ_EXPORT = 11, REQ_IMPORT = 13;
    java.util.List<Macro> pendingExport;

    String pendingKind = "macros";
    void exportFile(java.util.List<Macro> list, String fileName) { exportFile(list, fileName, "macros"); }
    void exportFile(java.util.List<Macro> list, String fileName, String kind) {
        if (list.isEmpty()) { toast("내보낼 게 없어요"); return; }
        pendingExport = new java.util.ArrayList<>(list);
        pendingKind = kind;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, fileName);
        try { startActivityForResult(i, REQ_EXPORT); } catch (Exception e) { toast("파일 저장 화면을 열 수 없어요"); }
    }

    void importFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"});
        try { startActivityForResult(i, REQ_IMPORT); } catch (Exception e) { toast("파일 고르기 화면을 열 수 없어요"); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        if (req == REQ_EXPORT && pendingExport != null) {
            try (java.io.OutputStream o = getContentResolver().openOutputStream(u, "wt")) {
                o.write(Backup.build(pendingExport, true, pendingKind).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                toast("✔ " + pendingExport.size() + "개를 파일로 저장했어요");
            } catch (Exception e) { toast("저장 실패"); }
            pendingExport = null;
        } else if (req == REQ_IMPORT) importUri(u);
    }

    void importUri(Uri u) {
        String text;
        try (java.io.InputStream in = getContentResolver().openInputStream(u)) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0) { b.write(buf, 0, n); if (b.size() > 50_000_000) break; }
            text = b.toString("UTF-8");
        } catch (Exception e) { toast("파일을 읽을 수 없어요"); return; }
        importText(text);
    }

    void importText(String text) {
        Backup.Result r = Backup.parse(text, Store.imageDir());
        if (r.macros.isEmpty()) { toast("매크로 파일이 아니에요"); return; }
        boolean sets = "sets".equals(r.kind);
        java.util.List<Macro> target = sets ? Store.sets : Store.macros;
        String what = sets ? "과녁 설정" : "고급 매크로";
        StringBuilder names = new StringBuilder();
        for (int k = 0; k < r.macros.size() && k < 8; k++) names.append("· ").append(r.macros.get(k).name).append("\n");
        if (r.macros.size() > 8) names.append("… 외 ").append(r.macros.size() - 8).append("개\n");
        new AlertDialog.Builder(this, Ui.dlgAlert())
                .setTitle(what + " " + r.macros.size() + "개를 찾았어요" + (r.images > 0 ? " (그림 " + r.images + "개)" : ""))
                .setMessage(names.toString() + "\n지금 있는 " + what + "는 " + target.size() + "개예요.")
                .setPositiveButton("추가하기", (d, w) -> {
                    for (Macro m : r.macros) { if (sets) m.name = uniqueSet(m.name); target.add(m); }
                    Store.save(); toast(r.macros.size() + "개 추가했어요"); go(sets ? "saved" : "list");
                })
                .setNeutralButton("전부 바꾸기", (d, w) -> confirm("지금 있는 " + what + " " + target.size() + "개를 지우고 바꿀까요?", () -> {
                    if (Svc.I != null && !sets) Svc.I.stopAll();
                    target.clear(); target.addAll(r.macros); if (!sets) Store.s.selected = 0; Store.save();
                    toast("바꿨어요"); go(sets ? "saved" : "list"); }))
                .setNegativeButton("취소", null).show();
    }

    String uniqueSet(String n) {
        if (Store.findSet(n) == null) return n;
        for (int k = 2; ; k++) if (Store.findSet(n + " (" + k + ")") == null) return n + " (" + k + ")";
    }

    static String stamp() { return new java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.KOREA).format(new java.util.Date()); }
    static String safeName(String s) { return s.replaceAll("[\\\\/:*?\"<>|]", "_"); }

    // 지난번에 앱이 멈췄으면 알려 주기 (접근성 다시 켜는 법 + 오류 내용 복사)
    void showCrash() {
        final String c = Crash.take(this);
        if (c == null) return;
        new AlertDialog.Builder(this, Ui.dlgAlert())
                .setTitle("지난번에 앱이 멈췄어요")
                .setMessage("불편을 드려 죄송해요. 앱이 멈추면 안드로이드가 접근성 권한을 꺼요.\n\n설정 → 접근성 → 설치된 앱 → 매크로 PRO에서 다시 켜 주세요.\n\n「오류 복사」를 눌러 내용을 보내 주시면 고칠 때 도움이 돼요.")
                .setPositiveButton("오류 복사", (d, w) -> {
                    try { ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("오류", c)); toast("복사했어요"); } catch (Exception ignored) { }
                })
                .setNeutralButton("접근성 설정 열기", (d, w) -> { try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); } catch (Exception ignored) { } })
                .setNegativeButton("닫기", null).show();
    }

    @Override protected void onResume() {
        super.onResume();
        Svc.onChange = this::refreshSoft;
        refreshSoft();
        if (!page.equals("edit")) render();
    }

    @Override protected void onPause() { super.onPause(); Store.save(); }

    @Override public void onBackPressed() {
        if (page.equals("edit")) { Store.save(); go("list"); return; }
        if (!page.equals("home")) { go("home"); return; }
        super.onBackPressed();
    }

    void refreshSoft() {
        Svc s = Svc.I;
        boolean act = s != null && (s.rec != null || s.running() || s.pointsOn);
        if (s == null) status.setText("권한 꺼짐");
        else if (s.rec != null) status.setText("● 녹화 중");
        else if (s.running() || s.pointsOn) status.setText("▶ 실행 중");
        else status.setText(s.barShown() ? "막대 켜짐" : "준비됨");
        status.setBackground(act ? Ui.round(Ui.ACC, 20) : Ui.roundStroke(Ui.BG, 20, Ui.LINE));
        status.setTextColor(act ? Ui.ON_ACC : Ui.TEXT);
        if (page.equals("home") || page.equals("list") || page.equals("saved")) h.post(this::render);
    }

    void go(String p) {
        if (curScroll != null && p.equals(page)) scrollY = curScroll.getScrollY(); else scrollY = 0;
        page = p;
        String t;
        switch (p) {
            case "points": t = "설정"; break;
            case "saved": t = "설정값 저장"; break;
            case "custom": t = "사용자 정의"; break;
            case "targets": t = "과녁 목록"; break;
            case "list": t = "고급 매크로"; break;
            case "edit": t = "매크로 편집"; break;
            case "set": t = "권한 · 앱 정보"; break;
            case "history": t = "실행 기록"; break;
            case "help": t = "사용법"; break;
            default: t = "매크로 PRO";
        }
        title.setText(t);
        backBtn.setVisibility(p.equals("home") ? View.GONE : View.VISIBLE);
        title.setPadding(p.equals("home") ? Ui.dp(10) : 0, 0, 0, 0);
        render();
    }

    void render() {
        if (curScroll != null) scrollY = curScroll.getScrollY();
        content.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout box = Ui.vbox(this);
        box.setPadding(0, Ui.dp(8), 0, Ui.dp(24));
        sv.addView(box);
        content.addView(sv);
        curScroll = sv;
        switch (page) {
            case "home": pageHome(box); break;
            case "points": pagePoints(box); break;
            case "saved": pageSaved(box); break;
            case "custom": pageCustom(box); break;
            case "targets": pageTargets(box); break;
            case "list": pageList(box); break;
            case "edit": pageEdit(box); break;
            case "set": pageSet(box); break;
            case "history": pageHistory(box); break;
            default: pageHelp(box); break;
        }
        final int y = scrollY;
        sv.post(() -> sv.scrollTo(0, y));
    }

    boolean need() {
        if (Svc.I == null) { Toast.makeText(this, "먼저 [설정]에서 접근성 권한을 켜 주세요", Toast.LENGTH_LONG).show(); go("set"); return false; }
        return true;
    }

    // ===================== 권한 안내 카드 =====================
    View permCard() {
        LinearLayout c = Ui.card(this, "처음 한 번만: 권한 켜기");
        c.setBackground(Ui.roundStroke(Ui.PANEL, 16, Ui.WARN));
        c.addView(Ui.text(this, "터치를 대신 해 주려면 접근성 권한이 필요해요.", 14, Ui.TEXT, false));
        c.addView(Ui.text(this,
                "1. 아래 「접근성 설정 열기」 → 설치된 앱 → 매크로 PRO → 켜기\n" +
                "2. 「제한된 설정」이라고 막히면: 「앱 정보 열기」 → 오른쪽 위 ⋮ → 「제한된 설정 허용」 후 1번 다시", 13, Ui.SUB, false));
        LinearLayout r = Ui.hbox(this);
        TextView a = Ui.btn(this, "접근성 설정 열기", Ui.ACC);
        a.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        TextView i = Ui.btn(this, "앱 정보 열기", Ui.LINE);
        i.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
        r.addView(a, Ui.weight(1)); r.addView(i, Ui.weight(1));
        c.addView(r, Ui.lpm(-1, -2, 0, 8, 0, 0));
        return c;
    }

    // ===================== 매크로 목록 =====================
    void pageList(LinearLayout box) {
        if (Svc.I == null) box.addView(permCard(), Ui.cardLp());
        LinearLayout top = Ui.hbox(this);
        TextView add = Ui.btn(this, "+ 새 매크로", Ui.ACC);
        add.setOnClickListener(v -> {
            Macro m = new Macro(); m.name = "매크로 " + (Store.macros.size() + 1);
            Store.macros.add(m); Store.s.selected = Store.macros.size() - 1; Store.save();
            editing = m; go("edit");
        });
        TextView imp = Ui.btn(this, "📂 불러오기", Ui.LINE);
        imp.setOnClickListener(v -> new AlertDialog.Builder(this, Ui.dlgAlert())
                .setItems(new String[]{"📂 파일에서 불러오기", "📋 복사한 글에서 불러오기"}, (d, w) -> { if (w == 0) importFile(); else importClip(); }).setNegativeButton("취소", null).show());
        top.addView(add, Ui.weight(1)); top.addView(imp, Ui.weight(1));
        box.addView(top, Ui.lpm(-1, -2, 9, 4, 9, 4));
        box.addView(tip("조건·이미지 찾기·녹화가 들어가는 매크로예요. ▶를 누르면 바로 실행되고 횟수·터치 수·시간이 떠요. 멈출 땐 막대의 스위치. 카드를 누르면 편집해요."), Ui.lpm(-1, -2, 14, 0, 14, 4));

        Svc s = Svc.I;
        for (int i = 0; i < Store.macros.size(); i++) {
            final int idx = i;
            Macro m = Store.macros.get(i);
            boolean sel = i == Store.s.selected;
            boolean run = s != null && s.running() && s.runner != null && s.runner.m == m;
            LinearLayout c = Ui.card(this, null);
            c.setBackground(Ui.roundStroke(Ui.BG, 14, run ? Ui.TEXT : Ui.LINE));
            LinearLayout r = Ui.hbox(this);
            LinearLayout info = Ui.vbox(this);
            info.addView(Ui.text(this, m.name, 16, Ui.TEXT, true));
            String sub = "동작 " + m.acts.size() + "개 · 반복 " + (m.repeat == 0 ? "무한" : m.repeat + "번");
            if (m.trig == 1) sub += " · ⏰ " + m.trigTime;
            if (m.trig == 2) sub += " · 🎨 색 보이면 시작";
            if (m.trig == 3) sub += " · 🖼 그림 보이면 시작";
            if (m.onlyName != null && !m.onlyName.isEmpty()) sub += " · " + m.onlyName + "에서만";
            info.addView(Ui.sub(this, sub));
            r.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            TextView play = Ui.btn(this, run ? "■" : "▶", run ? Ui.BAD : Ui.GOOD);
            play.setTextSize(18);
            play.setOnClickListener(v -> {
                if (!need()) return;
                Store.s.selected = idx; Store.save();
                if (run) { Svc.I.stopMacro(); return; }
                startOutside(() -> Svc.I.startMacro(m), null);
            });
            r.addView(play, Ui.lp(Ui.dp(56), Ui.dp(48)));
            c.addView(r);
            c.setOnClickListener(v -> { Store.s.selected = idx; Store.save(); if (Svc.I != null) Svc.I.updatePanel(); editing = m; go("edit"); });
            box.addView(c, Ui.cardLp());
        }
        if (Store.macros.isEmpty()) box.addView(tip("아직 매크로가 없어요. 「+ 새 매크로」를 누르세요."), Ui.lpm(-1, -2, 14, 20, 14, 4));
    }

    TextView tip(String s) { TextView t = Ui.sub(this, s); t.setTextSize(13); return t; }

    // 앱을 뒤로 보내고 잠시 뒤 실행
    void startOutside(Runnable r, String msg) {
        if (msg != null) Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        moveTaskToBack(true);
        h.postDelayed(() -> { if (Svc.I != null) r.run(); }, 300);
    }

    void importClip() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            ClipData d = cm.getPrimaryClip();
            String s = d == null || d.getItemCount() == 0 ? "" : String.valueOf(d.getItemAt(0).coerceToText(this));
            if (Backup.parse(s, null).macros.isEmpty()) { Toast.makeText(this, "클립보드에 매크로가 없어요. 「글로 복사」한 내용을 복사한 뒤 눌러 주세요.", Toast.LENGTH_LONG).show(); return; }
            importText(s);
        } catch (Exception e) { Toast.makeText(this, "가져오기 실패", Toast.LENGTH_SHORT).show(); }
    }

    void copyText(String label, String s) {
        try { ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText(label, s)); } catch (Exception ignored) { }
    }

    // ===================== 매크로 편집 =====================
    void pageEdit(LinearLayout box) {
        Macro m = editing;
        if (m == null || !Store.macros.contains(m)) { go("list"); return; }
        LinearLayout top = Ui.hbox(this);
        TextView back = Ui.btn(this, "← 목록", Ui.LINE);
        back.setOnClickListener(v -> { Store.save(); go("list"); });
        TextView more = Ui.btn(this, "⋮ 더보기", Ui.LINE);
        more.setOnClickListener(v -> new AlertDialog.Builder(this, Ui.dlgAlert())
                .setItems(new String[]{"매크로 복사본 만들기", "💾 파일로 내보내기", "📋 글로 복사 (그림 빼고)", "동작 전부 지우기", "매크로 삭제"}, (d, w) -> {
                    if (w == 0) { Macro c = m.copy(); c.name = m.name + " 복사"; Store.macros.add(Store.macros.indexOf(m) + 1, c); Store.save(); editing = c; render(); toast("복사본을 만들었어요"); }
                    else if (w == 1) exportFile(java.util.Collections.singletonList(m), safeName(m.name) + ".json");
                    else if (w == 2) { copyText("매크로", Backup.build(java.util.Collections.singletonList(m), false, "macros")); toast("복사됐어요. 카톡 등에 붙여 넣어 보관·공유하세요."); }
                    else if (w == 3) confirm("동작을 전부 지울까요?", () -> { m.acts.clear(); Store.save(); render(); });
                    else confirm("\"" + m.name + "\" 매크로를 지울까요?", () -> { Store.macros.remove(m); Store.s.selected = 0; Store.save(); go("list"); });
                }).setNegativeButton("취소", null).show());
        top.addView(back, Ui.lpm(-2, -2, 0, 0, 8, 0));
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        top.addView(more);
        box.addView(top, Ui.lpm(-1, -2, 12, 2, 12, 4));

        // --- 설정 ---
        LinearLayout c = Ui.card(this, "매크로 설정");
        EditText name = Ui.edit(this, m.name, "이름");
        name.addTextChangedListener(watcher(s -> { m.name = s; Store.save(); }));
        c.addView(Ui.row(this, "이름", name));
        ((LinearLayout.LayoutParams) name.getLayoutParams()).width = -1;
        Ui.NumBox rep = Ui.num(this, m.repeat, 0, 1000000, 1, 170);
        rep.onChange = () -> { m.repeat = rep.value; Store.save(); };
        c.addView(Ui.row(this, "반복 횟수 (0 = 멈출 때까지)", rep));
        Ui.NumBox rd = Ui.num(this, m.repeatDelay, 0, 3600000, 100, 170);
        rd.onChange = () -> { m.repeatDelay = rd.value; Store.save(); };
        c.addView(Ui.row(this, "반복 사이 쉬기 (ms)", rd));
        Ui.NumBox sp = Ui.num(this, m.speed, 10, 1000, 10, 170);
        sp.onChange = () -> { m.speed = sp.value; Store.save(); };
        c.addView(Ui.row(this, "속도 % (200 = 2배 빠르게)", sp));
        c.addView(tip("속도는 「대기」 시간만 줄여요. 그림·글자 찾기는 화면을 찍는 시간(약 0.36초)이 있어서 아래 스위치가 더 중요해요."));
        android.widget.Switch tb = Ui.sw(this, m.turbo); tb.setOnCheckedChangeListener((v, on) -> { m.turbo = on; Store.save(); });
        c.addView(Ui.row(this, "화면 한 장으로 여러 줄 찾기 (빠름)", tb));
        Ui.NumBox jt = Ui.num(this, m.jitter, 0, 300, 1, 170);
        jt.onChange = () -> { m.jitter = jt.value; Store.save(); };
        c.addView(Ui.row(this, "모든 터치 위치 흔들림 ±px", jt));
        TextView only = Ui.btn(this, m.onlyPkg.isEmpty() ? "어디서나 실행" : m.onlyName + "에서만", Ui.LINE);
        only.setOnClickListener(v -> new AlertDialog.Builder(this, Ui.dlgAlert())
                .setItems(new String[]{"어디서나 실행", "특정 앱에서만 실행…"}, (d, w) -> {
                    if (w == 0) { m.onlyPkg = ""; m.onlyName = ""; Store.save(); render(); }
                    else new ActEditor(this, m, new Act(), x -> { }).chooseApp((pkg, label) -> { m.onlyPkg = pkg; m.onlyName = label; Store.save(); render(); });
                }).setNegativeButton("취소", null).show());
        c.addView(Ui.row(this, "실행할 곳 (다른 앱이면 그 앱으로 돌아올 때까지 멈춤)", only));
        Spinner trig = Ui.spinner(this, new String[]{"없음 (버튼으로만 시작)", "정해진 시각에", "특정 위치에 색이 보이면", "화면에 그림이 보이면"}, m.trig);
        c.addView(Ui.row(this, "자동 시작", trig));
        LinearLayout trigBox = Ui.vbox(this);
        c.addView(trigBox);
        buildTrig(m, trigBox);
        trig.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { if (pos != m.trig) { m.trig = pos; Store.save(); buildTrig(m, trigBox); } }
            public void onNothingSelected(AdapterView<?> p) { }
        });
        box.addView(c, Ui.cardLp());

        // --- 동작 목록 ---
        LinearLayout ac = Ui.card(this, "동작 목록 (" + m.acts.size() + "줄)");
        ac.addView(tip("누르면 수정 · 길게 누르면 복제·삭제·순서"), Ui.lpm(-1, -2, 0, 0, 0, 6));
        int depth = 0;
        long total = 0;
        for (int i = 0; i < m.acts.size(); i++) {
            final int idx = i;
            Act a = m.acts.get(i);
            if (T.LOOPEND.equals(a.type) && depth > 0) depth--;
            if (!a.off && T.DELAY.equals(a.type)) total += a.ms;
            LinearLayout row = Ui.hbox(this);
            row.setBackground(Ui.round(i % 2 == 0 ? Ui.PANEL2 : Ui.BG, 10));
            row.setPadding(Ui.dp(8 + depth * 14), Ui.dp(8), Ui.dp(4), Ui.dp(8));
            TextView n = Ui.text(this, String.valueOf(i + 1), 12, Ui.SUB, false);
            n.setGravity(Gravity.CENTER);
            row.addView(n, Ui.lp(Ui.dp(26), -2));
            LinearLayout t = Ui.vbox(this);
            TextView tn = Ui.text(this, T.name(a.type), 14, a.off ? Ui.LINE : Desc.color(a.type), true);
            TextView td = Ui.text(this, Desc.of(a), 13, a.off ? Ui.LINE : Ui.TEXT, false);
            if (a.off) { tn.setPaintFlags(tn.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG); td.setPaintFlags(td.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG); }
            t.addView(tn); t.addView(td);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            TextView up = smallBtn("▲"), dn = smallBtn("▼");
            up.setOnClickListener(v -> moveAct(m, idx, -1));
            dn.setOnClickListener(v -> moveAct(m, idx, 1));
            row.addView(up, Ui.lpm(Ui.dp(36), Ui.dp(36), 2, 0, 2, 0));
            row.addView(dn, Ui.lpm(Ui.dp(36), Ui.dp(36), 2, 0, 0, 0));
            row.setOnClickListener(v -> new ActEditor(this, m, a, na -> { m.acts.set(idx, na); Store.save(); render(); }).show());
            row.setOnLongClickListener(v -> { actMenu(m, idx); return true; });
            ac.addView(row, Ui.lpm(-1, -2, 0, 2, 0, 2));
            if (T.LOOP.equals(a.type)) depth++;
        }
        if (m.acts.isEmpty()) ac.addView(tip("아직 동작이 없어요. 아래 「+ 동작 추가」나 「● 녹화」를 누르세요."));
        else ac.addView(tip("대기 합계 약 " + Math.round(total / 100.0) / 10.0 + "초 (반복 1번 기준)"), Ui.lpm(-1, -2, 0, 6, 0, 0));
        LinearLayout btns = Ui.hbox(this);
        TextView add = Ui.btn(this, "+ 동작 추가", Ui.ACC);
        add.setOnClickListener(v -> addActMenu(m, m.acts.size()));
        TextView rec = Ui.btn(this, "● 녹화", Ui.BAD);
        rec.setOnClickListener(v -> {
            if (!need()) return;
            Store.s.selected = Store.macros.indexOf(m); Store.save();
            startOutside(() -> Svc.I.startRecord(m), "녹화할 앱으로 가서 터치하세요. 끝은 플로팅 ■");
        });
        TextView test = Ui.btn(this, "▶ 실행", Ui.GOOD);
        test.setOnClickListener(v -> { if (!need()) return; startOutside(() -> Svc.I.startMacro(m), null); });
        btns.addView(add, Ui.weight(1.3f)); btns.addView(rec, Ui.weight(1)); btns.addView(test, Ui.weight(1));
        ac.addView(btns, Ui.lpm(-1, -2, 0, 10, 0, 0));
        box.addView(ac, Ui.cardLp());
    }

    TextView smallBtn(String s) {
        TextView b = Ui.btn(this, s, Ui.LINE);
        b.setPadding(0, 0, 0, 0); b.setTextSize(12);
        return b;
    }

    void moveAct(Macro m, int i, int d) {
        int j = i + d;
        if (j < 0 || j >= m.acts.size()) return;
        Act a = m.acts.remove(i); m.acts.add(j, a); Store.save(); render();
    }

    void actMenu(Macro m, int i) {
        Act a = m.acts.get(i);
        new AlertDialog.Builder(this, Ui.dlgAlert()).setTitle((i + 1) + ". " + T.name(a.type))
                .setItems(new String[]{"수정", "복제 (바로 아래에)", "이 위에 동작 추가", "이 아래에 동작 추가", a.off ? "건너뛰기 끄기" : "건너뛰기 켜기", "맨 위로", "맨 아래로", "삭제"}, (d, w) -> {
                    switch (w) {
                        case 0: new ActEditor(this, m, a, na -> { m.acts.set(i, na); Store.save(); render(); }).show(); return;
                        case 1: m.acts.add(i + 1, a.copy()); break;
                        case 2: addActMenu(m, i); return;
                        case 3: addActMenu(m, i + 1); return;
                        case 4: a.off = !a.off; break;
                        case 5: m.acts.remove(i); m.acts.add(0, a); break;
                        case 6: m.acts.remove(i); m.acts.add(a); break;
                        case 7: m.acts.remove(i); break;
                    }
                    Store.save(); render();
                }).setNegativeButton("취소", null).show();
    }

    void addActMenu(Macro m, int at) {
        LinearLayout box = Ui.vbox(this);
        box.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(8));
        final AlertDialog[] dlg = new AlertDialog[1];
        for (String[] g : T.GROUPS) {
            box.addView(Ui.text(this, g[0], 13, Ui.ACC, true), Ui.lpm(-1, -2, 2, 10, 0, 4));
            LinearLayout row = null;
            for (int k = 1; k < g.length; k++) {
                if ((k - 1) % 2 == 0) { row = Ui.hbox(this); box.addView(row); }
                String type = g[k];
                TextView b = Ui.btn(this, T.name(type), Ui.PANEL2);
                b.setTextSize(13);
                b.setTextColor(Desc.color(type));
                b.setOnClickListener(v -> {
                    dlg[0].dismiss();
                    Act a = defaults(type);
                    new ActEditor(this, m, a, na -> { m.acts.add(Math.min(at, m.acts.size()), na); Store.save(); render(); }).show();
                });
                row.addView(b, Ui.weight(1));
            }
            if ((g.length - 1) % 2 == 1) row.addView(new View(this), Ui.weight(1));
        }
        ScrollView sv = new ScrollView(this); sv.addView(box);
        dlg[0] = new AlertDialog.Builder(this, Ui.dlg()).setView(sv).setNegativeButton("취소", null).create();
        dlg[0].show();
        dlg[0].getWindow().setBackgroundDrawable(Ui.round(Ui.BG, 18));
    }

    Act defaults(String type) {
        Act a = new Act(); a.type = type;
        int w = getResources().getDisplayMetrics().widthPixels, hh = getResources().getDisplayMetrics().heightPixels;
        a.x = w / 2; a.y = hh / 2; a.x2 = w / 2; a.y2 = hh / 4;
        switch (type) {
            case T.TAP: a.ms = 200; break;
            case T.LONG: a.ms = 1000; break;
            case T.SWIPE: a.ms = 300; a.y = hh * 3 / 4; break;
            case T.DELAY: a.ms = 1000; break;
            case T.IMAGE: a.tol = 25; a.timeout = 3000; a.clickFound = true; break;
            case T.OCR: a.timeout = 3000; a.clickFound = true; break;
            case T.COLOR: a.timeout = 0; break;
            case T.LOOP: a.count = 3; break;
            case T.LABEL: a.label = "처음"; break;
            case T.APP: a.ms = 2000; break;
            case T.NOTIFY: a.text = "매크로 알림"; break;
        }
        return a;
    }

    void buildTrig(Macro m, LinearLayout b) {
        b.removeAllViews();
        if (m.trig == 1) {
            EditText t = Ui.edit(this, m.trigTime, "07:30");
            t.addTextChangedListener(watcher(s -> { m.trigTime = s.trim(); Store.save(); }));
            b.addView(Ui.row(this, "매일 이 시각에 (24시간, 예: 07:30)", t));
        } else if (m.trig == 2) {
            TextView info = Ui.text(this, "위치 (" + m.tx + ", " + m.ty + ")  색 " + Desc.hex(m.trgb), 14, Ui.TEXT, true);
            View sw = new View(this); sw.setBackground(Ui.roundStroke(0xFF000000 | m.trgb, 8, Ui.LINE));
            sw.setLayoutParams(Ui.lpm(Ui.dp(36), Ui.dp(30), 0, 2, 8, 2));
            TextView pk = Ui.btn(this, "🎯 화면에서 따기", Ui.ACC);
            pk.setOnClickListener(v -> pickPoint((x, y, c) -> { m.tx = x; m.ty = y; m.trgb = c; Store.save(); render(); }));
            b.addView(Ui.row(this, "이 위치가 이 색이 되면 시작", sw, info));
            b.addView(Ui.row(this, null, pk));
            Ui.NumBox tol = Ui.num(this, m.ttol, 0, 255, 1, 150);
            tol.onChange = () -> { m.ttol = tol.value; Store.save(); };
            b.addView(Ui.row(this, "색 오차", tol));
        } else if (m.trig == 3) {
            TextView info = Ui.text(this, ActEditor.fileName(m.tpath), 14, Ui.TEXT, true);
            TextView cut = Ui.btn(this, "✂ 화면에서 자르기", Ui.ACC);
            cut.setOnClickListener(v -> cropImage(p -> { if (p != null) { m.tpath = p; Store.save(); render(); } }));
            b.addView(Ui.row(this, "이 그림이 화면에 보이면 시작", info));
            b.addView(Ui.row(this, null, cut));
            Ui.NumBox thr = Ui.num(this, m.tthr, 50, 100, 1, 150);
            thr.onChange = () -> { m.tthr = thr.value; Store.save(); };
            b.addView(Ui.row(this, "일치율 %", thr));
        }
        if (m.trig != 0) {
            TextView w = Ui.text(this, Store.s.watch ? "✔ 자동 시작 감시가 켜져 있어요" : "⚠ [설정]에서 「자동 시작 감시」를 켜야 동작해요", 12, Store.s.watch ? Ui.GOOD : Ui.WARN, false);
            b.addView(w, Ui.lpm(-1, -2, 0, 6, 0, 0));
        }
    }

    android.text.TextWatcher watcher(Consumer<String> f) {
        return new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(android.text.Editable s) { f.accept(s.toString()); }
        };
    }

    void confirm(String msg, Runnable yes) {
        new AlertDialog.Builder(this, Ui.dlgAlert()).setMessage(msg)
                .setPositiveButton("네", (d, w) -> yes.run()).setNegativeButton("아니요", null).show();
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ===================== 화면에서 고르기 =====================
    void pickPoint(Svc.PickCb cb) {
        if (!need()) return;
        toast("매크로를 쓸 앱 화면에서 원하는 곳을 누르세요");
        moveTaskToBack(true);
        h.postDelayed(() -> { Svc s = Svc.I; if (s != null) s.pick((x, y, c) -> { cb.done(x, y, c); s.openApp(); }); }, 600);
    }

    void pickRegion(Consumer<Rect> cb) {
        if (!need()) return;
        moveTaskToBack(true);
        h.postDelayed(() -> { Svc s = Svc.I; if (s != null) s.crop(false, (p, r) -> { cb.accept(r); s.openApp(); }); }, 300);
    }

    // 멈추면 알림을 띄우려면 안드로이드 13부터 알림 권한이 필요
    void askNotif(boolean always) {
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") == android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        if (!always && Store.s.notifAsked) return;
        Store.s.notifAsked = true; Store.save();
        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
    }

    // 그림 찾기 시험: 앱을 내리고 그 화면에서 몇 % 맞는지 보여 준 뒤 다시 돌아오기
    void testImage(Act act, Runnable after) {
        if (!need()) return;
        moveTaskToBack(true);
        h.postDelayed(() -> { Svc s = Svc.I; if (s != null) s.testFind(act, () -> { s.openApp(); h.postDelayed(after, 250); }); }, 300);
    }

    void cropImage(Consumer<String> cb) {
        if (!need()) return;
        moveTaskToBack(true);
        h.postDelayed(() -> { Svc s = Svc.I; if (s != null) s.crop(true, (p, r) -> { cb.accept(p); s.openApp(); }); }, 300);
    }

    // ===================== 과녁 목록 편집기 =====================
    static String pointName(Act a) {
        if (T.SWIPE.equals(a.type)) return a.mode == 1 ? "곡선" : "스와이프";
        if (T.PINCH.equals(a.type)) return a.mode == 1 ? "핀치 축소" : "핀치 확대";
        String[] n = {"터치", "두 번 터치", "길게 누르기", "뒤로 버튼", "홈 버튼", "알림창 열기", "앱 실행"};
        return n[Math.max(0, Math.min(n.length - 1, a.mode))];
    }

    void targetsChanged() { Store.save(); if (Svc.I != null) Svc.I.reloadTargets(); render(); }

    void pageTargets(LinearLayout box) {
        java.util.List<Act> acts = Store.cur.acts;
        LinearLayout top = Ui.hbox(this);
        TextView add = Ui.btn(this, "+ 과녁 추가", Ui.ACC), clear = Ui.btn(this, "모두 지우기", Ui.PANEL);
        add.setOnClickListener(v -> {
            String[] ks = {"tap", "double", "long", "swipe", "pinchOut", "pinchIn", "back", "home", "notif", "app"};
            String[] ns = {"터치", "두 번 터치", "길게 누르기", "스와이프", "핀치 확대", "핀치 축소", "뒤로 버튼", "홈 버튼", "알림창 열기", "앱 실행"};
            new AlertDialog.Builder(this, Ui.dlgAlert()).setTitle("어떤 과녁?").setItems(ns, (d, w) -> {
                if (Svc.I != null && Svc.I.barShown()) { Svc.I.addKind(ks[w]); render(); return; }
                Act a = new Act(); a.type = T.TAP; a.count = 1;
                int sw = getResources().getDisplayMetrics().widthPixels, sh = getResources().getDisplayMetrics().heightPixels;
                a.x = sw / 2; a.y = sh / 2;
                switch (ks[w]) {
                    case "double": a.mode = 1; break; case "long": a.mode = 2; a.hold = 1000; break;
                    case "swipe": a.type = T.SWIPE; a.y = sh * 62 / 100; a.x2 = a.x; a.y2 = sh * 40 / 100; break;
                    case "pinchOut": case "pinchIn": a.type = T.PINCH; a.x2 = Ui.dp(130); a.mode = ks[w].equals("pinchIn") ? 1 : 0; break;
                    case "back": a.mode = 3; break; case "home": a.mode = 4; break; case "notif": a.mode = 5; break; case "app": a.mode = 6; break;
                }
                acts.add(a);
                if (a.mode == 6 && T.TAP.equals(a.type)) chooseAppFor(a, false);
                targetsChanged();
            }).setNegativeButton("취소", null).show();
        });
        clear.setOnClickListener(v -> { if (!acts.isEmpty()) confirm("과녁 " + acts.size() + "개를 모두 지울까요?", () -> { acts.clear(); targetsChanged(); }); });
        top.addView(add, Ui.weight(1)); top.addView(clear, Ui.weight(1));
        box.addView(top, Ui.lpm(-1, -2, 13, 4, 13, 4));
        box.addView(tip("화면의 과녁과 같은 목록이에요. 누르면 값 바꾸기, 길게 누르면 복제·삭제. 「동시」는 앞 과녁과 같은 순간에 눌러요."), Ui.lpm(-1, -2, 16, 0, 16, 6));
        if (Store.cur.name != null && !Store.cur.name.isEmpty()) box.addView(tip("지금 불러온 설정: 「" + Store.cur.name + "」 (바꾼 뒤 [설정값 저장]이나 막대 💾로 저장하세요)"), Ui.lpm(-1, -2, 16, 0, 16, 6));
        LinearLayout list = Ui.card(this, null);
        for (int i = 0; i < acts.size(); i++) {
            final int idx = i;
            Act a = acts.get(i);
            LinearLayout row = Ui.hbox(this);
            row.setBackground(Ui.roundStroke(Ui.BG, 10, Ui.LINE));
            row.setPadding(Ui.dp(10), Ui.dp(8), Ui.dp(4), Ui.dp(8));
            TextView n = Ui.text(this, (a.multi && i > 0 ? "+" : "") + (i + 1), 15, Ui.TEXT, true);
            n.setGravity(Gravity.CENTER);
            row.addView(n, Ui.lp(Ui.dp(34), -2));
            LinearLayout tx = Ui.vbox(this);
            String pos = Points.positional(a) ? "(" + a.x + ", " + a.y + ")" + (T.SWIPE.equals(a.type) && a.mode != 1 ? " → (" + a.x2 + ", " + a.y2 + ")" : "") : (a.mode == 6 ? (a.text == null || a.text.isEmpty() ? "앱 안 고름" : a.text) : "");
            tx.addView(Ui.text(this, pointName(a) + "  " + pos, 14, Ui.TEXT, true));
            com.chiro.macropro.Settings st = Store.s;
            String sub = "대기 " + (a.wait > 0 ? a.wait + "ms" : "기본") + (a.rand > 0 ? " +랜덤 " + a.rand : "") + " · 반복 " + Math.max(1, a.count) + (a.hold > 0 ? " · 시간 " + a.hold + "ms" : "") + (a.multi && i > 0 ? " · 앞과 동시" : "");
            tx.addView(Ui.sub(this, sub));
            row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
            TextView up = smallBtn("▲"), dn = smallBtn("▼");
            up.setOnClickListener(v -> { if (idx > 0) { acts.add(idx - 1, acts.remove(idx)); targetsChanged(); } });
            dn.setOnClickListener(v -> { if (idx < acts.size() - 1) { acts.add(idx + 1, acts.remove(idx)); targetsChanged(); } });
            row.addView(up, Ui.lpm(Ui.dp(36), Ui.dp(36), 2, 0, 2, 0));
            row.addView(dn, Ui.lpm(Ui.dp(36), Ui.dp(36), 2, 0, 0, 0));
            row.setOnClickListener(v -> editPoint(a, idx));
            row.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this, Ui.dlgAlert()).setTitle((idx + 1) + ". " + pointName(a))
                        .setItems(new String[]{"복제 (바로 아래에)", "맨 위로", "맨 아래로", "삭제"}, (d, w) -> {
                            if (w == 0) { Act c = a.copy(); c.x += Ui.dp(16); c.y += Ui.dp(16); c.x2 += T.PINCH.equals(a.type) ? 0 : Ui.dp(16); c.y2 += Ui.dp(16); if (c.text != null && c.text.contains(";")) c.text = Points.shift(c.text, Ui.dp(16), Ui.dp(16)); acts.add(idx + 1, c); }
                            else if (w == 1) acts.add(0, acts.remove(idx));
                            else if (w == 2) acts.add(acts.remove(idx));
                            else acts.remove(idx);
                            targetsChanged();
                        }).setNegativeButton("취소", null).show();
                return true;
            });
            list.addView(row, Ui.lpm(-1, -2, 0, 3, 0, 3));
        }
        if (acts.isEmpty()) list.addView(tip("아직 과녁이 없어요. 「+ 과녁 추가」나 도구 막대 ＋로 만들어 보세요."));
        box.addView(list, Ui.cardLp());
    }

    void editPoint(Act a, int idx) {
        LinearLayout b = Ui.vbox(this);
        b.setPadding(Ui.dp(18), Ui.dp(14), Ui.dp(18), Ui.dp(4));
        b.addView(Ui.text(this, (idx + 1) + "번 " + pointName(a), 17, Ui.TEXT, true));
        java.util.List<Runnable> commit = new java.util.ArrayList<>();
        boolean sw = T.SWIPE.equals(a.type), pinch = T.PINCH.equals(a.type);
        if (T.TAP.equals(a.type)) {
            b.addView(Ui.text(this, "동작 종류", 13, Ui.SUB, false), Ui.lpm(-1, -2, 0, 8, 0, 2));
            String[] kinds = {"터치", "두 번", "길게", "뒤로", "홈", "알림창", "앱"};
            final int[] sel = {a.mode};
            LinearLayout r1 = Ui.hbox(this), r2 = Ui.hbox(this);
            TextView[] bs = new TextView[kinds.length];
            for (int i = 0; i < kinds.length; i++) {
                final int k = i;
                bs[i] = Ui.btn(this, kinds[i], a.mode == i ? Ui.ACC : Ui.BG); bs[i].setTextSize(12);
                bs[i].setOnClickListener(v -> { sel[0] = k; for (int j = 0; j < bs.length; j++) Ui.recolor(bs[j], j == k ? Ui.ACC : Ui.BG); });
                (i < 4 ? r1 : r2).addView(bs[i], Ui.weight(1));
            }
            r2.addView(new View(this), Ui.weight(1));
            b.addView(r1); b.addView(r2);
            commit.add(() -> { a.mode = sel[0]; if (a.mode == 2 && a.hold == 0) a.hold = 1000; });
        }
        if (pinch) {
            b.addView(seg(new String[]{"확대 (벌리기)", "축소 (오므리기)"}, a.mode, v -> { a.mode = v; }));
        }
        if (Points.positional(a) || T.TAP.equals(a.type)) {
            Ui.NumBox x = Ui.num(this, a.x, 0, 9999, 1, 130), y = Ui.num(this, a.y, 0, 9999, 1, 130);
            b.addView(Ui.row(this, sw && a.mode == 1 ? "곡선 시작 위치 (통째로 옮겨짐)" : pinch ? "가운데 위치" : "위치", Ui.text(this, "X", 14, Ui.TEXT, true), x, Ui.text(this, "Y", 14, Ui.TEXT, true), y));
            commit.add(() -> {
                int dx = x.get() - a.x, dy = y.get() - a.y;
                if (sw && a.mode == 1) { a.text = Points.shift(a.text, dx, dy); a.x2 += dx; a.y2 += dy; }
                a.x = x.get(); a.y = y.get();
            });
        }
        if (sw && a.mode != 1) {
            Ui.NumBox x2 = Ui.num(this, a.x2, 0, 9999, 1, 130), y2 = Ui.num(this, a.y2, 0, 9999, 1, 130);
            b.addView(Ui.row(this, "끝 위치", Ui.text(this, "X", 14, Ui.TEXT, true), x2, Ui.text(this, "Y", 14, Ui.TEXT, true), y2));
            commit.add(() -> { a.x2 = x2.get(); a.y2 = y2.get(); });
        }
        if (pinch) {
            Ui.NumBox r = Ui.num(this, a.x2, Ui.dp(40), 4000, Ui.dp(10), 170);
            b.addView(Ui.row(this, "손가락 벌리는 거리 px", r));
            commit.add(() -> a.x2 = r.get());
        }
        Ui.NumBox hold = Ui.num(this, a.hold, 0, 59000, 10, 170), wait = Ui.num(this, a.wait, 0, 3600000, 50, 170),
                rnd = Ui.num(this, a.rand, 0, 600000, 10, 170), cnt = Ui.num(this, Math.max(1, a.count), 1, 10000, 1, 170);
        b.addView(Ui.row(this, (sw ? "움직이는 시간" : pinch ? "핀치 시간" : "누르는 시간") + " ms (0 = 기본)", hold));
        b.addView(Ui.row(this, "다음까지 대기 ms (0 = 기본 " + Store.s.clickInterval + ")", wait));
        b.addView(Ui.row(this, "대기 랜덤 추가 ms", rnd));
        b.addView(Ui.row(this, "반복 횟수", cnt));
        commit.add(() -> { a.hold = hold.get(); a.wait = wait.get(); a.rand = rnd.get(); a.count = cnt.get(); });
        if (idx > 0) {
            Switch m = Ui.sw(this, a.multi);
            b.addView(switchRow("앞 과녁과 동시에", "여러 손가락으로 같은 순간에 눌러요 (화면 위치가 있는 과녁끼리만)", m));
            commit.add(() -> a.multi = m.isChecked());
        }
        if (T.TAP.equals(a.type) && a.mode == 6) {
            TextView ap = Ui.btn(this, "📱 " + (a.text == null || a.text.isEmpty() ? "앱 고르기" : a.text + " (바꾸기)"), Ui.PANEL);
            ap.setOnClickListener(v -> chooseAppFor(a, false));
            b.addView(ap, Ui.lpm(-1, -2, 0, 8, 0, 0));
        }
        ScrollView sv = new ScrollView(this); sv.addView(b);
        AlertDialog d = new AlertDialog.Builder(this, Ui.dlg()).setView(sv)
                .setPositiveButton("확인", (x, w) -> { for (Runnable r : commit) r.run(); if (a.mode == 6 && T.TAP.equals(a.type) && (a.pkg == null || a.pkg.isEmpty())) chooseAppFor(a, false); targetsChanged(); })
                .setNegativeButton("취소", null).create();
        d.show();
        d.getWindow().setBackgroundDrawable(Ui.roundStroke(Ui.BG, 16, Ui.LINE));
    }

    // 녹화 중 「앱 실행」 끼워 넣기
    void chooseAppForRecording() {
        final boolean[] picked = {false};
        ActEditor.appDialog(this, "녹화에 넣을 앱", ActEditor.launcherApps(this),
                (pkg, label) -> { picked[0] = true; moveTaskToBack(true); if (Svc.I != null) Svc.I.recAddApp(pkg, label); },
                () -> { moveTaskToBack(true); if (Svc.I != null) Svc.I.recAppCancel(); });
    }

    void chooseAppFor(Act a, boolean back) {
        ActEditor.appDialog(this, "실행할 앱 고르기", ActEditor.launcherApps(this), (pkg, label) -> {
            a.pkg = pkg; a.text = label; a.mode = 6;
            targetsChanged();
            toast("「" + label + "」 실행 과녁으로 정했어요");
            if (back) moveTaskToBack(true);
        }, () -> {
            // 앱을 안 고른 새 앱 과녁은 지우기
            if ((a.pkg == null || a.pkg.isEmpty()) && a.mode == 6) { Store.cur.acts.remove(a); targetsChanged(); }
            if (back) moveTaskToBack(true);
        });
    }

    // ===================== 메인 =====================
    void pageHome(LinearLayout box) {
        if (Svc.I == null) box.addView(permCard(), Ui.cardLp());
        Svc s = Svc.I;
        boolean shown = s != null && s.barShown();
        TextView start = Ui.big(this, shown ? "종료" : "시작", true);
        start.setOnClickListener(v -> {
            if (!need()) return;
            if (Svc.I.barShown()) { Svc.I.closeBar(); }
            else {
                Svc.I.showPanel();
                toast(Store.cur.acts.isEmpty() ? "쓰려는 앱으로 가서 ＋로 누를 곳을 추가하고 ▶를 누르세요" : "쓰려는 앱으로 가서 ▶를 누르세요");
            }
            render();
        });
        box.addView(start, Ui.lpm(-1, -2, 16, 10, 16, 6));
        int taps = 0, swipes = 0;
        for (Act a : Store.cur.acts) if (T.SWIPE.equals(a.type)) swipes++; else taps++;
        String cur = "지금 과녁: 터치 " + taps + " · 스와이프 " + swipes + (Store.cur.name == null || Store.cur.name.isEmpty() ? "" : "  (「" + Store.cur.name + "」)");
        TextView info = Ui.sub(this, cur); info.setGravity(Gravity.CENTER);
        box.addView(info, Ui.lpm(-1, -2, 16, 0, 16, 8));
        String[][] items = {
                {"points", "설정", "터치 빈도 · 시간 · 반복 · 랜덤"},
                {"targets", "과녁 목록 편집", "순서 · 값 · 동시 동작 · 앱 실행"},
                {"saved", "설정값 저장", "과녁 저장 · 불러오기 · 내보내기"},
                {"custom", "사용자 정의", "테마 · 막대 모양 · 과녁 크기"},
                {"list", "고급 매크로", "조건 · 이미지 찾기 · 녹화 · 예약"},
                {"history", "실행 기록", "몇 바퀴 · 걸린 시간 · 멈춘 이유"},
                {"set", "권한 · 앱 정보", "접근성 · 업데이트 · 백업"},
                {"help", "사용법", null},
        };
        for (String[] it : items) {
            LinearLayout b = Ui.vbox(this);
            b.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable g = Ui.round(Ui.BG, 40); g.setStroke(Ui.dp(1.2f), Ui.LINE);
            b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Ui.dark ? 0x40FFFFFF : 0x30000000), g, null));
            b.setPadding(Ui.dp(16), Ui.dp(it[2] == null ? 18 : 12), Ui.dp(16), Ui.dp(it[2] == null ? 18 : 12));
            TextView t = Ui.text(this, it[1], 17, Ui.TEXT, true); t.setGravity(Gravity.CENTER);
            b.addView(t);
            if (it[2] != null) { TextView st = Ui.sub(this, it[2]); st.setGravity(Gravity.CENTER); b.addView(st); }
            b.setClickable(true);
            b.setOnClickListener(v -> go(it[0]));
            box.addView(b, Ui.lpm(-1, -2, 16, 6, 16, 6));
        }
    }

    // ===================== 실행 기록 =====================
    void pageHistory(LinearLayout box) {
        java.util.List<RunRec> all = RunLog.all();
        java.util.Collections.reverse(all);
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.KOREA).format(new java.util.Date());
        int runs = 0, loops = 0, bad = 0; long ms = 0;
        for (RunRec r : all) if (r.at.startsWith(today)) { runs++; loops += r.passes; ms += r.ms; if (r.res >= 2) bad++; }
        LinearLayout c = Ui.card(this, "오늘");
        c.addView(Ui.text(this, runs == 0 ? "오늘은 아직 실행한 기록이 없어요" : "실행 " + runs + "번 · " + loops + "바퀴 · " + RunLog.dur(ms) + (bad > 0 ? " · 멈춤 " + bad + "번" : " · 문제 없음"), 16, Ui.TEXT, true));
        Switch on = Ui.sw(this, Store.s.logRuns);
        on.setOnCheckedChangeListener((v, b) -> { Store.s.logRuns = b; Store.save(); });
        c.addView(switchRow("기록 남기기", "실행할 때마다 몇 바퀴·걸린 시간·멈춘 이유를 남겨요. 조건으로 멈추면 그 순간 화면도요", on));
        TextView clr = Ui.btn(this, "기록 모두 지우기", Ui.LINE);
        clr.setOnClickListener(v -> new AlertDialog.Builder(this, Ui.dlgAlert())
                .setTitle("기록 지우기").setMessage("실행 기록과 멈춘 순간 사진을 모두 지울까요?")
                .setPositiveButton("모두 지우기", (d, w) -> { RunLog.clear(); render(); })
                .setNegativeButton("취소", null).show());
        c.addView(clr, Ui.lpm(-1, -2, 0, 8, 0, 0));
        box.addView(c, Ui.cardLp());

        LinearLayout l = Ui.card(this, "최근 기록");
        if (all.isEmpty()) l.addView(Ui.sub(this, "아직 기록이 없어요. 과녁이나 고급 매크로를 실행하면 여기 쌓여요."));
        int n = 0;
        for (RunRec r : all) {
            if (n++ >= 150) break;
            LinearLayout row = Ui.vbox(this);
            row.setPadding(Ui.dp(4), Ui.dp(8), Ui.dp(4), Ui.dp(8));
            String at = r.at.startsWith(today) ? r.at.substring(11) : r.at.length() >= 16 ? r.at.substring(5, 16) : r.at;
            row.addView(Ui.text(this, at + "   " + (r.kind == 1 ? "◉ " : "") + r.name, 14, Ui.TEXT, true));
            row.addView(Ui.text(this, RunLog.dur(r.ms) + " · " + r.passes + "바퀴 · " + RunLog.resName(r.res) + (r.shot.isEmpty() ? "" : " · 사진 있음"), 12, r.res >= 2 ? Ui.WARN : Ui.SUB, false));
            if (!r.detail.isEmpty()) row.addView(Ui.sub(this, r.detail));
            row.setClickable(true);
            row.setOnClickListener(v -> showRun(r));
            l.addView(row);
            View line = new View(this); line.setBackgroundColor(Ui.LINE);
            l.addView(line, Ui.lp(-1, Math.max(1, Ui.dp(0.6f))));
        }
        box.addView(l, Ui.cardLp());
    }

    void showRun(RunRec r) {
        LinearLayout v = Ui.vbox(this);
        v.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(20), 0);
        String s = (r.kind == 1 ? "과녁 실행" : "고급 매크로") + "\n시작 " + r.at + "\n걸린 시간 " + RunLog.dur(r.ms) + " · " + r.passes + "바퀴" +
                (r.kind == 0 && r.finds + r.misses > 0 ? "\n찾음 " + r.finds + "번 · 못 찾음 " + r.misses + "번" : "") +
                "\n결과: " + RunLog.resName(r.res) + (r.detail.isEmpty() ? "" : "\n" + r.detail);
        v.addView(Ui.text(this, s, 14, Ui.TEXT, false));
        java.io.File f = RunLog.shotFile(r);
        if (f != null && f.exists()) {
            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setAdjustViewBounds(true);
            iv.setImageBitmap(android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath()));
            v.addView(Ui.sub(this, "멈춘 순간 화면"), Ui.lpm(-1, -2, 0, 10, 0, 4));
            v.addView(iv, Ui.lp(-1, Ui.dp(360)));
        }
        ScrollView sv = new ScrollView(this); sv.addView(v);
        new AlertDialog.Builder(this, Ui.dlgAlert()).setTitle(r.name).setView(sv).setPositiveButton("닫기", null).show();
    }

    // ===================== 과녁 설정 =====================
    void pagePoints(LinearLayout box) {
        com.chiro.macropro.Settings st = Store.s;
        LinearLayout c = Ui.card(this, null);
        TextView cps = Ui.sub(this, cps(st));
        c.addView(numRow("터치 빈도", "터치와 터치 사이 간격", st.clickInterval, 1, 600000, 10, "ms", v -> { st.clickInterval = v; cps.setText(cps(st)); }));
        c.addView(cps);
        c.addView(numRow("터치 시간", "한 번 누르고 있는 시간. 너무 짧으면 안 먹는 앱도 있어요", st.clickHold, 1, 10000, 10, "ms", v -> { st.clickHold = v; cps.setText(cps(st)); }));
        c.addView(numRow("스와이프 시간", "300~500ms가 잘 먹어요. 너무 빠르면 짧게 끊길 수 있어요", st.swipeMs, 30, 59000, 50, "ms", v -> st.swipeMs = v));
        Switch keep = Ui.sw(this, st.keepOn);
        keep.setOnCheckedChangeListener((v, b) -> { st.keepOn = b; Store.save(); });
        c.addView(switchRow("실행 중 화면 켜 두기", "매크로가 도는 동안 화면이 안 꺼져요", keep));
        c.addView(tip("과녁마다 다른 값을 쓰려면 화면의 과녁을 " + (st.tapToEdit ? "누르세요." : "길게 누르세요.")), Ui.lpm(-1, -2, 0, 6, 0, 0));
        box.addView(c, Ui.cardLp());

        LinearLayout lp = Ui.card(this, "반복 실행");
        lp.addView(Ui.text(this, "언제 멈출까요?", 15, Ui.TEXT, true));
        lp.addView(seg(new String[]{"멈출 때까지", "횟수", "시간"}, st.stopMode, v -> { st.stopMode = v; if (v == 1 && st.pRepeat <= 0) st.pRepeat = 10; Store.save(); render(); }));
        if (st.stopMode == 1) lp.addView(numRow("반복 횟수", "모든 과녁을 한 바퀴 = 1회", Math.max(1, st.pRepeat), 1, 10000000, 1, "회", v -> st.pRepeat = v));
        if (st.stopMode == 2) {
            lp.addView(numRow("실행 시간 (분)", null, st.stopSec / 60, 0, 1440, 1, "분", v -> st.stopSec = v * 60 + st.stopSec % 60));
            lp.addView(numRow("실행 시간 (초)", null, st.stopSec % 60, 0, 59, 5, "초", v -> st.stopSec = (st.stopSec / 60) * 60 + v));
        }
        lp.addView(numRow("한 바퀴 끝나고 쉬기", "다음 바퀴를 시작하기 전 대기", st.loopDelay, 0, 3600000, 100, "ms", v -> st.loopDelay = v));
        lp.addView(numRow("시작 전 카운트다운", "▶를 누르고 이만큼 뒤에 시작해요", st.startDelay, 0, 600, 1, "초", v -> st.startDelay = v));
        lp.addView(numRow("시작 번호", "첫 바퀴만 이 번호 과녁부터 시작해요", Math.max(1, st.startAt), 1, 999, 1, "번", v -> st.startAt = v));
        Switch call = Ui.sw(this, st.stopOnCall);
        call.setOnCheckedChangeListener((v, b) -> { st.stopOnCall = b; Store.save(); });
        lp.addView(switchRow("전화 오면 멈추기", "전화가 오거나 통화 중이면 자동으로 멈춰요", call));
        box.addView(lp, Ui.cardLp());

        LinearLayout an = Ui.card(this, "매크로 탐지 피하기");
        an.addView(numRow("좌표 랜덤 거리", "누를 때마다 위치를 ± 이만큼 흔들어요", st.clickJitter, 0, 300, 1, "px", v -> st.clickJitter = v));
        an.addView(numRow("대기 랜덤 추가", "간격에 0 ~ 이 값을 매번 더해요", st.clickRand, 0, 600000, 10, "ms", v -> st.clickRand = v));
        an.addView(numRow("누름 시간 랜덤 추가", "누르는 시간에 0 ~ 이 값을 매번 더해요", st.holdRand, 0, 10000, 10, "ms", v -> st.holdRand = v));
        box.addView(an, Ui.cardLp());

        LinearLayout q = Ui.card(this, "빠른 설정");
        String[] names = {"초당 1회", "초당 10회", "초당 20회", "초당 30회", "초당 50회", "2초마다 1회", "5초마다 1회"};
        int[] per = {1000, 100, 50, 33, 20, 2000, 5000};
        LinearLayout row = null;
        for (int i = 0; i < names.length; i++) {
            if (i % 2 == 0) { row = Ui.hbox(this); q.addView(row); }
            final int ms = per[i];
            TextView b = Ui.btn(this, names[i], Ui.PANEL);
            b.setOnClickListener(v -> {
                st.clickHold = ms <= 50 ? 10 : 30;
                st.clickInterval = Math.max(1, ms - st.clickHold - 10);
                Store.save(); render(); toast("적용했어요");
            });
            row.addView(b, Ui.weight(1));
        }
        if (names.length % 2 == 1) row.addView(new View(this), Ui.weight(1));
        q.addView(tip("폰마다 실제 속도는 조금 달라요. 초당 30회 이상은 앱에 따라 안 될 수 있어요."), Ui.lpm(-1, -2, 0, 6, 0, 0));
        box.addView(q, Ui.cardLp());
    }

    View numRow(String title, String sub, int v, int min, int max, int step, String unit, Consumer<Integer> set) {
        LinearLayout r = Ui.vbox(this);
        r.setPadding(0, Ui.dp(6), 0, Ui.dp(6));
        r.addView(Ui.text(this, title, 15, Ui.TEXT, true));
        if (sub != null) r.addView(Ui.sub(this, sub));
        LinearLayout h2 = Ui.hbox(this);
        Ui.NumBox n = new Ui.NumBox(this, v, min, max, step);
        n.onChange = () -> { set.accept(n.value); Store.save(); };
        h2.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
        TextView u = Ui.text(this, unit, 13, Ui.SUB, true);
        u.setPadding(Ui.dp(10), 0, Ui.dp(4), 0);
        h2.addView(u);
        r.addView(h2, Ui.lpm(-1, -2, 0, 6, 0, 0));
        return r;
    }

    String cps(com.chiro.macropro.Settings st) {
        double per = 1000.0 / Math.max(1, st.clickInterval + st.clickHold + 10);
        return per >= 1 ? "≈ 1초에 " + Math.round(per * 10) / 10.0 + "번" : "≈ " + Math.round(10 / per) / 10.0 + "초마다 1번";
    }

    // ===================== 설정값 저장 =====================
    void pageSaved(LinearLayout box) {
        LinearLayout top = Ui.hbox(this);
        TextView imp = Ui.btn(this, "📂 가져오기", Ui.PANEL), exp = Ui.btn(this, "💾 전체 내보내기", Ui.PANEL);
        imp.setOnClickListener(v -> importFile());
        exp.setOnClickListener(v -> exportFile(Store.sets, "과녁설정_" + stamp() + ".json", "sets"));
        top.addView(imp, Ui.weight(1)); top.addView(exp, Ui.weight(1));
        box.addView(top, Ui.lpm(-1, -2, 13, 4, 13, 4));
        boolean loaded = Store.cur.name != null && !Store.cur.name.isEmpty() && Store.findSet(Store.cur.name) != null;
        TextView saveCur = Ui.big(this, loaded ? "현재 좌표 「" + Store.cur.name + "」에 저장" : "현재 좌표 저장하기", true);
        saveCur.setTextSize(16);
        saveCur.setOnClickListener(v -> {
            if (Store.cur.acts.isEmpty()) { toast("저장할 과녁이 없어요. 도구 막대 ＋로 먼저 추가하세요"); return; }
            if (Store.cur.name != null && Store.findSet(Store.cur.name) != null) { saveInto(Store.findSet(Store.cur.name)); }
            else askName("설정 " + (Store.sets.size() + 1), n -> { Macro m = new Macro(); m.name = n; Store.sets.add(m); saveInto(m); });
        });
        box.addView(saveCur, Ui.lpm(-1, -2, 16, 6, 16, 4));
        TextView saveNew = Ui.big(this, "새 설정값으로 저장", false);
        saveNew.setTextSize(16);
        saveNew.setOnClickListener(v -> {
            if (Store.cur.acts.isEmpty()) { toast("저장할 과녁이 없어요"); return; }
            askName("설정 " + (Store.sets.size() + 1), n -> { Macro m = new Macro(); m.name = n; Store.sets.add(m); saveInto(m); });
        });
        box.addView(saveNew, Ui.lpm(-1, -2, 16, 4, 16, 8));
        LinearLayout hd = Ui.hbox(this);
        hd.addView(Ui.text(this, "저장된 설정", 15, Ui.SUB, true), new LinearLayout.LayoutParams(0, -2, 1));
        hd.addView(Ui.text(this, Store.sets.size() + "개", 14, Ui.SUB, false));
        box.addView(hd, Ui.lpm(-1, -2, 18, 6, 18, 2));
        for (Macro m : new java.util.ArrayList<>(Store.sets)) {
            LinearLayout c = Ui.card(this, null);
            boolean isCur = m.name.equals(Store.cur.name);
            c.setBackground(Ui.roundStroke(Ui.BG, 14, isCur ? Ui.TEXT : Ui.LINE));
            LinearLayout r = Ui.hbox(this);
            LinearLayout tx = Ui.vbox(this);
            tx.addView(Ui.text(this, m.name, 17, Ui.TEXT, true));
            int t = 0, sw = 0; for (Act a : m.acts) if (T.SWIPE.equals(a.type)) sw++; else t++;
            tx.addView(Ui.sub(this, "터치 " + t + " · 스와이프 " + sw + (isCur ? " · 지금 사용 중" : "")));
            r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
            TextView load = Ui.btn(this, "불러오기", isCur ? Ui.PANEL : Ui.ACC);
            TextView del = Ui.btn(this, "🗑", Ui.PANEL), ex = Ui.btn(this, "⬇", Ui.PANEL);
            load.setOnClickListener(v -> {
                Macro c2 = m.copy(); Store.cur = c2; Store.save();
                if (Svc.I != null) { if (!Svc.I.barShown()) Svc.I.showPanel(); else Svc.I.reloadTargets(); }
                toast("「" + m.name + "」을 불러왔어요"); render();
            });
            del.setOnClickListener(v -> confirm("「" + m.name + "」을 지울까요?", () -> { Store.sets.remove(m); Store.save(); render(); }));
            ex.setOnClickListener(v -> exportFile(java.util.Collections.singletonList(m), safeName(m.name) + ".json", "sets"));
            r.addView(load, Ui.lpm(-2, -2, 4, 0, 4, 0));
            r.addView(del, Ui.lpm(Ui.dp(44), -2, 0, 0, 4, 0));
            r.addView(ex, Ui.lpm(Ui.dp(44), -2, 0, 0, 0, 0));
            c.addView(r);
            c.setOnLongClickListener(v -> {
                int i = Store.sets.indexOf(m);
                new AlertDialog.Builder(this, Ui.dlgAlert()).setTitle(m.name)
                        .setItems(new String[]{"이름 바꾸기", "복제", "위로", "아래로", "맨 위로"}, (d, w) -> {
                            if (w == 0) { askName(m.name, n -> { if (m.name.equals(Store.cur.name)) Store.cur.name = n; m.name = n; Store.save(); render(); }); return; }
                            if (w == 1) { Macro c2 = m.copy(); c2.name = uniqueSet(m.name + " 복사"); Store.sets.add(i + 1, c2); }
                            if (w == 2 && i > 0) Store.sets.add(i - 1, Store.sets.remove(i));
                            if (w == 3 && i < Store.sets.size() - 1) Store.sets.add(i + 1, Store.sets.remove(i));
                            if (w == 4) Store.sets.add(0, Store.sets.remove(i));
                            Store.save(); render();
                        }).setNegativeButton("취소", null).show();
                return true;
            });
            box.addView(c, Ui.cardLp());
        }
        if (Store.sets.isEmpty()) { TextView e = tip("아직 저장된 설정이 없어요. 과녁을 놓은 뒤 「현재 좌표 저장하기」를 누르세요."); e.setGravity(Gravity.CENTER); box.addView(e, Ui.lpm(-1, -2, 20, 16, 20, 4)); }
        else box.addView(tip("카드를 길게 누르면 이름 바꾸기 · 복제 · 순서 바꾸기"), Ui.lpm(-1, -2, 18, 4, 18, 4));
    }

    void saveInto(Macro m) {
        m.acts = new java.util.ArrayList<>();
        for (Act a : Store.cur.acts) m.acts.add(a.copy());
        Store.cur.name = m.name;
        Store.save(); render();
        toast("「" + m.name + "」에 저장했어요");
    }

    void askName(String def, Consumer<String> ok) {
        EditText e = Ui.edit(this, def, "이름");
        e.selectAll();
        LinearLayout b = Ui.vbox(this); b.setPadding(Ui.dp(20), Ui.dp(10), Ui.dp(20), 0); b.addView(e);
        AlertDialog d = new AlertDialog.Builder(this, Ui.dlgAlert()).setTitle("이름").setView(b)
                .setPositiveButton("확인", (x, w) -> {
                    String n = e.getText().toString().trim();
                    if (n.isEmpty()) return;
                    if (Store.findSet(n) != null && !n.equals(def)) { toast("같은 이름이 있어요"); return; }
                    ok.accept(n);
                }).setNegativeButton("취소", null).create();
        d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
    }

    // ===================== 사용자 정의 =====================
    void pageCustom(LinearLayout box) {
        com.chiro.macropro.Settings st = Store.s;
        LinearLayout th = Ui.card(this, "화면 테마");
        th.addView(seg(new String[]{"시스템 따라가기", "밝게", "어둡게"}, st.theme, v -> { st.theme = v; Store.save(); retheme(); }));
        th.addView(tip("검정·흰색 두 가지로만 표시돼요. 시스템 따라가기는 폰의 다크 모드를 따라가요."), Ui.lpm(-1, -2, 0, 6, 0, 0));
        box.addView(th, Ui.cardLp());

        if (st.barLayout >= 2) { st.barLevel = 2; st.barLayout -= 2; Store.save(); }
        LinearLayout lay = Ui.card(this, "도구 막대 방향");
        String[] ln = {"세로", "가로"};
        LinearLayout r1 = Ui.hbox(this);
        for (int i = 0; i < 2; i++) {
            final int k = i;
            View pv = barPreview(i, 0, st.barLook, ln[i], st.barLayout == i);
            pv.setOnClickListener(v -> { st.barLayout = k; Store.save(); if (Svc.I != null) Svc.I.restyle(); render(); });
            r1.addView(pv, Ui.weight(1));
        }
        lay.addView(r1);
        box.addView(lay, Ui.cardLp());

        LinearLayout lv = Ui.card(this, "접기 단계");
        lv.addView(tip("막대의 ⌄(가로는 ‹)를 누를 때마다 한 단계씩 접혀요: 전체 → 주요 기능 → 시작만. ▶를 길게 누르면 다시 전체로 펼쳐져요."));
        LinearLayout r2 = Ui.hbox(this);
        String[] lvn = {"전체", "주요 기능", "시작만"};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            View pv = barPreview(st.barLayout, i, st.barLook, lvn[i], st.barLevel == i);
            pv.setOnClickListener(v -> { st.barLevel = k; Store.save(); if (Svc.I != null) Svc.I.restyle(); render(); });
            r2.addView(pv, Ui.weight(1));
        }
        lv.addView(r2);
        lv.addView(tip("고른 단계로 막대가 열려요."), Ui.lpm(-1, -2, 0, 6, 0, 0));
        box.addView(lv, Ui.cardLp());

        LinearLayout look = Ui.card(this, "도구 막대 스타일");
        LinearLayout r3 = Ui.hbox(this);
        String[] lk = {"테두리", "반투명"};
        for (int i = 0; i < 2; i++) {
            final int k = i;
            View pv = barPreview(st.barLayout, 1, i, lk[i], st.barLook == i);
            pv.setOnClickListener(v -> { st.barLook = k; Store.save(); if (Svc.I != null) Svc.I.restyle(); render(); });
            r3.addView(pv, Ui.weight(1));
        }
        look.addView(r3);
        box.addView(look, Ui.cardLp());

        LinearLayout sz = Ui.card(this, "크기");
        sz.addView(Ui.text(this, "막대 버튼 크기", 14, Ui.TEXT, true));
        sz.addView(seg(new String[]{"작게", "보통", "크게"}, st.barSize, v -> { st.barSize = v; Store.save(); if (Svc.I != null) Svc.I.restyle(); render(); }));
        sz.addView(Ui.text(this, "과녁 크기", 14, Ui.TEXT, true), Ui.lpm(-1, -2, 0, 12, 0, 0));
        LinearLayout tr = Ui.hbox(this);
        for (int i = 0; i < 3; i++) tr.addView(new TargetPreview(this, i, i + 1), Ui.lpm(0, Ui.dp(64), 1, 2, 2, 2));
        sz.addView(tr);
        sz.addView(seg(new String[]{"작게", "보통", "크게"}, st.targetSize, v -> { st.targetSize = v; Store.save(); if (Svc.I != null) Svc.I.restyle(); render(); }));
        sz.addView(numRow("과녁 불투명도", null, st.targetAlpha, 15, 100, 5, "%", v -> { st.targetAlpha = v; if (Svc.I != null) Svc.I.applyTargetVisibility(); }));
        sz.addView(numRow("막대 불투명도", null, st.barAlpha, 20, 100, 5, "%", v -> { st.barAlpha = v; if (Svc.I != null && Svc.I.panel != null) Svc.I.panel.setAlpha(v / 100f); }));
        box.addView(sz, Ui.cardLp());

        LinearLayout bi = Ui.card(this, "막대에 보일 버튼");
        bi.addView(tip("▶ 와 ✕ 는 항상 보여요."));
        java.util.Set<String> want = new java.util.LinkedHashSet<>(java.util.Arrays.asList((st.barItems == null ? "" : st.barItems).split(",")));
        for (int i = 0; i < Svc.BAR_ALL.length; i++) {
            final String id = Svc.BAR_ALL[i];
            Switch b = Ui.sw(this, want.contains(id));
            b.setOnCheckedChangeListener((v, on) -> {
                java.util.Set<String> w2 = new java.util.LinkedHashSet<>(java.util.Arrays.asList((st.barItems == null ? "" : st.barItems).split(",")));
                if (on) w2.add(id); else w2.remove(id);
                StringBuilder sb = new StringBuilder();
                for (String k : Svc.BAR_ALL) if (w2.contains(k)) { if (sb.length() > 0) sb.append(','); sb.append(k); }
                st.barItems = sb.toString(); Store.save();
                if (Svc.I != null) Svc.I.restyle();
            });
            LinearLayout r = Ui.hbox(this);
            r.addView(Ui.text(this, Svc.BAR_NAMES[i], 14, Ui.TEXT, false), new LinearLayout.LayoutParams(0, -2, 1));
            r.addView(b);
            r.setPadding(0, Ui.dp(4), 0, Ui.dp(4));
            bi.addView(r);
        }
        Switch tm = Ui.sw(this, st.showTimer);
        tm.setOnCheckedChangeListener((v, b) -> { st.showTimer = b; Store.save(); });
        bi.addView(switchRow("실행 중 시간 표시", "실행 표시줄에 경과 시간을 보여요", tm));
        Switch ex = Ui.sw(this, st.extraStart);
        ex.setOnCheckedChangeListener((v, b) -> { st.extraStart = b; Store.save(); if (Svc.I != null) Svc.I.showExtra(); });
        bi.addView(switchRow("따로 떠 있는 시작 버튼", "막대와 떨어진 곳에 ▶ 버튼을 하나 더 띄워요 (끌어서 옮기기)", ex));
        box.addView(bi, Ui.cardLp());

        LinearLayout etc = Ui.card(this, "다루는 방법");
        etc.addView(Ui.text(this, "과녁 설정 여는 방법", 14, Ui.TEXT, true));
        etc.addView(seg(new String[]{"길게 누르기", "한 번 누르기"}, st.tapToEdit ? 1 : 0, v -> { st.tapToEdit = v == 1; Store.save(); render(); }));
        Switch snap = Ui.sw(this, st.snapEdge);
        snap.setOnCheckedChangeListener((v, b) -> { st.snapEdge = b; Store.save(); });
        etc.addView(switchRow("화면 가장자리에 붙이기", "막대를 옮기고 놓으면 가까운 쪽 끝에 붙어요", snap));
        box.addView(etc, Ui.cardLp());
    }

    View seg(String[] items, int sel, Consumer<Integer> on) {
        LinearLayout r = Ui.hbox(this);
        r.setPadding(0, Ui.dp(4), 0, Ui.dp(4));
        for (int i = 0; i < items.length; i++) {
            final int k = i;
            TextView b = Ui.btn(this, items[i], i == sel ? Ui.ACC : Ui.BG);
            b.setTextSize(13);
            b.setOnClickListener(v -> { if (k != sel) on.accept(k); });
            r.addView(b, Ui.weight(1));
        }
        return r;
    }

    // 막대 미리보기 (방향, 단계, 스타일)
    View barPreview(int layout, int lvl, int lookStyle, String label, boolean selected) {
        LinearLayout outer = Ui.vbox(this);
        outer.setGravity(Gravity.CENTER);
        outer.setPadding(Ui.dp(6), Ui.dp(10), Ui.dp(6), Ui.dp(8));
        outer.setBackground(Ui.roundStroke(selected ? Ui.PANEL2 : Ui.BG, 12, selected ? Ui.TEXT : Ui.LINE));
        boolean vertical = layout % 2 == 0;
        String[] ks = lvl == 2 ? new String[]{"play"} : lvl == 1 ? new String[]{"play", "plus", "eye", vertical ? "down" : "left", "close"}
                : new String[]{"play", "plus", "swipe", "minus", "rec", "gear", "eye", vertical ? "down" : "left", "close"};
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(Ui.dp(5));
        if (lookStyle == 0) { g.setColor(Ui.BG); g.setStroke(Ui.dp(1.2f), Ui.TEXT); } else g.setColor(Ui.dark ? 0x55FFFFFF : 0x22000000);
        bar.setBackground(g);
        bar.setPadding(Ui.dp(2), Ui.dp(2), Ui.dp(2), Ui.dp(2));
        int sz = Ui.dp(vertical && lvl == 0 ? 14 : 18);
        if (!vertical && lvl == 0) sz = Ui.dp(13);
        for (String k : ks) {
            Svc.Ico ic = new Svc.Ico(this, k, lookStyle == 0);
            ic.setClickable(false);
            bar.addView(ic, Ui.lp(sz, sz));
        }
        FrameLayout holder = new FrameLayout(this);
        holder.addView(bar, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        outer.addView(holder, Ui.lp(-1, Ui.dp(vertical ? 136 : 60)));
        TextView t = Ui.text(this, (selected ? "✔ " : "") + label, 13, Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        outer.addView(t, Ui.lpm(-1, -2, 0, 6, 0, 0));
        outer.setClickable(true);
        outer.setLayoutParams(Ui.weight(1));
        return outer;
    }

    // 과녁 크기 미리보기
    static class TargetPreview extends View {
        final int size, idx;
        final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        TargetPreview(android.content.Context c, int size, int idx) { super(c); this.size = size; this.idx = idx; }
        @Override protected void onDraw(android.graphics.Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Ui.dp(size == 0 ? 22 : size == 2 ? 40 : 30) / 2f, t = Ui.dp(7);
            p.setStyle(android.graphics.Paint.Style.STROKE); p.setColor(Ui.TEXT); p.setStrokeWidth(Ui.dp(1.5f));
            c.drawCircle(cx, cy, r, p);
            c.drawLine(cx, cy - r - t, cx, cy - r + Ui.dp(3), p); c.drawLine(cx, cy + r - Ui.dp(3), cx, cy + r + t, p);
            c.drawLine(cx - r - t, cy, cx - r + Ui.dp(3), cy, p); c.drawLine(cx + r - Ui.dp(3), cy, cx + r + t, cy, p);
            p.setStyle(android.graphics.Paint.Style.FILL); p.setTextSize(r * 1.2f); p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            String s = String.valueOf(idx); float tw = p.measureText(s);
            c.drawText(s, cx - tw / 2, cy + p.getTextSize() * 0.36f, p);
        }
    }

    // ===================== 설정 =====================
    void pageSet(LinearLayout box) {
        if (Svc.I == null) box.addView(permCard(), Ui.cardLp());
        else {
            LinearLayout ok = Ui.card(this, "권한");
            ok.addView(Ui.text(this, "✔ 접근성 권한이 켜져 있어요", 15, Ui.GOOD, true));
            TextView a = Ui.btn(this, "접근성 설정 열기", Ui.LINE);
            a.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
            ok.addView(a, Ui.lpm(-1, -2, 0, 8, 0, 0));
            box.addView(ok, Ui.cardLp());
        }
        LinearLayout bat = Ui.card(this, "배터리 최적화");
        boolean ign = false;
        try { ign = ((android.os.PowerManager) getSystemService(POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName()); } catch (Exception ignored) { }
        bat.addView(Ui.text(this, ign ? "✔ 배터리 최적화에서 빠져 있어요" : "배터리 최적화가 켜져 있어요", 15, Ui.TEXT, true));
        bat.addView(tip("오래 돌리다가 매크로가 저절로 꺼지면 꺼 주세요. (삼성: 설정 → 배터리 → 백그라운드 사용 제한에서도 「사용 안 하는 앱」에서 빼기)"));
        if (!ign) {
            TextView bb = Ui.btn(this, "배터리 최적화 끄기", Ui.ACC);
            bb.setOnClickListener(v -> {
                try { startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); }
                catch (Exception e) { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            });
            bat.addView(bb, Ui.lpm(-1, -2, 0, 8, 0, 0));
        }
        box.addView(bat, Ui.cardLp());

        com.chiro.macropro.Settings st = Store.s;
        LinearLayout c = Ui.card(this, "기본 설정");
        Switch panel = Ui.sw(this, st.panel);
        panel.setOnCheckedChangeListener((v, b) -> { st.panel = b; Store.save(); if (Svc.I != null) { if (b) Svc.I.showPanel(); else Svc.I.hidePanel(); } });
        c.addView(switchRow("도구 막대 보이기", "메인 화면의 「시작」과 같아요", panel));
        Switch keep = Ui.sw(this, st.keepOn);
        keep.setOnCheckedChangeListener((v, b) -> { st.keepOn = b; Store.save(); });
        c.addView(switchRow("실행 중 화면 켜 두기", "매크로·과녁·녹화 중에는 화면이 안 꺼져요 (도구 막대를 숨겨도)", keep));
        Spinner ne = Ui.spinner(this, new String[]{"끔", "조건·문제로 멈출 때", "끝날 때도 알림"}, Math.max(0, Math.min(2, st.notifyEnd)));
        ne.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { if (pos != st.notifyEnd) { st.notifyEnd = pos; Store.save(); if (pos > 0) askNotif(true); } }
            public void onNothingSelected(AdapterView<?> p) { }
        });
        c.addView(Ui.row(this, "멈추면 알림 (진동 + 알림, 누르면 실행 기록)", ne), Ui.lpm(-1, -2, 0, 6, 0, 6));
        Switch watch = Ui.sw(this, st.watch);
        watch.setOnCheckedChangeListener((v, b) -> { st.watch = b; Store.save(); });
        c.addView(switchRow("자동 시작 감시", "예약 시각·색·그림 조건으로 매크로를 저절로 시작", watch));
        Ui.NumBox rm = Ui.num(this, st.recMin, 0, 2000, 5, 160);
        rm.onChange = () -> { st.recMin = rm.value; Store.save(); };
        c.addView(Ui.row(this, "녹화: 이보다 짧은 대기는 생략 (ms)", rm));
        box.addView(c, Ui.cardLp());

        LinearLayout f = Ui.card(this, "내보내기 · 불러오기");
        f.addView(tip("파일에는 이미지 찾기용 그림까지 같이 들어가요. 카톡으로 보낸 파일을 누르면 이 앱으로 바로 불러올 수 있어요."));
        LinearLayout r = Ui.hbox(this);
        TextView ex = Ui.btn(this, "💾 전체 파일로 내보내기", Ui.ACC);
        ex.setOnClickListener(v -> exportFile(Store.macros, "매크로백업_" + stamp() + ".json"));
        TextView im = Ui.btn(this, "📂 파일에서 불러오기", Ui.LINE);
        im.setOnClickListener(v -> importFile());
        r.addView(ex, Ui.weight(1)); r.addView(im, Ui.weight(1));
        f.addView(r, Ui.lpm(-1, -2, 0, 8, 0, 0));
        LinearLayout r2 = Ui.hbox(this);
        TextView cx = Ui.btn(this, "📋 글로 복사", Ui.LINE);
        cx.setOnClickListener(v -> { copyText("매크로 백업", Backup.build(Store.macros, false, "macros")); toast(Store.macros.size() + "개 매크로를 글로 복사했어요 (그림은 빠져요)"); });
        TextView ci = Ui.btn(this, "📋 복사한 글에서 불러오기", Ui.LINE);
        ci.setOnClickListener(v -> importClip());
        r2.addView(cx, Ui.weight(1)); r2.addView(ci, Ui.weight(1.4f));
        f.addView(r2, Ui.lpm(-1, -2, 0, 4, 0, 0));
        box.addView(f, Ui.cardLp());

        LinearLayout up = Ui.card(this, "앱 업데이트");
        up.addView(Ui.text(this, "지금 버전: " + Updater.current(this), 15, Ui.TEXT, true));
        Switch au = Ui.sw(this, st.autoUpdate);
        au.setOnCheckedChangeListener((v, b) -> { st.autoUpdate = b; Store.save(); });
        up.addView(switchRow("자동으로 확인", "앱을 열 때 하루 두 번까지 새 버전을 확인해요", au));
        TextView chk = Ui.btn(this, "🔄 지금 업데이트 확인", Ui.ACC);
        chk.setOnClickListener(v -> Updater.check(this, true));
        up.addView(chk, Ui.lpm(-1, -2, 0, 4, 0, 0));
        up.addView(tip("처음 업데이트할 때 한 번 「이 출처 허용」을 켜 달라고 물어봐요. 매크로와 권한 설정은 그대로 남아요."), Ui.lpm(-1, -2, 0, 6, 0, 0));
        box.addView(up, Ui.cardLp());
    }

    View switchRow(String t, String sub, Switch s) {
        LinearLayout r = Ui.hbox(this);
        LinearLayout tx = Ui.vbox(this);
        tx.addView(Ui.text(this, t, 15, Ui.TEXT, true));
        tx.addView(Ui.sub(this, sub));
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(s);
        r.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
        return r;
    }

    // ===================== 도움말 =====================
    void pageHelp(LinearLayout box) {
        String[][] sec = {
                {"빠르게 시작하기", "1. [권한 · 앱 정보]에서 접근성 권한을 켜요 (처음 한 번).\n2. 메인의 「시작」을 누르면 도구 막대가 떠요.\n3. 쓰려는 앱으로 가서 ＋로 과녁을 만들고 끌어서 누를 곳에 놓아요.\n4. ▶를 누르면 번호 순서대로 눌러요. ■로 멈춰요."},
                {"도구 막대", "▶ 시작 / ■ 정지\n◉ 과녁 추가 (길게 누르면 종류 고르기)\n손 모양 스와이프 · 곡선 · 핀치 추가\n－ 마지막 과녁 지우기\n캠코더 녹화해서 과녁 만들기\n저장 · 불러오기, 과녁 목록, 설정, 숨기기\n⌄ 한 단계 접기 (전체 → 주요 → 시작만), ▶ 길게 누르면 다시 펼침\n✕ 닫기\n어느 버튼이든 끌면 막대가 움직이고, 화면 밖으로는 안 나가요."},
                {"녹화", "막대의 캠코더를 누르면 녹화가 시작돼요. 화면 테두리가 빨갛게 되고, 평소처럼 조작하면 기록되면서 앱에도 그대로 전달돼요. 두 손가락 이상(핀치 등)도 기록돼요.\n녹화 도구: 홈 · 뒤로 · 알림창 · 앱 실행 끼워 넣기, 표시 켜기/끄기, 되돌리기(길게: 전부 지우기), 일시정지\n끝낼 때는 「완료」를 누르면 과녁으로 바뀌어요."},
                {"그림 자르기 (고급 매크로)", "「화면에서 자르기」를 누르면 위쪽에 「이 화면 찍기」 버튼이 떠요. 찍고 싶은 화면을 띄운 다음 누르세요. 찍힌 화면에서 모서리를 끌어 크기, 가운데를 끌어 위치를 맞추면 돼요. 끄는 동안 돋보기가 보여요."},
                {"과녁", "끌어서 위치를 옮겨요. 길게 누르면(사용자 정의에서 한 번 누르기로 바꿀 수 있어요) 그 과녁만 동작 종류(터치·두 번·길게·뒤로·홈·알림창), 누르는 시간, 대기, 랜덤, 반복 횟수를 따로 정하거나 지우고 순서를 바꿀 수 있어요. 점선 동그라미는 스와이프 끝, 네모는 뒤로·홈·알림창이에요."},
                {"실행 중", "▶를 누르면 막대가 실행 표시줄로 바뀌어요. ⏸ 일시정지 · ■ 정지, 몇 번째 과녁인지, 몇 바퀴째인지, 경과 시간이 보여요. 전화가 오면 자동으로 멈춰요."},
                {"새 과녁 종류", "＋를 길게 누르면 종류를 골라요: 터치 · 두 번 · 길게 · 스와이프 · 곡선 그리기 · 핀치 확대/축소 · 뒤로 · 홈 · 알림창 · 앱 실행.\n곡선: 손가락으로 길을 그리면 그대로 따라가요.\n동시 동작: 과녁 설정에서 「앞 과녁과 동시에」를 켜면 여러 손가락으로 한 번에 눌러요.\n● 녹화: 막대의 ●를 누르고 평소처럼 하면, 끝낼 때 과녁으로 바뀌어요."},
                {"설정 · 설정값 저장", "[설정]: 터치 빈도, 터치 시간, 반복 횟수, 랜덤 거리, 스와이프 시간 + 빠른 설정\n[설정값 저장]: 과녁 배치를 이름 붙여 저장 · 불러오기 · 파일로 내보내기 · 가져오기"},
                {"고급 매크로", "색 찾기 · 이미지 찾기 · 조건 분기 · 반복 · 녹화 · 예약 시작 · 앱 실행 · 글자 입력이 필요할 때 써요. 목록의 ▶로 실행하고, 도구 막대의 ■로 멈춰요."},
                {"횟수 조건", "색·이미지 찾기의 「찾은 횟수」 「못 찾은 횟수」로 10번째 찾으면 멈추기, 3번 연속 못 찾으면 처음으로 같은 걸 만들어요."},
                {"실행 기록", "메인의 「실행 기록」에서 언제 몇 바퀴 돌았는지, 걸린 시간, 왜 멈췄는지 봐요. 조건 때문에 멈추면 그 순간 화면도 남아요."},
                {"그림 찾기 시험", "그림 찾기 줄을 열고 「🔍 지금 화면에서 찾기 시험」을 누르면, 띄운 화면에서 몇 % 맞는지와 찾은 자리를 보여 줘요. 못 찾으면 몇 %로 낮추면 되는지도 알려 줘요."},
                {"글자 찾기", "동작 추가에서 「글자 찾기」를 고르고 「보상 받기」처럼 화면에 보이는 글자를 적으면, 그 글자를 찾아 눌러요. 「지금 화면에서 읽어보기」로 어떻게 읽히는지 먼저 확인하세요. 글자는 폰 안에서 읽고, 화면은 밖으로 보내지 않아요."},
                {"그림 여러 장", "그림 찾기 한 줄에 그림을 여러 장 넣으면 그중 하나라도 보일 때 찾은 걸로 해요. 앞 그림부터 찾아요."},
                {"멈추면 알림", "[설정]의 「멈추면 알림」을 켜 두면 매크로가 조건이나 문제로 멈출 때 진동과 알림으로 알려 줘요. 알림을 누르면 실행 기록이 열려요."},
                {"알아 두기", "· 온라인 게임은 자동 터치를 감지해서 계정을 정지할 수 있어요. 혼자 하는 게임이나 반복 작업에 쓰세요.\n· 화면을 돌리면 좌표가 달라져요.\n· 접근성 권한이 풀리면 [권한 · 앱 정보]에서 다시 켜 주세요."},
        };
        for (String[] s : sec) {
            LinearLayout c = Ui.card(this, s[0]);
            TextView t = Ui.text(this, s[1], 14, Ui.TEXT, false);
            t.setLineSpacing(Ui.dp(3), 1f);
            c.addView(t);
            box.addView(c, Ui.cardLp());
        }
    }
}
