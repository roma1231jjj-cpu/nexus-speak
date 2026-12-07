package com.local.aivoice;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

import java.io.File;

/** Результат установки через PackageInstaller-сессию. */
public class InstallResultReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (i == null) return;
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // система просит подтверждение, показываем её диалог
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    c.startActivity(confirm);
                } catch (Throwable t) {
                    Log.debug(c, "установка: не открыли подтверждение", t);
                    Toast.makeText(c, L.s("Не удалось открыть установщик: %s", t),
                            Toast.LENGTH_LONG).show();
                }
            } else {
                // Система попросила подтверждение, но не дала Intent. Без него
                // установка не продолжится, честно сообщаем и убираем файл,
                // чтобы «обновление» не висело вечно.
                Log.debug(c, "установка: подтверждение без EXTRA_INTENT",
                        new IllegalStateException("STATUS_PENDING_USER_ACTION without EXTRA_INTENT"));
                finishPending(c);
                Toast.makeText(c, L.s("Установщик не передал окно подтверждения, попробуй скачать обновление ещё раз"),
                        Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (status == PackageInstaller.STATUS_SUCCESS) {
            // обновление поставлено, скачанный APK больше не нужен
            finishPending(c);
            Toast.makeText(c, L.s("Обновление установлено"), Toast.LENGTH_SHORT).show();
        } else {
            String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            // сессия закончилась отказом, не оставляем «вечное» обновление на повтор
            finishPending(c);
            Toast.makeText(c, L.s("Установка не удалась: %s", msg == null ? status : msg),
                    Toast.LENGTH_LONG).show();
        }
    }

    /** снимает ожидание установки и убирает скачанный файл, чтобы не занимать память */
    private static void finishPending(Context c) {
        UpdateChecker.clearCache();
        try {
            String path = SettingsStore.p(c).getString(UpdateChecker.PENDING, "");
            SettingsStore.p(c).edit().remove(UpdateChecker.PENDING).commit();
            File f = (path == null || path.isEmpty())
                    ? new File(c.getFilesDir(), "update.apk") : new File(path);
            if (f.exists() && f.getParentFile() != null
                    && (f.getParentFile().equals(c.getFilesDir())
                    || f.getParentFile().equals(c.getCacheDir()))) {
                // удаляем только наш файл обновления, а не что угодно из preferences
                f.delete();
            }
        } catch (Throwable t) {
            Log.debug(c, "обновление: не почистили файл после установки", t);
        }
    }
}
