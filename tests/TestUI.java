package cn.leafloop.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import org.junit.Test;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, qualifiers="zh-rCN-w393dp-h851dp-port-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class TestUI {
    MainActivity a;
    View root;
    ArrayList<View> controls = new ArrayList<>();

    void collect(View v) {
        if (v.getVisibility()!=View.VISIBLE) return;
        controls.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++) collect(g.getChildAt(i));
        }
    }
    void page(String name) throws Exception {
        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS);
        root = a.getWindow().getDecorView();
        int w = a.getResources().getDisplayMetrics().widthPixels;
        int h = a.getResources().getDisplayMetrics().heightPixels;
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        root.layout(0,0,w,h);
        controls.clear();
        collect(root);
        System.out.println("PAGE " + name + " " + w + "x" + h + " controls=" + controls.size());
        for(View v:controls){
            if(v instanceof TextView) {
               TextView t=(TextView)v;
               int[] p=new int[2]; v.getLocationOnScreen(p);
               System.out.println(" "+p[0]+","+p[1]+" "+v.getWidth()+"x"+v.getHeight()+" "+t.getText());
            }
        }
        Bitmap b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        try(FileOutputStream out=new FileOutputStream(name+".png")){
            assertTrue(b.compress(Bitmap.CompressFormat.PNG,100,out));
        }
        b.recycle();
    }
    void tap(String text){
        for(int i=controls.size()-1;i>=0;i--){
            View v=controls.get(i);
            if(v instanceof TextView && ((TextView)v).getText().toString().trim().equals(text)){
                while(!v.isClickable() && v.getParent() instanceof View)v=(View)v.getParent();
                if(v.isEnabled() && v.performClick())return;
            }
        }
        fail("No enabled clickable control for "+text);
    }
    @Test public void smoke() throws Exception {
        try(ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class)){
            a=c.setup().get();
            assertEquals("拾页",a.getApplicationInfo().loadLabel(a.getPackageManager()));
            page("main");
            for(View v:controls) if (v instanceof android.widget.Switch) {v.performClick();break;}
            page("active");
            tap("AI 评论");
            page("ai");
            tap("记录");
            page("record");
            tap("任务");
            page("home");
            tap("模拟运行");
            android.app.AlertDialog dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(dialog.isShowing());dialog.dismiss();
            tap("调整计划");
            dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(dialog.isShowing());dialog.getButton(-1).performClick();
            tap("开始任务");
            dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(dialog.isShowing());dialog.dismiss();
        }
    }
}
