package cn.leafloop.app;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Small vector drawings for 星火 (Spark). No images, fonts or icon packs are fetched at runtime. */
final class Art {
    // 星火主题配色体系（保持原字段名兼容 MainActivity）
    static final int INK = 0xff1a1423, GREEN = 0xffe85d04, SOFT = 0xfffff1e0,
        PALE = 0xfffaf7f2, MUTED = 0xff6b5e7a, LINE = 0xffefe7dd, WHITE = Color.WHITE,
        GOLD = 0xffffb703, RED = 0xffd62828;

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

    /** 星火主题顶部卡片：暗夜星穹、炽热星火主星芒、流光星轨与飞升余烬 */
    static final class Landscape extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path shape = new Path();
        Landscape(Context c) { super(c); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }

        private void drawSparkStar(Canvas c, float cx, float cy, float r, int color) {
            shape.reset();
            float inner = r * 0.24f;
            shape.moveTo(cx, cy - r);
            shape.quadTo(cx + inner * 0.5f, cy - inner * 0.5f, cx + r, cy);
            shape.quadTo(cx + inner * 0.5f, cy + inner * 0.5f, cx, cy + r);
            shape.quadTo(cx - inner * 0.5f, cy + inner * 0.5f, cx - r, cy);
            shape.quadTo(cx - inner * 0.5f, cy - inner * 0.5f, cx, cy - r);
            shape.close();
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            c.drawPath(shape, p);
        }

        private void drawWave(Canvas c, int color, float... xy) {
            shape.reset();
            shape.moveTo(0, xy[0]);
            for (int i = 1; i < xy.length; i += 4) {
                shape.quadTo(xy[i], xy[i + 1], xy[i + 2], xy[i + 3]);
            }
            shape.lineTo(360, 168);
            shape.lineTo(0, 168);
            shape.close();
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            c.drawPath(shape, p);
        }

        @Override protected void onDraw(Canvas c) {
            c.save();
            float r = 23 * getResources().getDisplayMetrics().density;
            shape.reset();
            shape.addRoundRect(new RectF(0, 0, getWidth(), getHeight()), r, r, Path.Direction.CW);
            c.clipPath(shape);
            c.scale(getWidth() / 360f, getHeight() / 168f);

            // 1. 暗夜星穹渐变背景
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(20, 10, 355, 160,
                new int[]{0xff141022, 0xff26162c, 0xff4a2127}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, 360, 168, p);
            p.setShader(null);

            // 2. 右侧主星火径向光晕
            p.setShader(new RadialGradient(284, 66, 78,
                new int[]{0x75ff9f1c, 0x2eff5400, 0x00ff5400},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(284, 66, 78, p);
            p.setShader(null);

            // 3. 星火轨道弧线
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.2f);
            p.setColor(0x38ffbe0b);
            c.drawArc(new RectF(185, -18, 385, 148), 115, 140, false, p);
            p.setColor(0x22ff8c42);
            c.drawArc(new RectF(158, -36, 405, 166), 120, 130, false, p);

            // 4. 划破夜空的流星尾迹
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(2.2f);
            p.setShader(new LinearGradient(210, 36, 266, 56,
                new int[]{0x00ffb703, 0xd9ffd166}, null, Shader.TileMode.CLAMP));
            c.drawLine(210, 36, 266, 56, p);
            p.setShader(null);

            // 5. 暗夜远山剪影（呼应星火燎原大地轮廓）
            drawWave(c, 0xff2c1726, 136, 110, 128, 195, 116, 248, 102, 305, 118, 360, 104);
            drawWave(c, 0xff1e1120, 148, 125, 138, 215, 128, 275, 134, 325, 118, 360, 122);

            // 6. 核心主星火（金色外芒 + 炽白内芯）
            drawSparkStar(c, 284, 66, 24, 0xffff9f1c);
            drawSparkStar(c, 284, 66, 12, 0xfffff8e7);

            // 7. 伴星与飞升余烬火星
            drawSparkStar(c, 242, 42, 8.5f, 0xffffd166);
            drawSparkStar(c, 324, 38, 7.0f, 0xffffb703);
            drawSparkStar(c, 316, 98, 9.5f, 0xffff8c42);
            drawSparkStar(c, 250, 96, 6.0f, 0xffffd166);

            p.setStyle(Paint.Style.FILL);
            float[][] embers = {
                {230, 82, 2.2f, 0xffffb703},
                {268, 30, 1.8f, 0xfffff3b0},
                {336, 68, 2.4f, 0xffff8c42},
                {296, 112, 2.0f, 0xffffd166},
                {218, 60, 1.6f, 0xffff9f1c},
                {274, 92, 1.7f, 0xfffff3b0},
                {342, 88, 1.5f, 0xffffb703}
            };
            for (float[] e : embers) {
                p.setColor((int) e[3]);
                c.drawCircle(e[0], e[1], e[2], p);
            }

            // 8. 左侧文字保护渐变遮罩（保证 MainActivity 左侧标题清晰可读）
            p.setShader(new LinearGradient(0, 0, 228, 0,
                new int[]{0xff141022, 0xf2141022, 0x00141022},
                new float[]{0, .52f, 1}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, 228, 168, p);
            p.setShader(null);

            c.restore();
        }
    }
}
