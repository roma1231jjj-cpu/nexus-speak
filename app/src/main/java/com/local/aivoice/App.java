package com.local.aivoice;

import android.app.Application;
import android.content.SharedPreferences;
import android.os.Looper;
import android.widget.Toast;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class App extends Application {
    /** Android держит слушателя слабой ссылкой — без поля он умирает после GC */
    private SharedPreferences.OnSharedPreferenceChangeListener prefListener;

    @Override
    public void onCreate() {
        super.onCreate();
        try { L.init(this); } catch (Throwable ignored) {}
        // страховка: если прошлый запуск замьютил медиапоток и умер — вернуть звук
        try { BeepMuter.unmute(this); } catch (Throwable ignored) {}
        try { Backup.restoreIfNeeded(this); } catch (Throwable ignored) {}
        // Probe the selected cloud voice once if it is Edge: the first answer
        // then knows whether the endpoint is reachable instead of timing out.
        try { CloudTts.probeAsync(this); } catch (Throwable ignored) {}
        // прогреваем движок распознавания, иначе голосовая панель
        // начинает слушать только через 2–3 секунды после запуска
        try { Warm.start(this); } catch (Throwable ignored) {}
        // проверка «есть ли движок озвучки» раньше делалась синхронно в настройках
        // и вешала экран на 3 секунды — теперь один раз при старте, в фоне
        try { TtsProbe.start(this); } catch (Throwable ignored) {}
        // Talk window used to default to 20 s. Only an absent key is migrated:
        // a stored 20 may be the user's explicit choice and must not be changed.
        try {
            android.content.SharedPreferences sp = SettingsStore.p(this);
            if (!sp.getBoolean("talkWindowMigrated", false)) {
                android.content.SharedPreferences.Editor e = sp.edit()
                        .putBoolean("talkWindowMigrated", true);
                if (!sp.contains("talkWindow")) e.putInt("talkWindow", 8);
                e.apply();
            }
        } catch (Throwable ignored) {}
        // Default cloud voice stays Google/free. Do not silently switch existing
        // users to the undocumented Edge endpoint.
        // любое изменение настроек -> отложенная копия (переживает обновление и переустановку)
        try {
            prefListener = (sp, k) -> {
                // spend counters change on every request and sessions on every
                // message; backing up either is pure I/O churn.
                if (k != null && (k.startsWith("spend_") || "sessions".equals(k)
                        || "currentSession".equals(k) || "backupUri".equals(k))) return;
                scheduleBackup();
            };
            SettingsStore.p(this).registerOnSharedPreferenceChangeListener(prefListener);
        } catch (Throwable ignored) {}
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                String log = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date())
                        + " thread=" + t.getName() + "\n" + sw + "\n\n";
                File f = new File(getFilesDir(), "crash.log");
                PrintWriter pw = new PrintWriter(new java.io.FileOutputStream(f, true));
                pw.append(log);
                pw.close();
                // Crash text stays in app-private storage: it may contain a
                // notification or a piece of the user's dialogue. Never publish
                // it to shared Downloads.
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    Toast.makeText(this, L.s("Нексус упал: %s", e), Toast.LENGTH_LONG).show();
                }
            } catch (Exception ignored) {
            }
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    private final android.os.Handler bg = new android.os.Handler(android.os.Looper.getMainLooper());
    private long lastBackupAt = 0L;
    private final Runnable doBackup = this::backupNow;

    private void backupNow() {
        // Настройки меняются пачками (тема, голос, провайдер). Писать файл в
        // «Загрузки» на каждое изменение — лишний износ и риск показать
        // недописанный JSON; держим не чаще одного раза в минуту.
        long now = System.currentTimeMillis();
        if (now - lastBackupAt < 60_000L) {
            bg.postDelayed(doBackup, 60_000L - (now - lastBackupAt));
            return;
        }
        lastBackupAt = now;
        try { Backup.save(this); } catch (Throwable ignored) {}
    }

    private void scheduleBackup() {
        bg.removeCallbacks(doBackup);
        bg.postDelayed(doBackup, 10_000);
    }

}