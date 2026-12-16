package cn.leafloop.app;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Pure, per-frame accessibility tree inspection. Coordinates use thousandths of
 * the display. A node index is valid for exactly one frame.
 */
class UiProbe {
    private static final Map<String, Pattern> LABELS = new HashMap<>();
    private static final Pattern MARK = Pattern.compile("(?:^|[,， ])(?:已选中|已选择|选中|已点赞|已赞|已收藏|已关注)(?:$|[,， ])");

    static final class Node {
        int parent, l, t, r, b;
        String text = "", desc = "", state = "", hint = "", id = "", cls = "";
        boolean visible, enabled, click, scroll, selected, checked, editable, focused, showingHint;
        int x() { return (l + r) / 2; }
        int y() { return (t + b) / 2; }
        int w() { return r - l; }
        int h() { return b - t; }
        String label() { return text.isEmpty() ? desc : text; }
        String all() { return text + " " + desc + " " + state; }
        boolean marked() {
            return selected || checked || MARK.matcher(all()).find();
        }
        boolean matches(String regex) {
            if (text.isEmpty() && desc.isEmpty()) return false;
            Pattern pattern = LABELS.computeIfAbsent(regex, Pattern::compile);
            return (!text.isEmpty() && pattern.matcher(text).matches())
                || (!desc.isEmpty() && pattern.matcher(desc).matches());
        }
    }

    static final class Card {
        final int target;
        final String key;
        final String rawTitle;
        Card(int target, String key, String rawTitle) {
            this.target = target;
            this.key = key;
            this.rawTitle = rawTitle;
        }
    }

    static final class Note {
        final String anchor, content;
        Note(String anchor, String content) { this.anchor = anchor; this.content = content; }
    }

    private static final Pattern BLOCK = Pattern.compile(
        "验证码登录|滑动验证|安全验证|完成验证|操作过于频繁|操作频繁|访问异常|账号异常|风险提示|"
        + "网络异常，请|登录后(?:即可|可|继续)|手机号登录|登录小红书|验证你的身份|同意并登录|一键登录|"
        + "拼图验证|解除限制|账号存在风险|登录已失效|访问受限|请先登录|去登录|请完成下列验证|"
        + "验证码已发送|拖动滑块|系统繁忙|已被禁言|今日(?:点赞|关注|评论)已达");

    private static final Pattern PROMO = Pattern.compile(
        "广告|推广|正在直播|直播中|进直播间|领券|去购买|立即购买|立即下载|安装应用|进店|去逛逛|立即抢购");

    private static final Pattern CLEAN = Pattern.compile("[^\\p{L}\\p{N}]");
    private static final Pattern TEXT = Pattern.compile("[\\p{L}]");
    private static final String TAIL = "(?:[,， ·]*+\\d++(?:\\.\\d++)?[万wWkK+]*+|[,， ]*+按钮|[,， ]*+(?:已|未)?选中){0,3}";
    private static final String PROMPT = "(?:说点(?:什么|啥)|写(?:下|个)?评论|发表评论|留下你的评论|友善评论|发条评论|来评论|参与讨论)(?:吧)?[~～.。…！! ]*";
    private static final String LIKE = "(?:未点赞|未赞|点赞|赞)" + TAIL;
    private static final String LIKED = "(?:已点赞|已赞|取消点赞|取消赞|取消喜欢)" + TAIL;
    private static final String SAVE = "(?:未收藏|收藏)" + TAIL;
    private static final String SAVED = "(?:已收藏|取消收藏)" + TAIL;
    private static final String FOLLOW = "(?:[+＋]\\s*)?关注(?:作者|TA)?" + TAIL;
    private static final String FOLLOWED = "(?:已关注|互相关注|取消关注|已申请|请求中)" + TAIL;
    private static final String COMMENT = "(?:评论|评论区|查看评论)" + TAIL;
    private static final String DETAIL_TITLE_ID = ".*(?:note_title|note_desc|note_content|note_text|feed_title|feed_desc|detail_title|detail_desc|caption|content).*";

    final List<Node> nodes = new ArrayList<>();
    int window;

    static String norm(String text) { return CLEAN.matcher(text).replaceAll(""); }

    boolean blocked() {
        for (Node n : nodes) {
            if (!n.visible) continue;
            if (BLOCK.matcher(n.all()).find() || n.matches("登录|注册/登录|身份验证|重新登录|验证|重试登录|环境异常|请求异常|申诉")) return true;
        }
        return false;
    }

    /** 识别可自动关闭的干扰弹窗（青少年模式、版本更新、活动推广等），避免流程卡死 */
    int dismissPopup() {
        boolean hasDialogHint = false;
        for (Node n : nodes) {
            if (!n.visible) continue;
            if (n.matches(".*(?:青少年模式|未成年人模式|立即升级|发现新版本|开启通知|打开推送|领红包|新人福利|开启定位|个性化推荐).*")) {
                hasDialogHint = true;
                break;
            }
        }
        if (!hasDialogHint) return -1;
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible || !n.enabled) continue;
            if (n.matches("(?:我知道了|知道了|暂不开启|以后再说|残忍拒绝|暂不升级|取消|跳过|关闭)(?:[,， ]*按钮)?")) {
                int target = clickable(i, 600, 200);
                if (target >= 0) return target;
            }
        }
        return -1;
    }

    /** 只要存在可见且可编辑的评论输入框（排除顶部搜索栏），即判定处于评论编辑态 */
    boolean inEditor() {
        return editor() >= 0;
    }

    private boolean inside(int index, int scope) {
        for (int k = index; k >= 0; k = nodes.get(k).parent) if (k == scope) return true;
        return false;
    }

    private boolean marked(int index) {
        int depth = 0;
        for (int i = index; i >= 0 && depth++ < 4; i = nodes.get(i).parent) {
            Node n = nodes.get(i);
            if (i != index && (n.w() > 380 || n.h() > 200)) break;
            if (n.marked()) return true;
        }
        return false;
    }

    /** 判断是否处于首页「发现 → 推荐」双列流 */
    boolean feed() {
        if (inEditor()) return false;
        boolean nav = false, discovery = false, recommend = false, picked = false, alternate = false;
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible) continue;
            if (n.y() > 820 && n.matches("(?:(?:已|未)?选中[,， ]*)?首页" + TAIL)) nav = true;
            if (n.y() > 250) continue;
            if (n.matches("(?:(?:已|未)?选中[,， ]*)?推荐" + TAIL)) {
                recommend = true;
                picked |= marked(i);
            } else if (n.matches("(?:(?:已|未)?选中[,， ]*)?发现" + TAIL)) {
                discovery = true;
                picked |= marked(i);
            } else if (n.w() < 320 && n.h() < 95 && marked(i)
                    && n.label().matches("[\\u4e00-\\u9fff]{1,8}" + TAIL)) {
                alternate = true;
            }
        }
        return nav && !alternate && (picked || (recommend && discovery));
    }

    /** 判断是否处于任何小红书首页主界面（包含底部导航栏「首页」） */
    boolean onHomeScreen() {
        if (inEditor()) return false;
        for (Node n : nodes) {
            if (n.visible && n.y() > 820 && n.matches("(?:(?:已|未)?选中[,， ]*)?首页" + TAIL)) {
                return true;
            }
        }
        return false;
    }

    /** 判断是否处于搜索结果双列浏览页 */
    boolean searchResultsFeed() {
        if (inEditor() || feed()) return false;
        boolean hasBack = false;
        boolean hasTopSearch = false;
        boolean hasResultTab = false;
        boolean hasBottomNav = false;
        for (Node n : nodes) {
            if (!n.visible) continue;
            if (n.y() > 840 && n.matches("(?:(?:已|未)?选中[,， ]*)?(?:首页|购物|消息|我)" + TAIL)) {
                hasBottomNav = true;
            }
            if (n.y() < 170) {
                if (n.x() < 220 && n.matches("返回" + TAIL)) hasBack = true;
                if (n.x() >= 150 && n.x() <= 850 && (n.editable || n.cls.endsWith("EditText")
                        || n.id.contains("search") || n.matches("清空|清除" + TAIL))) {
                    hasTopSearch = true;
                }
            }
            if (n.y() >= 120 && n.y() <= 270
                    && n.matches("(?:(?:已|未)?选中[,， ]*)?(?:全部|综合|图文|视频|用户|商品)" + TAIL)) {
                hasResultTab = true;
            }
        }
        return !hasBottomNav && hasBack && (hasTopSearch || hasResultTab) && scroller() >= 0;
    }

    /** 统一判定当前是否处于可浏览的双列卡片流 */
    boolean activeFeed(boolean searchMode) {
        return searchMode ? searchResultsFeed() : feed();
    }

    /** 查找首页右上角的搜索入口图标 */
    int searchEntry() {
        int best = -1;
        int bestScore = -1;
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible || !n.enabled || n.y() > 190 || n.x() < 750) continue;
            if (n.matches("搜索" + TAIL) || n.id.contains("search")) {
                int target = clickable(i, 240, 180);
                if (target >= 0) {
                    int score = (n.matches("搜索" + TAIL) ? 50 : 0) + (n.id.contains("search") ? 30 : 0) + n.x() / 20;
                    if (score > bestScore) {
                        bestScore = score;
                        best = target;
                    }
                }
            }
        }
        return best;
    }

    /** 查找搜索页顶部的搜索输入框（y < 210） */
    int searchBox() {
        int best = -1;
        int bestScore = -1;
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible || !n.enabled || n.y() > 210) continue;
            boolean isEdit = n.editable || n.cls.endsWith("EditText");
            if (!isEdit) continue;
            int score = (n.focused ? 80 : 0)
                    + (n.id.contains("search") ? 50 : 0)
                    + (n.w() > 350 ? 30 : 0);
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    /** 查找搜索页右上角的「搜索」确认按钮（y < 210, x > 760） */
    int searchSubmit() {
        int best = -1;
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible || !n.enabled || n.y() > 210 || n.x() < 760) continue;
            if (n.matches("搜索(?:[,， ]*按钮)?")) {
                int target = clickable(i, 260, 180);
                if (target >= 0) best = target;
            }
        }
        return best;
    }

    private static boolean usableTitle(String s) {
        return s.length() >= 3 && s.length() <= 180 && norm(s).length() >= 3 && TEXT.matcher(s).find()
            && !s.matches("(?:图片|视频|笔记|图文|图文笔记|作者|用户|头像|关注|点赞|赞|未点赞|收藏|更多|分享|评论|展开|不感兴趣|查看详情|点击查看|按钮|已关注|未关注|播放视频)" + TAIL)
            && !s.matches("(?:\\d+分钟前|\\d+天前|\\d+小时前|\\d+次播放|.*的头像|.*条评论|\\d+[.\\d]*万.*)");
    }

    /** 扫描当前双列流中的所有未读有效卡片 */
    List<Card> visibleCards(Set<String> seen) {
        List<Card> cards = new ArrayList<>();
        for (int i = 0; i < nodes.size(); i++) {
            Node c = nodes.get(i);
            if (!c.visible || !c.enabled || !c.click || c.w() < 290 || c.w() > 585 ||
                c.h() > 780 || c.t < 80 || c.b > 940 || c.x() < 140 || c.x() > 860) continue;
            int scope = i;
            for (int p = c.parent; p >= 0; p = nodes.get(p).parent) {
                Node par = nodes.get(p);
                if (!par.visible || par.w() > 590 || par.h() > 780 || par.w() < c.w()) break;
                scope = p;
            }
            if (c.h() < 110 && (nodes.get(scope).h() < 110 || !usableTitle(c.label()))) continue;
            boolean blockedCard = false;
            int score = 0;
            String bestNorm = "";
            String bestRaw = "";
            StringBuilder combined = new StringBuilder();
            for (int j = scope; j < nodes.size(); j++) {
                if (!inside(j, scope)) break;
                Node child = nodes.get(j);
                if (!child.visible) continue;
                if (PROMO.matcher(child.all()).find() || child.matches("直播|赞助|商品|购物|下载")) {
                    blockedCard = true;
                    break;
                }
                if (child.id.matches(".*(?:avatar|author|nickname|user_name|like_count).*")) continue;
                String s = child.label();
                if (!usableTitle(s)) continue;
                if (combined.length() > 0) combined.append(' ');
                combined.append(s);
                int points = Math.min(48, norm(s).length()) + (child.text.isEmpty() ? 0 : 14)
                    + (child.w() >= 270 ? 12 : 0) + (child.id.contains("title") ? 62 : 0);
                if (points > score) {
                    score = points;
                    bestNorm = norm(s);
                    bestRaw = s;
                }
            }
            if (blockedCard || bestNorm.isEmpty() || (c.h() < 110 && !bestNorm.equals(norm(c.label())))) continue;
            String key = bestNorm.substring(0, Math.min(bestNorm.length(), 32));
            String matchText = combined.length() > 0 ? combined.toString() : bestRaw;
            if (!seen.contains(key)) cards.add(new Card(i, key, matchText));
        }
        cards.sort(Comparator.comparingInt(c -> nodes.get(c.target).t / 32 * 1000 + nodes.get(c.target).l));
        return cards;
    }

    Card nextCard(Set<String> seen) {
        List<Card> cards = visibleCards(seen);
        return cards.isEmpty() ? null : cards.get(0);
    }

    int scroller() {
        int index = -1, largest = 0;
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (n.visible && n.enabled && n.scroll && n.w() > 700 && n.h() > 380 && n.h() > largest) {
                largest = n.h();
                index = i;
            }
        }
        return index;
    }

    private boolean videoRail() {
        boolean save = false, comment = false;
        for (Node n : nodes) if (n.visible && n.x() > 800 && n.y() > 300 && n.y() < 920) {
            save |= n.matches(SAVE + "|" + SAVED);
            comment |= n.matches(COMMENT);
        }
        return save && comment;
    }

    private boolean inActions(Node n, boolean video) {
        return (n.y() > 815 && n.x() > 320) || (video && n.x() > 800 && n.y() > 280);
    }

    boolean detail() {
        if (feed() || searchResultsFeed() || inEditor()) return false;
        boolean video = videoRail(), prompt = false, comment = false, actions = false, header = false;
        for (Node n : nodes) if (n.visible) {
            if (n.matches("转发到|分享到|确认不再关注|确定取消关注|收藏到专辑|分享至|发送给|举报原因|下单|立即购买")) return false;
            if (n.y() > 800 && n.matches(PROMPT)) prompt = true;
            if (n.y() < 210 && n.matches(FOLLOW + "|" + FOLLOWED + "|返回" + TAIL)) header = true;
            if (inActions(n, video)) {
                comment |= n.matches(COMMENT);
                actions |= n.matches(LIKE + "|" + LIKED + "|" + SAVE + "|" + SAVED);
            }
        }
        return (prompt && (actions || header)) || (comment && actions && (header || video));
    }

    /** 检测是否误入了半屏评论区弹窗 */
    boolean commentDrawerOpen() {
        if (inEditor()) return false;
        for (Node n : nodes) {
            if (n.visible && n.y() > 220 && n.y() < 550 && n.matches("(?:共\\s*)?[\\d.万wW+]+\\s*条评论|全部评论")) {
                return prompt() >= 0;
            }
        }
        return false;
    }

    private boolean contentNode(Node n) {
        if (!n.visible || n.editable || n.y() < 90 || n.y() > 910 || n.x() > 875 ||
            n.id.matches(".*(?:avatar|author|nickname|user_name|comment|share|button|repl[y_]|like_count|save_count).*")) return false;
        String s = n.label();
        return s.length() >= 3 && s.length() < 8000 && !s.matches(PROMPT + "|" + LIKE + "|" + LIKED + "|" + SAVE + "|" + SAVED + "|" + FOLLOW + "|" + FOLLOWED + "|" + COMMENT)
            && !s.matches("(?:展开.*|收起.*|作者.*|.*条评论.*|.*的头像|回复.*|查看.*回复|编辑于.*|发布于.*|.*分钟前.*|\\d+天前.*)");
    }

    private static boolean overlap(String original, String current) {
        if (original.length() < 3 || current.length() < 3) return false;
        if (current.contains(original) || original.contains(current)) return true;
        int n = Math.min(8, Math.min(current.length(), original.length()));
        return n >= 4 && (current.contains(original.substring(0, n)) || original.contains(current.substring(0, n)));
    }

    /** 提取当前详情页的笔记标题与正文 */
    Note note(String key) {
        int firstComment = 910;
        for (Node n : nodes) if (n.visible && n.y() > 135 && n.matches("(?:共\\s*)?[\\d.万wW+]+\\s*条评论|抢首评|全部评论|还没有评论.*")) {
            firstComment = Math.min(firstComment, n.t);
        }
        Node title = null;
        for (Node n : nodes) {
            if (!contentNode(n) || n.y() >= firstComment) continue;
            if (overlap(key, norm(n.label())) && (title == null || n.label().length() > title.label().length())) {
                title = n;
            }
        }
        if (title == null) {
            int bestScore = 0;
            for (Node n : nodes) {
                if (!contentNode(n) || n.y() >= firstComment) continue;
                String lbl = n.label();
                if (!usableTitle(lbl)) continue;
                int score = Math.min(60, norm(lbl).length()) + (n.id.matches(DETAIL_TITLE_ID) ? 50 : 0);
                if (score > bestScore) {
                    bestScore = score;
                    title = n;
                }
            }
        }
        if (title == null) return null;
        String anchor = norm(title.label());
        StringBuilder text = new StringBuilder(title.label());
        for (Node n : nodes) {
            if (n == title || !contentNode(n) || n.y() >= firstComment || n.y() < title.y() - 60) continue;
            if ((!n.id.matches(DETAIL_TITLE_ID) && norm(n.label()).length() < 8) || text.indexOf(n.label()) >= 0 || text.length() >= 1300) continue;
            text.append('\n').append(n.label());
        }
        return new Note(anchor.substring(0, Math.min(32, anchor.length())), text.substring(0, Math.min(1500, text.length())));
    }

    boolean sameNote(String anchor) {
        if (anchor == null || anchor.isEmpty()) return true;
        for (Node n : nodes) {
            if (contentNode(n) && overlap(anchor, norm(n.label()))) return true;
        }
        return false;
    }

    private int clickable(int index, int maxWidth, int maxHeight) {
        int depth = 0;
        for (int i = index; i >= 0 && depth++ < 5; i = nodes.get(i).parent) {
            Node n = nodes.get(i);
            if (!n.visible || !n.enabled || n.w() > maxWidth || n.h() > maxHeight) return -1;
            if (n.click) return i;
        }
        return -1;
    }

    // role: 0=like, 1=follow, 2=prompt, 3=send, 4=back, 5=save
    private int unique(String regex, int role) {
        int found = -1;
        boolean video = (role == 0 || role == 5) && videoRail();
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible || !n.enabled || !n.matches(regex)) continue;
            if ((role == 0 || role == 5) && !inActions(n, video)) continue;
            if (role == 1 && (n.y() > 210 || n.x() < 440)) continue;
            if (role == 2 && (n.y() < 800 || n.x() > 620)) continue;
            if (role == 3 && (n.x() < 550 || n.y() < 250)) continue;
            if (role == 4 && (n.y() > 180 || n.x() > 240)) continue;
            int target = clickable(i, role == 2 ? 850 : 360, 180);
            if (target < 0) continue;
            if ((role == 0 || role == 1 || role == 5) && (marked(i)
                    || n.all().matches(".*(?:已赞|已点赞|已收藏|已关注|取消|已喜欢|互相关注|回关|已申请).*"))) {
                return -1;
            }
            if (found >= 0 && target != found) return -1;
            found = target;
        }
        return found;
    }

    boolean confirmedLike() {
        boolean video = videoRail();
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible || !inActions(n, video)) continue;
            if (n.matches(LIKED) || (n.matches(LIKE) && marked(i))) return true;
        }
        return false;
    }

    boolean confirmedSave() {
        boolean video = videoRail();
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible || !inActions(n, video)) continue;
            if (n.matches(SAVED) || (n.matches(SAVE) && marked(i))) return true;
        }
        return false;
    }

    boolean confirmedFollow() {
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible || n.y() > 210 || n.x() < 440) continue;
            if (n.matches(FOLLOWED) || (n.matches(FOLLOW) && marked(i))) return true;
        }
        return false;
    }

    int toggleLike() { return confirmedLike() ? -1 : unique(LIKE, 0); }
    int toggleSave() { return confirmedSave() ? -1 : unique(SAVE, 5); }
    int toggleFollow() { return confirmedFollow() ? -1 : unique(FOLLOW, 1); }
    int prompt() { return unique(PROMPT, 2); }
    int send() { return unique("发送(?:[,， ]*按钮)?", 3); }
    int back() { return unique("返回(?:[,， ]*按钮)?", 4); }

    int editor() {
        int found = -1;
        int bestScore = -1;
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible) continue;
            if (n.matches("回复\\s*[@：:].*|私信|发送给.*|发消息|发送私信|搜索笔记")) return -1;
            boolean isEdit = n.editable || n.cls.endsWith("EditText");
            if (!isEdit || !n.enabled) continue;
            if (n.hint.matches(".*(?:回复|搜索|私信|发消息).*")) return -1;
            // 排除顶部搜索框（y < 210）
            if (n.y() < 210) continue;
            int score = (n.focused ? 100 : 0) + (n.hint.matches(".*(?:说点|评论|友善).*") ? 50 : 0) + (n.y() > 300 ? 20 : 0);
            if (score > bestScore) {
                bestScore = score;
                found = i;
            }
        }
        return found;
    }
}
