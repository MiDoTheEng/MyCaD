package com.mycad.app;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

import java.util.Locale;

/** Small line-art tool icons drawn in code (24×24 design grid), so no image assets are needed. */
final class Icons extends Drawable {
    private final String key;
    private final int sizePx;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accent = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();

    Icons(String key, int sizePx) {
        this.key = key.toUpperCase(Locale.US);
        this.sizePx = sizePx;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(Ui.TEXT);
        accent.set(p);
        accent.setColor(Ui.ACCENT);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Ui.ACCENT);
    }

    static boolean has(String key) {
        switch (key.toUpperCase(Locale.US)) {
            case "LINE": case "PLINE": case "CIRCLE": case "ARC": case "RECTANGLE": case "POLYGON": case "POINT": case "TEXT":
            case "MOVE": case "COPY": case "ROTATE": case "SCALE": case "MIRROR": case "ERASE": case "OFFSET": case "TRIM":
            case "EXTEND": case "FILLET": case "CHAMFER": case "BREAK": case "JOIN": case "EXPLODE": case "STRETCH":
            case "ARRAYRECT": case "ARRAYPOLAR": case "DIMLINEAR": case "DIMALIGNED": case "DIMRADIUS": case "DIMDIAMETER":
            case "DIST": case "AREA": case "CALIBRATE": case "REVCLOUD": case "LEADER": case "UNDO": case "REDO":
            case "SAVE": case "OPEN": case "NEW": case "STOP": case "LAYERS": case "ZOOMEXT": case "PDF": case "DWF":
                return true;
            default: return false;
        }
    }

    @Override public int getIntrinsicWidth() { return sizePx; }
    @Override public int getIntrinsicHeight() { return sizePx; }
    @Override public void setAlpha(int a) { p.setAlpha(a); accent.setAlpha(a); fill.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    private void line(Canvas c, float x1, float y1, float x2, float y2, Paint pp) { c.drawLine(x1, y1, x2, y2, pp); }
    private void dot(Canvas c, float x, float y) { c.drawCircle(x, y, 1.6f, fill); }
    private void arrowHead(Canvas c, float x, float y, float ang) {
        double a = Math.toRadians(ang);
        path.reset();
        path.moveTo(x, y);
        path.lineTo((float) (x - 3.5 * Math.cos(a - 0.45)), (float) (y - 3.5 * Math.sin(a - 0.45)));
        path.lineTo((float) (x - 3.5 * Math.cos(a + 0.45)), (float) (y - 3.5 * Math.sin(a + 0.45)));
        path.close();
        c.drawPath(path, fill);
    }

    @Override public void draw(Canvas c) {
        android.graphics.Rect b = getBounds();
        c.save();
        c.translate(b.left, b.top);
        float k = b.width() / 24f;
        c.scale(k, k);
        p.setStrokeWidth(1.7f);
        accent.setStrokeWidth(1.7f);
        switch (key) {
            case "LINE": line(c, 4, 20, 20, 4, p); dot(c, 4, 20); dot(c, 20, 4); break;
            case "PLINE": path.reset(); path.moveTo(3, 19); path.lineTo(9, 7); path.lineTo(15, 16); path.lineTo(21, 5); c.drawPath(path, p); dot(c, 9, 7); dot(c, 15, 16); break;
            case "CIRCLE": c.drawCircle(12, 12, 8, p); dot(c, 12, 12); break;
            case "ARC": r.set(4, 6, 20, 22); c.drawArc(r, 180, 180, false, p); dot(c, 4, 14); dot(c, 20, 14); dot(c, 12, 6); break;
            case "RECTANGLE": c.drawRect(4, 7, 20, 17, p); dot(c, 4, 17); dot(c, 20, 7); break;
            case "POLYGON": path.reset(); for (int i = 0; i < 6; i++) { double a = Math.PI / 6 + i * Math.PI / 3; float x = (float) (12 + 8.5 * Math.cos(a)), y = (float) (12 + 8.5 * Math.sin(a)); if (i == 0) path.moveTo(x, y); else path.lineTo(x, y); } path.close(); c.drawPath(path, p); break;
            case "POINT": line(c, 8, 12, 16, 12, p); line(c, 12, 8, 12, 16, p); dot(c, 12, 12); break;
            case "TEXT": line(c, 5, 5, 19, 5, p); line(c, 12, 5, 12, 20, p); line(c, 9, 20, 15, 20, p); break;
            case "MOVE": line(c, 12, 3, 12, 21, p); line(c, 3, 12, 21, 12, p); arrowHead(c, 12, 3, -90); arrowHead(c, 12, 21, 90); arrowHead(c, 3, 12, 180); arrowHead(c, 21, 12, 0); break;
            case "COPY": c.drawRect(3, 9, 14, 20, p); c.drawRect(10, 4, 21, 15, accent); break;
            case "ROTATE": r.set(4, 4, 20, 20); c.drawArc(r, -60, 280, false, p); arrowHead(c, 16, 5.1f, -30); dot(c, 12, 12); break;
            case "SCALE": c.drawRect(3, 11, 13, 21, p); c.drawRect(3, 3, 21, 21, accent); line(c, 13, 11, 19, 5, p); arrowHead(c, 19, 5, -45); break;
            case "MIRROR": line(c, 12, 2, 12, 22, accent); path.reset(); path.moveTo(9, 6); path.lineTo(3, 18); path.lineTo(9, 18); path.close(); c.drawPath(path, p); path.reset(); path.moveTo(15, 6); path.lineTo(21, 18); path.lineTo(15, 18); path.close(); c.drawPath(path, p); break;
            case "ERASE": line(c, 5, 5, 19, 19, p); line(c, 19, 5, 5, 19, p); break;
            case "OFFSET": path.reset(); path.moveTo(3, 18); path.lineTo(3, 6); path.lineTo(15, 6); c.drawPath(path, p); path.reset(); path.moveTo(8, 18); path.lineTo(8, 11); path.lineTo(21, 11); c.drawPath(path, accent); break;
            case "TRIM": line(c, 3, 12, 10, 12, p); line(c, 10, 3, 10, 21, accent); line(c, 10, 12, 21, 12, dashed()); line(c, 15, 7, 21, 17, p); line(c, 21, 7, 15, 17, p); break;
            case "EXTEND": line(c, 3, 12, 11, 12, p); line(c, 11, 12, 18, 12, dashed()); line(c, 20, 3, 20, 21, accent); arrowHead(c, 18, 12, 0); break;
            case "FILLET": path.reset(); path.moveTo(4, 21); path.lineTo(4, 12); path.quadTo(4, 4, 12, 4); path.lineTo(21, 4); c.drawPath(path, p); r.set(4, 4, 20, 20); break;
            case "CHAMFER": path.reset(); path.moveTo(4, 21); path.lineTo(4, 11); path.lineTo(11, 4); path.lineTo(21, 4); c.drawPath(path, p); line(c, 4, 11, 11, 4, accent); break;
            case "BREAK": line(c, 3, 12, 9, 12, p); line(c, 15, 12, 21, 12, p); dot(c, 9, 12); dot(c, 15, 12); break;
            case "JOIN": line(c, 3, 16, 11, 8, p); line(c, 11, 8, 21, 16, accent); dot(c, 11, 8); break;
            case "EXPLODE": c.drawRect(8, 8, 16, 16, p); line(c, 12, 2, 12, 5, accent); line(c, 12, 19, 12, 22, accent); line(c, 2, 12, 5, 12, accent); line(c, 19, 12, 22, 12, accent); break;
            case "STRETCH": c.drawRect(3, 8, 12, 16, p); c.drawRect(12, 8, 21, 16, dashed()); arrowHead(c, 21, 12, 0); break;
            case "ARRAYRECT": for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) c.drawRect(3 + i * 7, 3 + j * 7, 7 + i * 7, 7 + j * 7, i + j == 0 ? accent : p); break;
            case "ARRAYPOLAR": for (int i = 0; i < 6; i++) { double a = i * Math.PI / 3; c.drawCircle((float) (12 + 8 * Math.cos(a)), (float) (12 + 8 * Math.sin(a)), 2.2f, i == 0 ? accent : p); } dot(c, 12, 12); break;
            case "DIMLINEAR": case "DIMALIGNED": line(c, 4, 20, 4, 8, p); line(c, 20, 20, 20, 8, p); line(c, 4, 11, 20, 11, accent); arrowHead(c, 4, 11, 180); arrowHead(c, 20, 11, 0); break;
            case "DIMRADIUS": c.drawCircle(12, 12, 8, p); line(c, 12, 12, 18, 6.3f, accent); arrowHead(c, 17.7f, 6.3f, -45); break;
            case "DIMDIAMETER": c.drawCircle(12, 12, 8, p); line(c, 6.3f, 17.7f, 17.7f, 6.3f, accent); arrowHead(c, 17.7f, 6.3f, -45); arrowHead(c, 6.3f, 17.7f, 135); break;
            case "DIST": line(c, 3, 16, 21, 16, p); line(c, 3, 12, 3, 20, p); line(c, 21, 12, 21, 20, p); for (int i = 6; i < 21; i += 3) line(c, i, 16, i, 13, p); break;
            case "AREA": path.reset(); path.moveTo(3, 19); path.lineTo(8, 4); path.lineTo(21, 9); path.lineTo(17, 20); path.close(); Paint f2 = new Paint(fill); f2.setAlpha(80); c.drawPath(path, f2); c.drawPath(path, p); break;
            case "CALIBRATE": line(c, 3, 18, 21, 18, p); for (int i = 3; i <= 21; i += 3) line(c, i, 18, i, i % 6 == 0 ? 12 : 15, p); arrowHead(c, 3, 6, 180); arrowHead(c, 21, 6, 0); line(c, 3, 6, 21, 6, accent); break;
            case "REVCLOUD": { Paint red = new Paint(p); red.setColor(0xFFFF5A50); for (int i = 0; i < 4; i++) { r.set(3 + i * 4.5f, 5, 8 + i * 4.5f, 10); c.drawArc(r, 180, 180, false, red); r.set(3 + i * 4.5f, 14, 8 + i * 4.5f, 19); c.drawArc(r, 0, 180, false, red); } r.set(1, 7.5f, 6, 16.5f); c.drawArc(r, 90, 180, false, red); r.set(18, 7.5f, 23, 16.5f); c.drawArc(r, -90, 180, false, red); break; }
            case "LEADER": line(c, 4, 20, 12, 8, p); line(c, 12, 8, 21, 8, p); arrowHead(c, 4, 20, 124); line(c, 14, 5, 21, 5, accent); break;
            case "UNDO": r.set(5, 6, 19, 20); c.drawArc(r, 200, 250, false, p); arrowHead(c, 5.4f, 10f, 100); break;
            case "REDO": r.set(5, 6, 19, 20); c.drawArc(r, 90, 250, false, p); arrowHead(c, 18.6f, 10f, 80); break;
            case "SAVE": c.drawRect(4, 4, 20, 20, p); c.drawRect(8, 4, 16, 10, accent); c.drawRect(7, 14, 17, 20, p); break;
            case "OPEN": path.reset(); path.moveTo(3, 19); path.lineTo(3, 6); path.lineTo(9, 6); path.lineTo(11, 8); path.lineTo(20, 8); path.lineTo(20, 19); path.close(); c.drawPath(path, p); line(c, 3, 12, 21, 12, accent); break;
            case "NEW": path.reset(); path.moveTo(6, 3); path.lineTo(14, 3); path.lineTo(19, 8); path.lineTo(19, 21); path.lineTo(6, 21); path.close(); c.drawPath(path, p); line(c, 12.5f, 11, 12.5f, 18, accent); line(c, 9, 14.5f, 16, 14.5f, accent); break;
            case "LAYERS": {
                for (int i = 0; i < 3; i++) {
                    path.reset();
                    float y = 7 + i * 5;
                    path.moveTo(12, y - 4); path.lineTo(21, y); path.lineTo(12, y + 4); path.lineTo(3, y); path.close();
                    c.drawPath(path, i == 0 ? accent : p);
                }
                break;
            }
            case "STOP": { Paint red = new Paint(fill); red.setColor(0xFFFF5A50); c.drawRect(6, 6, 18, 18, red); break; }
            case "ZOOMEXT": c.drawRect(3, 3, 21, 21, p); c.drawCircle(11, 11, 4.5f, accent); line(c, 14.5f, 14.5f, 18, 18, accent); break;
            case "PDF": path.reset(); path.moveTo(6, 3); path.lineTo(14, 3); path.lineTo(19, 8); path.lineTo(19, 21); path.lineTo(6, 21); path.close(); c.drawPath(path, p); line(c, 9, 13, 16, 13, accent); line(c, 9, 17, 14, 17, accent); break;
            case "DWF": c.drawRect(3, 5, 21, 19, p); line(c, 6, 15, 11, 9, accent); line(c, 11, 9, 18, 15, accent); break;
            default: break;
        }
        c.restore();
    }

    private Paint dashed() {
        Paint d = new Paint(p);
        d.setPathEffect(new android.graphics.DashPathEffect(new float[]{2f, 2f}, 0));
        d.setColor(Ui.TEXT_DIM);
        return d;
    }
}
