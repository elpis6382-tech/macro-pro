package com.chiro.macropro;

import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

// GitHub 릴리스에서 새 버전 받기
final class Updater {
    static final String REPO = "elpis6382-tech/macro-pro";
    static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    // 저장소 안의 update/latest.json (릴리스 없이도 업데이트)
    static final String RAW = "https://raw.githubusercontent.com/" + REPO + "/main/";
    static final String ACTION_INSTALL = "com.chiro.macropro.INSTALL";
    static volatile boolean busy;

    static String current(MainActivity a) {
        try { return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    // "v1.10" > "v1.9"
    static int compare(String x, String y) {
        String[] p = clean(x).split("\\."), q = clean(y).split("\\.");
        for (int i = 0; i < Math.max(p.length, q.length); i++) {
            int a = i < p.length ? num(p[i]) : 0, b = i < q.length ? num(q[i]) : 0;
            if (a != b) return Integer.compare(a, b);
        }
        return 0;
    }
    static String clean(String s) { return s == null ? "0" : s.trim().replaceAll("^[vV]", "").replaceAll("[^0-9.].*$", ""); }
    static int num(String s) { try { return Integer.parseInt(s); } catch (Exception e) { return 0; } }

    static void check(MainActivity a, boolean manual) {
        if (busy) return;
        busy = true;
        Handler h = new Handler(Looper.getMainLooper());
        if (manual) Toast.makeText(a, "업데이트 확인 중…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String tag = null, notes = "", url = null; int code = 0; long size = 0;
            try {
                HttpURLConnection m = (HttpURLConnection) new URL(RAW + "update/latest.json?t=" + System.currentTimeMillis()).openConnection();
                m.setRequestProperty("User-Agent", "MacroPRO");
                m.setUseCaches(false);
                m.setConnectTimeout(10000); m.setReadTimeout(15000);
                if (m.getResponseCode() == 200) {
                    JSONObject j = new JSONObject(readAll(m.getInputStream()));
                    tag = j.optString("version", "");
                    notes = j.optString("notes", "");
                    String apk = j.optString("apk", "");
                    if (!apk.isEmpty()) url = apk.startsWith("http") ? apk : RAW + apk;
                    size = j.optLong("size");
                    code = 200;
                }
                m.disconnect();
            } catch (Exception e) { code = -1; }
            if (url == null) try {
                tag = null; notes = "";
                HttpURLConnection c = (HttpURLConnection) new URL(API).openConnection();
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "MacroPRO");
                c.setConnectTimeout(10000); c.setReadTimeout(15000);
                code = c.getResponseCode();
                if (code == 200) {
                    JSONObject j = new JSONObject(readAll(c.getInputStream()));
                    tag = j.optString("tag_name", "");
                    notes = j.optString("body", "");
                    JSONArray as = j.optJSONArray("assets");
                    for (int i = 0; as != null && i < as.length(); i++) {
                        JSONObject o = as.getJSONObject(i);
                        if (o.optString("name").toLowerCase().endsWith(".apk")) { url = o.optString("browser_download_url"); size = o.optLong("size"); break; }
                    }
                }
                c.disconnect();
            } catch (Exception e) { code = -1; }
            final String fTag = tag, fNotes = notes, fUrl = url; final int fCode = code; final long fSize = size;
            h.post(() -> {
                busy = false;
                Store.s.lastUpdateCheck = (int) (System.currentTimeMillis() / 3600000L);
                Store.save();
                if (a.isFinishing()) return;
                String cur = current(a);
                if (fCode != 200 || fTag == null || fUrl == null) {
                    if (manual) Toast.makeText(a, fCode == -1 ? "인터넷 연결을 확인해 주세요" : "아직 올라온 업데이트가 없어요", Toast.LENGTH_LONG).show();
                    return;
                }
                if (compare(fTag, cur) <= 0) {
                    if (manual) Toast.makeText(a, "최신 버전이에요 (" + cur + ")", Toast.LENGTH_SHORT).show();
                    return;
                }
                String msg = "지금 버전: " + cur + "\n새 버전: " + clean(fTag) + (fSize > 0 ? "  (" + (fSize / 1024) + "KB)" : "") +
                        (fNotes.isEmpty() ? "" : "\n\n" + fNotes) + "\n\n매크로와 권한 설정은 그대로 남아요.";
                new AlertDialog.Builder(a, Ui.dlgAlert())
                        .setTitle("새 버전이 있어요 ✨")
                        .setMessage(msg)
                        .setPositiveButton("지금 업데이트", (d, w) -> download(a, fUrl))
                        .setNegativeButton("나중에", null).show();
            });
        }, "update-check").start();
    }

    static void download(MainActivity a, String url) {
        if (!a.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(a, Ui.dlgAlert())
                    .setTitle("설치 허용이 필요해요 (처음 한 번)")
                    .setMessage("다음 화면에서 「이 출처 허용」을 켜고 돌아와서 다시 「지금 업데이트」를 눌러 주세요.")
                    .setPositiveButton("설정 열기", (d, w) -> a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName()))))
                    .setNegativeButton("취소", null).show();
            return;
        }
        LinearLayout box = Ui.vbox(a);
        box.setPadding(Ui.dp(22), Ui.dp(20), Ui.dp(22), Ui.dp(10));
        TextView t = Ui.text(a, "받는 중… 0%", 15, Ui.TEXT, true);
        ProgressBar pb = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        box.addView(t); box.addView(pb, Ui.lpm(-1, -2, 0, 12, 0, 0));
        final boolean[] stop = {false};
        AlertDialog dlg = new AlertDialog.Builder(a, Ui.dlgAlert()).setView(box).setCancelable(false)
                .setNegativeButton("취소", (d, w) -> stop[0] = true).create();
        dlg.show();
        Handler h = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            File f = new File(a.getCacheDir(), "update.apk");
            String err = null;
            try {
                HttpURLConnection c = open(url);
                long total = c.getContentLengthLong();
                try (InputStream in = c.getInputStream(); OutputStream o = new FileOutputStream(f)) {
                    byte[] buf = new byte[65536]; long got = 0; int n, last = -1;
                    while ((n = in.read(buf)) > 0) {
                        if (stop[0]) throw new java.io.InterruptedIOException();
                        o.write(buf, 0, n); got += n;
                        int pct = total > 0 ? (int) (got * 100 / total) : 0;
                        if (pct != last) { last = pct; final int p = pct; h.post(() -> { pb.setProgress(p); t.setText("받는 중… " + p + "%"); }); }
                    }
                }
                c.disconnect();
                if (f.length() < 10000) err = "받은 파일이 이상해요";
            } catch (java.io.InterruptedIOException e) { err = "업데이트를 취소했어요"; f.delete();
            } catch (Exception e) { err = stop[0] ? "업데이트를 취소했어요" : "받기 실패: 인터넷 연결을 확인해 주세요"; }
            final String fe = err;
            h.post(() -> {
                dlg.dismiss();
                if (fe != null) { Toast.makeText(a, fe, Toast.LENGTH_LONG).show(); return; }
                install(a, f);
            });
        }, "update-dl").start();
    }

    // GitHub 다운로드는 다른 주소로 넘겨줌 → 따라가기
    static HttpURLConnection open(String url) throws Exception {
        for (int i = 0; i < 6; i++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "MacroPRO");
            c.setRequestProperty("Accept", "application/octet-stream");
            c.setConnectTimeout(15000); c.setReadTimeout(30000);
            int code = c.getResponseCode();
            if (code / 100 == 3) { url = new URL(new URL(url), c.getHeaderField("Location")).toString(); c.disconnect(); continue; }
            return c;
        }
        throw new Exception("redirects");
    }

    static void install(MainActivity a, File f) {
        try {
            Store.save();
            PackageInstaller pi = a.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            sp.setAppPackageName(a.getPackageName());
            sp.setSize(f.length());
            int id = pi.createSession(sp);
            try (PackageInstaller.Session s = pi.openSession(id)) {
                try (InputStream in = new FileInputStream(f); OutputStream o = s.openWrite("base.apk", 0, f.length())) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                    s.fsync(o);
                }
                Intent i = new Intent(a, MainActivity.class).setAction(ACTION_INSTALL);
                PendingIntent p = PendingIntent.getActivity(a, 77, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
                s.commit(p.getIntentSender());
            }
        } catch (Exception e) {
            Toast.makeText(a, "설치 준비 실패: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // 설치 결과 받기
    static void onResult(MainActivity a, Intent i) {
        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) { confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); a.startActivity(confirm); }
        } else if (st == PackageInstaller.STATUS_SUCCESS) {
            Toast.makeText(a, "업데이트 완료!", Toast.LENGTH_SHORT).show();
        } else if (st != -999) {
            String m = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            String why = st == PackageInstaller.STATUS_FAILURE_CONFLICT || st == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE
                    ? "서명이 달라서 덮어 설치할 수 없어요. 매크로를 파일로 내보낸 뒤 앱을 지우고 새로 설치해 주세요."
                    : st == PackageInstaller.STATUS_FAILURE_ABORTED ? "설치를 취소했어요." : "설치 실패" + (m == null ? "" : ": " + m);
            Toast.makeText(a, why, Toast.LENGTH_LONG).show();
        }
    }

    static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return b.toString("UTF-8");
    }
}
