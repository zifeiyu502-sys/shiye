package cn.leafloop.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.json.JSONObject;

final class LicenseManager {
    private static final String PREF = "spark_license";
    private static final String KEY_CODE = "code_enc";
    private static final String KEY_EXP = "expires_at";
    private static final String KEY_PLAN = "plan_type";
    private static final String KEY_CHECKED = "last_checked";

    // 部署 Cloudflare Worker 后，将此处替换为你自己的 Worker 地址（必须 https:// 开头）
    static final String DEFAULT_API = "https://summer-silence-1636.zifeiyu502.workers.dev";

    static final class Status {
        final boolean valid;
        final String plan;
        final long expiresAt;
        final String message;

        Status(boolean valid, String plan, long expiresAt, String message) {
            this.valid = valid;
            this.plan = plan == null ? "" : plan;
            this.expiresAt = expiresAt;
            this.message = message == null ? "" : message;
        }
    }

    static String deviceId(Context c) {
        try {
            String raw = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID);
            if (raw == null) raw = "unknown";
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((raw + ":spark-v1").getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02X", digest[i]));
            return sb.toString();
        } catch (Exception e) {
            return "DEV-UNKNOWN";
        }
    }

    static String apiUrl(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("api_url", DEFAULT_API);
    }

    static void saveApiUrl(Context c, String url) {
        String clean = url == null ? DEFAULT_API : url.trim().replaceAll("/+$", "");
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("api_url", clean).apply();
    }

    static boolean isLocallyValid(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        long exp = sp.getLong(KEY_EXP, 0L);
        String enc = sp.getString(KEY_CODE, "");
        return !enc.isEmpty() && exp > System.currentTimeMillis();
    }

    static String planName(Context c) {
        String p = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_PLAN, "");
        if ("month".equals(p)) return "月卡";
        if ("quarter".equals(p)) return "季卡";
        if ("year".equals(p)) return "年卡";
        return p.isEmpty() ? "未激活" : p;
    }

    static long expiresAt(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong(KEY_EXP, 0L);
    }

    static void clear(Context c) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .remove(KEY_CODE).remove(KEY_EXP).remove(KEY_PLAN).remove(KEY_CHECKED).apply();
    }

    static Status activate(Context c, String code) {
        String clean = code == null ? "" : code.trim().toUpperCase();
        if (clean.length() < 6) return new Status(false, "", 0, "请输入有效的激活码");
        String url = apiUrl(c);
        if (!url.startsWith("https://")) return new Status(false, "", 0, "授权服务器地址必须为 HTTPS");
        HttpURLConnection conn = null;
        try {
            JSONObject body = new JSONObject();
            body.put("code", clean);
            body.put("deviceId", deviceId(c));

            conn = (HttpURLConnection) new URL(url + "/api/activate").openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(12000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) { out.write(payload); }

            int http = conn.getResponseCode();
            InputStream in = (http >= 200 && http < 300) ? conn.getInputStream() : conn.getErrorStream();
            String raw = readAll(in);
            JSONObject resp = new JSONObject(raw);
            if (!resp.optBoolean("ok", false)) {
                return new Status(false, "", 0, resp.optString("msg", "激活失败"));
            }
            String plan = resp.optString("plan", "month");
            long exp = resp.optLong("expiresAt", 0L);
            String sealed = Vault.seal(url, clean);
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putString(KEY_CODE, sealed)
                    .putString(KEY_PLAN, plan)
                    .putLong(KEY_EXP, exp)
                    .putLong(KEY_CHECKED, System.currentTimeMillis())
                    .apply();
            return new Status(true, plan, exp, "激活成功");
        } catch (Exception e) {
            return new Status(false, "", 0, "连接授权服务器失败：" + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static Status verifyOnline(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String sealed = sp.getString(KEY_CODE, "");
        if (sealed.isEmpty()) return new Status(false, "", 0, "尚未激活");
        String url = apiUrl(c);
        HttpURLConnection conn = null;
        try {
            String code = Vault.read(url, sealed);
            if (code.isEmpty()) {
                clear(c);
                return new Status(false, "", 0, "本地授权数据异常，请重新激活");
            }
            JSONObject body = new JSONObject();
            body.put("code", code);
            body.put("deviceId", deviceId(c));

            conn = (HttpURLConnection) new URL(url + "/api/verify").openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int http = conn.getResponseCode();
            InputStream in = (http >= 200 && http < 300) ? conn.getInputStream() : conn.getErrorStream();
            JSONObject resp = new JSONObject(readAll(in));
            if (!resp.optBoolean("ok", false)) {
                clear(c);
                return new Status(false, "", 0, resp.optString("msg", "授权已失效"));
            }
            long exp = resp.optLong("expiresAt", sp.getLong(KEY_EXP, 0L));
            String plan = resp.optString("plan", sp.getString(KEY_PLAN, "month"));
            sp.edit().putLong(KEY_EXP, exp).putString(KEY_PLAN, plan)
                    .putLong(KEY_CHECKED, System.currentTimeMillis()).apply();
            return new Status(true, plan, exp, "正常");
        } catch (Exception e) {
            // 离线容错：若本地尚未过期且距离上次联网校验不超过 24 小时，允许继续使用
            long last = sp.getLong(KEY_CHECKED, 0L);
            if (isLocallyValid(c) && System.currentTimeMillis() - last < 86_400_000L) {
                return new Status(true, sp.getString(KEY_PLAN, "month"), sp.getLong(KEY_EXP, 0L), "离线缓存有效");
            }
            return new Status(false, "", 0, "网络校验失败，请联网重试");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "{}";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
