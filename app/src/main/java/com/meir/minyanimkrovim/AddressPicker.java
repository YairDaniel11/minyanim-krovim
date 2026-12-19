package com.meir.minyanimkrovim;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * בחירת כתובת חופשית בכל הארץ: דיאלוג הקלדה, חיפוש אופליין (AddressGeocoder), רשימת התאמות,
 * והצעת חיפוש ברשת כשלא נמצא. משותף לבורר המוצא בניווט ולמסך "אזור ובתי כנסת".
 * הבחירה מדווחת ל-OnPick; מה עושים איתה - באחריות הקורא.
 */
public class AddressPicker {

    public interface OnPick { void onPick(AddressGeocoder.Result r); }

    private AddressPicker() { }

    private static boolean gone(Activity a) {
        return a.isFinishing() || (Build.VERSION.SDK_INT >= 17 && a.isDestroyed());
    }

    /** פותח את דיאלוג ההקלדה; בסיום בחירה מוצלחת קורא ל-onPick. */
    public static void show(Activity a, OnPick onPick) {
        askAddress(a, onPick, null);
    }

    /** prefill: טקסט קודם שיוחזר לשדה (למשל אחרי "חזור" מרשימת התוצאות). */
    private static void askAddress(final Activity a, final OnPick onPick, String prefill) {
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(a);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Dialogs.color(a, R.attr.colorBgCard));
        bg.setCornerRadius(Dialogs.dp(a, 20));
        bg.setStroke(Dialogs.dp(a, 1), Dialogs.color(a, R.attr.m3Outline));
        box.setBackgroundDrawable(bg);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Dialogs.dp(a, 16);
        box.setPadding(p, p, p, p);
        TextView t = new TextView(a);
        t.setText(R.string.geo_addr_title);
        t.setTextColor(Dialogs.color(a, R.attr.m3Primary));
        t.setTextSize(17);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setPadding(0, 0, 0, Dialogs.dp(a, 10));
        box.addView(t);
        final EditText et = new EditText(a);
        et.setHint(R.string.geo_addr_hint);
        et.setTextSize(17); // כמו הכותרת
        et.setEllipsize(android.text.TextUtils.TruncateAt.END); // ההינט הארוך לא חורג מהחלון
        et.setSingleLine(true);
        if (prefill != null) { et.setText(prefill); et.setSelection(prefill.length()); }
        et.setImeOptions(EditorInfo.IME_ACTION_DONE);
        et.setTextColor(Dialogs.color(a, R.attr.colorTextMain));
        et.setHintTextColor(Dialogs.color(a, R.attr.colorTextSecondary));
        et.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final Runnable submit = new Runnable() {
            @Override public void run() {
                String q = et.getText().toString().trim();
                if (q.length() == 0) {
                    Toast.makeText(a, R.string.geo_addr_empty, Toast.LENGTH_SHORT).show();
                    return;
                }
                d.dismiss();
                search(a, q, false, onPick);
            }
        };
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                submit.run();
                return true;
            }
        });
        Button ok = Dialogs.button(a, a.getString(R.string.geo_addr_search), true);
        Button no = Dialogs.button(a, a.getString(R.string.geo_cancel), false);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { submit.run(); }
        });
        no.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        LinearLayout row = new LinearLayout(a);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.setMargins(Dialogs.dp(a, 4), Dialogs.dp(a, 10), Dialogs.dp(a, 4), 0);
        row.addView(no, lp);
        row.addView(ok, lp);
        box.addView(row);
        d.setContentView(box);
        d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        d.getWindow().setLayout((int) (a.getResources().getDisplayMetrics().widthPixels * 0.92f),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.show();
    }

    private static final int PAGE_SIZE = 8;

    /** מציג עד limit תוצאות; אם יש עוד - שורה אחרונה "טען עוד ערים". חזור = חזרה להקלדת הכתובת. */
    private static void showResults(final Activity a, final List<AddressGeocoder.Result> results, final int limit,
                                    final String query, final boolean online, final OnPick onPick) {
        final boolean more = results.size() > limit;
        int n = more ? limit : results.size();
        String[] labels = new String[n + (more ? 1 : 0)];
        for (int i = 0; i < n; i++) {
            labels[i] = results.get(i).label + " (" + results.get(i).accuracy + ")";
        }
        if (more) labels[n] = a.getString(R.string.geo_load_more, results.size() - n);
        final int shown = n;
        String title = a.getString(results.size() == 1 ? R.string.geo_confirm_one : R.string.geo_pick_result);
        Dialog pick = Dialogs.list(a, title, labels, new Dialogs.OnChoose() {
            @Override public void onChoose(int index) {
                if (index >= shown) showResults(a, results, results.size(), query, online, onPick);
                else onPick.onPick(results.get(index));
            }
        });
        if (pick != null && !online) {
            pick.setOnCancelListener(new DialogInterface.OnCancelListener() {
                @Override public void onCancel(DialogInterface di) {
                    if (!gone(a)) askAddress(a, onPick, query);
                }
            });
        }
    }

    /** קרוב לאזור הנוכחי (עד 20 ק"מ) - קודם; בתוך כל קבוצה נשמר הסדר של החיפוש. */
    static List<AddressGeocoder.Result> nearAreaFirst(Activity a, List<AddressGeocoder.Result> results) {
        double[] c = AreaPrefs.getAreaCenter(a);
        if (c == null || results.size() < 2) return results;
        List<AddressGeocoder.Result> near = new java.util.ArrayList<AddressGeocoder.Result>();
        List<AddressGeocoder.Result> far = new java.util.ArrayList<AddressGeocoder.Result>();
        for (AddressGeocoder.Result r : results) {
            if (MinyanDataStore.distanceKm(c[0], c[1], r.lat, r.lon) <= 20) near.add(r);
            else far.add(r);
        }
        near.addAll(far);
        return near;
    }

    private static void search(final Activity a, final String query, final boolean online, final OnPick onPick) {
        Toast.makeText(a, R.string.geo_searching, Toast.LENGTH_SHORT).show();
        AddressGeocoder.Callback cb = new AddressGeocoder.Callback() {
            @Override public void onResults(final List<AddressGeocoder.Result> results) {
                if (gone(a)) return;
                // גם תוצאה אחת מוצגת לאישור (לא נבחרת אוטומטית); "חזור" = חזרה להקלדת הכתובת
                showResults(a, nearAreaFirst(a, results), PAGE_SIZE, query, online, onPick);
            }
            @Override public void onNotFound() {
                if (gone(a)) return;
                if (online) {
                    Toast.makeText(a, R.string.geo_web_not_found, Toast.LENGTH_LONG).show();
                } else {
                    Dialogs.confirm(a, a.getString(R.string.geo_not_found_title),
                            a.getString(R.string.geo_search_web), a.getString(R.string.geo_close),
                            new Runnable() {
                                @Override public void run() { search(a, query, true, onPick); }
                            });
                }
            }
            @Override public void onError(String message) {
                if (gone(a)) return;
                Toast.makeText(a, a.getString(online ? R.string.geo_web_failed : R.string.geo_search_failed, message),
                        Toast.LENGTH_LONG).show();
            }
        };
        if (online) AddressGeocoder.searchOnline(a, query, cb);
        else AddressGeocoder.searchOffline(a, query, cb);
    }
}
