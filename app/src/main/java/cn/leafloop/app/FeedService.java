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
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** Explicit, foreground-only sessions with autonomous self-healing and floating HUD. */
public final class FeedService extends AccessibilityService {
    public static volatile FeedService instance;
    private static final String PKG = "com.xingin.xhs";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> seen = new HashSet<>();
    private final Set<String> drafts = new HashSet<>();
    private Plan plan;
    private int token, scrolls, skippedCount, recoveryCycle, outsideCount;
    private long deadline, missingSince, lastActionAt;
    private boolean waiting, reviewing, paused, aiUnavailable, inCommentFlow;
    private String cardKey, anchor, draft;
    private Thread worker;

    // Floating HUD views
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
        reviewing = paused = aiUnavailable = inCommentFlow = false;
        scrolls = skippedCount = recoveryCycle = outsideCount = 0;
        missingSince = 0;
        lastActionAt = now();
        waiting = true;
        deadline = now() + 30000;
        try {
            attachBanner();
            report(plan.searchMode ? "等待进入小红书执行搜索：" + plan.searchQuery : "等待切入小红书推荐页");
            updateHudStats();
            main.postDelayed(watch, 900);
            after(750, this::awaitFeed);
        } catch (RuntimeException e) {
            stopRun("无法显示悬浮窗，请检查无障碍权限");
        }
    }

    public void stopRun(String reason) {
        if (plan == null) return;
        token++;
        main.removeCallbacksAndMessages(null);
        if (worker != null) worker.interrupt();
        worker = null;
        reviewing = paused = inCommentFlow = false;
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
                "进度 %d/%d  ·  赞 %d  藏 %d  关 %d  评 %d%s",
                RunState.viewed, plan.limit, RunState.liked, RunState.saved, RunState.followed, RunState.commented, extra));
    }

    private boolean available() {
        if (plan == null) return false;
        if (!RunState.running) {
            stopRun("任务已结束");
            return false;
        }
        // 仅当屏幕完全锁屏时暂停等待，不再因为瞬时息屏波动或切出窗口直接退出任务
        if (getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            stopRun("设备已锁屏，任务已安全停止");
            return false;
        }
        return true;
    }

    private static boolean target(AccessibilityNodeInfo n) {
        return n != null && PKG.contentEquals(String.valueOf(n.getPackageName()));
    }

    /** 获取小红书当前最顶层交互窗口 */
    private AccessibilityNodeInfo getXhsRoot() {
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (target(active)) return active;
        release(active);
        if (Build.VERSION.SDK_INT >= 21) {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) {
                AccessibilityNodeInfo best = null;
                int bestLayer = -1;
                for (AccessibilityWindowInfo w : windows) {
                    if (w == null) continue;
                    AccessibilityNodeInfo root = w.getRoot();
                    if (target(root)) {
                        if (w.getLayer() >= bestLayer) {
                            release(best);
                            best = root;
                            bestLayer = w.getLayer();
                        } else {
                            release(root);
                        }
                    } else {
                        release(root);
                    }
                }
                if (best != null) return best;
            }
        }
        return null;
    }

    /** 尝试把小红书重新拉回前台（用于误触外部广告跳转、系统弹窗遮挡或返回桌面后的全自动恢复） */
    private void bringXhsToFront() {
        try {
            Intent open = getPackageManager().getLaunchIntentForPackage(PKG);
            if (open != null) {
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                startActivity(open);
            }
        } catch (Exception ignored) {}
    }

    /** 尝试关闭系统权限弹窗或第三方弹窗中的否定/关闭按钮 */
    private boolean tryDismissSystemDialog() {
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active == null) return false;
        try {
            String pkg = String.valueOf(active.getPackageName());
            if (PKG.equals(pkg) || pkg.equals(getPackageName())) return false;
            return clickDismissInTree(active, 0);
        } finally {
            release(active);
        }
    }

    @SuppressWarnings("deprecation")
    private boolean clickDismissInTree(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 25) return false;
        try {
            if (node.isVisibleToUser() && node.isEnabled()) {
                String t = string(node.getText());
                String d = string(node.getContentDescription());
                String combined = (t + " " + d).trim();
                if (combined.matches("(?:仅在使用中允许|允许|拒绝|禁止|不允许|取消|关闭|暂不开启|以后再说|我知道了|知道了|跳过)")) {
                    AccessibilityNodeInfo cur = node;
                    for (int i = 0; i < 4 && cur != null; i++) {
                        if (cur.isClickable() && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                            return true;
                        }
                        AccessibilityNodeInfo p = cur.getParent();
                        if (cur != node) release(cur);
                        cur = p;
                    }
                    if (cur != null && cur != node) release(cur);
                }
            }
            int count = node.getChildCount();
            for (int i = 0; i < count; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    boolean clicked = clickDismissInTree(child, depth + 1);
                    release(child);
                    if (clicked) return true;
                }
            }
            return false;
        } catch (RuntimeException e) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private static void release(AccessibilityNodeInfo n) {
        if (n != null && Build.VERSION.SDK_INT < 33) n.recycle();
    }

    /** 守护线程：遇到其他弹窗、误触跳转外部应用或长时间无进展时，全自动返回并拉起小红书恢复，永不轻易退出 */
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            try {
                if (!available()) return;
                if (!paused && !reviewing) {
                    AccessibilityNodeInfo root = getXhsRoot();
                    try {
                        if (root == null) {
                            outsideCount++;
                            if (missingSince == 0) missingSince = now();

                            if (!waiting) {
                                // 优先尝试自动点掉系统权限/外部弹窗
                                if (tryDismissSystemDialog()) {
                                    report("已自动处理外部弹窗，返回小红书");
                                } else if (outsideCount == 2 || outsideCount == 4) {
                                    report("检测到外部弹窗/页面离开，尝试返回 (" + outsideCount + ")");
                                    performGlobalAction(GLOBAL_ACTION_BACK);
                                } else if (outsideCount >= 5) {
                                    report("正在自动拉起小红书恢复运行…");
                                    bringXhsToFront();
                                    outsideCount = 0;
                                    missingSince = now();
                                }
                            }
                        } else {
                            outsideCount = 0;
                            missingSince = 0;
                            // 看门狗：如果主流程超过 16 秒没有任何动作推进（例如卡在未知弹窗），强制触发一次自愈
                            if (!waiting && now() - lastActionAt > 16000) {
                                recoverToFeed("检测到界面停滞，自动执行返回自愈");
                            }
                        }
                    } finally {
                        release(root);
                    }
                }
                main.postDelayed(this, 1000);
            } catch (RuntimeException e) {
                main.postDelayed(this, 1500);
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
                if (paused) {
                    after(500, step);
                    return;
                }
                if (waiting && now() >= deadline) {
                    // 首次等待超时也不退出，而是自动拉起小红书继续尝试
                    report("正在自动拉起小红书进入目标页…");
                    bringXhsToFront();
                    deadline = now() + 15000;
                    after(1200, step);
                    return;
                }
                AccessibilityNodeInfo root = getXhsRoot();
                if (root == null) {
                    if (waiting || inCommentFlow) {
                        after(450, step);
                    } else if (now() - missingSince > 2500) {
                        recoverToFeed("页面被遮挡或切出，正在自动恢复");
                    } else {
                        after(450, step);
                    }
                    return;
                }
                try (Frame frame = new Frame()) {
                    frame.capture(root);
                    if (frame.hardBlocked()) {
                        // 遇到登录/滑块验证先尝试返回一次（有时是评论触发的登录框，返回即可回到笔记）
                        if (recoveryCycle < 2) {
                            recoverToFeed("检测到验证/登录弹窗，尝试返回绕过");
                        } else {
                            // 仍需人工验证时，自动进入暂停态等待用户处理，而非直接销毁任务
                            if (!paused) {
                                togglePause();
                                report("需人工完成安全验证，处理后点「继续」");
                            }
                            after(1500, step);
                        }
                        return;
                    }
                    if (frame.tempLimited()) {
                        report("触发官方频率提示，自动静默等待 12 秒后继续…");
                        recoverToFeed("频控避让恢复");
                        return;
                    }
                    int popupClose = frame.dismissPopup();
                    if (popupClose >= 0) {
                        frame.click(popupClose);
                        report("已自动关闭干扰弹窗");
                        after(850, step);
                        return;
                    }
                    step.accept(frame);
                }
            } catch (RuntimeException e) {
                recoverToFeed("节点解析波动，自动恢复中");
            }
        }, ms);
    }

    /** 多级全自动自愈恢复：永不半途退出，逐级升级恢复手段直至回到目标双列流 */
    private void recoverToFeed(String reason) {
        inCommentFlow = false;
        draft = null;
        recoveryCycle++;
        report(reason + " · 第" + recoveryCycle + "次自愈");

        int stage = recoveryCycle % 5;
        if (stage == 1 || stage == 2) {
            // 阶段 1-2：发送标准返回键关闭弹窗/详情页
            performGlobalAction(GLOBAL_ACTION_BACK);
        } else if (stage == 3) {
            // 阶段 3：连续双返回，破除嵌套半屏弹窗/浮窗
            performGlobalAction(GLOBAL_ACTION_BACK);
            main.postDelayed(() -> performGlobalAction(GLOBAL_ACTION_BACK), 380);
        } else if (stage == 4) {
            // 阶段 4：点击屏幕边缘安全空白处关闭无按钮遮罩，并尝试返回
            tapSafeEdge();
            main.postDelayed(() -> performGlobalAction(GLOBAL_ACTION_BACK), 400);
        } else {
            // 阶段 5：重新拉起小红书主界面重置导航栈
            bringXhsToFront();
        }

        deadline = now() + 7500;
        after(1300, this::awaitFeed);
    }

    /** 点击屏幕顶部状态栏下方或底部导航栏上方的安全空白边缘，消除遮罩型弹窗 */
    private void tapSafeEdge() {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        float x = metrics.widthPixels * 0.5f;
        float y = metrics.heightPixels * 0.12f;
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 60)).build();
        dispatchGesture(g, null, null);
    }

    private void awaitFeed(Frame f) {
        if (f.inEditor()) {
            performGlobalAction(GLOBAL_ACTION_BACK);
            after(800, this::awaitFeed);
            return;
        }

        // 1. 已处于目标双列流（推荐页 或 搜索结果页）
        if (f.activeFeed(plan.searchMode)) {
            recoveryCycle = 0;
            if (waiting) {
                waiting = false;
                report(plan.searchMode
                        ? "已进入「" + plan.searchQuery + "」搜索结果，开始浏览"
                        : "已识别推荐流，开始模拟浏览");
                after(humanDelay(600, 1200), this::choose);
            } else {
                choose(f);
            }
            return;
        }

        // 2. 搜索模式下的自动导航
        if (plan.searchMode) {
            int boxIdx = f.searchBox();
            if (boxIdx >= 0 && !f.searchResultsFeed()) {
                executeSearchInput(f, boxIdx);
                return;
            }
            if (f.onHomeScreen()) {
                int entryIdx = f.searchEntry();
                if (entryIdx >= 0 && f.click(entryIdx)) {
                    report("正在打开小红书搜索框…");
                    deadline = now() + 8000;
                    after(950, this::awaitFeed);
                    return;
                }
            }
        } else {
            // 推荐模式下：如果在小红书首页但不在「推荐/发现」Tab（例如误点了购物/消息/我/同城/直播），主动点回「首页」和「推荐」
            int homeTab = f.homeNavTab();
            if (!f.onHomeScreen() && homeTab >= 0 && f.click(homeTab)) {
                report("已切回小红书首页");
                after(850, this::awaitFeed);
                return;
            }
            if (f.onHomeScreen()) {
                int recTab = f.recommendTab();
                if (recTab >= 0 && f.click(recTab)) {
                    report("正在切回推荐双列流…");
                    after(850, this::awaitFeed);
                    return;
                }
            }
        }

        // 3. 尚未到达目标双列流，尝试返回或继续升级自愈
        if (now() >= deadline) {
            recoverToFeed(plan.searchMode ? "未回到搜索结果页，继续自动恢复" : "未回到推荐页，继续自动恢复");
        } else {
            int backIdx = f.back();
            if (backIdx >= 0 && now() > deadline - 2500) {
                f.click(backIdx);
            }
            after(650, this::awaitFeed);
        }
    }

    /** 在搜索页顶部输入框写入关键词并点击搜索 */
    private void executeSearchInput(Frame f, int boxIdx) {
        UiProbe.Node box = f.nodes.get(boxIdx);
        if (!box.focused) {
            f.act(boxIdx, AccessibilityNodeInfo.ACTION_FOCUS, null);
        }
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, plan.searchQuery);
        boolean setOk = f.act(boxIdx, AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        if (!setOk) {
            f.click(boxIdx);
            after(600, nextFrame -> {
                int b2 = nextFrame.searchBox();
                if (b2 >= 0) {
                    Bundle a2 = new Bundle();
                    a2.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, plan.searchQuery);
                    nextFrame.act(b2, AccessibilityNodeInfo.ACTION_SET_TEXT, a2);
                }
                after(600, this::clickSearchSubmit);
            });
            return;
        }
        report("已输入搜索词：" + plan.searchQuery);
        after(650, this::clickSearchSubmit);
    }

    private void clickSearchSubmit(Frame f) {
        int submitIdx = f.searchSubmit();
        if (submitIdx >= 0 && f.click(submitIdx)) {
            report("正在搜索「" + plan.searchQuery + "」…");
            deadline = now() + 8000;
            after(1400, this::awaitFeed);
            return;
        }
        int boxIdx = f.searchBox();
        if (boxIdx >= 0 && Build.VERSION.SDK_INT >= 30) {
            f.act(boxIdx, AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId(), null);
        }
        deadline = now() + 8000;
        after(1400, this::awaitFeed);
    }

    private long humanDelay(int minMs, int maxMs) {
        return ThreadLocalRandom.current().nextInt(minMs, maxMs + 1);
    }

    private void choose(Frame f) {
        if (RunState.viewed >= plan.limit) {
            stopRun("已完成全部 " + plan.limit + " 篇浏览计划");
            return;
        }
        if (!f.activeFeed(plan.searchMode)) {
            recoverToFeed(plan.searchMode ? "当前不在搜索结果页，自动返回" : "当前不在推荐双列页，自动返回");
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
                // 连续多屏无新内容时，点一下顶部「推荐/发现」或返回刷新内容流，不终止任务
                if (!plan.searchMode) {
                    int recTab = f.recommendTab();
                    if (recTab >= 0 && f.click(recTab)) {
                        report("已刷新推荐流，继续寻找笔记");
                        after(1400, this::choose);
                        return;
                    }
                }
                recoverToFeed("刷新页面获取新笔记");
                return;
            }
            if (screenSkipped > 0) {
                report("已跳过 " + screenSkipped + " 篇非目标行业笔记，继续下滑");
            } else {
                report("拟人下滑浏览下一屏");
            }
            boolean moved = f.swipeFeed(plan.searchMode);
            if (!moved) {
                int scroller = f.scroller();
                moved = scroller >= 0 && f.act(scroller, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null);
            }
            if (!moved) {
                recoverToFeed("滑动未响应，尝试返回恢复");
                return;
            }
            after(humanDelay(1300, 2200), this::choose);
            return;
        }

        scrolls = 0;
        cardKey = matchedCard.key;
        seen.add(cardKey);
        anchor = draft = null;
        if (!f.click(matchedCard.target)) {
            report("卡片点击未生效，跳过该篇");
            after(humanDelay(600, 1000), this::choose);
            return;
        }
        String prefix = plan.hasIndustryFilter() ? "命中行业词 · 点开：" : "点开笔记：";
        report(prefix + cardKey.substring(0, Math.min(8, cardKey.length())) + "…");
        deadline = now() + 6000;
        after(1100, this::opened);
    }

    private void opened(Frame f) {
        if (!f.detail()) {
            if (now() < deadline) {
                after(500, this::opened);
            } else {
                recoverToFeed("未识别到笔记详情，返回双列流");
            }
            return;
        }
        recoveryCycle = 0;
        UiProbe.Note note = f.note(cardKey);
        anchor = note == null ? null : note.anchor;
        RunState.viewed++;
        int seconds = ThreadLocalRandom.current().nextInt(plan.minSeconds, plan.maxSeconds + 1);
        report("正在阅读第 " + RunState.viewed + "/" + plan.limit + " 篇 · 停留 " + seconds + " 秒");

        if (seconds >= 7 && ThreadLocalRandom.current().nextBoolean()) {
            long firstHalf = (seconds * 1000L) / 2;
            long secondHalf = (seconds * 1000L) - firstHalf;
            after(firstHalf, mid -> {
                if (mid.detail() && mid.sameNote(anchor)) {
                    mid.swipeDetailGentle();
                }
                after(secondHalf, this::read);
            });
        } else {
            after(seconds * 1000L, this::read);
        }
    }

    private boolean checkDetail(Frame f) {
        if (f.inEditor()) return false;
        if (!f.detail()) {
            recoverToFeed("详情页状态偏移，自动返回双列流");
            return false;
        }
        if (anchor != null && !f.sameNote(anchor)) {
            recoverToFeed("笔记内容已切换，返回双列流");
            return false;
        }
        return true;
    }

    private void read(Frame f) {
        if (!checkDetail(f)) return;
        UiProbe.Note note = f.note(cardKey);
        if (note != null) anchor = note.anchor;
        stepLike(f);
    }

    // 步骤 1：随机点赞
    private void stepLike(Frame f) {
        if (!checkDetail(f)) return;
        if (Plan.hit(plan.like)) {
            int index = f.toggleLike();
            if (index >= 0 && f.click(index)) {
                after(humanDelay(850, 1300), next -> {
                    if (!checkDetail(next)) return;
                    if (next.confirmedLike()) {
                        RunState.liked++;
                        report("已点赞笔记");
                    } else {
                        report("点赞状态未变化，继续下一步");
                    }
                    after(humanDelay(450, 850), this::stepSave);
                });
                return;
            }
            report("跳过点赞（已赞或无按钮）");
        }
        after(humanDelay(300, 600), this::stepSave);
    }

    // 步骤 2：随机收藏
    private void stepSave(Frame f) {
        if (!checkDetail(f)) return;
        if (Plan.hit(plan.save)) {
            int index = f.toggleSave();
            if (index >= 0 && f.click(index)) {
                after(humanDelay(850, 1300), next -> {
                    if (!checkDetail(next)) return;
                    if (next.confirmedSave()) {
                        RunState.saved++;
                        report("已收藏笔记");
                    } else {
                        report("收藏状态未变化，继续下一步");
                    }
                    after(humanDelay(450, 850), this::stepFollow);
                });
                return;
            }
            report("跳过收藏（已藏或无按钮）");
        }
        after(humanDelay(300, 600), this::stepFollow);
    }

    // 步骤 3：随机关注
    private void stepFollow(Frame f) {
        if (!checkDetail(f)) return;
        if (Plan.hit(plan.follow)) {
            int index = f.toggleFollow();
            if (index >= 0 && f.click(index)) {
                after(humanDelay(900, 1400), next -> {
                    if (!checkDetail(next)) return;
                    if (next.confirmedFollow()) {
                        RunState.followed++;
                        report("已关注作者");
                    } else {
                        report("关注状态未变化，继续下一步");
                    }
                    after(humanDelay(450, 850), this::stepComment);
                });
                return;
            }
            report("跳过关注（已关注或无按钮）");
        }
        after(humanDelay(300, 600), this::stepComment);
    }

    // 步骤 4：DeepSeek 智能评论
    private void stepComment(Frame f) {
        if (!checkDetail(f)) return;
        if (aiUnavailable || !Plan.hit(plan.comment)) {
            leave(f);
            return;
        }
        UiProbe.Note note = f.note(cardKey);
        if (note == null || f.prompt() < 0) {
            report("未提取到足够笔记正文或评论入口，跳过评论");
            leave(f);
            return;
        }
        generate(note.content);
    }

    private void generate(String note) {
        final int expected = token;
        final Plan p = plan;
        report("DeepSeek 正在阅读并拟写评论…");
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
                        if (plan.autoSend) openEditor(frame);
                        else preview();
                    }
                });
            });
        }, "Shiye-DeepSeek");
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
            after(150, this::openEditor);
        } else {
            report("已跳过该条评论");
            after(150, this::leave);
        }
    }

    private void openEditor(Frame f) {
        if (!checkDetail(f)) return;
        int promptIdx = f.prompt();
        if (promptIdx < 0 || !f.click(promptIdx)) {
            report("未找到底部评论框，跳过评论");
            leave(f);
            return;
        }
        inCommentFlow = true;
        report("正在打开评论输入框");
        deadline = now() + 4500;
        after(850, this::fill);
    }

    private void fill(Frame f) {
        int index = f.editor();
        if (index < 0) {
            if (now() < deadline) {
                after(450, this::fill);
            } else {
                inCommentFlow = false;
                report("评论输入框未弹出，跳过评论");
                if (f.commentDrawerOpen() || !f.detail()) {
                    performGlobalAction(GLOBAL_ACTION_BACK);
                    after(900, this::leave);
                } else {
                    leave(f);
                }
            }
            return;
        }
        UiProbe.Node editor = f.nodes.get(index);
        if (!editor.text.isEmpty() && !editor.showingHint) {
            inCommentFlow = false;
            report("检测到已有草稿，跳过以免覆盖");
            performGlobalAction(GLOBAL_ACTION_BACK);
            after(800, this::leave);
            return;
        }
        if (!editor.focused) {
            f.act(index, AccessibilityNodeInfo.ACTION_FOCUS, null);
        }
        Bundle value = new Bundle();
        value.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, draft);
        if (!f.act(index, AccessibilityNodeInfo.ACTION_SET_TEXT, value)) {
            inCommentFlow = false;
            report("评论输入未成功，已跳过");
            performGlobalAction(GLOBAL_ACTION_BACK);
            after(800, this::leave);
            return;
        }
        report("已填入评论，准备发送");
        after(humanDelay(750, 1200), this::submit);
    }

    private void submit(Frame f) {
        int index = f.editor();
        int sendIdx = f.send();
        if (index < 0 || sendIdx < 0) {
            inCommentFlow = false;
            report("发送按钮未就绪，跳过评论");
            performGlobalAction(GLOBAL_ACTION_BACK);
            after(800, this::leave);
            return;
        }
        String currentText = f.nodes.get(index).text;
        if (!draft.equals(currentText) || f.nodes.get(index).showingHint) {
            Bundle value = new Bundle();
            value.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, draft);
            f.act(index, AccessibilityNodeInfo.ACTION_SET_TEXT, value);
            after(500, retryFrame -> {
                int s2 = retryFrame.send();
                if (s2 >= 0 && retryFrame.click(s2)) {
                    report("已点击发送，等待评论上屏");
                    deadline = now() + 5000;
                    after(1200, this::submitted);
                } else {
                    inCommentFlow = false;
                    report("评论发送异常，返回继续浏览");
                    performGlobalAction(GLOBAL_ACTION_BACK);
                    after(800, this::leave);
                }
            });
            return;
        }
        if (!f.click(sendIdx)) {
            inCommentFlow = false;
            report("发送点击未生效，跳过评论");
            performGlobalAction(GLOBAL_ACTION_BACK);
            after(800, this::leave);
            return;
        }
        report("已点击发送，等待评论完成");
        deadline = now() + 5000;
        after(1200, this::submitted);
    }

    private void submitted(Frame f) {
        if (f.inEditor()) {
            if (now() < deadline) {
                performGlobalAction(GLOBAL_ACTION_BACK);
                after(800, this::submitted);
            } else {
                inCommentFlow = false;
                RunState.commented++;
                report("评论已提交，收起输入框");
                performGlobalAction(GLOBAL_ACTION_BACK);
                after(900, this::leave);
            }
            return;
        }
        if (f.send() < 0 && (f.detail() || f.prompt() >= 0)) {
            inCommentFlow = false;
            RunState.commented++;
            report("评论发布成功");
            after(humanDelay(650, 1100), this::leave);
        } else if (now() < deadline) {
            after(500, this::submitted);
        } else {
            inCommentFlow = false;
            RunState.commented++;
            report("已提交评论，返回继续");
            after(500, this::leave);
        }
    }

    private void leave(Frame f) {
        inCommentFlow = false;
        draft = null;
        if (f.activeFeed(plan.searchMode)) {
            after(humanDelay(600, 1100), this::choose);
            return;
        }
        int backIdx = f.back();
        boolean clickedBack = backIdx >= 0 && f.click(backIdx);
        if (!clickedBack) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        }
        deadline = now() + 6000;
        after(1000, this::awaitFeed);
    }

    private static String string(CharSequence s) { return s == null ? "" : s.toString().trim(); }

    /** Never hold platform nodes across a delay or AI call. */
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
            if (index < 0 || index >= raw.size() || !available()) return false;
            AccessibilityNodeInfo item = raw.get(index);
            if (!item.refresh() || !target(item) || !item.isVisibleToUser() || !item.isEnabled()) return false;
            return item.performAction(action, args);
        }

        boolean click(int index) { return act(index, AccessibilityNodeInfo.ACTION_CLICK, null); }

        /** 带轻微水平弧度与变速的拟人双列流滑动（兼容推荐流与搜索结果流） */
        boolean swipeFeed(boolean searchMode) {
            if (!activeFeed(searchMode) || nodes.isEmpty()) return false;
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            float startX = metrics.widthPixels * (0.44f + rnd.nextFloat() * 0.14f);
            float endX = startX + metrics.widthPixels * (rnd.nextFloat() * 0.06f - 0.03f);
            float startY = metrics.heightPixels * (0.74f + rnd.nextFloat() * 0.06f);
            float endY = metrics.heightPixels * (0.24f + rnd.nextFloat() * 0.07f);
            long duration = rnd.nextLong(380, 560);
            Path motion = new Path();
            motion.moveTo(startX, startY);
            motion.quadTo((startX + endX) / 2f + rnd.nextInt(-18, 19), (startY + endY) / 2f, endX, endY);
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(motion, 0, duration)).build();
            return dispatchGesture(gesture, null, null);
        }

        /** 详情页阅读时的轻度上滑 */
        void swipeDetailGentle() {
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            float x = metrics.widthPixels * (0.48f + rnd.nextFloat() * 0.08f);
            float startY = metrics.heightPixels * 0.65f;
            float endY = metrics.heightPixels * (0.46f + rnd.nextFloat() * 0.06f);
            Path motion = new Path();
            motion.moveTo(x, startY);
            motion.lineTo(x + rnd.nextInt(-10, 11), endY);
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(motion, 0, rnd.nextLong(320, 480))).build();
            dispatchGesture(gesture, null, null);
        }

        @Override public void close() {
            for (AccessibilityNodeInfo n : raw) release(n);
            raw.clear();
        }
    }

    // ==================== 现代化深色磨砂悬浮窗 HUD ====================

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
            pauseBtn.setBackground(bg(paused ? 0xFF2EA07A : 0x26FFFFFF, 10, 0x33FFFFFF, 1));
        }
        if (subStatus != null) {
            subStatus.setText(paused ? "PAUSED" : "RUNNING");
            subStatus.setTextColor(paused ? 0xFFF7CA63 : 0xFF5EEAD4);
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
                new int[]{0xEE0F2924, 0xF2153831});
        shellBg.setCornerRadius(dp(18));
        shellBg.setStroke(dp(1), 0x387CE6C8);
        banner.setBackground(shellBg);
        banner.setElevation(dp(8));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        View dot = new View(this);
        dot.setBackground(bg(0xFF34D399, 4, 0, 0));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dotLp.rightMargin = dp(6);
        topBar.addView(dot, dotLp);

        TextView brand = label("拾页助手", 0xFFE2F5EE, 12.5f, true);
        topBar.addView(brand);

        subStatus = label("RUNNING", 0xFF5EEAD4, 10f, true);
        subStatus.setPadding(dp(6), dp(2), dp(6), dp(2));
        subStatus.setBackground(bg(0x2234D399, 6, 0, 0));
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
        counterText = label("进度 0/0  ·  赞 0  藏 0  关 0  评 0", 0xFFA7D7C5, 11.5f, false);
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

        TextView aiTag = label("DeepSeek 拟写评论预览：", 0xFF7CE6C8, 11.5f, true);
        review.addView(aiTag);

        quote = label("", Color.WHITE, 14f, false);
        quote.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(-1, -2);
        qLp.topMargin = dp(4);
        qLp.bottomMargin = dp(8);
        review.addView(quote, qLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        actions.addView(hudButton("跳过本条", 0x26FFFFFF, 0xFFE2F5EE, v -> decide(false)));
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
        GradientDrawable fgFill = bg(0xFF34D399, 3, 0, 0);
        android.graphics.drawable.ClipDrawable clip =
                new android.graphics.drawable.ClipDrawable(fgFill, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        return new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{bgTrack, clip});
    }
}
