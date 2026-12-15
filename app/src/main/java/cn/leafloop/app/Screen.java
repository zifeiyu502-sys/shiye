package cn.leafloop.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.InputType;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import static cn.leafloop.app.Art.*;

abstract class Screen extends Activity {
    static final int MATCH = -1, AUTO = -2;
    int dp(int v) { return Math.round(v*getResources().getDisplayMetrics().density); }
    int dim(int v) { return v<0 ? v : dp(v); }
    <T extends View> T pad(T v, int l,int t,int r,int b) {
        v.setPadding(dp(l),dp(t),dp(r),dp(b));return v;
    }
    <T extends View> T add(LinearLayout parent,T view,int w,int h,float weight) {
        parent.addView(view,new LinearLayout.LayoutParams(dim(w),dim(h),weight));return view;
    }
    <T extends View> T add(LinearLayout parent,T view,int w,int h) {return add(parent,view,w,h,0);}
    <T extends View> T row(LinearLayout parent,T view) {return add(parent,view,MATCH,AUTO);}
    void gap(LinearLayout parent,int d) {
        boolean vert = parent.getOrientation()==LinearLayout.VERTICAL;
        add(parent,new Space(this),vert?1:d,vert?d:1);
    }
    LinearLayout stack() {
        LinearLayout v = new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;
    }
    LinearLayout line() {
        LinearLayout v=new LinearLayout(this);v.setGravity(Gravity.CENTER_VERTICAL);return v;
    }
    GradientDrawable round(int color,int r) {
        GradientDrawable g = new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(r));return g;
    }
    void press(View v,int color,int r, View.OnClickListener listener) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x28229374),round(color,r),round(WHITE,r)));
        v.setFocusable(true);v.setOnClickListener(listener);
    }
    TextView label(String txt,float sp,int color,boolean bold) {
        TextView v=new TextView(this);
        v.setText(txt);v.setTextSize(TypedValue.COMPLEX_UNIT_SP,sp);v.setTextColor(color);
        if(bold) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        v.setIncludeFontPadding(false);v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    TextView label(String txt,float sp,int color) {return label(txt,sp,color,false);}
    TextView flex(LinearLayout l, String txt,float size,int color, boolean bold) {
        return add(l,label(txt,size,color,bold),0,AUTO,1);
    }
    TextView hint(LinearLayout l, String msg) {
        TextView v = row(l,label(msg,13,MUTED)); v.setLineSpacing(dp(3),1);return v;
    }
    TextView button(String text,int bg,int fg,View.OnClickListener listener) {
        TextView v=label(text,15,fg,true);
        v.setGravity(Gravity.CENTER);v.setMinHeight(dp(48));press(v,bg,16,listener); return v;
    }
    LinearLayout card(LinearLayout parent) {
        LinearLayout v=pad(stack(),17,16,17,16);v.setBackground(round(WHITE,21));return row(parent,v);
    }
    LinearLayout section(LinearLayout p,String title) {
        LinearLayout box = row(p,line()); flex(box,title,17,INK,true);return box;
    }
    void rule(LinearLayout p) {
        View v = new View(this); v.setBackgroundColor(LINE);
        p.addView(v,new LinearLayout.LayoutParams(MATCH,Math.max(1,dp(1)/2)));
    }
    Art.Icon icon(String name,int color) {return new Art.Icon(this,name,color);}
    EditText field(LinearLayout box,String placeholder,String value,boolean secret,boolean multi) {
        EditText e = new EditText(this); e.setHint(placeholder); e.setText(value);
        e.setTextSize(15); e.setTextColor(INK);e.setHintTextColor(0xff788983);
        e.setInputType(InputType.TYPE_CLASS_TEXT | (secret ? InputType.TYPE_TEXT_VARIATION_PASSWORD :
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) | (multi ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        if (!multi) e.setSingleLine(true);
        e.setMinHeight(dp(multi?90:48));e.setGravity(multi ? Gravity.TOP : Gravity.CENTER_VERTICAL);
        e.setBackground(round(PALE,12));pad(e,12,10,12,10);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setSaveEnabled(false);e.setContentDescription(placeholder);
        return row(box,e);
    }
    void say(String text) { Toast.makeText(this,text,Toast.LENGTH_LONG).show(); }
    AlertDialog ask(String title, String message, String yes, Runnable accept) {
        return new AlertDialog.Builder(this).setTitle(title).setMessage(message).setNegativeButton("取消",null)
                .setPositiveButton(yes,(d,i)->accept.run()).show();
    }
    void tell(String title,String msg) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("知道了",null).show();
    }
    LinearLayout action(String txt, String glyph, int color, Runnable r) {
        LinearLayout b= line();b.setGravity(Gravity.CENTER);b.setMinimumHeight(dp(52));
        press(b,color,17,v->r.run());
        add(b,icon(glyph,WHITE),18,18);gap(b,8);
        add(b,label(txt,16,WHITE,true),AUTO,AUTO);
        b.setContentDescription(txt);return b;
    }
}
