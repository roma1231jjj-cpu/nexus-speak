package com.local.aivoice;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;

/** Спокойный первый кадр: плоский фон и имя приложения, без анимаций. */
public class SplashActivity extends AppCompatActivity {

    private static final String SKIP_KEY = "splashShown";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        int mode = Ui.nightMode(this);
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode);
        }
        Ui.applyTheme(this);
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);

        FrameLayout root = new FrameLayout(this);
        TextView name = new TextView(this);
        name.setText("Nexus Speak");
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setTextColor(Ui.color(this, R.attr.nxTextMain));
        root.addView(name, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        setContentView(root);

        long delay = 350L;
        long last = getSharedPreferences("settings", 0).getLong("lastSplash", 0L);
        if (last > 0 && System.currentTimeMillis() - last < 5L * 60L * 1000L) delay = 150L;
        root.postDelayed(this::goNext, delay);
    }

    public static void applyTheme(AppCompatActivity act) {
        int mode = Ui.nightMode(act);
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode);
        }
    }

    private void goNext() {
        if (isFinishing()) return;
        getSharedPreferences("settings", 0).edit()
                .putBoolean(SKIP_KEY, true)
                .putLong("lastSplash", System.currentTimeMillis())
                .apply();
        Intent i = new Intent(this, MainActivity.class);
        startActivity(i);
        finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }
}
