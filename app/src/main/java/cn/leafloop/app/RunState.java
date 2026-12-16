package cn.leafloop.app;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.*;

final class RunState {
    static volatile boolean running;
    static volatile Plan plan;
    static volatile int viewed, liked, saved, followed, commented, revision;
    static volatile String status = "";

    static SharedPreferences disk(Context c) {
        return c.getApplicationContext().getSharedPreferences("run", Context.MODE_PRIVATE);
    }

    static void restore(Context c) {
        SharedPreferences p = disk(c);
        viewed = p.getInt("viewed", 0);
        liked = p.getInt("liked", 0);
        saved = p.getInt("saved", 0);
        followed = p.getInt("followed", 0);
        commented = p.getInt("commented", 0);
        status = p.getString("status", "");
        if (!running && p.getBoolean("running", false)) {
            status = "上次任务在后台被系统回收，进度已保留";
            p.edit().putBoolean("running", false).putString("status", status).apply();
        }
        revision++;
    }

    static void start(Context c, Plan next) {
        plan = next;
        running = true;
        viewed = liked = saved = followed = commented = 0;
        status = "星火正在启动";
        revision++;
        disk(c).edit().clear().putBoolean("running", true).putInt("limit", next.limit)
            .putString("status", status).apply();
    }

    static void log(Context c, String line) {
        status = line;
        revision++;
        SharedPreferences p = disk(c);
        String stamp = new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date());
        String prior = p.getString("history", "");
        String next = stamp + " " + line + (prior.isEmpty() ? "" : "\n" + prior);
        String[] lines = next.split("\n");
        if (lines.length > 200) next = String.join("\n", Arrays.copyOf(lines, 200));
        p.edit().putBoolean("running", running).putInt("viewed", viewed).putInt("liked", liked)
            .putInt("saved", saved).putInt("followed", followed).putInt("commented", commented)
            .putString("status", status).putString("history", next).apply();
    }

    static void finish(Context c, String reason) {
        if (!running && plan == null) return;
        running = false;
        plan = null;
        log(c, reason);
    }

    static void clear(Context c) {
        if (running) return;
        viewed = liked = saved = followed = commented = 0;
        status = "";
        revision++;
        disk(c).edit().clear().apply();
    }
}
