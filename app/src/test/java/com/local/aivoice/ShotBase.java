package com.local.aivoice;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.view.View.MeasureSpec;

import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;

import java.io.File;
import java.io.FileOutputStream;

/** Общая механика генератора README-скриншотов (./gradlew shots). */
final class ShotBase {

    private ShotBase() {
    }

    static void assumeShots() {
        org.junit.Assume.assumeTrue("генератор скриншотов, не тест — запуск: ./gradlew shots",
                "1".equals(System.getenv("NEXUS_SHOTS")) || Boolean.getBoolean("nexus.shots"));
    }

    /** Собирает активность в теме и языке, рисует её в PNG 1080×2340 в ~/speak-shots. */
    static void snap(Class<? extends Activity> cls, String theme, String lang, String name,
            long waitMs) throws Exception {
        Context ctx = RuntimeEnvironment.getApplication();
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
                .clear()
                .putString("theme", theme)
                .putString("lang", lang)
                .apply();
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode("frost".equals(theme)
                ? androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
                : androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES);

        Activity activity = Robolectric.buildActivity(cls).setup().get();
        Thread.sleep(waitMs);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();

        View root = activity.getWindow().getDecorView();
        root.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(2340, MeasureSpec.EXACTLY));
        root.layout(0, 0, 1080, 2340);
        Bitmap bmp = Bitmap.createBitmap(1080, 2340, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        canvas.drawColor(Ui.color(activity, R.attr.nxBg));
        root.draw(canvas);

        File dir = new File(System.getProperty("user.home"), "speak-shots");
        dir.mkdirs();
        try (FileOutputStream fos = new FileOutputStream(new File(dir, name + ".png"))) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
        }
        System.out.println("SHOT " + name + ".png");
    }
}
