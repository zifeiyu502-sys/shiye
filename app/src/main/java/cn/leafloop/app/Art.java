package cn.leafloop.app;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Small vector drawings. No images, fonts or icon packs are fetched at runtime. */
final class Art {
    static final int INK = 0xff2e241f, GREEN = 0xff9b3b1e, SOFT = 0xffffe7d7,
        PALE = 0xfffff7ef, MUTED = 0xff6e5148, LINE = 0xfff0ded2, WHITE = Color.WHITE,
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
        @Override protected void onDraw(Canvas c) {
            c.save();
            final float r = 23 * getResources().getDisplayMetrics().density;
            shape.reset();
            shape.addRoundRect(new RectF(0, 0, getWidth(), getHeight()), r, r, Path.Direction.CW);
            c.clipPath(shape);
            c.scale(getWidth() / 360f, getHeight() / 168f);
            p.setShader(new LinearGradient(30, 4, 364, 164,
                    new int[]{0xff171420, 0xff2e1b29, 0xff722d20}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, 360, 168, p);
            p.setShader(new RadialGradient(304, 123, 100,
                    new int[]{0xbaff681f, 0x35ff8d3d, 0x00ff8d3d}, null, Shader.TileMode.CLAMP));
            c.drawRect(190, 0, 360, 168, p);
            p.setShader(null);
            for (int k = 0; k < 34; k++) {
                float x = 195 + (k * 43) % 165, y = 11 + (k * 29) % 147;
                p.setColor(k % 4 == 0 ? 0xd9ffd79b : 0x58ff9f62);
                c.drawCircle(x, y, k % 4 == 0 ? 1.65f : .9f, p);
            }
            c.save();
            c.translate(282, 108);
            c.rotate(-18);
            p.setColor(0xffffa45f); spark(c, 30);
            p.setColor(0xffffe1ad); spark(c, 19);
            p.setColor(0xfffff7d2); spark(c, 10);
            c.restore();
            p.setColor(0xffffbd70);
            c.save(); c.translate(326, 71); spark(c, 9); c.restore();
            c.save(); c.translate(249, 147); spark(c, 6); c.restore();
            c.restore();
        }

        private void spark(Canvas c, float r) {
            shape.reset();
            shape.moveTo(0, -r); shape.quadTo(r * .11f, -r * .12f, r, 0);
            shape.quadTo(r * .12f, r * .11f, 0, r);
            shape.quadTo(-r * .11f, r * .12f, -r, 0);
            shape.quadTo(-r * .12f, -r * .11f, 0, -r);
            shape.close();
            c.drawPath(shape, p);
        }
    }
}
