package com.mycad.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import com.mycad.core.cmd.CommandProcessor;
import com.mycad.core.geom.BBox;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Layer;
import com.mycad.core.snap.SnapEngine;
import com.mycad.core.snap.SnapType;

import java.util.ArrayList;
import java.util.List;

/**
 * The drawing workspace. World coordinates are doubles with +Y up; the view transform is
 *   sx = x * scale + offX,   sy = -y * scale + offY
 * and is applied in double precision before handing floats to Skia, so large project
 * coordinates (e.g. site grids at 500 000 mm) do not jitter.
 *
 * Gestures: two fingers pan / pinch-zoom · tap = pick point or select · one-finger drag =
 * window (→) / crossing (←) selection when idle, or an offset aiming cursor while a command
 * asks for a point · mouse wheel zoom · middle-drag pan · right-click = Enter · stylus / mouse
 * hover shows the crosshair and snap markers. Redraws only on input (no render loop) to save battery.
 */
final class CadView extends View {

    interface Host {
        void onViewChanged();      // cursor / zoom moved: update status bar
        void onEdited();           // something may have changed in the drawing or the selection
    }

    private Doc doc;
    private Host host;

    double scale = 0.05, offX, offY;
    boolean lineweightDisplay = true;

    private Vec2 cursor;                    // world, after snapping
    private SnapEngine.Result snap;
    private boolean cursorVisible;

    // gesture state
    private static final int NONE = 0, TAP = 1, WINDOW = 2, AIM = 3, PAN = 4, MOUSE_PAN = 5;
    private int mode = NONE;
    private float downX, downY, lastX, lastY;
    private float gLastMidX, gLastMidY, gLastDist;
    private boolean fingerInput;
    private final float touchSlop;
    private final float aimOffset;

    // paints, reused (no allocations while drawing)
    private final Paint pEnt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pSel = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pGrip = new Paint();
    private final Paint pPrev = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pGrid = new Paint();
    private final Paint pGridMajor = new Paint();
    private final Paint pAxis = new Paint();
    private final Paint pCross = new Paint();
    private final Paint pSnap = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLabel = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLabelBg = new Paint();
    private final Paint pWinFill = new Paint();
    private final Paint pWinLine = new Paint();
    private final Paint pTrack = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final List<Entity> previewList = new ArrayList<>();
    private final List<Entity.KeyPoint> kp = new ArrayList<>();
    private final float density;

    CadView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(c).getScaledTouchSlop();
        aimOffset = 70 * density;
        setFocusable(true);
        setFocusableInTouchMode(false);
        setBackgroundColor(Ui.BG_CANVAS);

        pEnt.setStyle(Paint.Style.STROKE);
        pEnt.setStrokeCap(Paint.Cap.ROUND);
        pEnt.setStrokeJoin(Paint.Join.ROUND);
        pText.setStyle(Paint.Style.FILL);
        pSel.setStyle(Paint.Style.STROKE);
        pSel.setColor(0xFF6EC1FF);
        pSel.setStrokeWidth(2.5f * density);
        pSel.setPathEffect(new DashPathEffect(new float[]{8 * density, 5 * density}, 0));
        pGrip.setColor(0xFF2F7DE1);
        pGrip.setStyle(Paint.Style.FILL);
        pPrev.setStyle(Paint.Style.STROKE);
        pPrev.setColor(0xFFB8C4D0);
        pPrev.setStrokeWidth(1.2f * density);
        pPrev.setPathEffect(new DashPathEffect(new float[]{6 * density, 4 * density}, 0));
        pGrid.setColor(0xFF262C33);
        pGrid.setStrokeWidth(1);
        pGridMajor.setColor(0xFF2F3740);
        pGridMajor.setStrokeWidth(1);
        pAxis.setStrokeWidth(1.5f * density);
        pCross.setColor(0xFFE6E8EB);
        pCross.setStrokeWidth(1);
        pSnap.setStyle(Paint.Style.STROKE);
        pSnap.setColor(0xFF45D483);
        pSnap.setStrokeWidth(2 * density);
        pLabel.setColor(0xFF1E2329);
        pLabel.setTextSize(11 * density);
        pLabelBg.setColor(0xFFF5C13F);
        pWinFill.setStyle(Paint.Style.FILL);
        pWinLine.setStyle(Paint.Style.STROKE);
        pWinLine.setStrokeWidth(1.5f * density);
        pTrack.setColor(0xFF45D483);
        pTrack.setStrokeWidth(1);
        pTrack.setPathEffect(new DashPathEffect(new float[]{4 * density, 4 * density}, 0));
    }

    void setHost(Host h) { host = h; }

    void setDoc(Doc d) {
        doc = d;
        snap = null;
        cursorVisible = false;
        if (Double.isNaN(d.scale)) {
            post(this::zoomExtents);
        } else {
            scale = d.scale; offX = d.offX; offY = d.offY;
        }
        invalidate();
    }

    private void saveView() {
        if (doc != null) { doc.scale = scale; doc.offX = offX; doc.offY = offY; }
    }

    // ------------------------------------------------------------ transforms
    float sx(double x) { return (float) (x * scale + offX); }
    float sy(double y) { return (float) (-y * scale + offY); }
    Vec2 toWorld(float px, float py) { return new Vec2((px - offX) / scale, -(py - offY) / scale); }
    Vec2 cursorWorld() { return cursor; }
    SnapType snapType() { return snap == null ? null : snap.type; }

    BBox visibleWorld() {
        Vec2 a = toWorld(0, getHeight()), b = toWorld(getWidth(), 0);
        return BBox.of(a, b);
    }

    void zoomExtents() {
        if (doc == null || getWidth() == 0) return;
        BBox ext = doc.drawing().extents();
        if (ext.isEmpty()) {
            double w = com.mycad.core.model.Units.METERS.convert(10, doc.drawing().units); // 10 m wide view
            ext = new BBox(0, 0, w, w * getHeight() / Math.max(1, getWidth()));
        }
        double w = Math.max(ext.width(), 1e-6), h = Math.max(ext.height(), 1e-6);
        scale = Math.min(getWidth() * 0.9 / w, getHeight() * 0.9 / h);
        Vec2 c = ext.center();
        offX = getWidth() / 2.0 - c.x * scale;
        offY = getHeight() / 2.0 + c.y * scale;
        saveView();
        invalidate();
        if (host != null) host.onViewChanged();
    }

    void zoomBy(double k, float px, float py) {
        double ns = Math.max(1e-9, Math.min(1e9, scale * k));
        k = ns / scale;
        offX = px - (px - offX) * k;
        offY = py - (py - offY) * k;
        scale = ns;
        saveView();
        invalidate();
    }

    void zoomCenter(double k) { zoomBy(k, getWidth() / 2f, getHeight() / 2f); if (host != null) host.onViewChanged(); }

    private double apertureWorld() { return (fingerInput ? 26 : 14) * density / scale; }

    // ----------------------------------------------------------------- input
    private void updateCursor(float px, float py) {
        if (doc == null) return;
        CommandProcessor p = doc.proc;
        Vec2 raw = toWorld(px, py);
        Vec2 base = p.active() != null && !p.active().selecting() ? p.active().base() : null;
        if (p.active() != null && !p.active().selecting()) {
            snap = SnapEngine.resolve(doc.drawing(), raw, apertureWorld(), base, p.snap);
            cursor = snap.p;
        } else {
            snap = null;
            cursor = raw;
        }
        p.cursor = cursor;
        p.pickTol = apertureWorld();
        cursorVisible = true;
        if (host != null) host.onViewChanged();
    }

    private void commitPoint() {
        if (doc == null || cursor == null) return;
        doc.proc.point(cursor);
        snap = null;
        if (host != null) host.onEdited();
    }

    private void tapAt(float x, float y) {
        CommandProcessor p = doc.proc;
        if (p.active() != null && !p.active().selecting()) {
            updateCursor(x, y);
            commitPoint();
        } else {
            Vec2 w = toWorld(x, y);
            p.pickTol = apertureWorld();
            Entity hit = p.togglePick(w, p.pickTol);
            if (hit == null && p.active() == null) p.selection.clear();
            if (host != null) host.onEdited();
        }
        invalidate();
    }

    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if ((e.getSource() & InputDevice.SOURCE_CLASS_POINTER) != 0) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_SCROLL: {
                    float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
                    if (v != 0) { zoomBy(Math.pow(1.2, v), e.getX(), e.getY()); updateCursor(e.getX(), e.getY()); invalidate(); }
                    return true;
                }
                case MotionEvent.ACTION_HOVER_MOVE:
                case MotionEvent.ACTION_HOVER_ENTER:
                    fingerInput = false;
                    updateCursor(e.getX(), e.getY());
                    invalidate();
                    return true;
                case MotionEvent.ACTION_HOVER_EXIT:
                    cursorVisible = false;
                    invalidate();
                    return true;
                default: break;
            }
        }
        return super.onGenericMotionEvent(e);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (doc == null) return false;
        int action = e.getActionMasked();
        int tool = e.getToolType(0);
        boolean mouse = tool == MotionEvent.TOOL_TYPE_MOUSE;

        if (action == MotionEvent.ACTION_DOWN) {
            fingerInput = tool == MotionEvent.TOOL_TYPE_FINGER;
            downX = lastX = e.getX();
            downY = lastY = e.getY();
            int buttons = e.getButtonState();
            if (mouse && (buttons & MotionEvent.BUTTON_SECONDARY) != 0) {
                doc.proc.enter();
                if (host != null) host.onEdited();
                invalidate();
                mode = NONE;
                return true;
            }
            mode = mouse && (buttons & MotionEvent.BUTTON_TERTIARY) != 0 ? MOUSE_PAN : TAP;
            if (!fingerInput) updateCursor(e.getX(), e.getY());
            invalidate();
            return true;
        }

        if (action == MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() >= 2) {
            mode = PAN;
            gLastMidX = (e.getX(0) + e.getX(1)) / 2;
            gLastMidY = (e.getY(0) + e.getY(1)) / 2;
            gLastDist = dist(e);
            cursorVisible = false;
            invalidate();
            return true;
        }

        if (action == MotionEvent.ACTION_MOVE) {
            float x = e.getX(), y = e.getY();
            if (mode == PAN && e.getPointerCount() >= 2) {
                float mx = (e.getX(0) + e.getX(1)) / 2, my = (e.getY(0) + e.getY(1)) / 2;
                float d = dist(e);
                offX += mx - gLastMidX;
                offY += my - gLastMidY;
                if (gLastDist > 10 && d > 10) zoomBy(d / gLastDist, mx, my);
                gLastMidX = mx; gLastMidY = my; gLastDist = d;
                saveView();
                invalidate();
                if (host != null) host.onViewChanged();
                return true;
            }
            if (mode == MOUSE_PAN) {
                offX += x - lastX; offY += y - lastY;
                lastX = x; lastY = y;
                saveView();
                invalidate();
                return true;
            }
            if (mode == TAP && Math.hypot(x - downX, y - downY) > touchSlop) {
                boolean wantsPoint = doc.proc.active() != null && !doc.proc.active().selecting();
                mode = wantsPoint ? AIM : WINDOW;
            }
            if (mode == AIM) {
                float off = fingerInput ? aimOffset : 0;
                updateCursor(x, y - off);
                invalidate();
            } else if (mode == WINDOW) {
                lastX = x; lastY = y;
                if (!fingerInput) updateCursor(x, y);
                invalidate();
            } else if (!fingerInput) {
                updateCursor(x, y);
                invalidate();
            }
            return true;
        }

        if (action == MotionEvent.ACTION_UP) {
            float x = e.getX(), y = e.getY();
            if (mode == TAP) tapAt(x, y);
            else if (mode == AIM) { commitPoint(); invalidate(); }
            else if (mode == WINDOW) {
                Vec2 a = toWorld(downX, downY), b = toWorld(x, y);
                boolean crossing = x < downX;
                doc.proc.selectBox(BBox.of(a, b), crossing);
                if (host != null) host.onEdited();
                invalidate();
            }
            if (fingerInput) cursorVisible = mode == AIM && doc.proc.active() != null;
            mode = NONE;
            return true;
        }

        if (action == MotionEvent.ACTION_CANCEL) { mode = NONE; invalidate(); return true; }
        return true;
    }

    private static float dist(MotionEvent e) {
        return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
    }

    // ------------------------------------------------------------- rendering
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (doc != null && Double.isNaN(doc.scale)) zoomExtents();
        else if (ow > 0 && oh > 0) { offX += (w - ow) / 2.0; offY += (h - oh) / 2.0; saveView(); }
    }

    @Override protected void onDraw(Canvas c) {
        if (doc == null) return;
        Drawing d = doc.drawing();
        drawGrid(c);

        BBox vis = visibleWorld();
        List<Entity> visible = d.query(vis);
        for (Entity e : visible) {
            if (!d.isVisible(e)) continue;
            Layer l = d.layer(e.layer);
            int color = d.effectiveColor(e);
            int alpha = l == null ? 255 : Math.round(255 * (100 - Math.min(90, l.transparency)) / 100f);
            pEnt.setColor((color & 0x00FFFFFF) | (alpha << 24));
            pEnt.setStrokeWidth(strokeFor(d.effectiveLineweight(e)));
            pText.setColor(pEnt.getColor());
            drawEntity(c, e, pEnt);
        }

        // selection highlight and grips
        if (!doc.proc.selection.isEmpty()) {
            float g = 4.5f * density;
            for (Long id : doc.proc.selection) {
                Entity e = d.get(id);
                if (e == null || !d.isVisible(e)) continue;
                drawEntity(c, e, pSel);
                kp.clear();
                e.keyPoints(kp);
                for (Entity.KeyPoint k : kp) {
                    float x = sx(k.p.x), y = sy(k.p.y);
                    c.drawRect(x - g, y - g, x + g, y + g, pGrip);
                }
            }
        }

        // command preview
        previewList.clear();
        if (cursor != null) {
            doc.proc.cursor = cursor;
            doc.proc.preview(previewList);
        }
        for (Entity e : previewList) {
            pText.setColor(pPrev.getColor());
            drawEntity(c, e, pPrev);
        }

        if (mode == WINDOW) drawWindow(c);
        drawUcs(c);
        if (cursorVisible && cursor != null) drawCursor(c);
    }

    private float strokeFor(double lwMm) {
        if (!lineweightDisplay || lwMm <= 0.25) return 1.2f * density * 0.75f;
        return (float) Math.min(6 * density, lwMm / 0.25 * 0.9 * density);
    }

    private void drawEntity(Canvas c, Entity e, Paint p) {
        if (e instanceof Entities.Line) {
            Entities.Line l = (Entities.Line) e;
            c.drawLine(sx(l.a.x), sy(l.a.y), sx(l.b.x), sy(l.b.y), p);
        } else if (e instanceof Entities.Polyline) {
            Entities.Polyline pl = (Entities.Polyline) e;
            if (pl.pts.isEmpty()) return;
            path.reset();
            Vec2 f = pl.pts.get(0);
            path.moveTo(sx(f.x), sy(f.y));
            for (int i = 1; i < pl.pts.size(); i++) { Vec2 v = pl.pts.get(i); path.lineTo(sx(v.x), sy(v.y)); }
            if (pl.closed) path.close();
            c.drawPath(path, p);
        } else if (e instanceof Entities.Circle) {
            Entities.Circle ci = (Entities.Circle) e;
            float r = (float) (ci.r * scale);
            if (r < 0.5f) { c.drawPoint(sx(ci.c.x), sy(ci.c.y), p); return; }
            c.drawCircle(sx(ci.c.x), sy(ci.c.y), r, p);
        } else if (e instanceof Entities.Arc) {
            Entities.Arc a = (Entities.Arc) e;
            float cx = sx(a.c.x), cy = sy(a.c.y), r = (float) (a.r * scale);
            rect.set(cx - r, cy - r, cx + r, cy + r);
            // world CCW start→end becomes a clockwise screen sweep starting at -end
            c.drawArc(rect, (float) -Math.toDegrees(a.end), (float) Math.toDegrees(a.sweep()), false, p);
        } else if (e instanceof Entities.Point) {
            Entities.Point pt = (Entities.Point) e;
            float x = sx(pt.p.x), y = sy(pt.p.y), s = 4 * density;
            c.drawLine(x - s, y, x + s, y, p);
            c.drawLine(x, y - s, x, y + s, p);
        } else if (e instanceof Entities.Text) {
            Entities.Text t = (Entities.Text) e;
            float size = (float) (t.height * scale);
            float x = sx(t.p.x), y = sy(t.p.y);
            if (size < 2f) {
                // too small to read: show the text's footprint as a thin bar
                float w = (float) (t.approxWidth() * scale);
                c.save(); c.rotate((float) -Math.toDegrees(t.rotation), x, y);
                c.drawLine(x, y, x + Math.max(1, w), y, p);
                c.restore();
                return;
            }
            if (size > 4000) return;
            Paint tp = p == pEnt ? pText : p;
            Paint.Style old = tp.getStyle();
            if (tp != pText) tp.setStyle(Paint.Style.FILL);
            float oldSize = tp.getTextSize();
            tp.setTextSize(size);
            c.save();
            c.rotate((float) -Math.toDegrees(t.rotation), x, y);
            c.drawText(t.text, x, y, tp);
            c.restore();
            tp.setTextSize(oldSize);
            tp.setStyle(old);
        }
    }

    private void drawGrid(Canvas c) {
        if (doc == null) return;
        if (!doc.proc.snap.gridVisible) { drawAxes(c); return; }
        double g = doc.proc.snap.gridSpacing;
        if (g <= 0) return;
        double minPx = 14 * density;
        int guard = 0;
        while (g * scale < minPx && guard++ < 40) g *= (g * scale * 5 < minPx) ? 10 : 5;
        BBox v = visibleWorld();
        long i0 = (long) Math.floor(v.minX / g), i1 = (long) Math.ceil(v.maxX / g);
        long j0 = (long) Math.floor(v.minY / g), j1 = (long) Math.ceil(v.maxY / g);
        if ((i1 - i0) > 2000 || (j1 - j0) > 2000) return;
        float h = getHeight(), w = getWidth();
        for (long i = i0; i <= i1; i++) {
            float x = sx(i * g);
            c.drawLine(x, 0, x, h, i % 5 == 0 ? pGridMajor : pGrid);
        }
        for (long j = j0; j <= j1; j++) {
            float y = sy(j * g);
            c.drawLine(0, y, w, y, j % 5 == 0 ? pGridMajor : pGrid);
        }
        drawAxes(c);
    }

    private void drawAxes(Canvas c) {
        float x0 = sx(0), y0 = sy(0);
        pAxis.setColor(0x55E05555);
        c.drawLine(0, y0, getWidth(), y0, pAxis);
        pAxis.setColor(0x5545D483);
        c.drawLine(x0, 0, x0, getHeight(), pAxis);
    }

    private void drawUcs(Canvas c) {
        float x = 22 * density, y = getHeight() - 22 * density, L = 34 * density;
        pAxis.setColor(0xFFE05555);
        c.drawLine(x, y, x + L, y, pAxis);
        pAxis.setColor(0xFF45D483);
        c.drawLine(x, y, x, y - L, pAxis);
        pLabelBg.setColor(0x00000000);
        pLabel.setColor(0xFFE05555);
        c.drawText("X", x + L + 3 * density, y + 4 * density, pLabel);
        pLabel.setColor(0xFF45D483);
        c.drawText("Y", x - 3 * density, y - L - 4 * density, pLabel);
        pLabel.setColor(0xFF1E2329);
        pLabelBg.setColor(0xFFF5C13F);
    }

    private void drawWindow(Canvas c) {
        boolean crossing = lastX < downX;
        pWinFill.setColor(crossing ? 0x2245D483 : 0x223FA9F5);
        pWinLine.setColor(crossing ? 0xFF45D483 : 0xFF3FA9F5);
        pWinLine.setPathEffect(crossing ? new DashPathEffect(new float[]{6 * density, 4 * density}, 0) : null);
        float l = Math.min(downX, lastX), r = Math.max(downX, lastX), t = Math.min(downY, lastY), b = Math.max(downY, lastY);
        c.drawRect(l, t, r, b, pWinFill);
        c.drawRect(l, t, r, b, pWinLine);
    }

    private void drawCursor(Canvas c) {
        float x = sx(cursor.x), y = sy(cursor.y);
        boolean picking = doc.proc.active() != null && !doc.proc.active().selecting();
        float arm = picking ? 40 * density : 0;
        if (arm > 0) {
            c.drawLine(x - arm, y, x + arm, y, pCross);
            c.drawLine(x, y - arm, x, y + arm, pCross);
        }
        float box = 5 * density;
        c.drawRect(x - box, y - box, x + box, y + box, pCross);

        if (snap != null && snap.trackingAngle != null && doc.proc.active() != null && doc.proc.active().base() != null) {
            Vec2 b = doc.proc.active().base();
            Vec2 far = b.add(Vec2.polar(1e6 / Math.max(scale, 1e-9), snap.trackingAngle));
            c.drawLine(sx(b.x), sy(b.y), sx(far.x), sy(far.y), pTrack);
        }
        if (snap != null && snap.type != null) {
            drawSnapMarker(c, snap.type, x, y);
            String label = snap.type.label;
            float tw = pLabel.measureText(label);
            float lx = x + 12 * density, ly = y + 22 * density;
            c.drawRect(lx - 3 * density, ly - 11 * density, lx + tw + 3 * density, ly + 4 * density, pLabelBg);
            c.drawText(label, lx, ly, pLabel);
        }
    }

    private void drawSnapMarker(Canvas c, SnapType t, float x, float y) {
        float s = 7 * density;
        switch (t) {
            case ENDPOINT:
            case INSERTION:
                c.drawRect(x - s, y - s, x + s, y + s, pSnap); break;
            case MIDPOINT:
                path.reset(); path.moveTo(x, y - s); path.lineTo(x + s, y + s); path.lineTo(x - s, y + s); path.close();
                c.drawPath(path, pSnap); break;
            case CENTER:
                c.drawCircle(x, y, s, pSnap); break;
            case INTERSECTION:
                c.drawLine(x - s, y - s, x + s, y + s, pSnap); c.drawLine(x - s, y + s, x + s, y - s, pSnap); break;
            case QUADRANT:
                path.reset(); path.moveTo(x, y - s); path.lineTo(x + s, y); path.lineTo(x, y + s); path.lineTo(x - s, y); path.close();
                c.drawPath(path, pSnap); break;
            case PERPENDICULAR:
                c.drawLine(x - s, y + s, x + s, y + s, pSnap); c.drawLine(x - s, y + s, x - s, y - s, pSnap);
                c.drawLine(x - s, y, x, y, pSnap); c.drawLine(x, y, x, y + s, pSnap); break;
            case TANGENT:
                c.drawCircle(x, y, s * 0.7f, pSnap); c.drawLine(x - s, y - s, x + s, y - s, pSnap); break;
            case NEAREST:
                path.reset(); path.moveTo(x - s, y - s); path.lineTo(x + s, y - s); path.lineTo(x - s, y + s); path.lineTo(x + s, y + s); path.close();
                c.drawPath(path, pSnap); break;
            case GRID:
                c.drawCircle(x, y, 2.5f * density, pSnap); break;
            default: break;
        }
    }
}
