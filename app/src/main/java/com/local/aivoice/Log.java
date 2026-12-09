package com.local.aivoice;

import android.content.Context;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** crash.log — только настоящие сбои; app.log — рабочий журнал нефатальных ошибок. */
public final class Log {
    public static void crash(Context c, Throwable t) {
        write(new File(c.getFilesDir(), "crash.log"), "[non-fatal] ", sw(t), true);
    }

    /**
     * Нефатальные ошибки в рабочий журнал, работает и в release. В crash.log
     * не попадает: экран «Последний краш» показывает только настоящие сбои.
     */
    public static void debug(Context c, String what, Throwable t) {
        if (c == null) return;
        appLog(c, what, sw(t));
    }

    private static void appLog(Context c, String what, String body) {
        String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(new Date());
        write(new File(c.getFilesDir(), "app.log"),
                "[" + stamp + "] " + what + ": ", body, true);
    }

    /** Отладочное: в {@link #debug}, но только в debug-сборке, в release — тишина. */
    public static void d(Context c, String what, Throwable t) {
        if (!BuildConfig.DEBUG || c == null) return;
        appLog(c, what, sw(t));
    }

    public static void d(Context c, String what, String detail) {
        if (!BuildConfig.DEBUG || c == null) return;
        appLog(c, what, detail == null ? "" : detail);
    }

    private static String sw(Throwable t) {
        StringWriter sw = new StringWriter();
        if (t != null) t.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }

    /** один замок на оба журнала: строки из разных потоков не перемешиваются */
    private static final Object WRITE_LOCK = new Object();

    private static void write(File f, String prefix, String body, boolean blankLine) {
        synchronized (WRITE_LOCK) {
            try {
                rotate(f);
                PrintWriter pw = new PrintWriter(new java.io.FileOutputStream(f, true));
                pw.append(prefix).append(body).append(blankLine ? "\n" : "");
                pw.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** Держим журнал в разумных рамках, но не стираем его целиком:
     *  последние строки перед новым сбоем как раз и нужны для разбора.
     *  Хвост выравнивается по границе строки: разрезанная посередине запись
     *  дальше только путает разбор, начинаем с первого целого перевода строки. */
    private static void rotate(File f) {
        try {
            if (f.exists() && f.length() > 200_000) {
                byte[] tail = new byte[100_000];
                try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
                    raf.seek(f.length() - tail.length);
                    raf.readFully(tail);
                }
                int start = 0;
                while (start < tail.length && tail[start] != '\n') start++;
                start++;
                if (start >= tail.length) return;
                try (java.io.FileOutputStream cut = new java.io.FileOutputStream(f)) {
                    cut.write(tail, start, tail.length - start);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private Log() {}
}
