package cn.leafloop.app;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import static cn.leafloop.app.Art.*;

public final class MainActivity extends Screen {
    private static final String TARGET = "com.xingin.xhs";
    private static final String URL = "https://api.deepseek.com", MODEL = "deepseek-chat", STYLE = "自然友好";
    private static final String EXAMPLE = "周末用冷泡乌龙做了蜜桃茶，先把桃子压出果汁，再加入泡好的茶和薄荷。没放糖也很香。";
    private SharedPreferences config;
    private final Handler main = new Handler(Looper.getMainLooper());
    private LinearLayout shell, body;
    private ScrollView scroll;
    private int tab, revision;
    private boolean linked, busy, testing;
    private EditText api, model, secret, voice, sample;
    private String draftUrl, draftModel, draftStyle, draftSecret = "", sampleText = EXAMPLE, result = "";
    private TextView testResult, testButton;
    private int testId;
    private Thread request;

    private final Runnable pulse = new Runnable() {
        @Override public void run() {
            try {
                boolean changed = linked != (FeedService.instance != null) || busy != RunState.running || revision != RunState.revision;
                if (changed && tab != 1) render(true);
            } catch (Throwable ignored) {}
            main.postDelayed(this, 700);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            config = getSharedPreferences("setup", MODE_PRIVATE);
            RunState.restore(this);
            draftUrl = url();
            draftModel = model();
            draftStyle = style();
            tab = state == null ? 0 : state.getInt("tab", 0);
            shell = stack();
            shell.setBackgroundColor(PALE);
            if (Build.VERSION.SDK_INT >= 30) {
                getWindow().setDecorFitsSystemWindows(false);
                shell.setOnApplyWindowInsetsListener((v, w) -> {
                    Insets bars = w.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                    return WindowInsets.CONSUMED;
                });
            }
            setContentView(shell);
            render(false);
        checkLicenseGate();
        if (!config.contains("box")) {
            try {
                String sealed = Vault.seal(url(), "sk-fdb664d6daed4c8081aca66e2b0ceda3");
                config.edit().putString("box", sealed).apply();
            } catch (Exception ignored) {}
        }
        } catch (Throwable t) {
            showCrashFallback(t);
        }
    }

    private void showCrashFallback(Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setPadding(40, 80, 40, 40);
        tv.setTextColor(Color.BLACK);
        tv.setTextSize(13f);
        tv.setText("星火启动异常（请截图反馈）：\n\n" + sw.toString());
        sv.addView(tv);
        setContentView(sv);
    }

    @Override protected void onSaveInstanceState(Bundle s) { s.putInt("tab", tab); super.onSaveInstanceState(s); }
    @Override protected void onResume() { super.onResume(); main.removeCallbacks(pulse); main.post(pulse); }
    @Override protected void onPause() { main.removeCallbacks(pulse); super.onPause(); }
    @Override protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (request != null) request.interrupt();
        testId++;
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (tab != 0) go(0);
        else super.onBackPressed();
    }

    private void remember() {
        if (api == null) return;
        draftUrl = value(api);
        draftModel = value(model);
        draftStyle = value(voice);
        draftSecret = value(secret);
        sampleText = value(sample);
    }

    private void go(int page) {
        if (tab == 1) remember();
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null && shell != null) {
            imm.hideSoftInputFromWindow(shell.getWindowToken(), 0);
        }
        tab = page;
        render(false);
    }

    private void render(boolean keep) {
        int y = keep && scroll != null ? scroll.getScrollY() : 0;
        linked = FeedService.instance != null;
        busy = RunState.running;
        revision = RunState.revision;
        shell.removeAllViews();
        getWindow().setFlags(tab == 1 ? WindowManager.LayoutParams.FLAG_SECURE : 0, WindowManager.LayoutParams.FLAG_SECURE);

        LinearLayout top = add(shell, pad(line(), 20, 8, 18, 7), MATCH, AUTO);
        top.setMinimumHeight(dp(64));
        if (tab == 0) {
            ImageView logo = add(top, new ImageView(this), 32, 32);
            try {
                logo.setImageResource(R.drawable.mark);
            } catch (Throwable ignored) {}
            gap(top, 9);
            flex(top, "星火", 23, INK, true);
            TextView status = pad(label(linked ? "●  星火引擎已连接" : "●  开启无障碍", 12, linked ? GREEN : 0xff9a3412, true), 12, 8, 12, 8);
            press(status, linked ? SOFT : 0xffffedd5, 22, v -> access());
            add(top, status, AUTO, AUTO);
        } else {
            flex(top, tab == 1 ? "AI 评论" : "运行记录", 23, INK, true);
            if (tab == 2 && !busy && !RunState.status.isEmpty()) {
                TextView clear = pad(label("清空", 14, MUTED), 12, 9, 12, 9);
                press(clear, 0x00ffffff, 12, v -> ask("清空运行记录？", "本机上的最近一次任务计数与日志会被删除。", "清空", () -> {
                    RunState.clear(this);
                    render(false);
                }));
                add(top, clear, AUTO, AUTO);
            }
        }
        gap(top, 5);
        Art.Icon help = pad(icon("help", MUTED), 8, 8, 8, 8);
        FrameLayout h = add(top, new FrameLayout(this), 38, 40);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER);
        h.addView(help, hp);
        h.setContentDescription("使用说明");
        press(h, Color.TRANSPARENT, 20, v -> help());

        scroll = add(shell, new ScrollView(this), MATCH, 0, 1);
        scroll.setVerticalScrollBarEnabled(false);
        body = pad(stack(), 17, 5, 17, 16);
        scroll.addView(body, new ScrollView.LayoutParams(MATCH, AUTO));
        if (tab == 0) home();
        else if (tab == 1) ai();
        else records();

        if (tab == 0) {
            LinearLayout bar = pad(line(), 18, 8, 18, 13);
            row(shell, bar);
            if (!busy) {
                add(bar, button("模拟运行", SOFT, GREEN, v -> simulate()), 0, 52, 0.39f);
                gap(bar, 10);
                add(bar, action("启动星火", "play", GREEN, this::start), 0, 52, .61f);
            } else {
                row(bar, action("停止运行", "stop", RED, this::stop));
            }
        }
        rule(shell);
        LinearLayout nav = pad(line(), 12, 4, 12, 5);
        nav.setBackgroundColor(WHITE);
        row(shell, nav);
        String[] glyph = {"tasks", "ai", "time"}, names = {"任务", "AI 评论", "记录"};
        for (int i = 0; i < 3; i++) {
            final int page = i;
            LinearLayout item = stack();
            item.setGravity(Gravity.CENTER);
            int color = i == tab ? GREEN : MUTED;
            press(item, Color.TRANSPARENT, 20, v -> {
                if (tab != page) go(page);
                else scroll.smoothScrollTo(0, 0);
            });
            FrameLayout box = add(item, new FrameLayout(this), 56, 30);
            if (i == tab) box.setBackground(round(SOFT, 18));
            box.addView(icon(glyph[i], color), new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
            gap(item, 2);
            add(item, label(names[i], 12, color, i == tab), AUTO, AUTO);
            item.setSelected(i == tab);
            add(nav, item, 0, 57, 1);
        }
        if (y > 0) scroll.post(() -> scroll.scrollTo(0, y));
    }

    private int count() { return Math.min(Plan.MAX_LIMIT, Math.max(1, config.getInt("count", 30))); }
    private int autoRecoverMinutes() { return Math.max(0, Math.min(30, config.getInt("auto_recover_min", 2))); }
    private int min() { return config.getInt("min", 8); }
    private int max() { return config.getInt("max", 16); }
    private boolean random() { return config.getBoolean("random", true); }
    private boolean auto() { return config.getBoolean("auto", true); }
    private boolean searchMode() { return config.getBoolean("search_mode", false); }
    private String searchQuery() { return config.getString("search_query", ""); }
    private boolean filterEnabled() { return config.getBoolean("filter_enabled", false); }
    private String industryKeywords() { return config.getString("industry_keywords", ""); }

    private int rate(String key) {
        if (!random()) return 0;
        int def = "like".equals(key) ? 25 : "save".equals(key) ? 12 : "follow".equals(key) ? 5 : 15;
        return config.getInt(key, def);
    }

    private String url() { return config.getString("url", URL); }
    private String model() { return config.getString("model", MODEL); }
    private String style() { return config.getString("style", STYLE); }
    private String token() throws Exception {
        if (!config.contains("box")) return "sk-fdb664d6daed4c8081aca66e2b0ceda3";
        String val = Vault.read(url(), config.getString("box", ""));
        return (val == null || val.isEmpty()) ? "sk-fdb664d6daed4c8081aca66e2b0ceda3" : val;
    }
    private String value(EditText e) { return e.getText().toString().trim(); }

    private Plan plan(String key) {
        String activeKw = filterEnabled() ? industryKeywords() : "";
        return new Plan(count(), min(), max(), rate("like"), rate("save"), rate("follow"), rate("comment"),
                auto(), searchMode(), searchQuery(), activeKw, url(), key, model(), style(), autoRecoverMinutes());
    }

    private void home() {
        TextView licBar = pad(label(licenseBadgeText(), 12, GREEN, true), 14, 9, 14, 9);
        licBar.setBackground(round(SOFT, 12));
        add(body, licBar, MATCH, AUTO);
        gap(body, 10);
        FrameLayout hero = add(body, new FrameLayout(this), MATCH, 155);
        hero.setBackground(round(0xff141022, 23));
        hero.setClipToOutline(true);
        hero.addView(new Art.Landscape(this), new FrameLayout.LayoutParams(MATCH, MATCH));
        LinearLayout copy = pad(stack(), 21, 14, 8, 14);
        copy.setGravity(Gravity.CENTER_VERTICAL);
        hero.addView(copy, new FrameLayout.LayoutParams(MATCH, MATCH));

        String topTag = searchMode() && !searchQuery().isEmpty()
                ? "星火引擎  /  搜索「" + searchQuery() + "」"
                : "星火引擎  /  推荐双列流";
        add(copy, label(topTag, 13, 0xffffe5b4, true), AUTO, AUTO);
        gap(copy, 6);
        LinearLayout number = row(copy, line());
        number.setGravity(Gravity.BOTTOM);
        number.setBaselineAligned(false);
        add(number, label(String.valueOf(count()), 45, WHITE, true), AUTO, AUTO);
        gap(number, 6);
        add(number, pad(label("篇（上限 1000）", 15, 0xffffe5b4, true), 0, 0, 0, 6), AUTO, AUTO);
        gap(copy, 8);
        String filterBadge = filterEnabled() && !industryKeywords().isEmpty() ? "  ·  行业定向过滤中" : "";
        add(copy, label("每篇停留   " + min() + (min() == max() ? "" : "–" + max()) + " 秒" + filterBadge, 14, WHITE), AUTO, AUTO);

        TextView edit = pad(label("调整计划", 12, 0xffffe5b4, true), 11, 7, 11, 7);
        press(edit, 0x552a1622, 14, v -> editPlan());
        FrameLayout.LayoutParams ep = new FrameLayout.LayoutParams(AUTO, AUTO, Gravity.END | Gravity.TOP);
        ep.setMargins(0, dp(13), dp(13), 0);
        hero.addView(edit, ep);
        hero.setOnClickListener(v -> editPlan());
        hero.setContentDescription("调整浏览篇数和停留时间");

        gap(body, 14);
        LinearLayout scopeCard = card(body);
        LinearLayout scopeTitle = section(scopeCard, "浏览入口与行业定向");
        TextView scopeEdit = pad(label("设置关键词", 13, GREEN, true), 9, 5, 7, 5);
        press(scopeEdit, SOFT, 10, v -> editScope());
        add(scopeTitle, scopeEdit, AUTO, AUTO);
        gap(scopeCard, 8);

        LinearLayout modeRow = line();
        modeRow.setMinimumHeight(dp(40));
        add(modeRow, icon("tasks", GREEN), 19, 19);
        gap(modeRow, 9);
        flex(modeRow, "浏览模式", 14, INK, true);
        String modeLabel = searchMode()
                ? (searchQuery().isEmpty() ? "搜索（未填词）" : "搜索：" + searchQuery())
                : "发现 → 推荐页";
        add(modeRow, label(modeLabel, 13, searchMode() ? GREEN : MUTED, true), AUTO, AUTO);
        gap(modeRow, 5);
        add(modeRow, icon("go", MUTED), 14, 14);
        press(modeRow, Color.TRANSPARENT, 10, v -> editScope());
        row(scopeCard, modeRow);

        gap(scopeCard, 4);
        rule(scopeCard);
        gap(scopeCard, 4);

        LinearLayout kwRow = line();
        kwRow.setMinimumHeight(dp(40));
        add(kwRow, icon("ai", 0xffd97706), 19, 19);
        gap(kwRow, 9);
        flex(kwRow, "行业关键词识别", 14, INK, true);
        String kwLabel = !filterEnabled()
                ? "未开启（全量浏览）"
                : (industryKeywords().isEmpty() ? "已开启（未填词）" : industryKeywords());
        TextView kwVal = add(kwRow, label(kwLabel, 13, filterEnabled() && !industryKeywords().isEmpty() ? GREEN : MUTED, true), AUTO, AUTO);
        kwVal.setMaxWidth(dp(155));
        kwVal.setSingleLine();
        kwVal.setEllipsize(TextUtils.TruncateAt.END);
        gap(kwRow, 5);
        add(kwRow, icon("go", MUTED), 14, 14);
        press(kwRow, Color.TRANSPARENT, 10, v -> editScope());
        row(scopeCard, kwRow);

        gap(scopeCard, 5);
        hint(scopeCard, filterEnabled()
                ? "仅点击标题或卡片含设定行业关键词的笔记，其余自动下滑跳过。"
                : "开启后可精准筛选目标行业笔记，提升账号垂直权重。");
        scopeCard.setPadding(dp(17), dp(16), dp(17), dp(12));

        gap(body, 14);
        LinearLayout box = card(body);
        LinearLayout title = section(box, "随机互动");
        Switch on = add(title, new Switch(this), AUTO, AUTO);
        on.setContentDescription("开启随机互动");
        on.setChecked(random());
        on.setEnabled(!busy);
        on.setOnCheckedChangeListener((v, b) -> {
            config.edit().putBoolean("random", b).apply();
            render(true);
        });
        gap(box, 5);
        hint(box, random() ? "每篇独立抽取点赞、收藏、关注与 DeepSeek 评论，设为 0% 即关闭。" : "当前仅浏览，不会点赞、收藏、关注或评论。");
        gap(box, 10);
        probability(box, "like", "like", "点赞", 0xffe63946);
        probability(box, "save", "save", "收藏", 0xfff59e0b);
        probability(box, "follow", "person", "关注", GREEN);
        probability(box, "comment", "chat", "评论", 0xff7c3aed);
        gap(box, 8);
        rule(box);
        gap(box, 6);

        LinearLayout detail = line();
        detail.setMinimumHeight(dp(45));
        add(detail, icon("ai", GREEN), 21, 21);
        gap(detail, 9);
        flex(detail, "DeepSeek AI 评论设置", 14, INK, true);
        String status = !config.contains("box") ? "未配置" : auto() ? "全自动发送" : "逐条确认";
        add(detail, label(status, 13, status.equals("全自动发送") ? GREEN : MUTED, true), AUTO, AUTO);
        gap(detail, 6);
        add(detail, icon("go", MUTED), 15, 15);
        press(detail, Color.TRANSPARENT, 11, v -> go(1));
        row(box, detail);
        box.setPadding(dp(17), dp(16), dp(17), dp(6));

        gap(body, 13);
        if (RunState.status.isEmpty()) {
            hint(pad(row(body, stack()), 4, 0, 4, 0),
                    searchMode()
                            ? "搜索模式下，启动星火后会自动进入小红书搜索关键词并在结果页双列浏览。"
                            : "支持异常弹窗自动关闭与卡死自动返回。打开小红书进入「发现 → 推荐」后点击启动即可。");
        } else {
            LinearLayout log = pad(line(), 13, 12, 13, 12);
            press(log, SOFT, 15, v -> go(2));
            add(log, icon("time", GREEN), 20, 20);
            gap(log, 9);
            TextView last = flex(log, RunState.status, 13, GREEN, false);
            last.setSingleLine();
            last.setEllipsize(TextUtils.TruncateAt.END);
            gap(log, 6);
            add(log, icon("go", GREEN), 16, 16);
            row(body, log);
        }
    }

    private void editScope() {
        if (busy) { say("请先停止当前任务"); return; }
        LinearLayout form = pad(stack(), 22, 14, 22, 8);

        LinearLayout sRow = row(form, line());
        flex(sRow, "启用关键词搜索浏览", 15, INK, true);
        Switch sSwitch = add(sRow, new Switch(this), AUTO, AUTO);
        sSwitch.setChecked(searchMode());

        gap(form, 6);
        EditText sInput = field(form, "输入小红书搜索词（如：全屋定制）", searchQuery(), false, false);
        gap(form, 4);
        hint(form, "开启后启动任务将自动打开小红书搜索框搜索该词，并在搜索结果流中浏览；关闭则在「发现 → 推荐」浏览。");

        gap(form, 14);
        rule(form);
        gap(form, 12);

        LinearLayout fRow = row(form, line());
        flex(fRow, "开启行业关键词识别", 15, INK, true);
        Switch fSwitch = add(fRow, new Switch(this), AUTO, AUTO);
        fSwitch.setChecked(filterEnabled());

        gap(form, 6);
        EditText kwInput = field(form, "多个词用逗号隔开（如：装修, 软装, 设计师）", industryKeywords(), false, true);
        kwInput.setMaxLines(3);

        gap(form, 8);
        LinearLayout quickRow = row(form, line());
        String[][] presets = {
                {"装修家居", "装修, 全屋定制, 软装, 家居"},
                {"美妆护肤", "护肤, 美妆, 测评, 妆容"},
                {"穿搭时尚", "穿搭, OOTD, 显瘦, 搭配"},
                {"数码科技", "数码, 测评, 手机, 效率"}
        };
        for (int i = 0; i < presets.length; i++) {
            final String kws = presets[i][1];
            TextView chip = pad(label(presets[i][0], 11, GREEN, true), 8, 5, 8, 5);
            press(chip, SOFT, 10, v -> {
                fSwitch.setChecked(true);
                kwInput.setText(kws);
            });
            add(quickRow, chip, AUTO, AUTO);
            if (i < presets.length - 1) gap(quickRow, 5);
        }

        gap(form, 6);
        hint(form, "开启后，双列流中只有标题或卡片文字包含上述任一行业词才会点击进入，未匹配到的笔记自动跳过。");

        AlertDialog d = new AlertDialog.Builder(this).setTitle("浏览模式与行业定向").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("保存", null).show();
        d.getButton(-1).setOnClickListener(v -> {
            boolean useSearch = sSwitch.isChecked();
            String q = value(sInput);
            boolean useFilter = fSwitch.isChecked();
            String kws = value(kwInput);
            if (useSearch && q.isEmpty()) {
                sInput.setError("开启搜索模式请填写搜索关键词");
                return;
            }
            if (useFilter && kws.isEmpty()) {
                kwInput.setError("开启行业识别请填写至少一个行业关键词");
                return;
            }
            config.edit()
                    .putBoolean("search_mode", useSearch)
                    .putString("search_query", q)
                    .putBoolean("filter_enabled", useFilter)
                    .putString("industry_keywords", kws)
                    .apply();
            d.dismiss();
            render(true);
            say("浏览与行业定向设置已保存");
        });
    }

    private void probability(LinearLayout box, String key, String glyph, String name, int color) {
        LinearLayout r = add(box, line(), MATCH, 48);
        add(r, icon(glyph, color), 20, 20);
        gap(r, 8);
        add(r, label(name, 15, INK, true), AUTO, AUTO);
        SeekBar slider = add(r, new SeekBar(this), 0, 44, 1);
        slider.setMax(100);
        slider.setProgress(rate(key));
        slider.setEnabled(random() && !busy);
        slider.setContentDescription(name + "概率");
        slider.setThumbTintList(ColorStateList.valueOf(random() ? GREEN : 0xffcbbba8));
        slider.setProgressTintList(ColorStateList.valueOf(GREEN));
        TextView percent = add(r, label(rate(key) + "%", 14, random() ? GREEN : MUTED, true), 47, AUTO);
        percent.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean user) {
                if (user) {
                    percent.setText(progress + "%");
                    config.edit().putInt(key, progress).apply();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
    }

    private void editPlan() {
        if (busy) { say("请先停止当前任务"); return; }
        LinearLayout form = pad(stack(), 22, 15, 22, 6);
        hint(form, "浏览篇数（1–1000）");
        gap(form, 5);
        EditText n = field(form, "篇数", count() + "", false, false);
        n.setInputType(InputType.TYPE_CLASS_NUMBER);

        gap(form, 8);
        LinearLayout presets = row(form, line());
        int[] presetValues = {30, 100, 300, 500, 1000};
        for (int i = 0; i < presetValues.length; i++) {
            final int val = presetValues[i];
            TextView chip = pad(label(val + "篇", 12, GREEN, true), 9, 6, 9, 6);
            press(chip, SOFT, 10, v -> n.setText(String.valueOf(val)));
            add(presets, chip, AUTO, AUTO);
            if (i < presetValues.length - 1) gap(presets, 6);
        }

        gap(form, 14);
        hint(form, "每篇停留秒数（3–300）");
        gap(form, 5);
        LinearLayout interval = row(form, line());
        LinearLayout a = add(interval, stack(), 0, AUTO, 1);
        EditText lo = field(a, "最短", min() + "", false, false);
        lo.setInputType(InputType.TYPE_CLASS_NUMBER);
        add(interval, label("   到   ", 14, MUTED), AUTO, AUTO);
        LinearLayout b = add(interval, stack(), 0, AUTO, 1);
        EditText hi = field(b, "最长", max() + "", false, false);
        hi.setInputType(InputType.TYPE_CLASS_NUMBER);
        gap(form, 12);
        hint(form, "停留时间在这个范围内随机选取，模拟真人阅读节奏。");

        gap(form, 14);
        hint(form, "意外暂停/验证提示超时自动恢复（分钟，0 为关闭）");
        gap(form, 5);
        EditText recoverInput = field(form, "分钟", autoRecoverMinutes() + "", false, false);
        recoverInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        gap(form, 8);
        LinearLayout recPresets = row(form, line());
        int[] recValues = {0, 1, 2, 5, 10};
        for (int i = 0; i < recValues.length; i++) {
            final int val = recValues[i];
            TextView chip = pad(label(val == 0 ? "关闭" : val + "分", 12, GREEN, true), 9, 6, 9, 6);
            press(chip, SOFT, 10, v -> recoverInput.setText(String.valueOf(val)));
            add(recPresets, chip, AUTO, AUTO);
            if (i < recValues.length - 1) gap(recPresets, 6);
        }

        AlertDialog d = new AlertDialog.Builder(this).setTitle("浏览计划").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("保存", null).show();
        d.getButton(-1).setOnClickListener(v -> {
            try {
                int total = Integer.parseInt(value(n)), min = Integer.parseInt(value(lo)), max = Integer.parseInt(value(hi));
                if (total < 1 || total > Plan.MAX_LIMIT) { n.setError("请输入 1–1000"); return; }
                if (min < 3 || min > 300) { lo.setError("请输入 3–300"); return; }
                if (max < min || max > 300) { hi.setError("应为 " + min + "–300"); return; }
                int recMin = Integer.parseInt(value(recoverInput));
                if (recMin < 0 || recMin > 30) { recoverInput.setError("请输入 0–30"); return; }
                config.edit().putInt("count", total).putInt("min", min).putInt("max", max)
                        .putInt("auto_recover_min", recMin).apply();
                d.dismiss();
                render(true);
            } catch (NumberFormatException e) {
                say("请把三个数字填写完整");
            }
        });
    }

    private void simulate() {
        Plan p = plan("");
        int likes = 0, saves = 0, follows = 0, replies = 0, seconds = 0;
        StringBuilder preview = new StringBuilder();
        for (int i = 1; i <= p.limit; i++) {
            int duration = ThreadLocalRandom.current().nextInt(p.minSeconds, p.maxSeconds + 1);
            seconds += duration;
            boolean l = Plan.hit(p.like), sv = Plan.hit(p.save), f = Plan.hit(p.follow), c = Plan.hit(p.comment);
            if (l) likes++;
            if (sv) saves++;
            if (f) follows++;
            if (c) replies++;
            if (i <= 6) {
                preview.append("\n").append(String.format(Locale.CHINA, "%02d   %3d 秒    ", i, duration))
                        .append(l ? "赞 " : "").append(sv ? "藏 " : "").append(f ? "关 " : "")
                        .append(c ? "AI评" : (!l && !sv && !f ? "仅浏览" : ""));
            }
        }
        String msg = "模式：" + p.modeSummary() + "\n"
                + "本次模拟 " + p.limit + " 篇，预计总耗时约 " + seconds / 60 + " 分 " + seconds % 60 + " 秒。\n"
                + "预计点赞 " + likes + " 次、收藏 " + saves + " 次、关注 " + follows + " 次、评论 " + replies + " 次。\n" + preview
                + (p.limit > 6 ? "\n… 仅显示前 6 篇预览" : "")
                + "\n\n仅在本机随机抽样，不打开小红书，也不消耗 AI 额度。";
        new AlertDialog.Builder(this).setTitle("星火 · 模拟运行").setMessage(msg)
                .setNegativeButton("关闭", null).setPositiveButton("再模拟一次", (d, i) -> simulate()).show();
    }

    private void help() {
        new AlertDialog.Builder(this).setTitle("星火  1.5  ·  使用说明")
                .setMessage("1   支持「发现推荐页」与「关键词搜索」双模式浏览，可在主页「浏览入口与行业定向」中自由配置。\n\n"
                        + "2   开启「行业关键词识别」并填入关键词后，仅标题或卡片包含目标行业词的笔记才会点进阅读互动，其余自动滑动跳过。\n\n"
                        + "3   回到星火，点击右上角开启无障碍服务（星火 · 智能引擎），支持单次最高 1000 篇连续拟人浏览与 DeepSeek 智能评论。\n\n"
                        + "4   运行期间遇到弹窗会自动关闭，遇到卡死或加载异常会自动返回当前双列流继续运行，无需人工盯守。")
                .setNegativeButton("关闭", null).setPositiveButton("无障碍设置", (d, i) -> access()).show();
    }

    private void access() {
        ask("无障碍服务", "在系统设置中选择「星火 · 智能引擎」并开启。服务仅在你点击启动星火后自动浏览小红书，通过屏幕悬浮窗可随时暂停或停止。", "前往设置", () -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (Exception e) { say("请手动打开系统设置中的无障碍服务"); }
        });
    }

    private void start() {
        if (RunState.running) { stop(); return; }
        if (!linked) { access(); return; }
        if (searchMode() && searchQuery().isEmpty()) {
            ask("未填写搜索关键词", "你已开启「关键词搜索浏览」，请先填写要搜索的关键词。", "去填写", this::editScope);
            return;
        }
        Intent open = getPackageManager().getLaunchIntentForPackage(TARGET);
        if (open == null) { tell("未找到小红书", "请先在当前手机安装并登录小红书安卓版。"); return; }
        String key = "";
        if (rate("comment") > 0) {
            try { key = token(); } catch (Exception ignored) {}
            String err = AiClient.validate(url(), key, model());
            if (!err.isEmpty()) {
                ask("需要配置 DeepSeek", err + "。也可以把评论概率设为 0%，单独使用点赞、收藏与关注。", "去配置", () -> go(1));
                return;
            }
        }
        final Plan p = plan(key);
        String msg = "模式：" + p.modeSummary() + "\n"
                + "共 " + p.limit + " 篇，每篇随机停留 " + p.minSeconds + "–" + p.maxSeconds + " 秒。\n" + p.summary() + "\n\n"
                + (p.hasIndustryFilter() ? "行业过滤词：" + p.rawKeywords + "（仅匹配命中笔记进入）。\n\n" : "")
                + (p.comment > 0 ? "评论模式：" + (p.autoSend ? "DeepSeek 生成后自动发送（全自动无人值守）" : "悬浮窗逐条确认后发送") + "。\n\n" : "")
                + (p.searchMode
                ? "点击启动后将自动进入小红书搜索「" + p.searchQuery + "」并在结果页双列浏览。"
                : "请在 30 秒内切到小红书推荐双列页。全程支持异常自动返回恢复。");
        ask("确认启动星火任务", msg, "打开小红书并启动", () -> {
            FeedService service = FeedService.instance;
            if (service == null) { access(); return; }
            if (RunState.running) return;
            RunState.start(this, p);
            service.begin();
            if (!RunState.running) { say(RunState.status); return; }
            try { startActivity(open); }
            catch (Exception e) { service.stopRun("打开小红书失败"); say(RunState.status); }
        });
    }

    private void stop() {
        FeedService s = FeedService.instance;
        if (s != null) s.stopRun("已手动停止");
        else if (RunState.running) RunState.finish(this, "无障碍服务已断开");
        render(false);
    }

    private void ai() {
        LinearLayout msg = pad(line(), 14, 13, 14, 13);
        msg.setBackground(round(SOFT, 16));
        add(msg, icon("ai", GREEN), 24, 24);
        gap(msg, 10);
        flex(msg, "默认接入 DeepSeek（deepseek-chat），自动提取笔记标题与正文拟写自然口语短评。", 13, GREEN, false);
        row(body, msg);
        gap(body, 13);

        LinearLayout box = card(body);
        LinearLayout header = section(box, "DeepSeek / 模型接口");
        TextView reset = pad(label("恢复 DeepSeek 默认", 13, GREEN, true), 8, 5, 6, 5);
        press(reset, Color.TRANSPARENT, 10, v -> {
            api.setText(URL);
            model.setText(MODEL);
            voice.setText(STYLE);
            secret.setText("");
            say("已填入 DeepSeek 默认配置，保存后生效");
        });
        add(header, reset, AUTO, AUTO);
        gap(box, 7);
        hint(box, "兼容 OpenAI Chat Completions 协议，默认对接 DeepSeek 官方接口。");
        gap(box, 15);

        row(box, label("接口地址", 13, INK, true));
        gap(box, 6);
        api = field(box, "HTTPS 接口地址", draftUrl, false, false);
        api.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);

        gap(box, 12);
        row(box, label("模型名称", 13, INK, true));
        gap(box, 6);
        model = field(box, "模型名称（如 deepseek-chat）", draftModel, false, false);

        gap(box, 12);
        LinearLayout keyline = row(box, line());
        flex(keyline, "API Key", 13, INK, true);
        if (config.contains("box")) {
            TextView erase = pad(label("删除密钥", 13, RED), 7, 5, 5, 5);
            press(erase, Color.TRANSPARENT, 12, v -> ask("删除本机密钥？", "删除后需要重新填写才能生成评论。", "删除", () -> {
                config.edit().remove("box").putBoolean("auto", false).apply();
                secret.setText("");
                remember();
                result = "";
                render(true);
            }));
            add(keyline, erase, AUTO, AUTO);
        }
        gap(box, 6);
        secret = field(box, config.contains("box") ? "已加密保存，留空则保留" : "输入 DeepSeek API Key (sk-...)", draftSecret, true, false);

        gap(box, 12);
        row(box, label("评论语气与人设", 13, INK, true));
        gap(box, 6);
        voice = field(box, STYLE, draftStyle, false, false);
        voice.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});

        gap(box, 15);
        rule(box);
        gap(box, 8);
        LinearLayout mode = row(box, line());
        flex(mode, "自动发送评论（无人值守）", 15, INK, true);
        Switch automatic = add(mode, new Switch(this), AUTO, AUTO);
        automatic.setChecked(auto());
        automatic.setContentDescription("自动发送评论");
        automatic.setOnClickListener(v -> {
            config.edit().putBoolean("auto", automatic.isChecked()).apply();
            say(automatic.isChecked() ? "已开启全自动发送评论" : "已切换为悬浮窗逐条确认");
        });
        gap(box, 5);
        hint(box, "开启后无需人工点击确认，AI 生成后自动填入并发布，发布完自动返回继续浏览。");
        gap(box, 13);
        row(box, button("保存模型设置", GREEN, WHITE, v -> saveAi()));
        gap(box, 10);
        hint(box, "密钥使用 Android Keystore 硬件加密保存于本机。");

        gap(body, 14);
        LinearLayout demo = card(body);
        section(demo, "接口测试（试写一条）");
        gap(demo, 6);
        hint(demo, "使用上方配置直接测试 DeepSeek 生成效果。");
        gap(demo, 12);
        sample = field(demo, "粘贴一篇笔记的标题和正文", sampleText, false, true);
        sample.setMaxLines(6);
        gap(demo, 12);
        testButton = row(demo, button(testing ? "生成中…" : "生成测试评论", SOFT, GREEN, v -> tryAi()));
        testButton.setEnabled(!testing);
        gap(demo, 8);
        testResult = row(demo, label(result, 15, GREEN, true));
        testResult.setLineSpacing(dp(4), 1);
    }

    private String resolvedKey() throws Exception {
        if (!draftSecret.isEmpty()) return draftSecret;
        if (!url().equals(draftUrl)) throw new IllegalArgumentException();
        return token();
    }

    private String validateForm() {
        remember();
        String key;
        try { key = resolvedKey(); }
        catch (Exception e) { say("地址已改变或旧密钥不可用，请重新输入 API Key"); return null; }
        String err = AiClient.validate(draftUrl, key, draftModel);
        if (!err.isEmpty()) { say(err); return null; }
        if (draftStyle.isEmpty()) draftStyle = STYLE;
        return key;
    }

    private void saveAi() {
        String key = validateForm();
        if (key == null) return;
        try {
            String sealed = Vault.seal(draftUrl, key);
            config.edit().putString("box", sealed).putString("url", draftUrl).putString("model", draftModel)
                    .putString("style", draftStyle).apply();
            draftSecret = "";
            secret.setText("");
            render(true);
            say("DeepSeek 模型设置已保存");
        } catch (Exception e) {
            tell("未保存", "系统密钥库不可用，请确认手机已解锁后重试。");
        }
    }

    private void tryAi() {
        if (testing) return;
        String key = validateForm();
        if (key == null) return;
        final String base = draftUrl, name = draftModel, tone = draftStyle, note = sampleText;
        if (note.length() < 4) { say("请提供更完整的笔记文字"); return; }
        testing = true;
        testButton.setEnabled(false);
        testButton.setText("DeepSeek 生成中…");
        result = "";
        testResult.setText("");
        final int id = ++testId;
        request = new Thread(() -> {
            String response;
            try {
                response = AiClient.generate(base, key, name, tone, note);
                if (response.isEmpty()) response = "没有通过内容检查的评论，已跳过。可换一段文字再试。";
            } catch (java.io.IOException e) {
                response = e.getMessage();
            } catch (Exception e) {
                response = "请求异常，请检查接口配置";
            }
            final String answer = response;
            main.post(() -> {
                if (isDestroyed() || id != testId) return;
                result = answer;
                testing = false;
                request = null;
                testButton.setText("生成测试评论");
                testButton.setEnabled(true);
                testResult.setText(answer);
                if (tab == 1) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
            });
        }, "Spark-preview");
        request.start();
    }

    private void records() {
        LinearLayout panel = card(body);
        LinearLayout title = section(panel, busy ? "星火正在运行" : "最近一次任务");
        int n = RunState.disk(this).getInt("limit", 0);
        if (n > 0) add(title, label("计划 " + n + " 篇", 13, MUTED), AUTO, AUTO);
        gap(panel, 20);
        LinearLayout numbers = row(panel, line());
        String[] labels = {"浏览", "点赞", "收藏", "关注", "评论"};
        int[] counts = {RunState.viewed, RunState.liked, RunState.saved, RunState.followed, RunState.commented};
        for (int i = 0; i < 5; i++) {
            LinearLayout group = add(numbers, stack(), 0, AUTO, 1);
            group.setGravity(Gravity.CENTER);
            add(group, label("" + counts[i], 23, GREEN, true), AUTO, AUTO);
            gap(group, 4);
            add(group, label(labels[i], 12, MUTED), AUTO, AUTO);
        }
        gap(panel, 17);
        rule(panel);
        gap(panel, 12);
        hint(panel, "计数依据页面实时状态反馈，支持断线恢复与异常自动返回。");
        if (busy) {
            gap(body, 12);
            row(body, action("停止运行", "stop", RED, this::stop));
        }
        gap(body, 15);
        LinearLayout lines = card(body);
        section(lines, "操作记录");
        gap(lines, 8);
        String history = RunState.disk(this).getString("history", "");
        if (history.isEmpty()) {
            gap(lines, 7);
            hint(lines, "还没有执行过任务。启动后，这里会显示实时操作记录与结束原因。");
        } else {
            for (String entry : history.split("\n")) {
                if (entry.length() < 10) continue;
                LinearLayout r = pad(line(), 0, 10, 0, 10);
                r.setGravity(Gravity.TOP);
                add(r, label(entry.substring(0, 8), 13, MUTED), 72, AUTO);
                flex(r, entry.substring(9), 14, INK, false);
                row(lines, r);
                rule(lines);
            }
            gap(lines, 10);
            hint(lines, "保留最近一次任务的最新 200 条记录。");
        }
    }

    private AlertDialog licenseDialog;

    private void checkLicenseGate() {
        if (!LicenseManager.isLocallyValid(this)) {
            showLicenseDialog("请输入激活码以解锁「星火」");
            return;
        }
        new Thread(() -> {
            LicenseManager.Status st = LicenseManager.verifyOnline(this);
            runOnUiThread(() -> {
                if (!st.valid && !isFinishing()) {
                    showLicenseDialog(st.message.isEmpty() ? "授权已失效，请重新激活" : st.message);
                }
            });
        }).start();
    }

    private void showLicenseDialog(String tip) {
        if (licenseDialog != null && licenseDialog.isShowing()) return;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(p, p, p, p / 2);

        TextView msg = new TextView(this);
        msg.setText(tip);
        msg.setTextColor(0xFF4A4252);
        msg.setTextSize(13);
        box.addView(msg);

        EditText codeInput = new EditText(this);
        codeInput.setHint("输入激活码（如 MO-XXXX-XXXX-XXXX）");
        codeInput.setSingleLine(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (12 * getResources().getDisplayMetrics().density);
        box.addView(codeInput, lp);

        TextView statusText = new TextView(this);
        statusText.setTextColor(0xFFD62828);
        statusText.setTextSize(12);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = (int) (8 * getResources().getDisplayMetrics().density);
        box.addView(statusText, sp);

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("星火 · 软件激活")
                .setView(box)
                .setCancelable(false)
                .setPositiveButton("立即激活", null)
                .setNegativeButton("退出", (d, w) -> finish())
                .create();

        dlg.setOnShowListener(d -> dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String code = codeInput.getText().toString().trim();
            if (code.length() < 6) {
                statusText.setText("请输入有效的激活码");
                return;
            }
            v.setEnabled(false);
            statusText.setTextColor(0xFF6B5E7A);
            statusText.setText("正在验证激活码...");
            new Thread(() -> {
                LicenseManager.Status st = LicenseManager.activate(this, code);
                runOnUiThread(() -> {
                    v.setEnabled(true);
                    if (st.valid) {
                        dlg.dismiss();
                        licenseDialog = null;
                        Toast.makeText(this, "激活成功：" + LicenseManager.planName(this), Toast.LENGTH_SHORT).show();
                        render(false);
                    } else {
                        statusText.setTextColor(0xFFD62828);
                        statusText.setText(st.message);
                    }
                });
            }).start();
        }));
        licenseDialog = dlg;
        dlg.show();
    }


    private String licenseBadgeText() {
        if (!LicenseManager.isLocallyValid(this)) return "授权状态：未激活";
        String plan = LicenseManager.planName(this);
        long exp = LicenseManager.expiresAt(this);
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA);
        return "当前授权：" + plan + "  ·  有效期至 " + sdf.format(new java.util.Date(exp));
    }

}
