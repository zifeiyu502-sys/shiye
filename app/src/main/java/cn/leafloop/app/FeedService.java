package cn.leafloop.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class FeedService extends AccessibilityService {
    public static volatile FeedService instance;
    private static final String PKG = "com.xingin.xhs";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> seen = new HashSet<>();
    private final Set<String> drafts = new HashSet<>();
    private Plan plan;
    private int token, scrolls, skippedCount, returnAttempts;
    private boolean returnFromOwnedEditor, refreshedWithoutProgress;
    private int notesSinceBreak;
    private long deadline, lastActionAt, lastCommentAt, restingUntil;
    private boolean waiting, reviewing, paused, aiUnavailable, inCommentFlow, currentIsVideo;
    private String cardKey, anchor, draft;
    private Thread worker;

    private WindowManager wm;
    private WindowManager.LayoutParams hudParams;
    private LinearLayout banner, review, statsRow;
    private TextView caption, subStatus, quote, pauseBtn, counterText;
    private ProgressBar progressBar;

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override public void onInterrupt() { stopRun("无障碍服务已中断"); }

    @Override public boolean onUnbind(Intent intent) {
        stopRun("无障碍服务已断开");
        if (instance == this) instance = null;
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        stopRun("无障碍服务已关闭");
        if (instance == this) instance = null;
        super.onDestroy();
    }

    public void begin() {
        if (plan != null || !RunState.running || RunState.plan == null) return;
        token++;
        plan = RunState.plan;
        seen.clear();
        drafts.clear();
        reviewing = paused = aiUnavailable = inCommentFlow = currentIsVideo = false;
        scrolls = skippedCount = 0;
        notesSinceBreak = 0;
        returnAttempts = 0;
        refreshedWithoutProgress = false;
        restingUntil = 0;
        lastCommentAt = 0;
        lastActionAt = now();
        waiting = true;
        deadline = now() + 30000;
        try {
            attachBanner();
            report(plan.searchMode ? "等待进入小红书执行搜索：" + plan.searchQuery : "等待切入小红书推荐页");
            updateHudStats();
            main.postDelayed(watch, 1000);
            after(gaussianDelay(950, 260), this::awaitFeed);
        } catch (RuntimeException e) {
            stopRun("无法显示悬浮窗，请检查悬浮窗权限");
        }
    }

    public void stopRun(String reason) {
        if (plan == null) return;
        token++;
        main.removeCallbacksAndMessages(null);
        if (worker != null) worker.interrupt();
        worker = null;
        reviewing = paused = inCommentFlow = currentIsVideo = false;
        if (banner != null) {
            try { wm.removeViewImmediate(banner); } catch (RuntimeException ignored) {}
        }
        banner = review = statsRow = null;
        quote = caption = subStatus = pauseBtn = counterText = null;
        progressBar = null;
        plan = null;
        cardKey = anchor = draft = null;
        seen.clear();
        drafts.clear();
        RunState.finish(this, reason);
    }

    private long now() { return SystemClock.elapsedRealtime(); }

    private long gaussianDelay(int meanMs, int stdDevMs) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        double val = meanMs + rnd.nextGaussian() * stdDevMs;
        long min = Math.max(220L, (long) (meanMs * 0.55));
        long max = (long) (meanMs * 1.75) + 350L;
        return Math.max(min, Math.min(max, Math.round(val)));
    }

    private void report(String line) {
        lastActionAt = now();
        if (caption != null) caption.setText(line);
        updateHudStats();
        RunState.log(this, line);
    }

    private void updateHudStats() {
        if (plan == null || counterText == null || progressBar == null) return;
        progressBar.setMax(plan.limit);
        progressBar.setProgress(Math.min(RunState.viewed, plan.limit));
        String extra = plan.hasIndustryFilter() ? "  ·  筛过 " + skippedCount : "";
        counterText.setText(String.format(Locale.CHINA,
                "进度 %d/%d  ·  赞 %d  藏 %d  关 %d  评请求 %d%s",
                RunState.viewed, plan.limit, RunState.liked, RunState.saved, RunState.followed, RunState.commentRequests, extra));
    }

    private boolean available() {
        if (plan == null) return false;
        if (!RunState.running) {
            stopRun("任务已结束");
            return false;
        }
        return true;
    }

    private boolean isLocked() {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        return km != null && km.isKeyguardLocked();
    }

    private static boolean target(AccessibilityNodeInfo n) {
        return n != null && PKG.contentEquals(String.valueOf(n.getPackageName()));
    }

    private AccessibilityNodeInfo getXhsRoot() {
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (target(active)) return active;
        release(active);
        return null;
    }

    private boolean targetIsActive() {
        AccessibilityNodeInfo active = getXhsRoot();
        try {
            return active != null && !isLocked();
        } finally {
            release(active);
        }
    }

    @SuppressWarnings("deprecation")
    private static void release(AccessibilityNodeInfo n) {
        if (n != null && Build.VERSION.SDK_INT < 33) n.recycle();
    }

    private boolean backInTarget() {
        return available() && targetIsActive() && performGlobalAction(GLOBAL_ACTION_BACK);
    }

    private static final String WINDOW_LEFT = "已离开小红书或有其他窗口遮挡，任务已停止";
    private static final String CHECK_NEEDED = "遇到验证或登录提示，任务已停止，请手动处理";
    private static final String RATE_LIMITED = "遇到平台频率限制，任务已停止";

    private final Runnable watch = new Runnable() {
        @Override public void run() {
            try {
                if (!available()) return;
                if (isLocked()) {
                    stopRun("设备已锁屏，任务已停止");
                    return;
                }
                if (!waiting && !targetIsActive()) {
                    stopRun(WINDOW_LEFT);
                    return;
                }
                if (!waiting && !paused && !reviewing && worker == null && !inCommentFlow
                        && now() - Math.max(lastActionAt, restingUntil) > Math.max(40000L, plan.maxSeconds * 1000L + 15000L)) {
                    stopRun("页面长时间无响应，任务已停止");
                    return;
                }
                main.postDelayed(this, 1000);
            } catch (RuntimeException e) {
                stopRun("无法核实当前窗口，任务已停止");
            }
        }
    };

    private interface Step { void accept(Frame f); }

    private void after(long ms, Step step) {
        final int expected = token;
        main.postDelayed(() -> {
            if (token != expected) return;
            try {
                if (!available()) return;
                if (isLocked()) {
                    stopRun("设备已锁屏，任务已停止");
                    return;
                }
                if (waiting && now() >= deadline) {
                    stopRun("未能进入目标页面，任务已停止");
                    return;
                }
                if (paused) {
                    after(800, step);
                    return;
                }
                AccessibilityNodeInfo root = getXhsRoot();
                if (root == null) {
                    if (waiting) after(450, step);
                    else stopRun(WINDOW_LEFT);
                    return;
                }
                try (Frame frame = new Frame()) {
                    frame.capture(root);
                    if (frame.hardBlocked()) {
                        stopRun(CHECK_NEEDED);
                    } else if (frame.tempLimited()) {
                        stopRun(RATE_LIMITED);
                    } else if (frame.dismissPopup() >= 0) {
                        stopRun("检测到弹窗，任务已停止，请手动处理");
                    } else {
                        step.accept(frame);
                    }
                }
            } catch (RuntimeException e) {
                stopRun("无法核实页面状态，任务已停止");
            }
        }, ms);
    }

    private void stopForPageChange(String reason) {
        stopRun(reason + "，任务已停止");
    }

    private void awaitFeed(Frame f) {
        if (f.inEditor()) {
            stopRun("检测到评论输入框已打开，任务已停止，未改动原草稿");
            return;
        }

        if (f.activeFeed(plan.searchMode)) {
            if (waiting) {
                waiting = false;
                report(plan.searchMode
                        ? "已进入「" + plan.searchQuery + "」搜索结果，开始浏览"
                        : "已识别推荐流，开始浏览");
                after(gaussianDelay(1200, 320), this::choose);
            } else {
                choose(f);
            }
            return;
        }

        if (plan.searchMode) {
            int boxIdx = f.searchBox();
            if (boxIdx >= 0 && !f.searchResultsFeed()) {
                executeSearchInput(f, boxIdx);
                return;
            }
            if (f.onHomeScreen()) {
                int entryIdx = f.searchEntry();
                if (entryIdx >= 0 && f.pressNode(entryIdx)) {
                    report("正在打开小红书搜索框…");
                    deadline = now() + 8000;
                    after(gaussianDelay(1150, 240), this::awaitFeed);
                    return;
                }
            }
        } else {
            int homeTab = f.homeNavTab();
            if (!f.onHomeScreen() && homeTab >= 0 && f.pressNode(homeTab)) {
                report("已切回小红书首页");
                after(gaussianDelay(1050, 220), this::awaitFeed);
                return;
            }
            if (f.onHomeScreen()) {
                int recTab = f.recommendTab();
                if (recTab >= 0 && f.pressNode(recTab)) {
                    report("正在切回推荐双列流…");
                    after(gaussianDelay(1050, 220), this::awaitFeed);
                    return;
                }
            }
        }

        if (now() >= deadline) {
            stopForPageChange(plan.searchMode ? "未回到搜索结果页" : "未回到推荐页");
        } else {
            after(gaussianDelay(750, 170), this::awaitFeed);
        }
    }

    private void executeSearchInput(Frame f, int boxIdx) {
        f.pressNode(boxIdx);
        after(gaussianDelay(680, 160), nextFrame -> {
            int b2 = nextFrame.searchBox();
            if (b2 >= 0) {
                Bundle args = new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, plan.searchQuery);
                nextFrame.act(b2, AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            }
            report("已输入搜索词：" + plan.searchQuery);
            after(gaussianDelay(950, 220), this::clickSearchSubmit);
        });
    }

    private void clickSearchSubmit(Frame f) {
        int submitIdx = f.searchSubmit();
        if (submitIdx >= 0 && f.pressNode(submitIdx)) {
            report("正在搜索「" + plan.searchQuery + "」…");
            deadline = now() + 8000;
            after(gaussianDelay(1650, 350), this::awaitFeed);
            return;
        }
        int boxIdx = f.searchBox();
        if (boxIdx >= 0 && Build.VERSION.SDK_INT >= 30) {
            f.act(boxIdx, AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId(), null);
        }
        deadline = now() + 8000;
        after(gaussianDelay(1650, 350), this::awaitFeed);
    }

    private void choose(Frame f) {
        if (RunState.viewed >= plan.limit) {
            stopRun("已完成全部 " + plan.limit + " 篇浏览计划");
            return;
        }
        if (!f.activeFeed(plan.searchMode)) {
            stopForPageChange(plan.searchMode ? "当前不在搜索结果页" : "当前不在推荐双列页");
            return;
        }

        if (notesSinceBreak >= 25) {
            notesSinceBreak = 0;
            report("休息 20 秒，随后继续任务");
            restingUntil = now() + 20000;
            after(20000, this::choose);
            return;
        }

        List<UiProbe.Card> candidates = f.visibleCards(seen);
        UiProbe.Card matchedCard = null;
        int screenSkipped = 0;

        for (UiProbe.Card c : candidates) {
            if (plan.matchesIndustry(c.rawTitle)) {
                matchedCard = c;
                break;
            } else {
                seen.add(c.key);
                skippedCount++;
                screenSkipped++;
            }
        }

        if (matchedCard == null) {
            int maxScrollLimit = plan.hasIndustryFilter() ? 12 : 5;
            if (++scrolls > maxScrollLimit) {
                scrolls = 0;
                if (!plan.searchMode && !refreshedWithoutProgress) {
                    refreshedWithoutProgress = true;
                    int recTab = f.recommendTab();
                    if (recTab >= 0 && f.pressNode(recTab)) {
                        report("已刷新推荐流，继续寻找笔记");
                        after(gaussianDelay(1650, 340), this::choose);
                        return;
                    }
                }
                stopForPageChange("未获取到新笔记");
                return;
            }
            if (screenSkipped > 0) {
                report("扫过 " + screenSkipped + " 篇封面，继续下滑浏览");
            } else {
                report("列表下一屏");
            }
            advanceList(f, new ScrollRecovery());
            return;
        }

        scrolls = 0;
        final UiProbe.Card targetCard = matchedCard;
        cardKey = targetCard.key;
        seen.add(cardKey);
        anchor = draft = null;
        currentIsVideo = false;

        report("正在打开下一篇笔记…");
        after(500, tapFrame -> {
            if (!tapFrame.activeFeed(plan.searchMode)) {
                stopForPageChange("打开笔记前页面已变化");
                return;
            }
            // 节点下标只在当前帧有效，从不回退到上一次快照的坐标。
            int tapIndex = tapFrame.cardTarget(cardKey);
            if (tapIndex < 0) {
                report("封面已移出当前页面，跳过");
                after(350, this::choose);
                return;
            }
            if (!tapFrame.pressNode(tapIndex)) {
                report("卡片点击未生效，跳过该篇");
                after(gaussianDelay(850, 200), this::choose);
                return;
            }
            deadline = now() + 6500;
            after(gaussianDelay(1350, 280), this::opened);
        });
    }

    private void advanceList(Frame f, ScrollRecovery recovery) {
        if (!f.activeFeed(plan.searchMode)) {
            stopForPageChange("无法确认原列表，不执行滑动");
            return;
        }
        final String before = f.listSignature();
        final int listWindow = f.window;
        final ScrollRecovery.Action action = recovery.take();
        if (action == ScrollRecovery.Action.STOP) {
            stopRun("列表仍未移动：已等待、重试并尝试复位。任务已停止");
            return;
        }
        if (action == ScrollRecovery.Action.GESTURE) {
            report("滚动控件未移动，核对原列表后尝试手势");
            after(350, fresh -> {
                if (!fresh.activeFeed(plan.searchMode) || fresh.window != listWindow) {
                    stopForPageChange("列表窗口已变，不执行滑动");
                } else if (ScrollRecovery.viewportChanged(before, fresh.listSignature())) {
                    choose(fresh);
                } else {
                    boolean sent = fresh.swipeVerifiedList(plan.searchMode, listWindow, before);
                    checkListAdvance(recovery, before, listWindow, sent ? 1450 : 450, now() + 2300);
                }
            });
            return;
        }
        boolean sent;
        switch (action) {
            case FORWARD:
                sent = f.scrollList(plan.searchMode, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                break;
            case DOWN:
                report("列表暂未移动，改用向下滚动重试");
                sent = f.scrollList(plan.searchMode,
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.getId());
                break;
            case RESET:
                report("正在复位列表，保留已浏览记录");
                int tab = plan.searchMode ? -1 : f.recommendTab();
                sent = tab >= 0 && f.pressNode(tab);
                if (!sent) sent = f.scrollList(plan.searchMode, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
                break;
            default: return;
        }
        long wait = sent ? 1400 : 500;
        checkListAdvance(recovery, before, listWindow, wait, now() + (sent ? 3600 : 1800));
    }

    private void checkListAdvance(ScrollRecovery recovery, String before, int listWindow,
                                  long wait, long until) {
        after(wait, frame -> {
            if (frame.inEditor() || frame.detail() || frame.isVideoNote() || frame.window != listWindow) {
                stopForPageChange("已离开原列表，不执行滑动");
            } else if (frame.activeFeed(plan.searchMode)) {
                if (ScrollRecovery.viewportChanged(before, frame.listSignature())) {
                    report("列表已恢复，继续任务");
                    choose(frame);
                } else {
                    advanceList(frame, recovery);
                }
            } else if (now() < until) {
                checkListAdvance(recovery, before, listWindow, 450, until);
            } else {
                stopForPageChange("列表复位后没能确认原页面");
            }
        });
    }

    private int sampleHumanDwellSeconds() {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        int min = plan.minSeconds;
        int max = plan.maxSeconds;
        if (min >= max) return min;
        int roll = rnd.nextInt(100);
        int span = max - min;
        if (roll < 25) {
            return min + rnd.nextInt(Math.max(1, span / 3 + 1));
        } else if (roll < 80) {
            int low = min + span / 4;
            int high = Math.max(low, max - span / 4);
            return rnd.nextInt(low, high + 1);
        } else {
            int low = Math.max(min, max - span / 3);
            return rnd.nextInt(low, max + 1);
        }
    }

    private void opened(Frame f) {
        if (!f.detail()) {
            if (now() < deadline) {
                after(500, this::opened);
            } else if (f.activeFeed(plan.searchMode)) {
                recordSkip("笔记未打开");
                after(350, this::choose);
            } else {
                stopForPageChange("未识别到笔记详情或原列表");
            }
            return;
        }
        UiProbe.Note note = f.noteMatchingCard(cardKey);
        anchor = note == null ? null : note.anchor;
        currentIsVideo = f.isVideoNote();
        int seconds = sampleHumanDwellSeconds();
        report("正在查看第 " + (RunState.viewed + 1) + "/" + plan.limit + " 篇 · "
                + (currentIsVideo ? "视频原地播放" : "详情原地停留") + " " + seconds + "秒");
        restingUntil = now() + seconds * 1000L;
        // 不滑动任何详情页。部分客户端首帧没有播放器标记，
        // 全屏视频上的纵向手势会翻到下一条，不能用“未检测到视频”来放行。
        after(seconds * 1000L, this::read);
    }

    private void recordSkip(String reason) {
        RunState.pageSkips++;
        report(reason + "，已跳过");
    }

    private boolean checkDetail(Frame f) {
        switch (RunSafety.detailDecision(f.inEditor(), f.activeFeed(plan.searchMode), f.detail(),
                anchor != null, anchor != null && f.sameNote(anchor))) {
            case CONTINUE:
                return true;
            case RETURN_TO_LIST:
                recordSkip("笔记变动或身份无法确认，未继续互动");
                leave(f);
                break;
            case ON_LIST:
                recordSkip("已回到原列表，未继续互动");
                after(400, this::choose);
                break;
            default:
                stopForPageChange("发现意外页面或输入框，未继续互动");
        }
        return false;
    }

    private void read(Frame f) {
        if (!f.detail() || (anchor != null && !f.sameNote(anchor))) {
            checkDetail(f);
            return;
        }
        RunState.viewed++;
        refreshedWithoutProgress = false;
        notesSinceBreak++;
        report("已浏览 " + RunState.viewed + "/" + plan.limit + " 篇");
        if (anchor == null) {
            report("笔记标题无法核对，仅计浏览，不互动");
            leave(f);
            return;
        }
        after(500, ready -> runShuffledActions(ready, Arrays.asList(0, 1, 2), 0));
    }

    private void runShuffledActions(Frame f, List<Integer> order, int idx) {
        if (!checkDetail(f)) return;
        if (idx >= order.size()) {
            after(gaussianDelay(750, 210), this::stepComment);
            return;
        }
        int actionType = order.get(idx);
        if (actionType == 0) {
            doLike(f, () -> runShuffledActionsNext(order, idx + 1));
        } else if (actionType == 1) {
            doSave(f, () -> runShuffledActionsNext(order, idx + 1));
        } else {
            doFollow(f, () -> runShuffledActionsNext(order, idx + 1));
        }
    }

    private void runShuffledActionsNext(List<Integer> order, int nextIdx) {
        // 每次互动（赞、藏、关）之间的拟人手指移动间隔（0.85~1.85秒）
        after(gaussianDelay(1250, 280), nextFrame -> runShuffledActions(nextFrame, order, nextIdx));
    }

    private void doLike(Frame f, Runnable next) {
        if (Plan.hit(plan.like)) {
            int index = f.toggleLike();
            if (index >= 0 && f.pressNode(index)) {
                after(gaussianDelay(1050, 220), check -> {
                    if (!checkDetail(check)) return;
                    if (check.confirmedLike()) {
                        RunState.liked++;
                        report("已点赞笔记");
                    }
                    next.run();
                });
                return;
            }
        }
        next.run();
    }

    private void doSave(Frame f, Runnable next) {
        if (Plan.hit(plan.save)) {
            int index = f.toggleSave();
            if (index >= 0 && f.pressNode(index)) {
                after(gaussianDelay(1050, 220), check -> {
                    if (!checkDetail(check)) return;
                    if (check.confirmedSave()) {
                        RunState.saved++;
                        report("已收藏笔记");
                    }
                    next.run();
                });
                return;
            }
        }
        next.run();
    }

    private void doFollow(Frame f, Runnable next) {
        if (Plan.hit(plan.follow)) {
            int index = f.toggleFollow();
            if (index >= 0 && f.pressNode(index)) {
                after(gaussianDelay(1150, 240), check -> {
                    if (!checkDetail(check)) return;
                    if (check.confirmedFollow()) {
                        RunState.followed++;
                        report("已关注作者");
                    }
                    next.run();
                });
                return;
            }
        }
        next.run();
    }

    private void stepComment(Frame f) {
        if (!checkDetail(f)) return;
        boolean commentCoolDown = (now() - lastCommentAt) < 12000;
        int maxSafeComments = Math.max(30, plan.limit / 4);
        if (aiUnavailable || commentCoolDown || RunState.commentRequests >= maxSafeComments || !Plan.hit(plan.comment)) {
            // 不评论时也停留片刻再返回，避免刚点完赞就秒退
            after(gaussianDelay(850, 230), this::leave);
            return;
        }
        UiProbe.Note note = f.note(cardKey);
        if (note == null || f.prompt() < 0) {
            report("未提取到足够笔记正文或评论入口，跳过评论");
            after(gaussianDelay(650, 180), this::leave);
            return;
        }
        generate(note.content);
    }

    private void generate(String note) {
        final int expected = token;
        final Plan p = plan;
        restingUntil = now() + 25000;
        report("模型正在生成评论…");
        worker = new Thread(() -> {
            String result = "";
            String errMsg = "";
            try {
                result = AiClient.generate(p.baseUrl, p.apiKey, p.model, p.style, note);
            } catch (Exception e) {
                errMsg = e.getMessage() == null ? "AI 请求失败" : e.getMessage();
            }
            final String reply = result;
            final String error = errMsg;
            main.post(() -> {
                if (expected != token || plan != p) return;
                worker = null;
                after(0, frame -> {
                    if (!checkDetail(frame)) return;
                    if (!error.isEmpty()) {
                        aiUnavailable = true;
                        report(error + "，本轮暂停评论");
                        leave(frame);
                    } else if (reply == null || reply.trim().isEmpty() || !drafts.add(reply)) {
                        report("AI 判断本篇无需评论或重复，已跳过");
                        leave(frame);
                    } else {
                        draft = reply;
                        if (plan.autoSend) {
                            // 模拟真人想好评论后抬手点评论框的反应时间
                            after(gaussianDelay(950, 240), this::openEditor);
                        } else {
                            preview();
                        }
                    }
                });
            });
        }, "Spark-Comment");
        worker.start();
    }

    private final Runnable reviewTimeout = () -> {
        if (reviewing) {
            reviewing = false;
            if (review != null) review.setVisibility(View.GONE);
            if (quote != null) quote.setText("");
            report("评论确认超时，已自动跳过继续浏览");
            after(200, this::leave);
        }
    };

    private void preview() {
        reviewing = true;
        quote.setText(draft);
        review.setVisibility(View.VISIBLE);
        report("请确认 AI 评论（90秒内）");
        main.postDelayed(reviewTimeout, 90000);
    }

    private void decide(boolean send) {
        if (!reviewing || plan == null) return;
        reviewing = false;
        main.removeCallbacks(reviewTimeout);
        quote.setText("");
        review.setVisibility(View.GONE);
        if (send) {
            after(200, this::openEditor);
        } else {
            report("已跳过该条评论");
            after(200, this::leave);
        }
    }

    private void openEditor(Frame f) {
        if (!checkDetail(f)) return;
        int promptIdx = f.prompt();
        if (promptIdx < 0 || !f.pressNode(promptIdx)) {
            report("未找到底部评论框，跳过评论");
            leave(f);
            return;
        }
        inCommentFlow = true;
        report("正在打开评论输入框");
        deadline = now() + 5000;
        after(gaussianDelay(1050, 220), this::fill);
    }

    private void fill(Frame f) {
        int index = f.editor();
        if (index < 0) {
            if (now() < deadline) {
                after(450, this::fill);
            } else {
                report("评论输入框未弹出，跳过评论");
                leave(f);
            }
            return;
        }
        UiProbe.Node editor = f.nodes.get(index);
        if (!RunSafety.draftUnchanged(editor.text, editor.showingHint, "")) {
            stopRun("检测到已有草稿，任务已停止，未改动原草稿");
            return;
        }
        if (anchor == null || !f.sameNote(anchor) || draft == null || draft.isEmpty()) {
            stopRun("输入框打开后无法核对原笔记，未填写评论");
            return;
        }
        Bundle val = new Bundle();
        val.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, draft);
        if (!f.act(index, AccessibilityNodeInfo.ACTION_SET_TEXT, val)) {
            stopRun("评论输入未成功，任务已停止，未发送");
            return;
        }
        report("输入完成，正在核对笔记和草稿");
        after(800, this::submit);
    }

    private void submit(Frame f) {
        int index = f.editor();
        int sendIdx = f.send();
        if (index < 0 || sendIdx < 0 || anchor == null || !f.sameNote(anchor)) {
            stopRun("评论界面已变化，任务已停止，未发送");
            return;
        }
        UiProbe.Node editor = f.nodes.get(index);
        if (draft == null || draft.isEmpty()
                || !RunSafety.draftUnchanged(editor.text, editor.showingHint, draft)) {
            stopRun("检测到草稿已变化，任务已停止，未发送");
            return;
        }
        if (!f.pressNode(sendIdx)) {
            stopRun("发送点击未生效，结果未确认，任务已停止");
            return;
        }
        RunState.commentRequests++;
        lastCommentAt = now();
        report("已触发发送请求，发布结果未确认");
        deadline = now() + 5000;
        after(1300, this::submitted);
    }

    private void submitted(Frame f) {
        if (!f.inEditor() && f.send() < 0 && (f.detail() || f.prompt() >= 0)) {
            inCommentFlow = false;
            report("评论输入框已关闭，发布结果未确认");
            after(1250, this::leave);
        } else if (now() < deadline) {
            after(550, this::submitted);
        } else {
            stopRun("评论发布结果未确认，任务已停止，未重试");
        }
    }

    private void leave(Frame f) {
        returnAttempts = 0;
        returnFromOwnedEditor = inCommentFlow;
        inCommentFlow = false;
        draft = null;
        deadline = now() + 7000;
        returnToList(f, true);
    }

    private void returnToList(Frame f, boolean mayBack) {
        // 勿把搜索结果上的“返回”当成视频详情页的返回按钮。
        switch (RunSafety.returnDecision(f.inEditor(), f.activeFeed(plan.searchMode), f.detail(),
                (returnFromOwnedEditor || returnAttempts > 0) && f.commentDrawerOpen(),
                returnAttempts, now() >= deadline, mayBack)) {
            case ON_LIST:
                anchor = null;
                currentIsVideo = false;
                after(500, this::choose);
                break;
            case BACK:
                returnAttempts++;
                if (!backInTarget()) {
                    stopForPageChange("返回原列表失败");
                    return;
                }
                after(1000, next -> returnToList(next, true));
                break;
            case WAIT:
                after(500, next -> returnToList(next, true));
                break;
            default:
                stopForPageChange("无法确认回到原列表");
        }
    }

    private static String string(CharSequence s) { return s == null ? "" : s.toString().trim(); }

    private final class Frame extends UiProbe implements AutoCloseable {
        final List<AccessibilityNodeInfo> raw = new ArrayList<>();
        final DisplayMetrics metrics = getResources().getDisplayMetrics();

        void capture(AccessibilityNodeInfo root) {
            window = root.getWindowId();
            visit(root, -1, 0);
        }

        private void visit(AccessibilityNodeInfo info, int parent, int depth) {
            if (depth > 60 || raw.size() >= 750) {
                release(info);
                return;
            }
            if (!target(info)) { release(info); return; }
            int own = raw.size();
            raw.add(info);
            Node n = new Node();
            nodes.add(n);
            n.parent = parent;
            Rect box = new Rect();
            info.getBoundsInScreen(box);
            n.l = 1000 * box.left / Math.max(1, metrics.widthPixels);
            n.t = 1000 * box.top / Math.max(1, metrics.heightPixels);
            n.r = 1000 * box.right / Math.max(1, metrics.widthPixels);
            n.b = 1000 * box.bottom / Math.max(1, metrics.heightPixels);
            n.visible = info.isVisibleToUser() && !box.isEmpty()
                    && n.r > 0 && n.l < 1000 && n.b > 0 && n.t < 1000;
            if (n.visible) {
                n.text = string(info.getText());
                n.desc = string(info.getContentDescription());
                n.hint = string(info.getHintText());
                n.id = string(info.getViewIdResourceName()).toLowerCase(Locale.ROOT);
                n.cls = string(info.getClassName());
                if (Build.VERSION.SDK_INT >= 30) n.state = string(info.getStateDescription());
                n.showingHint = info.isShowingHintText();
                n.enabled = info.isEnabled();
                n.click = info.isClickable();
                n.scroll = info.isScrollable();
                n.editable = info.isEditable();
                n.focused = info.isFocused();
                n.selected = info.isSelected();
                n.checked = info.isChecked();
            }
            int count = info.getChildCount();
            for (int i = 0; i < count; i++) {
                AccessibilityNodeInfo child = info.getChild(i);
                if (child != null) visit(child, own, depth + 1);
            }
        }

        boolean act(int index, int action, Bundle args) {
            if (index < 0 || index >= raw.size() || !available() || !targetIsActive()) return false;
            AccessibilityNodeInfo item = raw.get(index);
            if (!item.refresh() || !target(item) || !item.isVisibleToUser() || !item.isEnabled()) return false;
            return item.performAction(action, args);
        }

        boolean pressNode(int index) {
            return act(index, AccessibilityNodeInfo.ACTION_CLICK, null);
        }

        boolean scrollList(boolean searchMode, int action) {
            if (!activeFeed(searchMode)) return false;
            int index = listRegion(searchMode);
            if (index < 0) return false;
            AccessibilityNodeInfo item = raw.get(index);
            if (!item.refresh() || item.getWindowId() != window || !item.isScrollable()) return false;
            return act(index, action, null);
        }

        boolean swipeVerifiedList(boolean searchMode, int expectedWindow, String expectedCards) {
            int index = listRegion(searchMode);
            if (index < 0 || !hasTwoListCards(index)) return false;
            AccessibilityNodeInfo viewport = raw.get(index);
            if (!viewport.refresh() || !target(viewport) || !viewport.isVisibleToUser()
                    || !viewport.isEnabled() || viewport.getWindowId() != expectedWindow) return false;
            Rect region = new Rect();
            viewport.getBoundsInScreen(region);
            if (!region.intersect(0, 0, metrics.widthPixels, metrics.heightPixels)) return false;
            region.inset(dp(16), dp(18));
            boolean bounded = region.width() >= dp(140) && region.height() >= dp(170);
            if (!bounded) return false;
            int y0 = region.top + region.height() * 4 / 5;
            int y1 = region.top + region.height() / 4;
            Rect hud = new Rect();
            if (banner != null && banner.isShown()) {
                int[] xy = new int[2];
                banner.getLocationOnScreen(xy);
                hud.set(xy[0], xy[1], xy[0] + banner.getWidth(), xy[1] + banner.getHeight());
                hud.inset(-dp(8), -dp(8));
            }
            int x = -1;
            for (int part : new int[]{2, 1, 3}) {
                int candidate = region.left + region.width() * part / 4;
                if (!Rect.intersects(hud, new Rect(candidate - dp(6), y1, candidate + dp(6), y0 + 1))) {
                    x = candidate;
                    break;
                }
            }
            AccessibilityNodeInfo active = getXhsRoot();
            if (active == null) return false;
            try (Frame fresh = new Frame()) {
                fresh.capture(active);
                int newIndex = fresh.listRegion(searchMode);
                if (!ScrollRecovery.allowGesture(fresh.activeFeed(searchMode),
                        isLocked() || fresh.hardBlocked() || fresh.tempLimited() || fresh.dismissPopup() >= 0,
                        expectedWindow == fresh.window && expectedWindow == window,
                        !expectedCards.isEmpty() && expectedCards.equals(fresh.listSignature())
                                && newIndex >= 0 && fresh.hasTwoListCards(newIndex),
                        newIndex >= 0 && fresh.sameListBounds(this, newIndex, index), x >= 0)) return false;
            }
            Path motion = new Path();
            motion.moveTo(x, y0);
            motion.lineTo(x, y1);
            GestureDescription g = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(motion, 0, 450)).build();
            return available() && !paused && !isLocked() && dispatchGesture(g, null, null);
        }

        @Override public void close() {
            for (AccessibilityNodeInfo n : raw) release(n);
            raw.clear();
        }
    }

    private int dp(int units) {
        return Math.round(units * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable bg(int color, int radius, int strokeColor, int strokeWidthDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        if (strokeWidthDp > 0) {
            d.setStroke(dp(strokeWidthDp), strokeColor);
        }
        return d;
    }

    private TextView label(String value, int color, float sizeSp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        t.setIncludeFontPadding(false);
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }

    private TextView hudButton(String value, int fill, int textColor, View.OnClickListener tap) {
        TextView t = label(value, textColor, 12.5f, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(bg(fill, 10, 0x22FFFFFF, 1));
        t.setPadding(dp(11), dp(7), dp(11), dp(7));
        t.setMinHeight(dp(34));
        t.setOnClickListener(tap);
        return t;
    }

    private void togglePause() {
        paused = !paused;
        if (pauseBtn != null) {
            pauseBtn.setText(paused ? "继续" : "暂停");
            pauseBtn.setBackground(bg(paused ? 0xFFA74D24 : 0x26FFFFFF, 10, 0x33FFFFFF, 1));
        }
        if (subStatus != null) {
            subStatus.setText(paused ? "已暂停" : "运行中");
            subStatus.setTextColor(paused ? 0xFFF7CA63 : 0xFFFFC779);
        }
        report(paused ? "已暂停任务（点击继续恢复）" : "已恢复自动运行");
    }

    private void attachBanner() {
        wm = getSystemService(WindowManager.class);
        banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPadding(dp(13), dp(11), dp(13), dp(11));
        GradientDrawable shellBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xF2181520, 0xF23B211F});
        shellBg.setCornerRadius(dp(18));
        shellBg.setStroke(dp(1), 0x38FFC695);
        banner.setBackground(shellBg);
        banner.setElevation(dp(8));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        View dot = new View(this);
        dot.setBackground(bg(0xFFFFA65D, 4, 0, 0));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dotLp.rightMargin = dp(6);
        topBar.addView(dot, dotLp);

        TextView brand = label("星火", 0xFFFFF3E9, 12.5f, true);
        topBar.addView(brand);

        subStatus = label("运行中", 0xFFFFC779, 10f, true);
        subStatus.setPadding(dp(6), dp(2), dp(6), dp(2));
        subStatus.setBackground(bg(0x22FFA65D, 6, 0, 0));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
        badgeLp.leftMargin = dp(6);
        topBar.addView(subStatus, badgeLp);

        View spacer = new View(this);
        topBar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        pauseBtn = hudButton("暂停", 0x26FFFFFF, Color.WHITE, v -> togglePause());
        LinearLayout.LayoutParams pauseLp = new LinearLayout.LayoutParams(-2, -2);
        pauseLp.rightMargin = dp(6);
        topBar.addView(pauseBtn, pauseLp);

        TextView stopBtn = hudButton("停止", 0xFFD9534F, Color.WHITE, v -> stopRun("已手动停止"));
        topBar.addView(stopBtn);

        banner.addView(topBar);

        caption = label("准备就绪", Color.WHITE, 13.5f, true);
        caption.setMaxLines(2);
        caption.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(-1, -2);
        capLp.topMargin = dp(8);
        banner.addView(caption, capLp);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setProgressDrawable(createProgressDrawable());
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(-1, dp(4));
        progLp.topMargin = dp(7);
        banner.addView(progressBar, progLp);

        statsRow = new LinearLayout(this);
        statsRow.setGravity(Gravity.CENTER_VERTICAL);
        counterText = label("进度 0/0  ·  赞 0  藏 0  关 0  评请求 0", 0xFFEAC9B8, 11.5f, false);
        statsRow.addView(counterText);
        LinearLayout.LayoutParams statsLp = new LinearLayout.LayoutParams(-1, -2);
        statsLp.topMargin = dp(6);
        banner.addView(statsRow, statsLp);

        review = new LinearLayout(this);
        review.setOrientation(LinearLayout.VERTICAL);
        review.setPadding(dp(10), dp(9), dp(10), dp(9));
        review.setBackground(bg(0x28000000, 12, 0x30FFFFFF, 1));
        LinearLayout.LayoutParams revLp = new LinearLayout.LayoutParams(-1, -2);
        revLp.topMargin = dp(9);

        TextView aiTag = label("DeepSeek 拟写评论预览：", 0xFFFFC695, 11.5f, true);
        review.addView(aiTag);

        quote = label("", Color.WHITE, 14f, false);
        quote.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(-1, -2);
        qLp.topMargin = dp(4);
        qLp.bottomMargin = dp(8);
        review.addView(quote, qLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        actions.addView(hudButton("跳过本条", 0x26FFFFFF, 0xFFFFF3E9, v -> decide(false)));
        TextView submit = hudButton("确认发送", 0xFFF7CA63, 0xFF142F2B, v -> decide(true));
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-2, -2);
        subLp.leftMargin = dp(8);
        actions.addView(submit, subLp);
        review.addView(actions);
        review.setVisibility(View.GONE);
        banner.addView(review, revLp);

        int width = Math.min(dp(304), getResources().getDisplayMetrics().widthPixels - dp(24));
        hudParams = new WindowManager.LayoutParams(
                width, -2,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT);
        hudParams.gravity = Gravity.TOP | Gravity.END;
        hudParams.x = dp(12);
        hudParams.y = dp(92);

        banner.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float touchX, touchY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (hudParams == null || wm == null) return false;
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = hudParams.x;
                        startY = hudParams.y;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(touchX - event.getRawX());
                        int dy = Math.round(event.getRawY() - touchY);
                        if (Math.abs(dx) > 6 || Math.abs(dy) > 6) moved = true;
                        hudParams.x = Math.max(0, startX + dx);
                        hudParams.y = Math.max(0, startY + dy);
                        try {
                            wm.updateViewLayout(banner, hudParams);
                        } catch (RuntimeException ignored) {}
                        return true;
                    case MotionEvent.ACTION_UP:
                        return moved;
                }
                return false;
            }
        });

        wm.addView(banner, hudParams);
    }

    private android.graphics.drawable.Drawable createProgressDrawable() {
        GradientDrawable bgTrack = bg(0x28FFFFFF, 3, 0, 0);
        GradientDrawable fgFill = bg(0xFFFFA65D, 3, 0, 0);
        android.graphics.drawable.ClipDrawable clip =
                new android.graphics.drawable.ClipDrawable(fgFill, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        return new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{bgTrack, clip});
    }
}
