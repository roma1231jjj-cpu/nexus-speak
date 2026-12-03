package com.local.aivoice;

import android.content.Context;
import android.database.Cursor;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.telecom.TelecomManager;

/**
 * «Автоответчик»: если владелец не берёт трубку N секунд, Нексус принимает
 * звонок, включает громкую связь, произносит приветствие и (по настройке)
 * кладёт трубку. Услышать ответ абонента телефон не даёт без root, поэтому
 * это именно автоответчик, а не полноценный разговор.
 *
 * By default only saved contacts are answered: silently accepting a call from
 * an unknown number and playing a greeting leaks the owner's voice to anyone.
 */
public final class AutoAnswer {

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static boolean answeredByUs = false;
    private static Runnable pending;
    private static String pendingNumber;
    private static boolean pendingAllowed;
    private static TtsSpeaker greetingTts;
    private static Runnable hangupTimer;

    public static void onRinging(final Context c, final String number) {
        cancel();
        if (!SettingsStore.callAnswer(c)) return;
        pendingNumber = number;
        pendingAllowed = mayAnswer(c, number);
        if (!pendingAllowed) return;
        long delay = Math.max(2, SettingsStore.callAnswerDelay(c)) * 1000L;
        pending = () -> pickUp(c);
        main.postDelayed(pending, delay);
    }

    /** The user answered manually or the call ended: cancel our delayed answer. */
    public static void onOffhook(Context c) {
        if (answeredByUs) return; // OFFHOOK is our own acceptRingingCall()
        cancel();
    }

    public static void onIdle(Context c) {
        cancel();
        if (answeredByUs) {
            answeredByUs = false;
            releaseAudio(c);
        }
        shutdownGreeting();
        pendingNumber = null;
        pendingAllowed = false;
    }

    private static void cancel() {
        if (pending != null) {
            main.removeCallbacks(pending);
            pending = null;
        }
        if (hangupTimer != null) {
            main.removeCallbacks(hangupTimer);
            hangupTimer = null;
        }
    }

    private static boolean mayAnswer(Context c, String number) {
        if (!SettingsStore.callContactsOnly(c)) return true;
        return isKnownContact(c, number);
    }

    private static boolean isKnownContact(Context c, String number) {
        if (number == null || number.trim().isEmpty()) return false;
        if (androidx.core.content.ContextCompat.checkSelfPermission(c,
                android.Manifest.permission.READ_CONTACTS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        Cursor cur = null;
        try {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(number));
            cur = c.getContentResolver().query(uri,
                    new String[]{ContactsContract.PhoneLookup._ID}, null, null, null);
            return cur != null && cur.moveToFirst();
        } catch (Throwable t) {
            Log.debug(c, "белый список: не прочитал контакты", t);
            return false;
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable ignored) {}
        }
    }

    private static void pickUp(Context c) {
        pending = null;
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (tm == null || am == null) return;
            if (am.getMode() == AudioManager.MODE_IN_CALL) return; // уже ответили
            if (!pendingAllowed) return;

            if (androidx.core.content.ContextCompat.checkSelfPermission(c,
                    android.Manifest.permission.ANSWER_PHONE_CALLS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return;
            }
            tm.acceptRingingCall();
            answeredByUs = true;

            main.postDelayed(() -> {
                try { am.setSpeakerphoneOn(true); }
                catch (Throwable t) { Log.debug(c, "громкая связь не включилась", t); }
                String greeting = SettingsStore.callGreeting(c);
                shutdownGreeting();
                greetingTts = new TtsSpeaker(c, SettingsStore.ttsEngine(c),
                        SettingsStore.voiceVolume(c), () -> {
                            if (SettingsStore.callAutoHangup(c)) hangUp(c);
                        });
                greetingTts.speak(greeting);
                // страховка: если TTS не отработал — всё равно завершаем
                hangupTimer = () -> {
                    if (SettingsStore.callAutoHangup(c)) hangUp(c);
                };
                main.postDelayed(hangupTimer, 20000);
            }, 1200);
        } catch (Throwable t) {
            Log.debug(c, "не принял входящий звонок", t);
        }
    }

    private static void shutdownGreeting() {
        if (greetingTts != null) {
            try { greetingTts.shutdown(); } catch (Throwable ignored) {}
            greetingTts = null;
        }
        if (hangupTimer != null) {
            main.removeCallbacks(hangupTimer);
            hangupTimer = null;
        }
    }

    private static void hangUp(Context c) {
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null) return;
            if (androidx.core.content.ContextCompat.checkSelfPermission(c,
                    android.Manifest.permission.ANSWER_PHONE_CALLS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return;
            }
            tm.endCall();
        } catch (Throwable t) {
            Log.debug(c, "не удалось завершить звонок", t);
        } finally {
            answeredByUs = false;
            shutdownGreeting();
            releaseAudio(c);
        }
    }

    private static void releaseAudio(Context c) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) am.setSpeakerphoneOn(false);
        } catch (Throwable ignored) {
        }
    }

    private AutoAnswer() {}
}