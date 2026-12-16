package cn.leafloop.app;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class Plan {
    public static final int MAX_LIMIT = 1000;

    public final int limit;
    public final int minSeconds;
    public final int maxSeconds;
    public final int like;
    public final int save;
    public final int follow;
    public final int comment;
    public final boolean autoSend;
    public final boolean searchMode;
    public final String searchQuery;
    public final String rawKeywords;
    public final List<String> industryKeywords;
    public final String baseUrl;
    public final String apiKey;
    public final String model;
    public final String style;

    public Plan(int limit, int minSeconds, int maxSeconds,
                int like, int save, int follow, int comment,
                boolean autoSend, boolean searchMode, String searchQuery,
                String industryRaw, String baseUrl, String apiKey,
                String model, String style) {
        this.limit = Math.max(1, Math.min(MAX_LIMIT, limit));
        this.minSeconds = Math.max(2, Math.min(120, Math.min(minSeconds, maxSeconds)));
        this.maxSeconds = Math.max(this.minSeconds, Math.min(120, Math.max(minSeconds, maxSeconds)));
        this.like = clampPct(like);
        this.save = clampPct(save);
        this.follow = clampPct(follow);
        this.comment = clampPct(comment);
        this.autoSend = autoSend;
        this.searchQuery = searchQuery == null ? "" : searchQuery.trim();
        this.searchMode = searchMode && !this.searchQuery.isEmpty();
        this.rawKeywords = industryRaw == null ? "" : industryRaw.trim();
        this.industryKeywords = parseKeywords(this.rawKeywords);
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null ? "" : model.trim();
        this.style = style == null ? "" : style.trim();
    }

    private static int clampPct(int v) {
        return Math.max(0, Math.min(100, v));
    }

    private static List<String> parseKeywords(String raw) {
        if (raw == null || raw.trim().isEmpty()) return Collections.emptyList();
        String[] parts = raw.split("[,，、;；\\s]+");
        List<String> list = new ArrayList<>();
        for (String p : parts) {
            String clean = p.trim().toLowerCase(Locale.ROOT);
            if (!clean.isEmpty() && !list.contains(clean)) {
                list.add(clean);
            }
        }
        return Collections.unmodifiableList(list);
    }

    public boolean hasIndustryFilter() {
        return !industryKeywords.isEmpty();
    }

    public boolean matchesIndustry(String text) {
        if (industryKeywords.isEmpty()) return true;
        if (text == null || text.isEmpty()) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        for (String kw : industryKeywords) {
            if (lower.contains(kw)) return true;
        }
        return false;
    }

    public String modeSummary() {
        String base = searchMode ? ("关键词搜索「" + searchQuery + "」") : "发现推荐页";
        if (hasIndustryFilter()) {
            return base + " + 行业过滤(" + industryKeywords.size() + "词)";
        }
        return base;
    }

    public String summary() {
        return String.format(Locale.CHINA,
                "%s · 目标 %d 篇 · 停留 %d~%d秒 · 赞%d%% 藏%d%% 关%d%% 评%d%%",
                modeSummary(), limit, minSeconds, maxSeconds, like, save, follow, comment);
    }

    public static boolean hit(int pct) {
        if (pct <= 0) return false;
        if (pct >= 100) return true;
        return ThreadLocalRandom.current().nextInt(100) < pct;
    }
}
