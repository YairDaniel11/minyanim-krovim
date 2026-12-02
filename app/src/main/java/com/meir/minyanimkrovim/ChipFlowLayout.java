package com.meir.minyanimkrovim;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

/**
 * מיכל פשוט שמסדר ילדים בשורות עוטפות (כמו Flexbox) - בלי ספריות חיצוניות, תואם API 19.
 * תומך RTL: הילד הראשון בצד ההתחלה (ימין במסך עברי).
 */
public class ChipFlowLayout extends ViewGroup {

    private final int gap;

    public ChipFlowLayout(Context context) { this(context, null); }

    public ChipFlowLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        gap = Math.round(6 * context.getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int maxW = MeasureSpec.getSize(widthSpec);
        int avail = maxW - getPaddingLeft() - getPaddingRight();
        int x = 0, lineH = 0, totalH = 0, usedW = 0;
        int count = getChildCount();
        for (int i = 0; i < count; i++) {
            View c = getChildAt(i);
            if (c.getVisibility() == GONE) continue;
            c.measure(MeasureSpec.makeMeasureSpec(avail, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int cw = c.getMeasuredWidth();
            int ch = c.getMeasuredHeight();
            if (x > 0 && x + cw > avail) { // עוטפים לשורה חדשה
                totalH += lineH + gap;
                x = 0;
                lineH = 0;
            }
            x += cw + gap;
            usedW = Math.max(usedW, x - gap);
            lineH = Math.max(lineH, ch);
        }
        totalH += lineH;
        int w = MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY
                ? maxW : Math.min(maxW, usedW + getPaddingLeft() + getPaddingRight());
        setMeasuredDimension(w, totalH + getPaddingTop() + getPaddingBottom());
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int width = r - l;
        int avail = width - getPaddingLeft() - getPaddingRight();
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int x = 0, y = getPaddingTop(), lineH = 0;
        int count = getChildCount();
        for (int i = 0; i < count; i++) {
            View c = getChildAt(i);
            if (c.getVisibility() == GONE) continue;
            int cw = c.getMeasuredWidth();
            int ch = c.getMeasuredHeight();
            if (x > 0 && x + cw > avail) {
                y += lineH + gap;
                x = 0;
                lineH = 0;
            }
            int left = rtl ? width - getPaddingRight() - x - cw : getPaddingLeft() + x;
            c.layout(left, y, left + cw, y + ch);
            x += cw + gap;
            lineH = Math.max(lineH, ch);
        }
    }
}
