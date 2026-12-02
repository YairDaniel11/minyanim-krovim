package com.meir.minyanimkrovim;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * שרטוט מבט-מלמעלה (צפון למעלה) למסך "כיוון ומרחק": ריבוע מעוגל, טבעות מרחק מקווקוות, כיווני עולם,
 * נקודת "אתה" במרכז, קו מקווקו + נעץ בית כנסת בכיוון האמיתי (bearing), ותווית מרחק.
 * רק אם הוגדר heading (יש חיישן): חרוט שקוף "לאן הטלפון מכוון" ומשולש קטן בקצהו.
 * הכול מצויר ב-Canvas (בלי אימוג'י/גופני סמלים); קנה המידה יחסי לרוחב ה-View (המערכת המקורית 300x300).
 */
public class DirectionPlanView extends View {

    private double bearing = Double.NaN;   // מעלות, 0 = צפון; NaN = עדיין אין מוצא
    private float heading = Float.NaN;     // מעלות; NaN = אין חיישן
    private String distanceLabel = "";
    private String youLabel = "", northLabel = "", eastLabel = "", southLabel = "", westLabel = "";

    private int paper = 0xFFFFFFFF, ink = 0xFF171D1B, green = 0xFF006A60, onGreen = 0xFFFFFFFF,
            red = 0xFFBA1A1A, muted = 0xFF3F4946, border = 0xFFCCE8E2, ringColor = 0xFFE6EEEB;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    public DirectionPlanView(Context c) { super(c); }
    public DirectionPlanView(Context c, AttributeSet a) { super(c, a); }
    public DirectionPlanView(Context c, AttributeSet a, int s) { super(c, a, s); }

    public void setColors(int paper, int ink, int green, int onGreen, int red, int muted, int border, int ring) {
        this.paper = paper; this.ink = ink; this.green = green; this.onGreen = onGreen;
        this.red = red; this.muted = muted; this.border = border; this.ringColor = ring;
        invalidate();
    }

    public void setLabels(String you, String north, String east, String south, String west) {
        youLabel = you; northLabel = north; eastLabel = east; southLabel = south; westLabel = west;
        invalidate();
    }

    /** כיוון בית הכנסת מהמוצא (NaN = לא ידוע) ותווית המרחק. */
    public void setTarget(double bearingDeg, String label) {
        bearing = bearingDeg;
        distanceLabel = label == null ? "" : label;
        invalidate();
    }

    /** כיוון הטלפון (NaN = אין חיישן/אין קריאה - החרוט לא מצויר). */
    public void setHeading(float deg) {
        if (Float.isNaN(deg) && Float.isNaN(heading)) return;
        heading = deg;
        invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        int max = Math.round(getResources().getDisplayMetrics().density * 340);
        int size = MeasureSpec.getMode(wSpec) == MeasureSpec.UNSPECIFIED ? max : Math.min(w, max);
        setMeasuredDimension(size, size);
    }

    private void text(Canvas c, String t, float x, float y, float size, boolean bold, int color, Paint.Align align,
                      boolean halo) {
        p.setTextSize(size);
        p.setFakeBoldText(bold);
        p.setTextAlign(align);
        if (halo) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(size * 0.33f);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(paper);
            c.drawText(t, x, y, p);
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawText(t, x, y, p);
        p.setFakeBoldText(false);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float s = w / 300f;
        c.save();
        c.translate(w / 2f, getHeight() / 2f);
        c.scale(s, s);

        // רקע: ריבוע מעוגל
        rect.set(-148, -148, 148, 148);
        p.setStyle(Paint.Style.FILL);
        p.setColor(paper);
        c.drawRoundRect(rect, 12, 12, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2);
        p.setColor(border);
        c.drawRoundRect(rect, 12, 12, p);

        // טבעות מרחק מקווקוות
        p.setColor(ringColor);
        p.setStrokeWidth(2);
        p.setPathEffect(new android.graphics.DashPathEffect(new float[]{3, 5}, 0));
        c.drawCircle(0, 0, 96, p);
        c.drawCircle(0, 0, 48, p);
        p.setPathEffect(null);

        // כיווני עולם (צפון = טקסט אדום + משולש מצויר)
        float nw = 14;
        p.setTextSize(nw);
        p.setFakeBoldText(true);
        float tw = p.measureText(northLabel);
        text(c, northLabel, -6, -130, nw, true, red, Paint.Align.CENTER, false);
        path.reset();
        float tx = tw / 2f + 2;
        path.moveTo(tx + 6, -141);
        path.lineTo(tx + 12, -130);
        path.lineTo(tx, -130);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(red);
        c.drawPath(path, p);
        text(c, eastLabel, 136, 5, 11, false, muted, Paint.Align.RIGHT, false);
        text(c, westLabel, -136, 5, 11, false, muted, Paint.Align.LEFT, false);
        text(c, southLabel, 0, 142, 11, false, muted, Paint.Align.CENTER, false);

        // חרוט "לאן הטלפון מכוון" - רק כשיש חיישן
        if (!Float.isNaN(heading)) {
            c.save();
            c.rotate(heading);
            path.reset();
            path.moveTo(0, 0);
            path.lineTo(-34, -104);
            rect.set(-110, -110, 110, 110);
            path.arcTo(rect, -108.1f, 36.2f);
            path.close();
            p.setStyle(Paint.Style.FILL);
            p.setColor(ink);
            p.setAlpha(31);
            c.drawPath(path, p);
            p.setAlpha(255);
            path.reset();
            path.moveTo(0, -108);
            path.lineTo(10, -122);
            path.lineTo(-10, -122);
            path.close();
            p.setColor(ink);
            c.drawPath(path, p);
            c.restore();
        }

        if (!Double.isNaN(bearing)) {
            double rad = Math.toRadians(bearing);
            float R = 96;
            float sin = (float) Math.sin(rad), cos = (float) Math.cos(rad);
            float dx = sin * R, dy = -cos * R;

            // קו מקווקו אל היעד
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(green);
            p.setPathEffect(new android.graphics.DashPathEffect(new float[]{7, 5}, 0));
            c.drawLine(0, 0, sin * (R - 14), -cos * (R - 14), p);
            p.setPathEffect(null);
            p.setStrokeCap(Paint.Cap.BUTT);

            // נעץ בית כנסת
            c.save();
            c.translate(dx, dy);
            p.setStyle(Paint.Style.FILL);
            p.setColor(green);
            c.drawCircle(0, 0, 15, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3);
            p.setColor(paper);
            c.drawCircle(0, 0, 15, p);
            path.reset(); // סמל בית קטן
            path.moveTo(-6, 5);
            path.rLineTo(0, -7);
            path.rLineTo(6, -5);
            path.rLineTo(6, 5);
            path.rLineTo(0, 7);
            path.close();
            p.setStyle(Paint.Style.FILL);
            p.setColor(onGreen);
            c.drawPath(path, p);
            p.setColor(green);
            c.drawRect(-1.6f, 0, 1.6f, 5, p);
            c.restore();

            // תווית "אתה" בצד הנגדי ליעד (מעל נקודת המוצא)
            text(c, youLabel, -sin * 40, cos * 40 + 4, 12, true, ink, Paint.Align.CENTER, true);
            // תווית המרחק על הקו, בניצב, עם הילה
            float mx = sin * R * 0.55f, my = -cos * R * 0.55f;
            float nx = cos * 20, ny = sin * 20;
            text(c, distanceLabel, mx + nx, my + ny + 4, 13, true, green, Paint.Align.CENTER, true);
        }

        // נקודת "אתה" במרכז
        p.setStyle(Paint.Style.FILL);
        p.setColor(paper);
        c.drawCircle(0, 0, 9, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3.5f);
        p.setColor(ink);
        c.drawCircle(0, 0, 9, p);

        c.restore();
    }
}
