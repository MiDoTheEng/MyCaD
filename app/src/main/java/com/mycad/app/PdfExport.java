package com.mycad.app;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;

import com.mycad.core.geom.BBox;
import com.mycad.core.model.Drawing;

import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Plots a drawing (extents or a window) onto one PDF page, fitted, white paper, true lineweights. */
final class PdfExport {
    private PdfExport() {}

    static final float PT_PER_MM = 72f / 25.4f;

    enum Paper {
        A4(297, 210), A3(420, 297), A2(594, 420), A1(841, 594), A0(1189, 841);
        final double w, h;
        Paper(double w, double h) { this.w = w; this.h = h; }
    }

    /** Returns a one-line description of the plot scale. */
    static String write(Drawing d, BBox area, Paper paper, String title, OutputStream out) throws IOException {
        int pw = Math.round((float) paper.w * PT_PER_MM), ph = Math.round((float) paper.h * PT_PER_MM);
        PdfDocument doc = new PdfDocument();
        PdfDocument.Page page = doc.startPage(new PdfDocument.PageInfo.Builder(pw, ph, 1).create());
        Canvas c = page.getCanvas();
        c.drawColor(Color.WHITE);

        float margin = 10 * PT_PER_MM, footer = 8 * PT_PER_MM;
        double w = Math.max(area.width(), 1e-9), h = Math.max(area.height(), 1e-9);
        double availW = pw - 2 * margin, availH = ph - 2 * margin - footer;
        double scale = Math.min(availW / w, availH / h);          // points per drawing unit

        Renderer r = new Renderer();
        r.print = true;
        r.unit = PT_PER_MM;
        r.scale = scale;
        r.offX = margin + (availW - w * scale) / 2 - area.minX * scale;
        r.offY = margin + (availH - h * scale) / 2 + area.maxY * scale;
        c.save();
        c.clipRect(margin, margin, pw - margin, ph - margin - footer);
        r.drawAll(c, d, area);
        c.restore();

        // plot scale: paper mm per drawing unit converted to "1 : N" in the drawing's units
        double paperMmPerUnit = scale / PT_PER_MM;
        double unitMm = d.units.meters * 1000;
        double ratio = unitMm / paperMmPerUnit;
        String scaleText = ratio >= 1 ? String.format(Locale.US, "1 : %.1f", ratio) : String.format(Locale.US, "%.2f : 1", 1 / ratio);

        Paint frame = new Paint();
        frame.setStyle(Paint.Style.STROKE);
        frame.setColor(Color.BLACK);
        frame.setStrokeWidth(0.35f * PT_PER_MM);
        c.drawRect(margin, margin, pw - margin, ph - margin - footer, frame);
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(Color.BLACK);
        t.setTextSize(3.2f * PT_PER_MM);
        String date = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
        c.drawText(title + "   ·   Scale " + scaleText + " (fitted to " + paper.name() + ")   ·   " + date + "   ·   MyCaD",
                margin, ph - margin + 1 * PT_PER_MM, t);

        doc.finishPage(page);
        doc.writeTo(out);
        doc.close();
        return scaleText;
    }
}
