package cn.leafloop.app;

import static cn.leafloop.app.ProbeFixture.*;
import static cn.leafloop.app.RunSafety.PageStep.*;

public final class VideoFlowFixture {
    public static void main(String[] args) {
        UiProbe video = base();
        node(video, 0, 0, 40, 1000, 870, "", false).cls = "android.view.TextureView";
        node(video, 0, 36, 65, 88, 55, "返回", true);
        node(video, 0, 38, 737, 740, 55, "苏州的桑拿鸡该怎么拍", false).id = "video_caption";
        check(video.isVideoNote() && video.detail(), "bare player detected, even before rail appears");
        check(!video.activeFeed(false) && !video.activeFeed(true), "video cannot receive a list scroll");
        UiProbe.Note note = video.noteMatchingCard("苏州的桑拿鸡该怎么拍");
        check(note != null && video.sameNote(note.anchor), "target title verified");
        check(video.noteMatchingCard("苏州的桑拿鸡怎么蒸才嫩") == null, "different title not substituted");
        check(!video.sameNote(null), "missing identity never authorizes interaction");
        check(RunSafety.detailDecision(false, false, true, true, true) == CONTINUE, "anchored detail");
        check(RunSafety.detailDecision(false, false, true, true, false) == RETURN_TO_LIST, "changed video skips, no action");
        check(RunSafety.detailDecision(false, false, true, false, false) == RETURN_TO_LIST, "unverifiable detail skips");
        check(RunSafety.detailDecision(false, true, false, true, false) == ON_LIST, "manual return permits next item");
        check(RunSafety.detailDecision(true, true, false, true, true) == STOP, "open editor wins over list");
        check(RunSafety.detailDecision(false, false, false, true, false) == STOP, "unknown destination stops");
        check(RunSafety.returnDecision(false, false, true, false, 0, false, true) == BACK, "detail exits");
        check(RunSafety.returnDecision(false, false, false, false, 1, false, true) == WAIT, "transient loading waits");
        check(RunSafety.returnDecision(false, true, false, false, 1, false, true) == ON_LIST, "return completes without another back");
        check(RunSafety.returnDecision(false, false, false, true, 1, false, true) == BACK, "owned drawer can exit");
        check(RunSafety.returnDecision(false, false, true, true, 2, false, true) == WAIT, "back attempts bounded");
        check(RunSafety.returnDecision(false, false, true, true, 2, true, true) == STOP, "no infinite recovery");
        check(RunSafety.returnDecision(true, false, true, true, 0, false, true) == STOP, "never dismiss a live draft");
        System.out.println("PASS - " + checks + " video, identity and recovery checks");
    }
}
