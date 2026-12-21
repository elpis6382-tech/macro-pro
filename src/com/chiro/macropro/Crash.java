package com.chiro.macropro;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

// 앱이 갑자기 멈추면 이유를 파일에 남겨 두고, 다음에 앱을 열 때 보여 주기
final class Crash {
    private static boolean installed;

    static File file(Context c) { return new File(c.getFilesDir(), "crash.txt"); }

    static synchronized void install(Context c) {
        if (installed) return;
        installed = true;
        final Context app = c.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                String ver = "";
                try { ver = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName; } catch (Exception ignored) { }
                String s = RunLog.now() + "  v" + ver + "  (" + t.getName() + ")\n" + sw;
                try (FileOutputStream o = new FileOutputStream(file(app))) { o.write(s.getBytes(StandardCharsets.UTF_8)); }
            } catch (Throwable ignored) { }
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    // 남은 기록이 있으면 꺼내고 지우기
    static String take(Context c) {
        File f = file(c);
        if (!f.exists()) return null;
        try {
            byte[] b = new byte[(int) Math.min(f.length(), 20000)];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { int o = 0; while (o < b.length) { int r = in.read(b, o, b.length - o); if (r < 0) break; o += r; } }
            f.delete();
            return new String(b, StandardCharsets.UTF_8);
        } catch (Exception e) { f.delete(); return null; }
    }
}
