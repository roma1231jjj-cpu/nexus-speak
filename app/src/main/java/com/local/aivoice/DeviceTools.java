package com.local.aivoice;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.ContactsContract;
import android.provider.Settings;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Executes on-device actions requested by the model. Must not be called on the main thread. */
public final class DeviceTools {

    public static String execute(Context ctx, String action, org.json.JSONObject args) {
        // геокодер, блокирующий вызов; на главном потоке он вешает интерфейс
        if ("location".equals(action) || "where".equals(action)) {
            try {
                return location(ctx);
            } catch (Throwable t) {
                return "Не удалось получить геопозицию: " + t;
            }
        }
        // The contacts provider is disk I/O; never run it on the UI thread.
        if ("contacts".equals(action)) return contacts(ctx);
        // PackageManager enumeration and label loading are also disk I/O.
        if ("open_app".equals(action)) return openApp(ctx, args);
        // Resolving a contact is a provider query; do it before posting to main.
        if ("call".equals(action) || "phone".equals(action)) return call(ctx, args);
        if ("sms".equals(action)) return sms(ctx, args);
        final String[] result = new String[1];
        CountDownLatch latch = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                result[0] = runOnMain(ctx, action, args);
            } catch (Exception e) {
                result[0] = "Ошибка действия: " + e;
            } finally {
                latch.countDown();
            }
        });
        try {
            if (!latch.await(15, TimeUnit.SECONDS)) {
                return "Действие не завершилось за 15 секунд, проверь, что происходит на экране.";
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Действие прервано.";
        }
        return result[0];
    }


    /** последняя известная геопозиция + город (без запросов к сети, если провайдер выключен) */
    private static String location(Context ctx) {
        try {
            android.location.LocationManager lm =
                    (android.location.LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return "Геолокация недоступна на этом устройстве.";
            if (!SettingsStore.geoAllowed(ctx)) {
                return "Геопозиция запрещена настройкой: пользователь не дал согласие "
                        + "на отправку координат модели.";
            }
            boolean fine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
            boolean coarse = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
            if (!fine && !coarse) {
                return "Нет разрешения на геолокацию: дай его в настройках приложения.";
            }
            android.location.Location best = null;
            try {
                for (String p : new String[]{android.location.LocationManager.GPS_PROVIDER,
                        android.location.LocationManager.NETWORK_PROVIDER,
                        android.location.LocationManager.PASSIVE_PROVIDER}) {
                    android.location.Location l = lm.getLastKnownLocation(p);
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                }
            } catch (SecurityException se) {
                return "Нет разрешения на геолокацию.";
            }
            if (best == null) {
                return "Геопозиция неизвестна: выключен GPS или её ещё не определяли. "
                        + "Попроси включить геолокацию и повторить.";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("Координаты: ").append(String.format(java.util.Locale.US, "%.5f, %.5f",
                    best.getLatitude(), best.getLongitude()));
            long age = (System.currentTimeMillis() - best.getTime()) / 60000;
            if (age > 5) sb.append(" (данные ").append(age).append(" мин назад)");
            try {
                android.location.Geocoder g = new android.location.Geocoder(ctx,
                        java.util.Locale.getDefault());
                java.util.List<android.location.Address> list =
                        g.getFromLocation(best.getLatitude(), best.getLongitude(), 1);
                if (list != null && !list.isEmpty()) {
                    android.location.Address a = list.get(0);
                    StringBuilder place = new StringBuilder();
                    if (a.getLocality() != null) place.append(a.getLocality());
                    if (a.getSubAdminArea() != null && !a.getSubAdminArea().equals(a.getLocality())) {
                        if (place.length() > 0) place.append(", ");
                        place.append(a.getSubAdminArea());
                    }
                    if (a.getCountryName() != null) {
                        if (place.length() > 0) place.append(", ");
                        place.append(a.getCountryName());
                    }
                    if (place.length() > 0) sb.append(". Место: ").append(place);
                    if (a.getThoroughfare() != null) {
                        sb.append(". Улица: ").append(a.getThoroughfare());
                        if (a.getSubThoroughfare() != null) sb.append(" ").append(a.getSubThoroughfare());
                    }
                }
            } catch (Throwable ignored) {
            }
            return sb.toString();
        } catch (Throwable t) {
            return "Не удалось получить геопозицию: " + t.getClass().getSimpleName();
        }
    }
    private static String runOnMain(Context ctx, String action, org.json.JSONObject args) {
        switch (action) {
            case "location":
            case "where": {
                return location(ctx);
            }
            case "time": {
                java.util.Date d = new java.util.Date();
                return "Сейчас " + android.text.format.DateFormat.format("HH:mm, EEEE dd MMMM yyyy", d);
            }
            case "call":
            case "phone": {
                String who = args != null ? args.optString("who", args.optString("to", "")) : "";
                String number = resolveContact(ctx, who);
                if (number == null && who.matches(".*\\d.*")) number = who.replaceAll("[^+0-9*#]", "");
                if (number == null) return "Не нашёл контакт «" + who + "» в телефонной книге.";
                // Звонок НИКОГДА не идёт сам: только звонилка с готовым номером.
                // Раньше здесь был ACTION_CALL, и звонок улетал без «да» пользователя.
                Intent i = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + number));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    ctx.startActivity(i);
                    return "Открыл звонилку: " + who + " (" + number
                            + "). Нажми вызов, чтобы позвонить, сам я не звоню.";
                } catch (Exception e) {
                    return "Не смог открыть звонилку: " + e;
                }
            }
            case "sms": {
                String to = args != null ? args.optString("to", "") : "";
                String text = args != null ? args.optString("text", "") : "";
                String number = resolveContact(ctx, to);
                if (number == null) number = to.replaceAll("[^+0-9]", "");
                if (number.isEmpty()) return "Не понял, кому отправить сообщение.";
                if (text.trim().isEmpty()) return "Текст сообщения пустой, скажи, что написать.";
                // Отправки без подтверждения нет: открываем редактор SMS с готовым
                // текстом, отправляет человек. Длинный текст остаётся одним черновиком,
                // редактор сам разобьёт его на части при отправке.
                Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + number));
                i.putExtra("sms_body", text);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    ctx.startActivity(i);
                    return "Открыл SMS для " + number + " с готовым текстом, проверь и отправь сам.";
                } catch (Exception e) {
                    return "Не смог открыть SMS: " + e;
                }
            }
            case "open_url": {
                String url = args != null ? args.optString("url", "").trim() : "";
                if (url.isEmpty()) return "Не указан адрес.";
                String lowUrl = url.toLowerCase(java.util.Locale.ROOT);
                // только http:// и https:// — другие схемы блокированы (security audit)
                if (lowUrl.startsWith("intent:") || lowUrl.startsWith("javascript:")
                        || lowUrl.startsWith("data:") || lowUrl.startsWith("file:")
                        || lowUrl.startsWith("mailto:") || lowUrl.startsWith("sms:")
                        || lowUrl.startsWith("tel:") || lowUrl.startsWith("geo:")
                        || lowUrl.startsWith("content:")) {
                    return "Такую ссылку открывать не буду.";
                }
                if (!lowUrl.startsWith("http://") && !lowUrl.startsWith("https://")) {
                    return "Только http:// и https:// разрешены.";
                }
                try {
                    ctx.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return "Открываю в браузере.";
                } catch (Exception e) {
                    return "Не смог открыть: " + e;
                }
            }
            case "torch":
            case "flashlight": {
                boolean on = args == null || args.optBoolean("on", true);
                CameraManager cm = ctx.getSystemService(CameraManager.class);
                try {
                    for (String id : cm.getCameraIdList()) {
                        if (Boolean.TRUE.equals(cm.getCameraCharacteristics(id)
                                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) {
                            cm.setTorchMode(id, on);
                            return on ? "Фонарик включён." : "Фонарик выключен.";
                        }
                    }
                } catch (Exception e) {
                    return "Фонарик: " + e.getMessage();
                }
                return "Фонарик недоступен.";
            }
            case "volume": {
                AudioManager am = ctx.getSystemService(AudioManager.class);
                int level = args != null ? args.optInt("level", -1) : -1;
                if (level < 0) return "Не указан уровень громкости (0-100).";
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                if (max <= 0) return "На этом устройстве громкость недоступна.";
                int v = Math.max(0, Math.min(max, (int) Math.round(level / 100.0 * max)));
                am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0);
                return "Громкость мультимедиа " + Math.round(v * 100.0 / max) + "%.";
            }
            case "wifi": {
                try {
                    ctx.startActivity(new Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return "Открыл панель Wi-Fi. Переключить сам не могу, Android не даёт "
                            + "приложениям менять Wi-Fi без согласия, переключи в панели.";
                } catch (Exception e) {
                    return "Не смог открыть настройки Wi-Fi.";
                }
            }
            case "bluetooth": {
                try {
                    ctx.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return "Открыл настройки Bluetooth. Включить сам не могу, переключи там.";
                } catch (Exception e) {
                    return "Не смог открыть настройки Bluetooth.";
                }
            }
            case "alarm": {
                int hour = args != null ? args.optInt("hour", -1) : -1;
                int minute = args != null ? args.optInt("minute", -1) : -1;
                if (hour < 0 || minute < 0) return "Укажи час и минуты будильника.";
                try {
                    ctx.startActivity(new Intent(AlarmClock.ACTION_SET_ALARM)
                            .putExtra(AlarmClock.EXTRA_HOUR, hour)
                            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return "Будильник на " + String.format(java.util.Locale.ROOT, "%02d:%02d", hour, minute) + " поставлен.";
                } catch (Exception e) {
                    return "Не смог поставить будильник: " + e;
                }
            }
            case "timer": {
                int seconds = args != null ? args.optInt("seconds", -1) : -1;
                int minutes = args != null ? args.optInt("minutes", -1) : -1;
                int s = seconds >= 0 ? seconds : (minutes >= 0 ? minutes * 60 : -1);
                if (s <= 0) return "Укажи длительность таймера.";
                try {
                    android.content.Intent i = new android.content.Intent(android.provider.AlarmClock.ACTION_SET_TIMER)
                            .putExtra(android.provider.AlarmClock.EXTRA_LENGTH, s)
                            .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    String label = s >= 60 ? (s / 60) + " мин" : s + " сек";
                    return "Таймер на " + label + " запущен.";
                } catch (Exception e) {
                    return "Не смог запустить таймер: " + e;
                }
            }
            default:
                return "Неизвестное действие: " + action;
            }
    }

    private static String call(Context ctx, org.json.JSONObject args) {
        String who = args != null ? args.optString("who", args.optString("to", "")) : "";
        String number = resolveContact(ctx, who);
        if (number == null && who.matches(".*\\d.*")) number = who.replaceAll("[^+0-9*#]", "");
        if (number == null || number.isEmpty()) return "Не нашёл контакт «" + who + "» в телефонной книге.";
        // Никогда не звоним сами: только звонилка с готовым номером.
        Intent i = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + number));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(i);
            return "Открыл звонилку: " + who + " (" + number
                    + "). Нажми вызов, чтобы позвонить, сам я не звоню.";
        } catch (Exception e) {
            return "Не смог открыть звонилку: " + e;
        }
    }

    private static String sms(Context ctx, org.json.JSONObject args) {
        String to = args != null ? args.optString("to", "") : "";
        String text = args != null ? args.optString("text", "") : "";
        String number = resolveContact(ctx, to);
        if (number == null) number = to.replaceAll("[^+0-9]", "");
        if (number.isEmpty()) return "Не понял, кому отправить сообщение.";
        if (text.trim().isEmpty()) return "Текст сообщения пустой, скажи, что написать.";
        Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + number));
        i.putExtra("sms_body", text);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(i);
            return "Открыл SMS для " + number + " с готовым текстом, проверь и отправь сам.";
        } catch (Exception e) {
            return "Не смог открыть SMS: " + e;
        }
    }

    private static String openApp(Context ctx, org.json.JSONObject args) {
        String name = args != null
                ? args.optString("name", "").trim().toLowerCase(java.util.Locale.ROOT)
                : "";
        if (name.length() < 2) return "Не указано приложение.";
        PackageManager pm = ctx.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        android.content.pm.ResolveInfo best = null;
        String bestLabel = null;
        int bestScore = 0;
        for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
            String label = ri.loadLabel(pm).toString().toLowerCase(java.util.Locale.ROOT);
            // Exact name beats a prefix, a prefix beats a substring. Among equal
            // matches pick the shortest label: «Телеграм» instead of
            // «Телеграм X» when the user asked for Telegram.
            int score = label.equals(name) ? 4
                    : (name.length() >= 3 && label.startsWith(name)) ? 3
                    : (label.length() >= 3 && name.startsWith(label)) ? 2
                    : (" " + label + " ").contains(" " + name + " ") ? 1 : 0;
            if (score == 0) continue;
            if (score > bestScore || (score == bestScore
                    && (bestLabel == null || label.length() < bestLabel.length()))) {
                best = ri;
                bestLabel = label;
                bestScore = score;
            }
        }
        if (best != null) {
            Intent i = pm.getLaunchIntentForPackage(best.activityInfo.packageName);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return "Открываю " + best.loadLabel(pm) + ".";
            }
        }
        return "Не нашёл приложение «" + name + "».";
    }

    private static String contacts(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try (Cursor c = ctx.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER},
                null, null, null)) {
            int n = 0;
            boolean truncated = false;
            while (c != null && c.moveToNext()) {
                if (n >= 30) {
                    truncated = true;
                    break;
                }
                sb.append(c.getString(0)).append(", ").append(c.getString(1)).append("\n");
                n++;
            }
            if (truncated) {
                sb.append("\n(показал первые 30 из списка, скажи имя конкретного человека, "
                        + "и я найду его номер)");
            }
        } catch (SecurityException ignored) {
            return "Нет доступа к контактам. Разреши его в настройках.";
        } catch (Exception ignored) {
        }
        return sb.length() > 0 ? sb.toString() : "Телефонная книга пуста или нет доступа.";
    }

    private static String resolveContact(Context ctx, String name) {
        if (name == null || name.trim().isEmpty()) return null;
        String q = name.trim();
        // user text is a LIKE pattern; % and _ must match literally
        String like = "%" + q.replace("\\", "\\\\")
                .replace("%", "\\%").replace("_", "\\_") + "%";
        try (Cursor c = ctx.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME},
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ? ESCAPE '\\'",
                new String[]{like}, null)) {
            if (c != null) {
                String ql = q.toLowerCase(java.util.Locale.ROOT);
                String exact = null, prefix = null, any = null;
                String prefixLabel = null, anyLabel = null;
                while (c.moveToNext()) {
                    String num = c.getString(0);
                    String label = c.getString(1);
                    if (num == null || num.trim().isEmpty()) continue;
                    String ll = label == null ? "" : label.toLowerCase(java.util.Locale.ROOT);
                    if (ll.equals(ql)) { exact = num; break; }
                    if (ll.startsWith(ql)
                            && (prefixLabel == null || label.length() < prefixLabel.length())) {
                        prefix = num; prefixLabel = label;
                    }
                    if (anyLabel == null || label.length() < anyLabel.length()) {
                        any = num; anyLabel = label;
                    }
                }
                if (exact != null) return exact;
                if (prefix != null) return prefix;
                if (any != null) return any;
            }
        } catch (SecurityException ignored) {
        } catch (Exception ignored) {
        }
        return null;
    }
}
