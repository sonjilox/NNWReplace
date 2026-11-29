package dev.nnwreplace;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

final class SignalDiagram extends View {
    private static final int INK = Color.rgb(52, 54, 44);
    private static final int GRID = Color.rgb(179, 166, 139);
    private static final int SIGNAL = Color.rgb(178, 56, 29);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path trace = new Path();
    private final boolean connected;

    SignalDiagram(Context context, boolean connected) {
        super(context);
        this.connected = connected;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float scale = Math.min(getWidth(), getHeight()) / 110f;
        canvas.save();
        canvas.translate((getWidth() - 110 * scale) / 2, (getHeight() - 110 * scale) / 2);
        canvas.scale(scale, scale);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(GRID);
        for (int y = 5; y <= 105; y += 5) {
            for (int x = 5; x <= 105; x += 5) canvas.drawCircle(x, y, .53f, paint);
        }

        paint.setStrokeWidth(1.5f);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        line(canvas, INK, 7, 28, 27, 28, 36, 37);
        line(canvas, INK, 11, 66, 22, 66, 36, 52);
        line(canvas, INK, 29, 97, 29, 77, 42, 65);
        line(canvas, INK, 87, 10, 87, 22, 74, 35);
        line(canvas, INK, 103, 40, 92, 40, 74, 50);
        line(canvas, connected ? SIGNAL : INK, 74, 62, 88, 76, 103, 76);
        line(canvas, connected ? SIGNAL : INK, 63, 66, 63, 83, 78, 98);

        paint.setColor(INK);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawRoundRect(36, 32, 75, 67, 4, 4, paint);
        canvas.drawRoundRect(42, 38, 69, 61, 2, 2, paint);
        line(canvas, SIGNAL, 45, 50, 50, 50, 53, 44, 57, 55, 60, 50, 66, 50);

        for (int[] pin : new int[][]{{7, 28}, {11, 66}, {29, 97}, {87, 10},
                {103, 40}, {103, 76}, {78, 98}}) {
            paint.setColor(connected && pin[1] >= 76 && pin[0] >= 78 ? SIGNAL : INK);
            canvas.drawCircle(pin[0], pin[1], 2.6f, paint);
        }
        canvas.restore();
    }

    private void line(Canvas canvas, int color, int... points) {
        trace.rewind();
        trace.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) trace.lineTo(points[i], points[i + 1]);
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawPath(trace, paint);
    }
}
