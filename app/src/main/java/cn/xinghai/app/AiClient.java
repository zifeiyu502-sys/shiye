package cn.xinghai.app;

import android.net.Uri;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import org.json.*;

final class AiClient {
    private static final Pattern UNSAFE = Pattern.compile(
        "加微|加v|加V|微信|vx|VX|私信我|看主页|点主页|简介有|领资料|免费领|扫码|二维码|返现|刷单|兼职|代写|代购|引流|接单|低价出|闲鱼|抖音号|扣1|扣 1|http://|https://|www\\.");

    static String validate(String endpoint, String key, String model) {
        if (endpoint == null || endpoint.trim().isEmpty()) return "请填写模型接口地址";
        Uri uri = Uri.parse(endpoint.trim());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isEmpty())
            return "接口地址必须使用 HTTPS";
        if (uri.getUserInfo() != null) return "接口地址不能包含账号信息";
        if (key == null || key.trim().length() < 8) return "请填写有效的 API Key";
        if (model == null || !model.trim().matches("[A-Za-z0-9._:/-]{2,80}")) return "请填写正确的模型名称";
        return "";
    }

    static String endpointUrl(String base) {
        String url = base.trim().replaceAll("/+$", "");
        if (url.endsWith("/chat/completions")) return url;
        if (url.matches(".*/v\\d+$")) return url + "/chat/completions";
        return url + "/v1/chat/completions";
    }

    static String generate(String endpoint, String key, String model, String style, String note) throws Exception {
        String invalid = validate(endpoint, key, model);
        if (!invalid.isEmpty()) throw new IllegalArgumentException(invalid);
        String tone = (style == null || style.trim().isEmpty()) ? "自然友好" : style.trim();
        String clipped = note == null ? "" : note.trim();
        if (clipped.length() > 1400) clipped = clipped.substring(0, 1400);

        String[] angles = {
            "从真实好奇或细节追问切入，像顺手随口问一句",
            "从生活共鸣或同类经历切入，语气轻松自然",
            "从画面/节奏/实用细节夸赞切入，具体点出视频里的一个细节",
            "从轻松调侃或温暖鼓励切入，短小精悍不啰嗦"
        };
        String angle = angles[ThreadLocalRandom.current().nextInt(angles.length)];

        JSONObject body = new JSONObject();
        body.put("model", model.trim());
        body.put("temperature", 0.85);
        body.put("max_tokens", 72);
        JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system").put("content",
            "你在模拟一个真实的抖音普通用户在刷手机时随手评论。要求：\n" +
            "1. 紧扣视频文案或画面里的具体细节写 1 句话，10 到 26 个汉字之间，口语化、有活人感；\n" +
            "2. 切入角度参考：" + angle + "；\n" +
            "3. 严禁使用「太棒了」「干货满满」「学到了」「感谢分享」「收藏了」「yyds」「绝绝子」「宝藏」等套话；\n" +
            "4. 禁止引号、换行、列表、编号、自我介绍或任何联系方式/引流词；\n" +
            "5. 最多使用 0 到 1 个常见 emoji，不要堆砌；\n" +
            "6. 如果视频是广告、抽奖、招募、引流或无法判断内容，只回复 SKIP。"));
        messages.put(new JSONObject().put("role", "user").put("content",
            "语气人设：" + tone + "\n视频内容：\n" + clipped));
        body.put("messages", messages);

        HttpURLConnection conn = (HttpURLConnection) new URL(endpointUrl(endpoint)).openConnection();
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(22000);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Authorization", "Bearer " + key.trim());
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("Accept", "application/json");
        try {
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) { out.write(payload); }
            int code = conn.getResponseCode();
            InputStream stream = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            String raw = read(stream, 65536);
            if (code == 401 || code == 403) throw new IOException("API Key 无效或无权限");
            if (code == 429) throw new IOException("API 请求频率受限，稍后再试");
            if (code < 200 || code >= 300) throw new IOException("接口返回状态 " + code);
            JSONObject root = new JSONObject(raw);
            String text = root.getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content");
            return clean(text);
        } finally {
            conn.disconnect();
        }
    }

    static String clean(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("[\\r\\n]+", " ").replaceAll("^[「『\"'“”]+|[」』\"'“”]+$", "").trim();
        if (s.isEmpty() || "SKIP".equalsIgnoreCase(s)) return "";
        if (s.toLowerCase(Locale.ROOT).startsWith("skip")) return "";
        if (UNSAFE.matcher(s).find()) return "";
        if (s.length() > 38) s = s.substring(0, 38).trim();
        return s.length() < 4 ? "" : s;
    }

    private static String read(InputStream in, int limit) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[2048];
        int total = 0, n;
        while ((n = in.read(buf)) != -1) {
            if ((total += n) > limit) throw new IOException("响应内容过大");
            out.write(buf, 0, n);
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
