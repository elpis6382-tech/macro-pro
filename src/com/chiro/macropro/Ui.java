package com.chiro.macropro;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

final class Ui {
    // 흑백 테마 (밝게/어둡게)
    static int BG, PANEL, PANEL2, LINE, TEXT, SUB, ACC, ACCD, GOOD, BAD, WARN, INFO, ON_ACC;
    static boolean dark = true;
    static { setDark(true); }

    static void setDark(boolean d) {
        dark = d;
        if (d) {
            BG = 0xFF000000; PANEL = 0xFF121212; PANEL2 = 0xFF1E1E1E; LINE = 0xFF3A3A3A; TEXT = 0xFFFFFFFF; SUB = 0xFF9E9E9E;
            ACC = 0xFFFFFFFF; ON_ACC = 0xFF000000; ACCD = 0xFF2C2C2C;
        } else {
            BG = 0xFFFFFFFF; PANEL = 0xFFF4F4F4; PANEL2 = 0xFFE9E9E9; LINE = 0xFFBDBDBD; TEXT = 0xFF000000; SUB = 0xFF6B6B6B;
            ACC = 0xFF000000; ON_ACC = 0xFFFFFFFF; ACCD = 0xFFDADADA;
        }
        GOOD = ACC; BAD = ACC; WARN = SUB; INFO = TEXT;
    }

    // 0 시스템 따라가기, 1 밝게, 2 어둡게
    static void theme(Context c) {
        int t = Store.s.theme;
        boolean d = t == 2 || (t == 0 && (c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES);
        setDark(d);
    }

    static int dlg() { return dark ? android.R.style.Theme_Material_Dialog_NoActionBar : android.R.style.Theme_Material_Light_Dialog_NoActionBar; }
    static int dlgAlert() { return dark ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert; }

    // 배경색에 맞춰 글자색
    static int onColor(int bg) {
        int r = (bg >> 16) & 255, g = (bg >> 8) & 255, b = bg & 255;
        return (r * 299 + g * 587 + b * 114) / 1000 > 140 ? 0xFF000000 : 0xFFFFFFFF;
    }

    static float D = 3;

    static void init(Context c) { D = c.getResources().getDisplayMetrics().density; }
    static int dp(float v) { return Math.round(v * D); }

    static GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(r));
        return g;
    }
    static GradientDrawable roundStroke(int color, float r, int stroke) {
        GradientDrawable g = round(color, r);
        g.setStroke(dp(1.2f), stroke);
        return g;
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    // 글자가 다 보이는 너비 밑으로 줄어들지 않게
    static void noShrink(TextView t) {
        int w = (int) Math.ceil(t.getPaint().measureText(t.getText().toString())) + t.getPaddingLeft() + t.getPaddingRight() + dp(2);
        t.setMinWidth(w); t.setMinimumWidth(w);
    }
    static TextView sub(Context c, String s) { return text(c, s, 12, SUB, false); }

    static TextView btn(Context c, String s, int color) {
        TextView b = text(c, s, 14, onColor(color), true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        recolor(b, color);
        b.setClickable(true); b.setFocusable(true);
        b.setSingleLine(true);
        return b;
    }
    static void recolor(TextView b, int color) {
        GradientDrawable g = round(color, 12);
        if (color != ACC) g.setStroke(dp(1), LINE);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x40FFFFFF : 0x30000000), g, null));
        b.setTextColor(onColor(color));
    }
    // 큰 둥근 버튼 (메인 화면)
    static TextView big(Context c, String s, boolean primary) {
        TextView b = text(c, s, 18, primary ? ON_ACC : TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(18), dp(16), dp(18));
        GradientDrawable g = round(primary ? ACC : PANEL, 40);
        if (!primary) g.setStroke(dp(1.2f), LINE);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x40FFFFFF : 0x30000000), g, null));
        b.setClickable(true);
        return b;
    }

    static LinearLayout vbox(Context c) { LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }
    static LinearLayout hbox(Context c) { LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l; }

    static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }
    static LinearLayout.LayoutParams lpm(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }
    static LinearLayout.LayoutParams weight(float w) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
        p.setMargins(dp(3), dp(3), dp(3), dp(3));
        return p;
    }

    static LinearLayout card(Context c, String title) {
        LinearLayout v = vbox(c);
        v.setBackground(round(PANEL, 16));
        v.setPadding(dp(16), dp(14), dp(16), dp(14));
        if (title != null) {
            LinearLayout h = hbox(c);
            View bar = new View(c); bar.setBackground(round(ACC, 2));
            h.addView(bar, lpm(dp(4), dp(18), 0, 0, 8, 0));
            h.addView(text(c, title, 15, TEXT, true));
            v.addView(h, lpm(-1, -2, 0, 0, 0, 8));
        }
        return v;
    }
    static LinearLayout.LayoutParams cardLp() { return lpm(-1, -2, 12, 6, 12, 6); }

    static Switch sw(Context c, boolean on) {
        Switch s = new Switch(c);
        s.setChecked(on);
        int[][] st = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(st, new int[]{dark ? 0xFF000000 : 0xFFFFFFFF, dark ? 0xFF8A8A8A : 0xFFFFFFFF}));
        s.setTrackTintList(new ColorStateList(st, new int[]{ACC, LINE}));
        return s;
    }

    static EditText edit(Context c, String v, String hint) {
        EditText e = new EditText(c);
        e.setText(v); e.setHint(hint); e.setTextColor(TEXT); e.setHintTextColor(SUB); e.setTextSize(15);
        e.setBackground(roundStroke(PANEL2, 8, LINE));
        e.setPadding(dp(10), dp(8), dp(10), dp(8));
        e.setSingleLine(true);
        return e;
    }

    static Spinner spinner(Context c, String[] items, int sel) {
        Spinner s = new Spinner(c, Spinner.MODE_DROPDOWN);
        ArrayAdapter<String> a = new ArrayAdapter<String>(c, android.R.layout.simple_spinner_item, items) {
            @Override public View getView(int p, View v, ViewGroup g) { TextView t = (TextView) super.getView(p, v, g); t.setTextColor(TEXT); t.setTextSize(15); return t; }
            @Override public View getDropDownView(int p, View v, ViewGroup g) { TextView t = (TextView) super.getDropDownView(p, v, g); t.setTextColor(TEXT); t.setBackgroundColor(PANEL2); t.setPadding(dp(14), dp(12), dp(14), dp(12)); return t; }
        };
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
        s.setPopupBackgroundDrawable(round(PANEL2, 10));
        s.setBackground(roundStroke(PANEL2, 8, LINE));
        if (sel >= 0 && sel < items.length) s.setSelection(sel);
        return s;
    }

    // 왼쪽 이름 + 오른쪽 칸들
    static LinearLayout row(Context c, String label, View... vs) {
        LinearLayout r = vbox(c);
        if (label != null && !label.isEmpty()) r.addView(text(c, label, 13, SUB, false), lpm(-1, -2, 0, 6, 0, 2));
        LinearLayout h = hbox(c);
        for (View v : vs) {
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp instanceof LinearLayout.LayoutParams) h.addView(v);
            else h.addView(v, lpm(-2, -2, 0, 2, 8, 2));
        }
        r.addView(h);
        return r;
    }

    static TextView chip(Context c, String s, int color) {
        TextView t = text(c, s, 12, onColor(color), true);
        t.setBackground(round(color, 20));
        t.setPadding(dp(10), dp(4), dp(10), dp(4));
        return t;
    }

    // − 숫자 +
    static final class NumBox extends LinearLayout {
        int value, min, max, step;
        final EditText e;
        Runnable onChange;
        private boolean busy;
        NumBox(Context c, int v, int min, int max, int step) {
            super(c);
            this.min = min; this.max = max; this.step = step;
            setOrientation(HORIZONTAL); setGravity(Gravity.CENTER_VERTICAL);
            setBackground(roundStroke(PANEL, 10, LINE));
            TextView m = mk(c, "−", -1), p = mk(c, "+", 1);
            e = new EditText(c);
            e.setTextColor(TEXT); e.setTextSize(16); e.setTypeface(Typeface.DEFAULT_BOLD);
            e.setGravity(Gravity.CENTER); e.setBackground(null); e.setSingleLine(true);
            e.setInputType(min < 0 ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED : InputType.TYPE_CLASS_NUMBER);
            e.setEllipsize(TextUtils.TruncateAt.END);
            e.setPadding(0, dp(6), 0, dp(6));
            addView(m, lp(dp(44), dp(44)));
            addView(e, new LayoutParams(0, -2, 1));
            addView(p, lp(dp(44), dp(44)));
            e.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
                public void onTextChanged(CharSequence s, int a, int b, int d) { }
                public void afterTextChanged(android.text.Editable s) {
                    if (busy) return;
                    try { int v2 = Integer.parseInt(s.toString()); v2 = Math.max(NumBox.this.min, Math.min(NumBox.this.max, v2)); if (v2 != value) { value = v2; fire(); } } catch (Exception ignored) { }
                }
            });
            set(v);
        }
        private TextView mk(Context c, String s, int dir) {
            TextView b = text(c, s, 20, TEXT, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x40FFFFFF : 0x30000000), round(PANEL2, 10), null));
            final android.os.Handler hd = new android.os.Handler(android.os.Looper.getMainLooper());
            final int[] cnt = {0};
            final Runnable[] rep = new Runnable[1];
            rep[0] = () -> { cnt[0]++; bump(dir * (cnt[0] > 20 ? 10 : 1)); hd.postDelayed(rep[0], cnt[0] > 8 ? 40 : 90); };
            b.setOnTouchListener((v, ev) -> {
                if (ev.getAction() == MotionEvent.ACTION_DOWN) { cnt[0] = 0; bump(dir); hd.postDelayed(rep[0], 450); v.setPressed(true); }
                else if (ev.getAction() == MotionEvent.ACTION_UP || ev.getAction() == MotionEvent.ACTION_CANCEL) { hd.removeCallbacks(rep[0]); v.setPressed(false); }
                return true;
            });
            return b;
        }
        void bump(int n) { set(value + n * step); }
        void set(int v) {
            v = Math.max(min, Math.min(max, v));
            boolean ch = v != value; value = v;
            busy = true; e.setText(String.valueOf(v)); e.setSelection(e.getText().length()); busy = false;
            if (ch) fire();
        }
        int get() { e.clearFocus(); return value; }
        private void fire() { if (onChange != null) onChange.run(); }
    }

    static NumBox num(Context c, int v, int min, int max, int step, int wDp) {
        NumBox n = new NumBox(c, v, min, max, step);
        n.setLayoutParams(lpm(dp(wDp), -2, 0, 2, 8, 2));
        return n;
    }
}

final class Desc {
    static String pos(int x, int y) { return "(" + x + ", " + y + ")"; }
    static String hex(int c) { return String.format("#%06X", c & 0xFFFFFF); }
    static String branch(Act a) {
        String okn = a.okN > 1 ? "(" + a.okN + "번째)" : "", non = a.failN > 1 ? "(" + a.failN + "번 연속)" : "";
        String ok = a.okDo == 1 ? "있으면" + okn + " → [" + a.okLabel + "]" : a.okDo == 2 ? "있으면" + okn + " → 정지" : "";
        String no = a.failDo == 1 ? "없으면" + non + " → [" + a.failLabel + "]" : a.failDo == 2 ? "없으면" + non + " → 정지" : "";
        String s = ok + (!ok.isEmpty() && !no.isEmpty() ? ", " : "") + no;
        return s.isEmpty() ? "" : " · " + s;
    }
    static String wait(Act a) { return a.timeout > 0 ? " · 최대 " + (a.timeout / 1000.0 + "").replace(".0", "") + "초" : ""; }

    static String of(Act a) {
        switch (a.type) {
            case T.TAP: return pos(a.x, a.y) + (a.count > 1 ? " × " + a.count + "번 (" + a.ms + "ms 간격)" : "") + (a.jitter > 0 ? " · 흔들림 ±" + a.jitter : "");
            case T.LONG: return pos(a.x, a.y) + " · " + a.ms + "ms 누름";
            case T.SWIPE: return (a.text != null && a.text.contains(";") ? "녹화한 경로 " : "") + pos(a.x, a.y) + " → " + pos(a.x2, a.y2) + " · " + a.ms + "ms";
            case T.DELAY: return a.ms + "ms" + (a.rand > 0 ? " + 랜덤 0~" + a.rand + "ms" : "") + "  (" + (Math.round(a.ms / 100.0) / 10.0) + "초)";
            case T.COLOR: return hex(a.rgb) + (a.hasRegion() ? " 영역에서 찾기" : " · " + pos(a.x, a.y)) + (a.clickFound ? " · 찾으면 터치" : "") + wait(a) + branch(a);
            case T.IMAGE: {
                String n = a.path == null ? "" : a.path.substring(a.path.lastIndexOf('/') + 1);
                int k = a.imgs().size();
                if (k > 1) n += " 외 " + (k - 1) + "장 (하나라도)";
                return n + " · " + a.thr + "%" + (a.hasRegion() ? " (영역)" : " (전체 화면)") + (a.clickFound ? " · 찾으면 터치" : "") + wait(a) + branch(a);
            }
            case T.OCR: return "\"" + a.text + "\" 글자" + (a.match == 1 ? " (줄 전체가 똑같이)" : "") + (a.hasRegion() ? " (영역)" : " (전체 화면)") + (a.clickFound ? " · 찾으면 터치" : "") + wait(a) + branch(a);
            case T.LOOP: return a.count <= 0 ? "무한 반복 ↓" : a.count + "번 반복 ↓";
            case T.LOOPEND: return "↑ 반복 시작으로";
            case T.LABEL: return "【" + a.label + "】";
            case T.GOTO: return "【" + a.label + "】로 가기";
            case T.CALL: return "\"" + a.text + "\" 실행 후 이어서";
            case T.STOP: return "여기서 매크로 끝";
            case T.GLOBAL: return T.GLOBAL_NAMES[Math.max(0, Math.min(T.GLOBAL_NAMES.length - 1, a.mode))];
            case T.APP: return (a.text == null || a.text.isEmpty() ? a.pkg : a.text) + " 열기";
            case T.TEXT: return (a.mode == 1 ? "[이어 쓰기] " : "") + "\"" + a.text + "\"";
            case T.NOTIFY: return (a.mode == 0 ? "진동 + " : "") + "\"" + a.text + "\"";
            case T.COMMENT: return "💬 " + a.text;
        }
        return "";
    }

    static int color(String t) { return T.COMMENT.equals(t) || T.DELAY.equals(t) ? Ui.SUB : Ui.TEXT; }
}
