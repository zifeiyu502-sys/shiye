package cn.xinghai.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class LicenseManager {
    private static final String PREF = "starsea_license_offline";
    private static final String KEY_CODE = "code_enc";
    private static final String KEY_EXP = "expires_at";
    private static final String KEY_PLAN = "plan_type";
    private static final String KEY_LAST_SEEN = "last_seen_at";

    // 与 offline-keygen.html 中的 SECRET 保持完全一致
    private static final String SECRET = "STARSEA_OFFLINE_KEY_2026_V1";
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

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
            byte[] digest = md.digest((raw + ":starsea-v1").getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02X", digest[i]));
            return sb.toString();
        } catch (Exception e) {
            return "DEV-UNKNOWN";
        }
    }

    static boolean isLocallyValid(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String enc = sp.getString(KEY_CODE, "");
        long exp = sp.getLong(KEY_EXP, 0L);
        long lastSeen = sp.getLong(KEY_LAST_SEEN, 0L);
        long now = System.currentTimeMillis();
        if (enc.isEmpty() || exp <= 0L) return false;
        // 防系统时间回拨超过 1 小时
        if (lastSeen > 0L && now + 3_600_000L < lastSeen) return false;
        if (now > lastSeen) {
            sp.edit().putLong(KEY_LAST_SEEN, now).apply();
        }
        return exp > now;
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
                .remove(KEY_CODE).remove(KEY_EXP).remove(KEY_PLAN).apply();
    }

    static Status activate(Context c, String code) {
        String clean = code == null ? "" : code.trim().toUpperCase().replaceAll("[^A-Z0-9-]", "");
        // 标准格式: MO-XXXX-XXXX-XXXX / QT-XXXX-XXXX-XXXX / YR-XXXX-XXXX-XXXX
        String[] parts = clean.split("-");
        if (parts.length != 4 || parts[1].length() != 4 || parts[2].length() != 4 || parts[3].length() != 4) {
            return new Status(false, "", 0, "激活码格式不正确（示例：MO-XXXX-XXXX-XXXX）");
        }
        String prefix = parts[0];
        String plan;
        long days;
        if ("MO".equals(prefix)) {
            plan = "month";
            days = 30L;
        } else if ("QT".equals(prefix)) {
            plan = "quarter";
            days = 90L;
        } else if ("YR".equals(prefix)) {
            plan = "year";
            days = 365L;
        } else {
            return new Status(false, "", 0, "不支持的卡密类型");
        }

        String salt = parts[1] + parts[2];
        String sig = parts[3];
        String expected = sign(prefix + ":" + salt);
        if (!expected.equals(sig)) {
            return new Status(false, "", 0, "激活码无效，请核对后重试");
        }

        SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long exp = now + days * 86_400_000L;
        sp.edit()
                .putString(KEY_CODE, clean)
                .putString(KEY_PLAN, plan)
                .putLong(KEY_EXP, exp)
                .putLong(KEY_LAST_SEEN, now)
                .apply();
        return new Status(true, plan, exp, "激活成功");
    }

    static Status verifyOnline(Context c) {
        // 离线模式：仅做本地有效期与防回拨校验
        if (isLocallyValid(c)) {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            return new Status(true, sp.getString(KEY_PLAN, "month"), sp.getLong(KEY_EXP, 0L), "离线有效");
        }
        return new Status(false, "", 0, "授权已过期或时间异常，请重新激活");
    }

    private static String sign(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(4);
            for (int i = 0; i < 4; i++) {
                int idx = (raw[i] & 0xFF) % ALPHABET.length();
                sb.append(ALPHABET.charAt(idx));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
