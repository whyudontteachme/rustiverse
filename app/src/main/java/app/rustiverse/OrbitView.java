package app.rustiverse;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/**
 * Tanda orbit Rustiverse: tiga cincin tumpang tindih, satu titik aksen.
 * Warna cincin mengikuti tema aktif;
 * identitas visual yang sama dipakai ikon aplikasi dan website.
 */
final class OrbitView extends View {

    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Theme theme;

    OrbitView(Context context, Theme theme) {
        super(context);
        this.theme = theme;
        ring.setStyle(Paint.Style.STROKE);
        dot.setStyle(Paint.Style.FILL);
        setContentDescription(Strings.t(context, "logo_cd"));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float unit = Math.min(w, h) / 108f;
        ring.setStrokeWidth(7f * unit);

        ring.setColor(theme.logo1);
        canvas.drawCircle(38f * unit, 42f * unit, 17f * unit, ring);
        ring.setColor(theme.logo2);
        canvas.drawCircle(70f * unit, 42f * unit, 17f * unit, ring);
        ring.setColor(theme.logo3);
        canvas.drawCircle(54f * unit, 68f * unit, 18f * unit, ring);

        dot.setColor(theme.logo2);
        canvas.drawCircle(54f * unit, 54f * unit, 6f * unit, dot);
    }
}
