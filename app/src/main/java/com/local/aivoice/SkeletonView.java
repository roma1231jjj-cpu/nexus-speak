package com.local.aivoice;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/** Скелетон-загрузка v2: плоские блоки bg.skeleton, пульс альфы 1 -> 0.5 -> 1, без градиента. */
public class SkeletonView extends View {

    private static final long CYCLE_MS = 1200;
    private static final float[] WIDTHS = {1f, 0.8f, 0.45f};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private ValueAnimator anim;

    public SkeletonView(Context c) {
        this(c, null);
    }

    public SkeletonView(Context c, AttributeSet as) {
        super(c, as);
        paint.setColor(Ui.color(c, R.attr.nxSkeleton));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(CYCLE_MS);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setRepeatMode(ValueAnimator.REVERSE);
        anim.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        anim.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            setAlpha(0.5f + 0.5f * f);
        });
        anim.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        anim = null;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float row = getResources().getDisplayMetrics().density * 12f;
        float gap = getResources().getDisplayMetrics().density * 8f;
        float r = getResources().getDisplayMetrics().density * 4f;
        float w = getWidth();
        for (int i = 0; i < WIDTHS.length; i++) {
            float y = i * (row + gap);
            if (y + row > getHeight()) break;
            canvas.drawRoundRect(0, y, w * WIDTHS[i], y + row, r, r, paint);
        }
    }

    @Override
    protected void onMeasure(int wm, int hm) {
        float d = getResources().getDisplayMetrics().density;
        int h = Math.round(3 * 12 * d + 2 * 8 * d);
        setMeasuredDimension(resolveSize(Math.round(200 * d), wm), resolveSize(h, hm));
    }
}
