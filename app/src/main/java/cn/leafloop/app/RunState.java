package cn.leafloop.app;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Same-process state. Only counters and short action descriptions leave memory. */
final class RunState {
    static volatile boolean running;
    static volatile Plan plan;
    static volatile int viewed, liked, saved, followed, commentRequests, pageSkips;
    static volatile String status = "";
    static volatile int revision;
    private static boolean restored;

    static SharedPreferences disk(Context c) {
        return c.getSharedPreferences("activity", 0);
    }

    static synchronized void restore(Context c) {
        if (restored) return;
        restored = true;
        SharedPreferences p = disk(c);
        viewed = p.getInt("view", 0);
        liked = p.getInt("like", 0);
        saved = p.getInt("save", 0);
        followed = p.getInt("follow", 0);
        commentRequests = p.getInt("commentRequests", 0);
        pageSkips = p.getInt("pageSkips", 0);
        status = p.getString("status", "");
        if (p.getBoolean("busy", false)) finish(c, "上次任务被系统中断，已停止");
    }

    static synchronized void start(Context c, Plan p) {
        if (running) return;
        restored = true;
        plan = p;
        viewed = liked = saved = followed = commentRequests = pageSkips = 0;
        running = true;
        disk(c).edit().putInt("limit", p.limit).putString("history", "").apply();
        log(c, "开始浏览 " + p.limit + " 篇 · " + p.summary());
    }

    static synchronized void log(Context c, String message) {
        status = message.replace('\n', ' ');
        SharedPreferences p = disk(c);
        String stamp = new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date());
        String history = stamp + " " + status + "\n" + p.getString("history", "");
        int end = 0;
        for (int n = 0; n < 200; n++) {
            end = history.indexOf('\n', end);
            if (end < 0) break;
            end++;
        }
        if (end > 0) history = history.substring(0, end);
        p.edit().putString("history", history).putString("status", status)
                .putInt("view", viewed).putInt("like", liked).putInt("save", saved)
                .putInt("follow", followed).putInt("commentRequests", commentRequests).putInt("pageSkips", pageSkips)
                .putBoolean("busy", running).apply();
        revision++;
    }

    static synchronized void finish(Context c, String message) {
        running = false;
        plan = null;
        log(c, message);
    }

    static synchronized void clear(Context c) {
        if (running) return;
        disk(c).edit().clear().apply();
        viewed = liked = saved = followed = commentRequests = pageSkips = 0;
        status = "";
        revision++;
    }
}
