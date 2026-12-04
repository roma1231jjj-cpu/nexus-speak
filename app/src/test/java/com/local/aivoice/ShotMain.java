package com.local.aivoice;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Кадр README: главный экран, английский, dark. Отдельный класс — чистый сандбокс Robolectric на кадр. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "en-rUS-w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ShotMain {
    @Test
    public void shot() throws Exception {
        ShotBase.assumeShots();
        ShotBase.snap(MainActivity.class, "dark", "en", "en-main-dark", 2600);
    }
}
