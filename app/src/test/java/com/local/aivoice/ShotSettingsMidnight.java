package com.local.aivoice;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Кадр README: настройки, английский, midnight. Отдельный класс — чистый сандбокс Robolectric на кадр. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "en-rUS-w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ShotSettingsMidnight {
    @Test
    public void shot() throws Exception {
        ShotBase.assumeShots();
        ShotBase.snap(SettingsActivity.class, "midnight", "en", "en-settings-midnight", 1200);
    }
}
