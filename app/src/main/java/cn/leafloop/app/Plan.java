package cn.leafloop.app;

import java.util.concurrent.ThreadLocalRandom;

/** An immutable snapshot. Edits to the next run never change a running task. */
final class Plan {
    static final int MAX_LIMIT = 1000;
    final int limit, minSeconds, maxSeconds, like, save, follow, comment;
    final boolean autoSend;
    final String baseUrl, apiKey, model, style;

    Plan(int limit, int min, int max, int like, int save, int follow, int comment, boolean auto,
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
        this.baseUrl = url;
        this.apiKey = comment > 0 ? key : "";
        this.model = model;
        this.style = style;
    }

    static boolean hit(int percent) {
        return percent > 0 && ThreadLocalRandom.current().nextInt(100) < percent;
    }

    boolean interactive() {
        return like + save + follow + comment > 0;
    }

    String summary() {
        return interactive()
                ? "赞 " + like + "% · 藏 " + save + "% · 关 " + follow + "% · 评 " + comment + "%"
                : "仅浏览";
    }
}
