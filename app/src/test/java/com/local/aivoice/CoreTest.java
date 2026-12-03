package com.local.aivoice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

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
