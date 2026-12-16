package cn.leafloop.app;

import android.app.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Build;
import android.text.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import static cn.leafloop.app.Art.*;

/** Small layout helpers that keep MainActivity declarative without XML or UI libraries. */
abstract class Screen extends Activity {
    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, AUTO = ViewGroup.LayoutParams.WRAP_CONTENT;

    int dp(int units) { return Math.round(units * getResources().getDisplayMetrics().density); }

    LinearLayout stack() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout line() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    <T extends View> T add(LinearLayout parent, T view, int w, int h) {
        return add(parent, view, w, h, 0);
    }

    <T extends View> T add(LinearLayout parent, T view, int w, int h, float weight) {
        parent.addView(view, new LinearLayout.LayoutParams(
            w > 0 ? dp(w) : w, h > 0 ? dp(h) : h, weight));
        return view;
    }

    <T extends View> T row(LinearLayout parent, T view) { return add(parent, view, MATCH, AUTO); }

    <T extends View> T pad(T v, int l, int t, int r, int b) {
        v.setPadding(dp(l), dp(t), dp(r), dp(b));
        return v;
    }

    void gap(LinearLayout parent, int size) {
        boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
        add(parent, new View(this), horizontal ? size : 1, horizontal ? 1 : size);
    }

    void rule(LinearLayout parent) {
        View line = add(parent, new View(this), MATCH, 1);
        line.setBackgroundColor(LINE);
    }

    TextView label(String value, int size, int color) { return label(value, size, color, false); }

    TextView label(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return t;
    }

    TextView flex(LinearLayout row, String value, int size, int color, boolean bold) {
        return add(row, label(value, size, color, bold), 0, AUTO, 1);
    }

    TextView hint(LinearLayout parent, String text) {
        TextView t = row(parent, label(text, 12, MUTED));
        t.setLineSpacing(dp(4), 1);
        return t;
    }

    LinearLayout section(LinearLayout parent, String title) {
        LinearLayout header = row(parent, line());
        flex(header, title, 16, INK, true);
        return header;
    }

    GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    void press(View v, int fill, int radius, View.OnClickListener tap) {
        v.setBackground(new RippleDrawable(
            ColorStateList.valueOf(0x22e85d04), round(fill, radius), round(Color.BLACK, radius)));
        v.setClickable(true);
        v.setFocusable(true);
        v.setOnClickListener(tap);
    }

    Art.Icon icon(String kind, int color) { return new Art.Icon(this, kind, color); }

    LinearLayout card(LinearLayout parent) {
        LinearLayout box = pad(row(parent, stack()), 17, 16, 17, 16);
        GradientDrawable shape = round(WHITE, 21);
        shape.setStroke(dp(1), LINE);
        box.setBackground(shape);
        box.setElevation(dp(1));
        return box;
    }

    TextView button(String text, int fill, int color, View.OnClickListener tap) {
        TextView b = label(text, 15, color, true);
        b.setGravity(Gravity.CENTER);
        b.setMinimumHeight(dp(50));
        press(b, fill, 17, tap);
        return b;
    }

    LinearLayout action(String text, String glyph, int fill, Runnable tap) {
        LinearLayout box = line();
        box.setGravity(Gravity.CENTER);
        box.setMinimumHeight(dp(50));
        box.setContentDescription(text);
        press(box, fill, 17, v -> tap.run());
        add(box, icon(glyph, WHITE), 19, 19);
        gap(box, 8);
        add(box, label(text, 15, WHITE, true), AUTO, AUTO);
        return box;
    }

    EditText field(LinearLayout parent, String hintText, String value, boolean secret, boolean multi) {
        EditText e = pad(row(parent, new EditText(this)), 14, 12, 14, 12);
        e.setHint(hintText);
        e.setText(value);
        e.setHintTextColor(0xff9a8f82);
        e.setTextColor(INK);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        e.setMinimumHeight(dp(47));
        if (Build.VERSION.SDK_INT >= 26) {
            e.setAutofillHints((String) null);
            e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        }
        e.setPrivateImeOptions("nm");
        GradientDrawable box = round(PALE, 13);
        box.setStroke(dp(1), LINE);
        e.setBackground(box);
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        else if (!multi) e.setSingleLine();
        return e;
    }

    void say(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

    void tell(String title, String message) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton("知道了", null).show();
    }

    void ask(String title, String message, String ok, Runnable go) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setNegativeButton("取消", null)
            .setPositiveButton(ok, (d, i) -> go.run()).show();
    }
}
