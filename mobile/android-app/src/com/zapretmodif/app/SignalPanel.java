package com.zapretmodif.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.widget.LinearLayout;

/** Decorative field drawn at the current screen density, behind the VPN control. */
final class SignalPanel extends LinearLayout {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path wave = new Path();
    private final RectF area = new RectF();
    private final float density;
    private int accent = 0xff91aaff;
    private LinearGradient bgGrad;
    private RadialGradient glowGrad;
    private int cachedW = 0;
    private int cachedH = 0;

    SignalPanel(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
    }

    void tint(int color) {
        if (accent != color) {
            accent = color;
            rebuildShaders(getWidth(), getHeight());
            invalidate();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildShaders(w, h);
    }

    private void rebuildShaders(int w, int h) {
        if (w <= 0 || h <= 0) return;
        cachedW = w;
        cachedH = h;
        area.set(0, 0, w, h);
        int rgb = accent & 0xffffff;
        bgGrad = new LinearGradient(0, 0, w, h, 0xff18223a, 0xff101827, Shader.TileMode.CLAMP);
        glowGrad = new RadialGradient(w - 65 * density, h * .5f, w * .65f,
            0x52000000 | rgb, rgb, Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        if (bgGrad == null || glowGrad == null || cachedW != w || cachedH != h) {
            rebuildShaders(w, h);
        }
        float radius = 25 * density;
        int rgb = accent & 0xffffff;
        wave.reset();
        wave.addRoundRect(area, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(wave);
        ink.setStyle(Paint.Style.FILL);
        ink.setShader(bgGrad);
        canvas.drawRect(area, ink);
        ink.setShader(glowGrad);
        canvas.drawRect(area, ink);
        ink.setShader(null);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(.85f * density);
        for (int i = 0; i < 19; i++) {
            float t = i / 18f;
            wave.reset();
            wave.moveTo(-1, h * (.84f + t * .24f));
            wave.cubicTo(w * .35f, h * (1.22f - t * .48f), w * .57f, h * (.28f + t), w + 1, h * (.12f + t * .83f));
            ink.setColor(((int) (18 + 45 * t) << 24) | rgb);
            canvas.drawPath(wave, ink);
        }
        ink.setColor(0x45000000 | rgb);
        canvas.drawRoundRect(area, radius, radius, ink);
        canvas.restore();
    }
}
