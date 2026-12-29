package com.earshub.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 极简开关：磨砂灰轨道 + 白色滑块，开启时轨道转深墨色。 */
public class ToggleView extends View {

    private boolean checked = false;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF track = new RectF();
    private final float density;

    public ToggleView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        setClickable(true);
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean value) {
        if (checked != value) {
            checked = value;
            invalidate();
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension((int) (42 * density), (int) (25 * density));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float radius = h / 2f;
        track.set(0, 0, w, h);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(checked ? 0xFF16181D : 0xFFE2E6EC);
        canvas.drawRoundRect(track, radius, radius, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f * density);
        paint.setColor(checked ? 0x33FFFFFF : 0xCCFFFFFF);
        canvas.drawRoundRect(track, radius, radius, paint);

        float knobRadius = radius - 2.4f * density;
        float cx = checked ? w - radius : radius;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x1A000000);
        canvas.drawCircle(cx, radius + 0.6f * density, knobRadius, paint);
        paint.setColor(0xFFFFFFFF);
        canvas.drawCircle(cx, radius, knobRadius, paint);
    }
}
