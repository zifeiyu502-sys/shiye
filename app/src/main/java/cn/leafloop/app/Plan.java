package cn.leafloop.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

final class Plan {
    static final int MAX_LIMIT = 1000;

    final int limit, minSeconds, maxSeconds, like, save, follow, comment, autoRecoverMinutes;
    final boolean autoSend;
    final boolean searchMode;
    final String searchQuery;
    final String rawKeywords;
    final List<String> keywords;
    final String baseUrl, apiKey, model, style;

    Plan(int limit, int minSeconds, int maxSeconds, int like, int save, int follow, int comment,
         boolean autoSend, boolean searchMode, String searchQuery, String rawKeywords,
         String baseUrl, String apiKey, String model, String style) {
        this(limit, minSeconds, maxSeconds, like, save, follow, comment, autoSend, searchMode,
             searchQuery, rawKeywords, baseUrl, apiKey, model, style, 2);
    }

    Plan(int limit, int minSeconds, int maxSeconds, int like, int save, int follow, int comment,
         boolean autoSend, boolean searchMode, String searchQuery, String rawKeywords,
         String baseUrl, String apiKey, String model, String style, int autoRecoverMinutes) {
        this.limit = Math.max(1, Math.min(MAX_LIMIT, limit));
        this.minSeconds = Math.max(3, minSeconds);
        this.maxSeconds = Math.max(this.minSeconds, maxSeconds);
        this.like = clamp(like);
        this.save = clamp(save);
        this.follow = clamp(follow);
        this.comment = clamp(comment);
        this.autoRecoverMinutes = Math.max(0, Math.min(30, autoRecoverMinutes));
        this.autoSend = autoSend;
        this.searchMode = searchMode;
        this.searchQuery = searchQuery == null ? "" : searchQuery.trim();
        this.rawKeywords = rawKeywords == null ? "" : rawKeywords.trim();
        this.keywords = parseKeywords(this.rawKeywords);
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null ? "" : model.trim();
        this.style = style == null ? "" : style.trim();
    }

    private static int clamp(int value) { return Math.max(0, Math.min(100, value)); }

    static List<String> parseKeywords(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        for (String part : raw.split("[,，、;；\\s]+")) {
            String clean = part.trim().toLowerCase(Locale.ROOT);
            if (!clean.isEmpty() && !out.contains(clean)) {
                out.add(clean);
            }
        }
        return out;
    }

    boolean hasIndustryFilter() {
        return !keywords.isEmpty();
    }

    boolean matchesIndustry(String text) {
        if (keywords.isEmpty()) return true;
        if (text == null || text.isEmpty()) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        for (String kw : keywords) {
            if (lower.contains(kw)) return true;
        }
        return false;
    }

    static boolean hit(int rate) {
        return rate > 0 && ThreadLocalRandom.current().nextInt(100) < rate;
    }

    String modeSummary() {
        String base = searchMode && !searchQuery.isEmpty()
                ? "搜索「" + searchQuery + "」"
                : "发现推荐页";
        if (hasIndustryFilter()) {
            return base + " · 行业词(" + keywords.size() + "个)";
        }
        return base;
    }

    String summary() {
        if (like == 0 && save == 0 && follow == 0 && comment == 0) return "仅浏览，不执行互动";
        return "点赞 " + like + "% · 收藏 " + save + "% · 关注 " + follow + "% · 评论 " + comment + "%";
    }
}
