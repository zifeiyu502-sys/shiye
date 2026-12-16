package cn.leafloop.app;

import static cn.leafloop.app.ProbeFixture.*;
import static cn.leafloop.app.ScrollRecovery.Action.*;

public final class ScrollRecoveryFixture {
    public static void main(String... args) {
        ScrollRecovery r = new ScrollRecovery();
        check(r.take() == FORWARD, "normal list scroll first");
        check(r.take() == DOWN, "unsupported normal scroll tries directional action");
        check(r.take() == GESTURE, "unmoved viewport can try guarded gesture");
        check(r.take() == RESET, "reset when movement is still absent");
        check(r.take() == FORWARD && r.take() == GESTURE, "recheck after reset");
        check(r.take() == STOP && r.take() == STOP, "unchanged viewport cannot loop");
        check(new ScrollRecovery().take() == FORWARD, "progress starts fresh recovery");
        check(!ScrollRecovery.viewportChanged("a", "a"), "claimed scroll without movement not success");
        check(!ScrollRecovery.viewportChanged("a", ""), "loading screen not success");
        check(ScrollRecovery.viewportChanged("a", "b"), "new viewport resumes run");
        check(ScrollRecovery.allowGesture(true, false, true, true, true, true), "known list action");
        check(!ScrollRecovery.allowGesture(false, false, true, true, true, true), "never swipe details");
        check(!ScrollRecovery.allowGesture(true, true, true, true, true, true), "blocked safe stop");
        check(!ScrollRecovery.allowGesture(true, false, false, true, true, true), "stale window is rejected");
        check(!ScrollRecovery.allowGesture(true, false, true, false, true, true), "stale or missing grid");
        check(!ScrollRecovery.allowGesture(true, false, true, true, false, true), "unbounded viewport rejected");
        check(!ScrollRecovery.allowGesture(true, false, true, true, true, false), "avoid dragging overlay");

        UiProbe home=base();
        node(home,0,0,905,140,60,"首页",true);
        node(home,0,380,65,100,40,"发现",true);
        node(home,0,10,108,120,40,"推荐",true);
        node(home,0,0,165,1000,725,"",false).cls="androidx.recyclerview.widget.RecyclerView";
        node(home,4,14,170,464,365,"",true);
        node(home,5,20,440,428,48,"怎么拍老苏州的小吃",false).id="note_title";
        node(home,4,520,170,464,365,"",true);
        UiProbe.Node second = node(home,7,535,440,420,48,"苏州家具店改造记录",false);
        second.id="note_title";
        check(home.listRegion(false)==4 && home.hasTwoListCards(4), "non-scrollable recycler still has verified grid");
        String before=home.listSignature();
        second.text="苏州家具店怎么摆沙发";
        check(ScrollRecovery.viewportChanged(before, home.listSignature()), "card replacement verifies progress");
        UiProbe video=base();
        node(video,0,0,30,1000,875,"",false).cls="android.view.TextureView";
        check(video.listRegion(false)<0 && video.listRegion(true)<0, "player never provides a list viewport");
        System.out.println("PASS - " + checks + " list scroll and recovery checks");
    }
}
