package cn.xinghai.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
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

public final class FeedService extends AccessibilityService {
    public static volatile FeedService instance;
    private static final String PKG = "com.ss.android.ugc.aweme";
    private static final String CHANNEL_ID = "leafloop_keepalive";
    private static final int NOTIF_ID = 10086;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> seen = new HashSet<>();
    private final Set<String> drafts = new HashSet<>();
    private Plan plan;
    private int token, scrolls, skippedCount, recoveryCycle, outsideCount;
    private int notesSinceMicroRest, nextMicroRestThreshold;
    private int notesSinceWaveRest, nextWaveRestThreshold;
    private long deadline, missingSince, lastActionAt, lastCommentAt, autoPausedAt;
    private boolean waiting, reviewing, paused, autoPaused, aiUnavailable, inCommentFlow, currentIsVideo;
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

    private void startKeepAlive() {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "星海运行保活", NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CHANNEL_ID)
                    : new Notification.Builder(this);
            Notification notif = b.setContentTitle("星海正在运行")
                    .setContentText("星海引擎正在后台运行，请保持后台锁定")
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .setOngoing(true)
                    .build();
            startForeground(NOTIF_ID, notif);
        } catch (Exception ignored) {}
    }

    private void stopKeepAlive() {
        try {
            stopForeground(true);
        } catch (Exception ignored) {}
    }

    public void begin() {
        if (plan != null || !RunState.running || RunState.plan == null) return;
        token++;
        plan = RunState.plan;
        seen.clear();
        drafts.clear();
        reviewing = paused = aiUnavailable = inCommentFlow = currentIsVideo = false;
        scrolls = skippedCount = recoveryCycle = outsideCount = 0;
        notesSinceMicroRest = notesSinceWaveRest = 0;
        nextMicroRestThreshold = ThreadLocalRandom.current().nextInt(6, 12);
        nextWaveRestThreshold = ThreadLocalRandom.current().nextInt(28, 42);
        missingSince = lastCommentAt = autoPausedAt = 0;
        autoPaused = false;
        lastActionAt = now();
        waiting = true;
        deadline = now() + 30000;
        startKeepAlive();
        try {
            attachBanner();
            report(plan.searchMode ? "等待进入抖音执行搜索：" + plan.searchQuery : "等待切入抖音推荐页");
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
        stopKeepAlive();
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
                "进度 %d/%d  ·  赞 %d  藏 %d  关 %d  评 %d%s",
                RunState.viewed, plan.limit, RunState.liked, RunState.saved, RunState.followed, RunState.commented, extra));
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

    private void bringXhsToFront() {
        try {
            Intent open = getPackageManager().getLaunchIntentForPackage(PKG);
            if (open != null) {
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                startActivity(open);
            }
        } catch (Exception ignored) {}
    }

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

    private final Runnable watch = new Runnable() {
        @Override public void run() {
            try {
                if (!available()) return;
                if (isLocked()) {
                    lastActionAt = now();
                    if (caption != null) caption.setText("设备已锁屏，解锁后自动继续…");
                    main.postDelayed(this, 1500);
                    return;
                }
                if (paused && autoPaused && plan != null && plan.autoRecoverMinutes > 0 && autoPausedAt > 0) {
                    long timeoutMs = plan.autoRecoverMinutes * 60_000L;
                    long elapsedMs = now() - autoPausedAt;
                    if (elapsedMs >= timeoutMs) {
                        autoPaused = false;
                        autoPausedAt = 0;
                        recoveryCycle = 0;
                        paused = false;
                        lastActionAt = now();
                        if (pauseBtn != null) {
                            pauseBtn.setText("暂停");
                            pauseBtn.setBackground(bg(0x26FFFFFF, 10, 0x33FFFFFF, 1));
                        }
                        if (subStatus != null) {
                            subStatus.setText("STARSEA");
                            subStatus.setTextColor(0xFF00B4D8);
                        }
                        recoverToFeed("自动暂停已超时(" + plan.autoRecoverMinutes + "分)，正在自动恢复");
                    } else if (caption != null) {
                        long leftSec = Math.max(1L, (timeoutMs - elapsedMs) / 1000L);
                        caption.setText("已自动暂停 · 剩余 " + leftSec + " 秒尝试恢复");
                    }
                }
                if (!paused && !reviewing) {
                    AccessibilityNodeInfo root = getXhsRoot();
                    try {
                        if (root == null) {
                            outsideCount++;
                            if (missingSince == 0) missingSince = now();

                            if (!waiting) {
                                if (tryDismissSystemDialog()) {
                                    report("已自动处理外部弹窗，返回抖音");
                                } else if (outsideCount == 2 || outsideCount == 4) {
                                    report("检测到外部弹窗/页面离开，尝试返回 (" + outsideCount + ")");
                                    performGlobalAction(GLOBAL_ACTION_BACK);
                                } else if (outsideCount >= 5) {
                                    report("正在自动拉起抖音恢复运行…");
                                    bringXhsToFront();
                                    outsideCount = 0;
                                    missingSince = now();
                                }
                            }
                        } else {
                            outsideCount = 0;
                            missingSince = 0;
                            if (!waiting && worker == null && !inCommentFlow && now() - lastActionAt > 40000) {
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
                if (paused || isLocked()) {
                    lastActionAt = now();
                    after(800, step);
                    return;
                }
                if (waiting && now() >= deadline) {
                    report("正在自动拉起抖音进入目标页…");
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
                        if (recoveryCycle < 3) {
                            recoverToFeed("检测到验证/登录弹窗，尝试返回绕过");
                        } else {
                            if (!paused) {
                                String tip = plan.autoRecoverMinutes > 0
                                        ? "需完成安全验证（" + plan.autoRecoverMinutes + "分钟后自动重试）"
                                        : "需人工完成安全验证，处理后点「继续」";
                                enterAutoPause(tip);
                            }
                            after(1500, step);
                        }
                        return;
                    }
                    if (frame.tempLimited()) {
                        report("触发官方频率提示，进入 35 秒静默避让…");
                        lastActionAt = now() + 35000;
                        after(35000, f2 -> recoverToFeed("频控避让恢复"));
                        return;
                    }
                    int popupClose = frame.dismissPopup();
                    if (popupClose >= 0) {
                        frame.humanTap(popupClose);
                        report("已自动关闭干扰弹窗");
                        after(gaussianDelay(1050, 240), step);
                        return;
                    }
                    step.accept(frame);
                }
            } catch (RuntimeException e) {
                recoverToFeed("节点解析波动，自动恢复中");
            }
        }, ms);
    }

    private void recoverToFeed(String reason) {
        inCommentFlow = false;
        currentIsVideo = false;
        draft = null;
        recoveryCycle++;
        report(reason + " · 第" + recoveryCycle + "次自愈");

        int stage = recoveryCycle % 5;
        if (stage == 1 || stage == 2) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        } else if (stage == 3) {
            performGlobalAction(GLOBAL_ACTION_BACK);
            main.postDelayed(() -> performGlobalAction(GLOBAL_ACTION_BACK), gaussianDelay(480, 110));
        } else if (stage == 4) {
            tapSafeEdge();
            main.postDelayed(() -> performGlobalAction(GLOBAL_ACTION_BACK), gaussianDelay(500, 110));
        } else {
            bringXhsToFront();
        }

        deadline = now() + 7500;
        after(gaussianDelay(1450, 280), this::awaitFeed);
    }

    private void tapSafeEdge() {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        float x = metrics.widthPixels * (0.42f + rnd.nextFloat() * 0.16f);
        float y = metrics.heightPixels * (0.11f + rnd.nextFloat() * 0.03f);
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, rnd.nextLong(55, 105))).build();
        dispatchGesture(g, null, null);
    }

    private void awaitFeed(Frame f) {
        if (f.inEditor()) {
            performGlobalAction(GLOBAL_ACTION_BACK);
            after(gaussianDelay(950, 200), this::awaitFeed);
            return;
        }

        if (f.activeFeed(plan.searchMode)) {
            recoveryCycle = 0;
            if (waiting) {
                waiting = false;
                report(plan.searchMode
                        ? "已进入「" + plan.searchQuery + "」搜索结果，开始浏览"
                        : "已识别推荐流，开始拟人浏览");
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
                if (entryIdx >= 0 && f.humanTap(entryIdx)) {
                    report("正在打开抖音搜索框…");
                    deadline = now() + 8000;
                    after(gaussianDelay(1150, 240), this::awaitFeed);
                    return;
                }
            }
        } else {
            int homeTab = f.homeNavTab();
            if (!f.onHomeScreen() && homeTab >= 0 && f.humanTap(homeTab)) {
                report("已切回抖音首页");
                after(gaussianDelay(1050, 220), this::awaitFeed);
                return;
            }
            if (f.onHomeScreen()) {
                int recTab = f.recommendTab();
                if (recTab >= 0 && f.humanTap(recTab)) {
                    report("正在切回推荐视频流…");
                    after(gaussianDelay(1050, 220), this::awaitFeed);
                    return;
                }
            }
        }

        if (now() >= deadline) {
            recoverToFeed(plan.searchMode ? "未回到搜索结果页，继续自动恢复" : "未回到推荐页，继续自动恢复");
        } else {
            int backIdx = f.back();
            if (backIdx >= 0 && now() > deadline - 2500) {
                f.humanTap(backIdx);
            }
            after(gaussianDelay(750, 170), this::awaitFeed);
        }
    }

    private void executeSearchInput(Frame f, int boxIdx) {
        f.humanTap(boxIdx);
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
        if (submitIdx >= 0 && f.humanTap(submitIdx)) {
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
            recoverToFeed(plan.searchMode ? "当前不在搜索结果页，自动返回" : "当前不在推荐双列页，自动返回");
            return;
        }

        if (notesSinceWaveRest >= nextWaveRestThreshold) {
            notesSinceWaveRest = 0;
            notesSinceMicroRest = 0;
            nextWaveRestThreshold = ThreadLocalRandom.current().nextInt(28, 42);
            long waveRestMs = gaussianDelay(46000, 11000);
            lastActionAt = now() + waveRestMs;
            report(String.format(Locale.CHINA, "波次深度歇息 %.0f 秒（模拟真人刷累歇息）…", waveRestMs / 1000f));
            after(waveRestMs, this::choose);
            return;
        }

        if (notesSinceMicroRest >= nextMicroRestThreshold) {
            notesSinceMicroRest = 0;
            nextMicroRestThreshold = ThreadLocalRandom.current().nextInt(6, 12);
            long restMs = gaussianDelay(9500, 2400);
            lastActionAt = now() + restMs;
            report(String.format(Locale.CHINA, "拟人歇息 %.1f 秒…", restMs / 1000f));
            after(restMs, this::choose);
            return;
        }

        if (seen.size() > 260) {
            Iterator<String> it = seen.iterator();
            int removed = 0;
            while (it.hasNext() && removed < 80) {
                it.next();
                it.remove();
                removed++;
            }
        }

        List<UiProbe.Card> candidates = f.visibleCards(seen);
        UiProbe.Card matchedCard = null;
        int screenSkipped = 0;

        for (UiProbe.Card c : candidates) {
            if (plan.matchesIndustry(c.rawTitle)) {
                if (candidates.size() > 1 && matchedCard == null
                        && ThreadLocalRandom.current().nextInt(100) < 20) {
                    seen.add(c.key);
                    screenSkipped++;
                    continue;
                }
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
                if (!plan.searchMode) {
                    int recTab = f.recommendTab();
                    if (recTab >= 0 && f.humanTap(recTab)) {
                        report("已刷新推荐流，继续寻找笔记");
                        after(gaussianDelay(1650, 340), this::choose);
                        return;
                    }
                }
                recoverToFeed("刷新页面获取新笔记");
                return;
            }
            if (screenSkipped > 0) {
                report("扫过 " + screenSkipped + " 篇封面，继续下滑浏览");
            } else {
                report("拟人非线性下滑浏览下一屏");
            }
            boolean moved = f.swipeFeedNatural(plan.searchMode);
            if (!moved) {
                int scroller = f.scroller();
                moved = scroller >= 0 && f.act(scroller, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null);
            }
            if (!moved) {
                recoverToFeed("滑动未响应，尝试返回恢复");
                return;
            }
            after(gaussianDelay(2100, 480), this::choose);
            return;
        }

        scrolls = 0;
        final UiProbe.Card targetCard = matchedCard;
        cardKey = targetCard.key;
        seen.add(cardKey);
        anchor = draft = null;
        currentIsVideo = false;

        long glanceMs = gaussianDelay(980, 260);
        String prefix = plan.hasIndustryFilter() ? "瞄中行业词封面：" : "看到感兴趣封面：";
        report(prefix + cardKey.substring(0, Math.min(8, cardKey.length())) + "…");

        after(glanceMs, tapFrame -> {
            if (!tapFrame.activeFeed(plan.searchMode)) {
                choose(tapFrame);
                return;
            }
            int tapIndex = targetCard.target;
            for (UiProbe.Card fresh : tapFrame.visibleCards(Collections.emptySet())) {
                if (fresh.key.equals(cardKey)) {
                    tapIndex = fresh.target;
                    break;
                }
            }
            if (!tapFrame.humanTap(tapIndex)) {
                report("卡片点击未生效，跳过该篇");
                after(gaussianDelay(850, 200), this::choose);
                return;
            }
            deadline = now() + 9500;
            after(gaussianDelay(1350, 280), this::opened);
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
            if (!f.activeFeed(plan.searchMode) && now() < deadline + 2000) {
                after(650, this::opened);
            } else if (now() < deadline) {
                after(650, this::opened);
            } else {
                paused = false;
                autoPaused = false;
                autoPausedAt = 0;
                report("未识别到视频播放页，自动返回继续下一篇");
                performGlobalAction(GLOBAL_ACTION_BACK);
                deadline = now() + 6500;
                after(gaussianDelay(1200, 260), this::awaitFeed);
            }
            return;
        }
        recoveryCycle = 0;
        notesSinceMicroRest++;
        notesSinceWaveRest++;
        UiProbe.Note note = f.note(cardKey);
        anchor = note == null ? null : note.anchor;
        RunState.viewed++;
        int seconds = sampleHumanDwellSeconds();

        currentIsVideo = f.isVideoNote();
        UiProbe.CarouselInfo initialCarousel = currentIsVideo ? null : f.detectMultiImageCarousel();
        String mediaTag = currentIsVideo
                ? "视频"
                : (initialCarousel != null ? "多图(" + initialCarousel.totalPages + "张)" : "单图/正文");

        report("刷第 " + RunState.viewed + "/" + plan.limit + " 个[" + mediaTag + "] · " + seconds + "秒");

        long totalMs = seconds * 1000L;
        lastActionAt = now() + totalMs + 3000L;

        if (currentIsVideo) {
            after(totalMs, this::read);
            return;
        }

        if (seconds >= 5) {
            long settleMs = gaussianDelay(1450, 260);
            long remainMs = Math.max(2500L, totalMs - settleMs);
            long step1 = (long) (remainMs * (0.30 + ThreadLocalRandom.current().nextDouble() * 0.14));
            long step2 = (long) (remainMs * (0.30 + ThreadLocalRandom.current().nextDouble() * 0.14));
            long step3 = Math.max(850L, remainMs - step1 - step2);

            final int remainingPages = (initialCarousel != null && initialCarousel.totalPages > 2)
                    ? Math.max(0, initialCarousel.totalPages - initialCarousel.currentPage)
                    : 0;
            final int maxSwipes = remainingPages > 0
                    ? Math.min(remainingPages, ThreadLocalRandom.current().nextInt(1, Math.min(4, remainingPages + 1)))
                    : 0;

            after(settleMs + step1, mid1 -> {
                if (!mid1.detail() || !mid1.sameNote(anchor)) {
                    after(450, this::read);
                    return;
                }
                if (mid1.isVideoNote()) {
                    currentIsVideo = true;
                }
                if (!currentIsVideo) {
                    UiProbe.CarouselInfo c1 = mid1.detectMultiImageCarousel();
                    if (c1 != null && c1.totalPages > 2 && maxSwipes >= 1 && c1.canSwipeNext()) {
                        mid1.swipeCarouselLeft(c1);
                    } else if (c1 == null || c1.totalPages <= 2) {
                        mid1.swipeDetailNatural(false);
                    }
                }

                after(step2, mid2 -> {
                    if (mid2.isVideoNote()) {
                        currentIsVideo = true;
                    }
                    if (mid2.detail() && mid2.sameNote(anchor) && !currentIsVideo) {
                        UiProbe.CarouselInfo c2 = mid2.detectMultiImageCarousel();
                        int roll = ThreadLocalRandom.current().nextInt(100);
                        if (c2 != null && c2.totalPages > 2 && maxSwipes >= 2 && c2.canSwipeNext() && roll < 70) {
                            mid2.swipeCarouselLeft(c2);
                        } else if (roll < 55) {
                            mid2.swipeDetailNatural(false);
                        }
                    }
                    after(step3, this::read);
                });
            });
        } else {
            after(totalMs, this::read);
        }
    }

    private boolean checkDetail(Frame f) {
        if (f.inEditor()) return false;
        if (!f.detail()) {
            recoverToFeed("详情页状态偏移，自动返回视频流");
            return false;
        }
        if (anchor != null && !f.sameNote(anchor)) {
            recoverToFeed("视频内容已切换，返回视频流");
            return false;
        }
        return true;
    }

    private void read(Frame f) {
        if (!checkDetail(f)) return;
        UiProbe.Note note = f.note(cardKey);
        if (note != null) anchor = note.anchor;

        after(gaussianDelay(920, 220), readyFrame -> {
            if (!checkDetail(readyFrame)) return;
            List<Integer> order = new ArrayList<>(Arrays.asList(0, 1, 2));
            Collections.shuffle(order, ThreadLocalRandom.current());
            runShuffledActions(readyFrame, order, 0);
        });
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
        after(gaussianDelay(1250, 280), nextFrame -> runShuffledActions(nextFrame, order, nextIdx));
    }

    private void doLike(Frame f, Runnable next) {
        if (Plan.hit(plan.like)) {
            int index = f.toggleLike();
            if (index >= 0 && f.humanTap(index)) {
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
            if (index >= 0 && f.humanTap(index)) {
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
            if (index >= 0 && f.humanTap(index)) {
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
        if (aiUnavailable || commentCoolDown || RunState.commented >= maxSafeComments || !Plan.hit(plan.comment)) {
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
        lastActionAt = now() + 25000;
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
                        if (plan.autoSend) {
                            after(gaussianDelay(950, 240), this::openEditor);
                        } else {
                            preview();
                        }
                    }
                });
            });
        }, "StarSea-DeepSeek");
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
        if (promptIdx < 0 || !f.humanTap(promptIdx)) {
            report("未找到底部评论框，跳过评论");
            leave(f);
            return;
        }
        inCommentFlow = true;
        report("正在打开评论输入框");
        deadline = now() + 5000;
        after(gaussianDelay(1050, 220), this::fill);
    }

    private List<String> buildTypingChunks(String text) {
        List<String> chunks = new ArrayList<>();
        if (text == null || text.isEmpty()) return chunks;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        int len = text.length();
        int pos = 0;
        while (pos < len) {
            int step = rnd.nextInt(2, 5);
            int next = Math.min(len, pos + step);
            while (next < len && "，。！？、；：~～…,.!?".indexOf(text.charAt(next)) >= 0) {
                next++;
            }
            chunks.add(text.substring(0, next));
            pos = next;
        }
        return chunks;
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
                    after(950, this::leave);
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
            after(850, this::leave);
            return;
        }
        if (!editor.focused) {
            f.humanTap(index);
        }

        List<String> chunks = buildTypingChunks(draft);
        if (chunks.isEmpty()) {
            inCommentFlow = false;
            performGlobalAction(GLOBAL_ACTION_BACK);
            after(800, this::leave);
            return;
        }

        after(gaussianDelay(680, 150), startFrame -> typeChunkStep(startFrame, chunks, 0));
    }

    private void typeChunkStep(Frame f, List<String> chunks, int stepIdx) {
        int index = f.editor();
        if (index < 0) {
            inCommentFlow = false;
            report("输入框意外关闭，跳过评论");
            after(800, this::leave);
            return;
        }
        String partial = chunks.get(stepIdx);
        Bundle val = new Bundle();
        val.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, partial);
        if (!f.act(index, AccessibilityNodeInfo.ACTION_SET_TEXT, val)) {
            inCommentFlow = false;
            report("评论输入未成功，已跳过");
            performGlobalAction(GLOBAL_ACTION_BACK);
            after(850, this::leave);
            return;
        }

        int totalSteps = chunks.size();
        report(String.format(Locale.CHINA, "正在拟人输入评论 (%d/%d)…", stepIdx + 1, totalSteps));
        lastActionAt = now() + 15000;

        if (stepIdx + 1 < totalSteps) {
            boolean endsWithPunct = "，。！？、；：~～…,.!?".indexOf(partial.charAt(partial.length() - 1)) >= 0;
            long pauseMs = gaussianDelay(endsWithPunct ? 1050 : 760, 230);
            after(pauseMs, nextFrame -> typeChunkStep(nextFrame, chunks, stepIdx + 1));
        } else {
            report("输入完成，核对后准备发送…");
            after(gaussianDelay(1680, 340), this::submit);
        }
    }

    private void submit(Frame f) {
        int index = f.editor();
        int sendIdx = f.send();
        if (index < 0 || sendIdx < 0) {
            inCommentFlow = false;
            report("发送按钮未就绪，跳过评论");
            performGlobalAction(GLOBAL_ACTION_BACK);
            after(850, this::leave);
            return;
        }
        String currentText = f.nodes.get(index).text;
        if (!draft.equals(currentText) || f.nodes.get(index).showingHint) {
            Bundle value = new Bundle();
            value.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, draft);
            f.act(index, AccessibilityNodeInfo.ACTION_SET_TEXT, value);
            after(gaussianDelay(900, 200), retryFrame -> {
                int s2 = retryFrame.send();
                if (s2 >= 0 && retryFrame.humanTap(s2)) {
                    report("已点击发送，等待评论上屏");
                    deadline = now() + 5000;
                    after(1300, this::submitted);
                } else {
                    inCommentFlow = false;
                    report("评论发送异常，返回继续浏览");
                    performGlobalAction(GLOBAL_ACTION_BACK);
                    after(850, this::leave);
                }
            });
            return;
        }
        if (!f.humanTap(sendIdx)) {
            inCommentFlow = false;
            report("发送点击未生效，跳过评论");
            performGlobalAction(GLOBAL_ACTION_BACK);
            after(850, this::leave);
            return;
        }
        report("已点击发送，等待评论完成");
        deadline = now() + 5000;
        after(1300, this::submitted);
    }

    private void submitted(Frame f) {
        if (f.inEditor()) {
            if (now() < deadline) {
                performGlobalAction(GLOBAL_ACTION_BACK);
                after(850, this::submitted);
            } else {
                inCommentFlow = false;
                RunState.commented++;
                lastCommentAt = now();
                report("评论已提交，收起输入框");
                performGlobalAction(GLOBAL_ACTION_BACK);
                after(gaussianDelay(1200, 260), this::leave);
            }
            return;
        }
        if (f.send() < 0 && (f.detail() || f.prompt() >= 0)) {
            inCommentFlow = false;
            RunState.commented++;
            lastCommentAt = now();
            report("评论发布成功，稍作停留后返回");
            after(gaussianDelay(1450, 320), this::leave);
        } else if (now() < deadline) {
            after(550, this::submitted);
        } else {
            inCommentFlow = false;
            RunState.commented++;
            lastCommentAt = now();
            report("已提交评论，返回继续");
            after(gaussianDelay(1100, 250), this::leave);
        }
    }

    private void leave(Frame f) {
        inCommentFlow = false;
        currentIsVideo = false;
        draft = null;
        if (f.activeFeed(plan.searchMode)) {
            after(gaussianDelay(950, 240), this::choose);
            return;
        }
        int backIdx = f.back();
        boolean left = false;
        if (backIdx >= 0 && ThreadLocalRandom.current().nextInt(100) < 55) {
            left = f.humanTap(backIdx);
        }
        if (!left) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        }
        deadline = now() + 6500;
        after(gaussianDelay(1250, 280), this::awaitFeed);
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
            if (index < 0 || index >= raw.size() || !available()) return false;
            AccessibilityNodeInfo item = raw.get(index);
            if (!item.refresh() || !target(item) || !item.isVisibleToUser() || !item.isEnabled()) return false;
            return item.performAction(action, args);
        }

        boolean humanTap(int index) {
            if (index < 0 || index >= raw.size() || index >= nodes.size() || !available()) return false;
            AccessibilityNodeInfo item = raw.get(index);
            if (!item.refresh() || !target(item) || !item.isVisibleToUser() || !item.isEnabled()) return false;

            Rect box = new Rect();
            item.getBoundsInScreen(box);
            int safeL = Math.max(4, box.left + Math.round(box.width() * 0.18f));
            int safeR = Math.min(metrics.widthPixels - 4, box.right - Math.round(box.width() * 0.18f));
            int safeT = Math.max(4, box.top + Math.round(box.height() * 0.18f));
            int safeB = Math.min(metrics.heightPixels - 4, box.bottom - Math.round(box.height() * 0.18f));

            if (safeR <= safeL || safeB <= safeT) {
                return act(index, AccessibilityNodeInfo.ACTION_CLICK, null);
            }

            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            float cx = (safeL + safeR) * 0.5f;
            float cy = (safeT + safeB) * 0.5f;
            float rx = (safeR - safeL) * 0.20f;
            float ry = (safeB - safeT) * 0.20f;

            float tapX = Math.max(safeL, Math.min(safeR, (float) (cx + rnd.nextGaussian() * rx)));
            float tapY = Math.max(safeT, Math.min(safeB, (float) (cy + rnd.nextGaussian() * ry)));

            long holdMs = rnd.nextLong(45, 116);
            Path path = new Path();
            path.moveTo(tapX, tapY);
            path.lineTo(tapX + rnd.nextFloat() * 2.6f - 1.3f, tapY + rnd.nextFloat() * 2.6f - 1.3f);

            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, holdMs))
                    .build();
            boolean dispatched = dispatchGesture(gesture, null, null);
            return dispatched || act(index, AccessibilityNodeInfo.ACTION_CLICK, null);
        }

        private Path buildKineticPath(float sx, float sy, float ex, float ey, float arcOffset, int steps) {
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            Path p = new Path();
            p.moveTo(sx, sy);
            float dx = ex - sx;
            float dy = ey - sy;
            float len = Math.max(1f, (float) Math.hypot(dx, dy));
            float nx = -dy / len;
            float ny = dx / len;
            float jitterAmp = Math.min(4.2f, Math.max(1.2f, len * 0.008f));
            for (int i = 1; i <= steps; i++) {
                float u = i / (float) steps;
                // Ease-Out 减速曲线：1 - (1 - u)^3
                float inv = 1f - u;
                float ease = 1f - inv * inv * inv;
                // 拇指自然弧线（中间拱起，起止归零）
                float arc = (float) Math.sin(Math.PI * u) * arcOffset;
                float jitter = (i < steps) ? (float) (rnd.nextGaussian() * jitterAmp) : 0f;
                float px = sx + dx * ease + nx * (arc + jitter);
                float py = sy + dy * ease + ny * (arc + jitter);
                p.lineTo(px, py);
            }
            return p;
        }

        boolean swipeFeedNatural(boolean searchMode) {
            if (!activeFeed(searchMode) || nodes.isEmpty()) return false;
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            float startX = metrics.widthPixels * Math.max(0.38f, Math.min(0.76f, (float) (0.58 + rnd.nextGaussian() * 0.06)));
            float driftX = metrics.widthPixels * (float) (rnd.nextGaussian() * 0.025 - 0.03);
            float endX = Math.max(metrics.widthPixels * 0.20f, Math.min(metrics.widthPixels * 0.85f, startX + driftX));
            float startY = metrics.heightPixels * Math.max(0.64f, Math.min(0.82f, (float) (0.74 + rnd.nextGaussian() * 0.035)));
            float endY = metrics.heightPixels * Math.max(0.16f, Math.min(0.38f, (float) (0.27 + rnd.nextGaussian() * 0.04)));

            float arc = metrics.widthPixels * (0.018f + rnd.nextFloat() * 0.028f) * (rnd.nextBoolean() ? 1f : -1f);
            long duration = Math.max(360L, Math.min(720L, Math.round(500 + rnd.nextGaussian() * 78)));
            Path motion = buildKineticPath(startX, startY, endX, endY, arc, rnd.nextInt(12, 18));

            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(motion, 0, duration)).build();
            return dispatchGesture(gesture, null, null);
        }

        void swipeDetailNatural(boolean scrollBackUp) {
            if (currentIsVideo || isVideoNote()) return;
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            float startX = metrics.widthPixels * Math.max(0.36f, Math.min(0.72f, (float) (0.55 + rnd.nextGaussian() * 0.055)));
            float endX = startX + (float) (rnd.nextGaussian() * 0.022f) * metrics.widthPixels;
            float startY, endY;
            if (scrollBackUp) {
                startY = metrics.heightPixels * Math.max(0.32f, Math.min(0.48f, (float) (0.40 + rnd.nextGaussian() * 0.03)));
                endY = metrics.heightPixels * Math.max(0.54f, Math.min(0.70f, (float) (0.61 + rnd.nextGaussian() * 0.035)));
            } else {
                startY = metrics.heightPixels * Math.max(0.58f, Math.min(0.74f, (float) (0.66 + rnd.nextGaussian() * 0.035)));
                endY = metrics.heightPixels * Math.max(0.30f, Math.min(0.46f, (float) (0.38 + rnd.nextGaussian() * 0.04)));
            }
            float arc = metrics.widthPixels * (0.012f + rnd.nextFloat() * 0.022f) * (rnd.nextBoolean() ? 1f : -1f);
            long duration = Math.max(340L, Math.min(620L, Math.round(460 + rnd.nextGaussian() * 65)));
            Path motion = buildKineticPath(startX, startY, endX, endY, arc, rnd.nextInt(10, 16));
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(motion, 0, duration)).build();
            dispatchGesture(gesture, null, null);
        }

        void swipeCarouselLeft(CarouselInfo carousel) {
            if (currentIsVideo || isVideoNote() || carousel == null || !carousel.canSwipeNext()) return;
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            float boxL = metrics.widthPixels * (carousel.l / 1000f);
            float boxR = metrics.widthPixels * (carousel.r / 1000f);
            float boxT = metrics.heightPixels * (carousel.t / 1000f);
            float boxB = metrics.heightPixels * (carousel.b / 1000f);
            float boxW = Math.max(200f, boxR - boxL);
            float boxH = Math.max(160f, boxB - boxT);

            float startX = boxL + boxW * Math.max(0.68f, Math.min(0.86f, (float) (0.78 + rnd.nextGaussian() * 0.035)));
            float endX = boxL + boxW * Math.max(0.14f, Math.min(0.32f, (float) (0.22 + rnd.nextGaussian() * 0.035)));
            float startY = boxT + boxH * Math.max(0.36f, Math.min(0.64f, (float) (0.50 + rnd.nextGaussian() * 0.055)));
            float endY = startY + boxH * (float) (rnd.nextGaussian() * 0.022);

            float arc = boxH * (0.015f + rnd.nextFloat() * 0.025f) * -1f;
            long duration = Math.max(280L, Math.min(500L, Math.round(375 + rnd.nextGaussian() * 52)));
            Path motion = buildKineticPath(startX, startY, endX, endY, arc, rnd.nextInt(10, 15));
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(motion, 0, duration)).build();
            dispatchGesture(gesture, null, null);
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

    private void enterAutoPause(String reason) {
        if (paused) return;
        paused = true;
        autoPaused = true;
        autoPausedAt = now();
        if (pauseBtn != null) {
            pauseBtn.setText("继续");
            pauseBtn.setBackground(bg(0xFF0077B6, 10, 0x33FFFFFF, 1));
        }
        if (subStatus != null) {
            subStatus.setText("PAUSED");
            subStatus.setTextColor(0xFF90E0EF);
        }
        report(reason);
    }

    private void togglePause() {
        paused = !paused;
        if (!paused) {
            autoPaused = false;
            autoPausedAt = 0;
            lastActionAt = now();
            recoveryCycle = 0;
            deadline = now() + 8000;
            if (pauseBtn != null) {
                pauseBtn.setText("暂停");
                pauseBtn.setBackground(bg(0x26FFFFFF, 10, 0x33FFFFFF, 1));
            }
            if (subStatus != null) {
                subStatus.setText("STARSEA");
                subStatus.setTextColor(0xFF00B4D8);
            }
            report("已继续执行，正在恢复浏览...");
            after(300, this::awaitFeed);
            return;
        }
        if (pauseBtn != null) {
            pauseBtn.setText(paused ? "继续" : "暂停");
            pauseBtn.setBackground(bg(paused ? 0xFF0077B6 : 0x26FFFFFF, 10, 0x33FFFFFF, 1));
        }
        if (subStatus != null) {
            subStatus.setText(paused ? "PAUSED" : "STARSEA");
            subStatus.setTextColor(paused ? 0xFF90E0EF : 0xFF00B4D8);
        }
        report(paused ? "星海已暂停（点击继续恢复）" : "星海已恢复运行");
    }

    private void attachBanner() {
        wm = getSystemService(WindowManager.class);
        banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPadding(dp(8), dp(6), dp(8), dp(6));
        GradientDrawable shellBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xE807111F, 0xEC0B1B2E});
        // 左侧圆角、右侧紧贴屏幕边框
        shellBg.setCornerRadii(new float[]{dp(14), dp(14), 0, 0, 0, 0, dp(14), dp(14)});
        shellBg.setStroke(dp(1), 0x5500B4D8);
        banner.setBackground(shellBg);
        banner.setElevation(dp(6));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        View dot = new View(this);
        dot.setBackground(bg(0xFF48CAE4, 4, 0, 0));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dotLp.rightMargin = dp(4);
        topBar.addView(dot, dotLp);

        subStatus = label("STARSEA", 0xFF00B4D8, 9.5f, true);
        subStatus.setPadding(dp(4), dp(1), dp(4), dp(1));
        subStatus.setBackground(bg(0x2600B4D8, 5, 0, 0));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
        badgeLp.rightMargin = dp(5);
        topBar.addView(subStatus, badgeLp);

        pauseBtn = hudButton("暂停", 0x26FFFFFF, Color.WHITE, v -> togglePause());
        pauseBtn.setTextSize(10.5f);
        pauseBtn.setPadding(dp(7), dp(3), dp(7), dp(3));
        LinearLayout.LayoutParams pauseLp = new LinearLayout.LayoutParams(-2, -2);
        pauseLp.rightMargin = dp(4);
        topBar.addView(pauseBtn, pauseLp);

        TextView stopBtn = hudButton("停", 0xFFE63946, Color.WHITE, v -> stopRun("星海已手动停止"));
        stopBtn.setTextSize(10.5f);
        stopBtn.setPadding(dp(7), dp(3), dp(7), dp(3));
        topBar.addView(stopBtn);

        banner.addView(topBar);

        caption = label("准备就绪", 0xE6FFFFFF, 10f, false);
        caption.setMaxLines(1);
        caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(-1, -2);
        capLp.topMargin = dp(3);
        banner.addView(caption, capLp);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setProgressDrawable(createProgressDrawable());
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(-1, dp(2));
        progLp.topMargin = dp(3);
        banner.addView(progressBar, progLp);

        statsRow = new LinearLayout(this);
        statsRow.setGravity(Gravity.CENTER_VERTICAL);
        counterText = label("0/0", 0xFFCAF0F8, 9.5f, false);
        counterText.setMaxLines(1);
        statsRow.addView(counterText);
        LinearLayout.LayoutParams statsLp = new LinearLayout.LayoutParams(-1, -2);
        statsLp.topMargin = dp(2);
        banner.addView(statsRow, statsLp);

        review = new LinearLayout(this);
        review.setOrientation(LinearLayout.VERTICAL);
        review.setPadding(dp(10), dp(9), dp(10), dp(9));
        review.setBackground(bg(0x28000000, 12, 0x3500B4D8, 1));
        LinearLayout.LayoutParams revLp = new LinearLayout.LayoutParams(-1, -2);
        revLp.topMargin = dp(9);

        TextView aiTag = label("星海 AI 评论预览：", 0xFF90E0EF, 11.5f, true);
        review.addView(aiTag);

        quote = label("", Color.WHITE, 14f, false);
        quote.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(-1, -2);
        qLp.topMargin = dp(4);
        qLp.bottomMargin = dp(8);
        review.addView(quote, qLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        actions.addView(hudButton("跳过本条", 0x26FFFFFF, 0xFFE0FBFC, v -> decide(false)));
        TextView submit = hudButton("确认发送", 0xFF00B4D8, 0xFF04101C, v -> decide(true));
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-2, -2);
        subLp.leftMargin = dp(8);
        actions.addView(submit, subLp);
        review.addView(actions);
        review.setVisibility(View.GONE);
        banner.addView(review, revLp);

        int width = Math.min(dp(156), getResources().getDisplayMetrics().widthPixels / 2);
        hudParams = new WindowManager.LayoutParams(
                width, -2,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT);
        hudParams.gravity = Gravity.TOP | Gravity.END;
        hudParams.x = 0;
        hudParams.y = dp(130);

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
        GradientDrawable fgFill = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFFFF6B35, 0xFF90E0EF});
        fgFill.setCornerRadius(dp(3));
        android.graphics.drawable.ClipDrawable clip =
                new android.graphics.drawable.ClipDrawable(fgFill, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        return new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{bgTrack, clip});
    }
}
