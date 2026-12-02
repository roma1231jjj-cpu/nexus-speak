package com.local.aivoice;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * Reads incoming notifications and calls aloud through the assistant voice.
 * Calls are never suppressed by quiet hours. Notifications are deduplicated
 * per app and rate-limited; when the assistant is answering they wait in a
 * queue instead of being dropped.
 */
public final class Announcer {

    private static final class Item {
        final Context ctx;
        final String text;
        final String key;
        final boolean call;
        Item(Context c, String text, String key, boolean call) {
            this.ctx = c.getApplicationContext();
            this.text = text;
            this.key = key;
            this.call = call;
        }
    }

    private static TtsSpeaker speaker;
    private static String lastSig = "";
    private static final ArrayDeque<Item> queue = new ArrayDeque<>();
    private static final Map<String, Long> lastByKey = new HashMap<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile boolean draining = false;
    private static boolean retryPosted = false;
    private static long lastSpokenAt = 0;
    private static Runnable spokenGuard;
    /** id фразы, которую сейчас говорим: late-done чужой фразы очередь не сбросит */
    private static volatile String activeUtt;

    public static void announcement(Context c, String text) {
        announcement(c, text, "general", false);
    }

    private static void announcement(Context c, String text, String key, boolean call) {
        if (text == null || text.trim().isEmpty()) return;
        if (!SettingsStore.announceNotifications(c) && !SettingsStore.announceCalls(c)) return;
        long now = System.currentTimeMillis();
        synchronized (queue) {
            Long prev = lastByKey.get(key);
            long cooldown = call ? 5000 : 12000;
            if (prev != null && now - prev < cooldown) return;
            lastByKey.put(key, now);
            if (call) {
                // A ringing phone outranks notifications: drop queued chatter and
                // interrupt the current notification so the call is not missed.
                queue.removeIf(i -> !i.call);
                queue.addFirst(new Item(c, text.trim(), key, true));
            } else {
                if (queue.size() >= 8) queue.removeFirst();
                queue.addLast(new Item(c, text.trim(), key, false));
            }
        }
        if (call) {
            if (draining) {
                try { if (speaker != null) speaker.stop(); } catch (Throwable ignored) {}
                release(false);
            }
        }
        drain();
    }

    private static void drain() {
        final Item item;
        synchronized (queue) {
            if (draining || queue.isEmpty()) return;
            item = queue.peekFirst();
            // Notifications wait for the dialog to finish. A call is announced
            // immediately: the ringing window is short and missing it is worse.
            if (AssistantActivity.isBusy() && !item.call) {
                if (!retryPosted) {
                    retryPosted = true;
                    main.postDelayed(() -> { retryPosted = false; drain(); }, 1200);
                }
                return;
            }
            queue.removeFirst();
            draining = true;
        }
        // звонок в очереди немедленный: пауза между фразами нужна только болтовне
        long wait = item.call ? 0 : 1200 - (System.currentTimeMillis() - lastSpokenAt);
        if (wait > 0) {
            main.postDelayed(Announcer::drain, wait);
            synchronized (queue) { queue.addFirst(item); draining = false; }
            return;
        }
        speak(item);
    }

    private static void speak(Item item) {
        // объявления всегда идут «в обычном режиме» — иначе звук уходит в трубку
        BeepMuter.ensureNormalMode(item.ctx);
        String sig = SettingsStore.ttsEngine(item.ctx) + "|" + SettingsStore.voiceVolume(item.ctx) + "|"
                + SettingsStore.ttsRate(item.ctx) + "|" + SettingsStore.ttsPitch(item.ctx) + "|"
                + SettingsStore.ttsVoice(item.ctx) + "|" + CloudTts.provider(item.ctx);
        if (speaker == null || !sig.equals(lastSig)) {
            if (speaker != null) speaker.shutdown();
            speaker = new TtsSpeaker(item.ctx, SettingsStore.ttsEngine(item.ctx),
                    SettingsStore.voiceVolume(item.ctx), SettingsStore.ttsRate(item.ctx),
                    SettingsStore.ttsPitch(item.ctx), SettingsStore.ttsVoice(item.ctx),
                    () -> { });
            speaker.setUtteranceDoneListener(Announcer::onUtteranceDone);
            lastSig = sig;
        }
        lastSpokenAt = System.currentTimeMillis();
        activeUtt = null;
        if (spokenGuard != null) main.removeCallbacks(spokenGuard);
        spokenGuard = () -> {
            // if the engine never reports completion, do not block the queue forever
            if (!draining) return;
            try { if (speaker != null) speaker.stop(); } catch (Throwable ignored) {}
            release(false);
        };
        main.postDelayed(spokenGuard, Math.max(8000, item.text.length() * 90L + 5000));
        speaker.speak(item.text);
        activeUtt = speaker.lastUtteranceId();
    }

    private static void onUtteranceDone(String utteranceId) {
        // запоздавший done остановленной фразы не должен освобождать очередь:
        // busy сбрасывается только по совпадению utteranceId
        String id = activeUtt;
        if (id != null && !id.equals(utteranceId)) return;
        release(true);
    }

    private static void release(boolean cancelGuard) {
        if (cancelGuard && spokenGuard != null) {
            main.removeCallbacks(spokenGuard);
            spokenGuard = null;
        }
        activeUtt = null;
        synchronized (queue) { draining = false; }
        main.postDelayed(Announcer::drain, 250);
    }

    /** 23:00 - 08:00 по умолчанию тихо; звонки это правило не отключает. */
    private static boolean quietNow() {
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h >= 23 || h < 8;
    }

    public static void onNotification(Context c, String appLabel, String title, String text) {
        if (!SettingsStore.announceNotifications(c)) return;
        if (SettingsStore.announceQuiet(c) && quietNow()) return;
        if ("Нексус".equalsIgnoreCase(appLabel)) return;
        // не читаем пустые/системные «шумовые» уведомления и одинаковый текст
        String body = ((title == null ? "" : title) + " " + (text == null ? "" : text)).trim();
        if (body.isEmpty()) return;
        if (body.matches("(?i)^(проверка обновлений|обновление|charging|зарядка).*$")) return;
        StringBuilder sb = new StringBuilder();
        if (title != null && !title.isEmpty()) sb.append(title);
        if (text != null && !text.isEmpty()) {
            if (sb.length() > 0) sb.append(". ");
            sb.append(text);
        }
        String content = sb.toString().trim();
        String msg = appLabel == null || appLabel.isEmpty()
                ? L.t(c, "Уведомление: %s", content)
                : L.t(c, "Уведомление от %s: %s", appLabel, content);
        if (msg.length() > 220) msg = msg.substring(0, 220);
        String key = "n:" + (appLabel == null ? "" : appLabel) + ":" + body.hashCode();
        announcement(c, msg, key, false);
    }

    public static void onCall(Context c, String who) {
        if (!SettingsStore.announceCalls(c)) return;
        String name = who == null || who.trim().isEmpty() ? L.s("неизвестный номер") : who.trim();
        // Quiet hours suppress notifications only; a ringing phone is announced.
        announcement(c, L.t(c, "Звонит %s", name), "call:" + name, true);
    }

    public static void stop() {
        synchronized (queue) { queue.clear(); draining = false; }
        if (spokenGuard != null) {
            main.removeCallbacks(spokenGuard);
            spokenGuard = null;
        }
        try {
            if (speaker != null) speaker.shutdown();
        } catch (Throwable ignored) {}
        speaker = null;
        lastSig = "";
        activeUtt = null;
    }

    private Announcer() {}
}