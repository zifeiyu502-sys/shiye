package cn.leafloop.app;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Small vector drawings. No images, fonts or icon packs are fetched at runtime. */
final class Art {
    static final int INK = 0xff142f2b, GREEN = 0xff116653, SOFT = 0xffe2f1e9,
        PALE = 0xfff5f7f3, MUTED = 0xff59716a, LINE = 0xffe5ebe5, WHITE = Color.WHITE,
        GOLD = 0xfff7ca63, RED = 0xffac462f;

    static final class Icon extends View {
        final String kind;
        final int color;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Icon(Context c, String kind, int color) {
            super(c); this.kind = kind; this.color = color;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas c) {
            c.save();
            float s = Math.min(getWidth(), getHeight()) / 24f;
            c.translate((getWidth() - 24 * s) / 2, (getHeight() - 24 * s) / 2);
            c.scale(s, s);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.85f);
            p.setColor(color); p.setStrokeJoin(Paint.Join.ROUND); p.setStrokeCap(Paint.Cap.ROUND);
            Path q = new Path();
            switch (kind) {
                case "tasks":
                    c.drawRoundRect(3, 4, 21, 20, 4, 4, p);
                    c.drawLine(7, 9, 17, 9, p); c.drawLine(7, 14, 13, 14, p); break;
                case "ai":
                    q.moveTo(10, 4); q.cubicTo(11, 10, 12, 12, 18, 13);
                    q.cubicTo(12, 14, 11, 16, 10, 22); q.cubicTo(9, 16, 8, 14, 2, 13);
                    q.cubicTo(8, 12, 9, 10, 10, 4); q.close();
                    c.drawLine(19, 2, 19, 8, p); c.drawLine(16, 5, 22, 5, p); break;
                case "time":
                    c.drawArc(3, 3, 21, 21, 215, 295, false, p);
                    q.moveTo(2.5f, 3); q.lineTo(3, 8); q.lineTo(8, 7.5f);
                    q.moveTo(12, 7); q.lineTo(12, 12); q.lineTo(15, 14); break;
                case "like":
                    q.moveTo(12, 20.5f); q.cubicTo(9, 18, 2, 13, 2, 8.7f);
                    q.cubicTo(2, 3, 8, 1.6f, 12, 6.8f); q.cubicTo(16, 1.6f, 22, 3, 22, 8.7f);
                    q.cubicTo(22, 13, 15, 18, 12, 20.5f); q.close(); break;
                case "save":
                    q.moveTo(12, 3.2f);
                    q.lineTo(14.7f, 8.8f); q.lineTo(20.9f, 9.7f);
                    q.lineTo(16.4f, 14.1f); q.lineTo(17.5f, 20.2f);
                    q.lineTo(12, 17.3f); q.lineTo(6.5f, 20.2f);
                    q.lineTo(7.6f, 14.1f); q.lineTo(3.1f, 9.7f);
                    q.lineTo(9.3f, 8.8f); q.close(); break;
                case "person":
                    c.drawCircle(9, 8, 3.8f, p); c.drawArc(2, 14, 16, 25, 180, 180, false, p);
                    c.drawLine(16, 11, 22, 11, p); c.drawLine(19, 8, 19, 14, p); break;
                case "chat":
                    q.moveTo(7, 19); q.lineTo(3.5f, 21); q.lineTo(4.5f, 16);
                    q.cubicTo(-2, 5, 14, -2, 20, 7); q.cubicTo(25, 15, 16, 23, 7, 19); q.close();
                    c.drawLine(9, 11, 15, 11, p); break;
                case "go":
                    q.moveTo(8, 5); q.lineTo(15, 12); q.lineTo(8, 19); break;
                case "play":
                    p.setStyle(Paint.Style.FILL);
                    q.moveTo(6, 4); q.quadTo(6, 2, 8, 3); q.lineTo(21, 11);
                    q.quadTo(22, 12, 21, 13); q.lineTo(8, 21); q.quadTo(6, 22, 6, 20); q.close(); break;
                case "stop":
                    p.setStyle(Paint.Style.FILL); c.drawRoundRect(4, 4, 20, 20, 3, 3, p); break;
                case "edit":
                    q.moveTo(4, 15); q.lineTo(16, 3); q.lineTo(21, 8); q.lineTo(9, 20);
                    q.lineTo(3, 21); q.close(); c.drawLine(13, 6, 18, 11, p); break;
                case "check":
                    q.moveTo(4, 12); q.lineTo(10, 18); q.lineTo(21, 6); break;
                case "help":
                    c.drawCircle(12, 12, 9, p); q.moveTo(9, 9); q.cubicTo(9, 5, 16, 6, 15, 10);
                    q.cubicTo(14.5f, 12, 12, 12, 12, 14); c.drawPoint(12, 17, p); break;
            }
            c.drawPath(q, p); c.restore();
        }
    }

    static final class Landscape extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path shape = new Path();
        Landscape(Context c) { super(c); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        void drawHill(Canvas c, int color, float... xy) {
            shape.reset(); shape.moveTo(0, xy[0]);
            for (int i = 1; i < xy.length; i += 4) shape.quadTo(xy[i], xy[i + 1], xy[i + 2], xy[i + 3]);
            shape.lineTo(360, 168); shape.lineTo(0, 168); shape.close();
            p.setColor(color); c.drawPath(shape, p);
        }
        void pine(Canvas c, float x, float y, float h, int color) {
            p.setColor(color);
            c.drawRect(x - h * .023f, y - h * .72f, x + h * .023f, y, p);
            shape.reset(); shape.moveTo(x, y - h);
            for (int k = 0; k < 3; k++) {
                float b = y - h * (.54f - .2f * k);
                shape.lineTo(x + h * (.115f + .046f * k), b);
                shape.lineTo(x + h * (.044f + .018f * k), b - h * .034f);
            }
            for (int k = 2; k >= 0; k--) {
                float b = y - h * (.54f - .2f * k);
                shape.lineTo(x - h * (.115f + .046f * k), b);
                shape.lineTo(x - h * (.044f + .018f * k), b - h * .034f);
            }
            shape.close(); c.drawPath(shape, p);
        }
        @Override protected void onDraw(Canvas c) {
            c.save();
            float r = 23 * getResources().getDisplayMetrics().density;
            shape.reset();
            shape.addRoundRect(new RectF(0, 0, getWidth(), getHeight()), r, r, Path.Direction.CW);
            c.clipPath(shape);
            c.scale(getWidth() / 360f, getHeight() / 168f);
            p.setShader(new LinearGradient(60, 50, 360, 96,
                new int[]{0xff10594e, 0xff207d6f, 0xff69ac91}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, 360, 168, p); p.setShader(null);
            p.setColor(0xffffd476); c.drawCircle(267, 69, 22, p);
            p.setColor(0x60fff6cc);
            c.drawRoundRect(286, 54, 332, 57, 2, 2, p); c.drawRoundRect(306, 48, 351, 50, 2, 2, p);
            c.drawRoundRect(198, 66, 258, 69, 2, 2, p);
            drawHill(c, 0xff76b391, 140, 100, 144, 185, 98, 229, 65, 253, 79, 282, 103, 322, 68, 338, 54, 360, 63);
            drawHill(c, 0xff388975, 148, 90, 140, 206, 102, 231, 95, 269, 107, 300, 87, 338, 79, 352, 73, 360, 75);
            drawHill(c, 0xff236e60, 148, 124, 125, 181, 92, 207, 84, 232, 108, 265, 126, 302, 110, 343, 92, 360, 99);
            drawHill(c, 0xff95c9ac, 166, 115, 151, 191, 123, 210, 115, 241, 115, 313, 117, 341, 112, 356, 110, 360, 110);
            p.setColor(0xffffdf91);
            for (int i = 0; i < 6; i++) {
                float dx = (i % 2 == 0 ? 0 : 6);
                c.drawRoundRect(261 - i * 2 + dx, 117 + i * 4, 278 + dx + i, 118 + i * 4, 1, 1, p);
            }
            drawHill(c, 0xff11584e, 132, 120, 97, 209, 119, 257, 129, 231, 135, 215, 150, 299, 154, 352, 155, 360, 153);
            for (int k = 0; k < 10; k++) pine(c, 148 + k * 7, 129 - k % 3 * 3, 22 + k % 4 * 4, 0xff155c4f);
            drawHill(c, 0xff0b493f, 123, 109, 113, 173, 140, 242, 177, 302, 138, 325, 124, 335, 128, 355, 126, 360, 118);
            for (int k = 0; k < 9; k++) pine(c, 301 + k * 8, 144 - k * 2, 23 + k % 3 * 6 + k * 3, 0xff0b493f);
            pine(c, 338, 139, 70, 0xff0b493f);
            p.setShader(new LinearGradient(0, 0, 225, 0, new int[]{0xff10594e, 0xf210594e, 0x0010594e},
                new float[]{0, .50f, 1}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, 228, 168, p); p.setShader(null);
            p.setColor(0xffe3f0d7); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.6f); p.setStrokeCap(Paint.Cap.ROUND);
            for (int k = 0; k < 3; k++) {
                float x = 201 + k * 17, y = k == 1 ? 34 : 44 - k * 3, a = k == 0 ? 6f : 4;
                shape.reset(); shape.moveTo(x - a, y - 2); shape.quadTo(x - 1, y - 2, x, y + 2); shape.quadTo(x + 1, y - 2, x + a, y - 2); c.drawPath(shape, p);
            }
            p.setStyle(Paint.Style.FILL); c.restore();
        }
    }
}
