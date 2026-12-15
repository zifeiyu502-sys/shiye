package cn.leafloop.app;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowAccessibilityService;
import org.robolectric.shadows.ShadowLooper;
import static org.robolectric.Shadows.shadowOf;
import static org.junit.Assert.*;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="zh-rCN-w393dp-h851dp-port-xxhdpi", shadows=TestFlow.FakeForeground.class)
public class TestFlow {
    @Implements(AccessibilityService.class)
    public static class FakeForeground extends ShadowAccessibilityService {
        static AccessibilityNodeInfo window;
        @Implementation protected AccessibilityNodeInfo getRootInActiveWindow(){return window;}
    }
    int w,h, actions;
    boolean liked, followed, existing;
    int published, modelCalls;
    private static final String DRAFT="青柠切薄片后需要提前去籽吗？";
    void model() throws Exception {
        final String text=new org.json.JSONObject().put("detail","青柠").put("comment",DRAFT).toString();
        final byte[] data = new org.json.JSONObject().put("choices",new org.json.JSONArray().put(
            new org.json.JSONObject().put("finish_reason","stop").put("message",new org.json.JSONObject().put("content",text))))
            .toString().getBytes("UTF-8");
        java.net.URL.setURLStreamHandlerFactory(s->!"https".equals(s)?null:new java.net.URLStreamHandler(){
            protected java.net.URLConnection openConnection(java.net.URL u) {
                modelCalls++;
                return new javax.net.ssl.HttpsURLConnection(u){
                    public java.io.InputStream getInputStream(){return new java.io.ByteArrayInputStream(data);}
                    public java.io.OutputStream getOutputStream(){return new java.io.ByteArrayOutputStream();}
                    public int getResponseCode(){return 200;}
                    public void disconnect(){}
                    public void connect(){}
                    public boolean usingProxy(){return false;}
                    public java.security.cert.Certificate[] getLocalCertificates(){return null;}
                    public java.security.cert.Certificate[] getServerCertificates(){return null;}
                    public String getCipherSuite(){return "fake";}
                };
            }
        });
    }
    void edit(){
        AccessibilityNodeInfo r=FakeForeground.window=node(null,"",0,0,1000,1000,null);
        AccessibilityNodeInfo e=node(r,existing?"我的原草稿":"",32,501,606,54,null);
        e.setEditable(true);e.setFocused(true);e.setHintText("说点什么...");
        shadowOf(e).setOnPerformActionListener((action,bundle)->{
            if(action!=AccessibilityNodeInfo.ACTION_SET_TEXT || existing) return false;
            String msg=bundle.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE).toString();
            assertEquals(DRAFT,msg);e.setText(msg);return true;
        });
        node(r,"发送",807,503,132,55,()->{published++;article();});
    }
    void waitDraft() throws Exception {
        advance(5700);
        for(int i=0;i<50 && RunState.status.contains("正在拟写");i++){Thread.sleep(20);advance(100);}
    }
    AccessibilityNodeInfo node(AccessibilityNodeInfo parent, String text, int x, int y, int dx, int dy, Runnable act){
        AccessibilityNodeInfo n=AccessibilityNodeInfo.obtain();
        n.setPackageName("com.xingin.xhs");
        n.setVisibleToUser(true);n.setEnabled(true);n.setText(text);
        n.setBoundsInScreen(new Rect(w*x/1000,h*y/1000,w*(x+dx)/1000,h*(y+dy)/1000));
        shadowOf(n).setRefreshReturnValue(true);
        if(parent!=null)shadowOf(parent).addChild(n);
        if(act!=null){
            n.setClickable(true);
            shadowOf(n).setOnPerformActionListener((a,b)->{
                if(a!=AccessibilityNodeInfo.ACTION_CLICK)return false;
                actions++;act.run();return true;
            });
        }
        return n;
    }
    void feed(){
        AccessibilityNodeInfo r=FakeForeground.window=node(null,"",0,0,1000,1000,null);
        node(r,"首页",2,907,154,69,null);
        node(r,"发现",397,65,124,33,null);
        node(r,"推荐",24,110,106,42,null);
        AccessibilityNodeInfo card=node(r,"",30,165,450,370,this::article);
        node(card,"青柠红茶的制作笔记",25,444,414,49,null);
    }
    void article(){
        AccessibilityNodeInfo r=FakeForeground.window=node(null,"",0,0,1000,1000,null);
        node(r,"返回",25,40,85,55,this::feed);
        node(r,followed?"已关注":"关注",683,50,140,55,()->{followed=true;article();});
        node(r,"青柠红茶的制作笔记",25,652,780,55,null);
        node(r,"说点什么...",22,900,353,58,this::edit);
        node(r,liked?"已点赞":"点赞",448,910,141,56,()->{liked=true;article();});
        node(r,"收藏",623,910,146,64,null);
        node(r,"评论",817,911,136,62,null);
    }
    private void advance(int millis){
        for(int t=0;t<millis;t+=100)ShadowLooper.idleMainLooper(100,TimeUnit.MILLISECONDS);
    }
    @Test public void exercise() throws Exception {
        org.robolectric.android.controller.ServiceController<FeedService> c=Robolectric.buildService(FeedService.class).create();
        FeedService s=c.get();
        s.onServiceConnected();
        w=s.getResources().getDisplayMetrics().widthPixels;
        h=s.getResources().getDisplayMetrics().heightPixels;
        Plan p=new Plan(1,3,3,100,100,0,false,"","","","");
        feed();RunState.start(s,p);s.begin();
        advance(13000);
        String history=RunState.disk(s).getString("history","");
        System.out.println(history);
        assertEquals(history,"浏览计划已完成",RunState.status);
        assertFalse(RunState.running);
        assertEquals(1,RunState.viewed);
        assertEquals(1,RunState.liked);
        assertEquals(1,RunState.followed);
        assertEquals(4,actions);
        feed();RunState.start(s,p);s.begin();advance(3000);
        s.stopRun("停止测试");advance(12000);
        assertEquals(5,actions);assertEquals("停止测试",RunState.status);
        feed();RunState.start(s,p);s.begin();advance(3000);
        FakeForeground.window.setPackageName("elsewhere");
        advance(8000);assertTrue(RunState.status,RunState.status.contains("离开小红书"));assertEquals(6,actions);
        feed();RunState.start(s,p);s.begin();
        node(FakeForeground.window,"请完成安全验证",120,250,660,85,null);
        advance(3000);assertTrue(RunState.status,RunState.status.contains("验证"));assertEquals(6,actions);
        feed();RunState.start(s,p);s.begin();advance(12000);
        assertEquals(8,actions);assertEquals(0,RunState.liked);assertEquals(0,RunState.followed);
        liked=followed=false;feed();
        RunState.start(s,new Plan(1,3,3,0,0,0,false,"","","",""));s.begin();advance(12000);
        assertEquals(10,actions);assertEquals(0,RunState.liked);assertEquals(0,RunState.followed);
        assertFalse(RunState.running);
        model();
        Plan auto=new Plan(1,3,3,0,0,100,true,"https://mock.invalid","dummy","local","自然");
        Plan review=new Plan(1,3,3,0,0,100,false,"https://mock.invalid","dummy","local","自然");
        feed();RunState.start(s,auto);s.begin();waitDraft();advance(9000);
        System.out.println(RunState.disk(s).getString("history",""));
        assertEquals(1,modelCalls);assertEquals(1,published);assertEquals(1,RunState.commented);
        assertFalse(RunState.running);
        feed();RunState.start(s,review);s.begin();waitDraft();advance(1500);
        assertTrue(RunState.status,RunState.status.contains("确认这条评论"));
        assertEquals(1,published);
        advance(92000);
        assertTrue(RunState.status,RunState.status.contains("超时"));assertEquals(1,published);
        existing=true;
        feed();RunState.start(s,auto);s.begin();waitDraft();advance(5000);
        assertTrue(RunState.status,RunState.status.contains("已有草稿"));assertEquals(1,published);assertEquals(0,RunState.commented);
        assertFalse(RunState.disk(s).getString("history","").contains(DRAFT));
        c.destroy();
    }
}
