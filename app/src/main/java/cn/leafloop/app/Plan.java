package cn.leafloop.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/** An immutable snapshot. Edits to the next run never change a running task. */
final class Plan {
    static final int MAX_LIMIT = 1000;
    final int limit, minSeconds, maxSeconds, like, save, follow, comment;
    final boolean autoSend;
    final boolean searchMode;
    final String searchQuery;
    final String rawKeywords;
    final String[] keywords;
    final String baseUrl, apiKey, model, style;

    Plan(int limit, int min, int max, int like, int save, int follow, int comment, boolean auto,
         boolean searchMode, String searchQuery, String rawKeywords,
         String url, String key, String model, String style) {
        if (limit < 1 || limit > MAX_LIMIT || min < 3 || min > max || max > 300
                || Math.min(Math.min(like, save), Math.min(follow, comment)) < 0
                || Math.max(Math.max(like, save), Math.max(follow, comment)) > 100) {
            throw new IllegalArgumentException();
        }
        this.limit = limit;
        this.minSeconds = min;
        this.maxSeconds = max;
        this.like = like;
        this.save = save;
        this.follow = follow;
        this.comment = comment;
        this.autoSend = auto && comment > 0;
        this.searchQuery = searchQuery == null ? "" : searchQuery.trim();
        this.searchMode = searchMode && !this.searchQuery.isEmpty();
        this.rawKeywords = rawKeywords == null ? "" : rawKeywords.trim();
        this.keywords = parseKeywords(this.rawKeywords);
        this.baseUrl = url;
        this.apiKey = comment > 0 ? key : "";
        this.model = model;
        this.style = style;
    }

    private static String[] parseKeywords(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new String[0];
        String[] parts = raw.split("[,，、;；\\s\\n]+");
        List<String> list = new ArrayList<>();
        for (String p : parts) {
            String t = p.trim().toLowerCase(Locale.ROOT);
            if (!t.isEmpty() && !list.contains(t)) {
                list.add(t);
            }
        }
        return list.toArray(new String[0]);
    }

    boolean hasIndustryFilter() {
        return keywords.length > 0;
    }

    /** 检查笔记标题或卡片文本是否包含设定的任一行业关键词；未设置关键词时默认全部放行 */
    boolean matchesIndustry(String text) {
        if (keywords.length == 0) return true;
        if (text == null || text.isEmpty()) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        for (String kw : keywords) {
            if (lower.contains(kw)) return true;
        }
        return false;
    }

    static boolean hit(int percent) {
        return percent > 0 && ThreadLocalRandom.current().nextInt(100) < percent;
    }

    boolean interactive() {
        return like + save + follow + comment > 0;
    }

    String modeSummary() {
        String base = searchMode ? "搜索「" + searchQuery + "」" : "发现推荐页";
        if (hasIndustryFilter()) {
            base += " · 行业词(" + keywords.length + "个)";
        }
        return base;
    }

    String summary() {
        return interactive()
                ? "赞 " + like + "% · 藏 " + save + "% · 关 " + follow + "% · 评 " + comment + "%"
                : "仅浏览";
    }
}
