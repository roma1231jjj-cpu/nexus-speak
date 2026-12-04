package com.local.aivoice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Looper;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Unit checks for wake matching, URL guards and language selection. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CoreTest {

    @After
    public void resetLanguage() {
        L.setLang(RuntimeEnvironment.getApplication(), "ru");
    }

    @Test
    public void wakeWordMatchesWholeWordAndEndings() {
        assertTrue(WakeService.containsWake("нексус"));
        assertTrue(WakeService.containsWake("нексуса"));
        assertTrue(WakeService.containsWake("эй, некси!"));
        assertTrue(WakeService.containsWake("hey nexus"));
        assertFalse(WakeService.containsWake("анекдоты"));
        assertFalse(WakeService.containsWake("нексусный"));
        assertFalse(WakeService.containsWake(""));
    }

    @Test
    public void wakeRestKeepsRequestAndDoesNotEatGreetingWords() {
        assertEquals("как дела", WakeService.extractRest("Нексус, как дела"));
        assertEquals("как дела", WakeService.extractRest("Нексус, привет, как дела"));
        assertEquals("nexus", WakeService.extractRest("Нексус hey nexus"));
        assertEquals("приветствие", WakeService.extractRest("Нексус приветствие"));
        assertEquals("history", WakeService.extractRest("Nexus history"));
    }

    @Test
    public void ttsLanguageFollowsText() {
        assertEquals("ru-RU", TtsSpeaker.languageTag("Привет, как дела?"));
        assertEquals("en-US", TtsSpeaker.languageTag("Hello, how are you?"));
        assertNull(TtsSpeaker.languageTag("12345"));
        assertTrue(TtsSpeaker.isEnglishText("Hello"));
        assertFalse(TtsSpeaker.isEnglishText("Привет"));
    }

    @Test
    public void llmUrlGuardRejectsUserinfoAndForeignSchemes() {
        assertNull(LlmClient.insecureUrl("https://api.example.com/v1"));
        assertNull(LlmClient.insecureUrl("http://localhost:1234/v1"));
        assertNotNull(LlmClient.insecureUrl("http://api.example.com/v1"));
        assertNotNull(LlmClient.insecureUrl("https://user:pass@api.example.com/v1"));
        assertNotNull(LlmClient.insecureUrl("javascript:alert(1)"));
        assertNotNull(LlmClient.insecureUrl("http://10.0.0.1@evil.example/v1"));
    }

    @Test
    public void webToolsHttpPolicy() {
        // открытый http наружу — отказ с советом перейти на https
        assertTrue(WebTools.openUrl("http://example.com/").contains("https"));
        // loopback политикой разрешён — ошибка будет сетевая, а не «локальные адреса»
        String loop = WebTools.openUrl("http://127.0.0.1:9/x");
        assertFalse(loop.contains("локальной сети"));
        assertTrue(WebTools.openUrl("file:///data/local/tmp/x").contains("не буду"));
    }

    @Test
    public void plainHttpAllowsPrivateIpRangesOnly() {
        assertTrue(Net.isPlainHttpAllowed("localhost"));
        assertTrue(Net.isPlainHttpAllowed("mybox.localhost"));
        assertTrue(Net.isPlainHttpAllowed("127.0.0.1"));
        assertTrue(Net.isPlainHttpAllowed("10.0.0.5"));
        assertTrue(Net.isPlainHttpAllowed("10.255.1.2"));
        assertTrue(Net.isPlainHttpAllowed("172.16.0.1"));
        assertTrue(Net.isPlainHttpAllowed("172.31.5.5"));
        assertTrue(Net.isPlainHttpAllowed("192.168.1.10"));
        assertFalse(Net.isPlainHttpAllowed("172.32.0.1"));
        assertFalse(Net.isPlainHttpAllowed("172.15.0.1"));
        assertFalse(Net.isPlainHttpAllowed("192.169.1.1"));
        assertFalse(Net.isPlainHttpAllowed("11.0.0.5"));
        assertFalse(Net.isPlainHttpAllowed("8.8.8.8"));
        assertFalse(Net.isPlainHttpAllowed(""));
        assertFalse(Net.isPlainHttpAllowed(null));
    }

    @Test
    public void plainHttpHostnameNeedsDnsAndNeverResolvesOnMainThread() throws Exception {
        assertTrue(Net.needsDns("lmstudio.local"));
        assertTrue(Net.needsDns("mybox.lan"));
        assertFalse(Net.needsDns("localhost"));
        assertFalse(Net.needsDns("192.168.1.10"));
        assertFalse(Net.needsDns("::1"));
        // имя хоста на потоке с лупером (как главный): без DNS, без исключения,
        // результат не «пропустить» — отказ до фонового резолва
        final Boolean[] onLooper = new Boolean[1];
        Thread t = new Thread(() -> {
            Looper.prepare();
            onLooper[0] = Net.isPlainHttpAllowed("mybox.invalid");
        });
        t.start();
        t.join(5000);
        assertEquals(Boolean.FALSE, onLooper[0]);
        // на потоке без лупера делается честный резолв: зарезервированный
        // домен .invalid не существует, получает отказ
        assertFalse(Net.isPlainHttpAllowed("mybox.invalid"));
        // loopback по имени хоста разрешён
        assertTrue(Net.isPlainHttpAllowed("localhost"));
    }

    @Test
    public void checkUrlResolvesHostnameOffMainThread() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        L.setLang(c, "ru");
        // https — без DNS и синхронно
        final String[] httpsErr = new String[1];
        LlmClient.checkUrl("https://api.example.com/v1", e -> httpsErr[0] = e);
        assertNull(httpsErr[0]);
        // http с литеральным IP — синхронно
        final String[] ipErr = new String[1];
        LlmClient.checkUrl("http://192.168.1.10:1234/v1", e -> ipErr[0] = e);
        assertNull(ipErr[0]);
        // http с именем хоста — резолв в фоновом потоке, колбэк приходит асинхронно:
        // несуществующий домен даёт отказ, но без NetworkOnMainThreadException
        final java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(1);
        final String[] hostErr = new String[1];
        LlmClient.checkUrl("http://mybox.invalid:11434/v1", e -> {
            hostErr[0] = e;
            latch.countDown();
        });
        assertTrue(latch.await(15, java.util.concurrent.TimeUnit.SECONDS));
        assertNotNull(hostErr[0]);
        assertTrue(hostErr[0].contains("локальной сети"));
    }

    @Test
    public void plainHttpRejectionTextIsClean() {
        Context c = RuntimeEnvironment.getApplication();
        L.setLang(c, "ru");
        String ru = Net.plainHttpRejection();
        assertFalse(ru.contains(" ,"));
        assertTrue(ru.contains("локальной сети, для интернета"));
        L.setLang(c, "en");
        String en = Net.plainHttpRejection();
        assertFalse(en.contains(" ,"));
        assertTrue(en.contains("https"));
        assertFalse(en.contains("локальной сети"));
        L.setLang(c, "ru");
    }

    @Test
    public void englishUiTranslatesBuiltInPersonaOnly() {
        Context c = RuntimeEnvironment.getApplication();
        L.setLang(c, "en");
        SettingsStore.p(c).edit()
                .putString("promptName", "Максимально кратко")
                .putString("system", PromptTemplates.builtInText("Максимально кратко"))
                .apply();
        assertTrue(PromptTemplates.effectiveText(c).startsWith("Answer as briefly"));
        SettingsStore.p(c).edit().putString("system", "Мой собственный стиль").apply();
        assertEquals("Мой собственный стиль", PromptTemplates.effectiveText(c));
        SettingsStore.p(c).edit()
                .putString("system", PromptTemplates.builtInText("Максимально кратко")).apply();
        L.setLang(c, "ru");
        assertEquals(PromptTemplates.builtInText("Максимально кратко"),
                PromptTemplates.effectiveText(c));
    }
}
