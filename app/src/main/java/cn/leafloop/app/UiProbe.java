package cn.leafloop.app;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure, per-frame accessibility tree inspection. Coordinates use thousandths of
 * the display. A node index is valid for exactly one frame.
 */
class UiProbe {
    private static final Map<String, Pattern> LABELS = new HashMap<>();
    private static final Pattern MARK = Pattern.compile("(?:^|[,， ])(?:已选中|已选择|选中|已点赞|已赞|已收藏|已关注)(?:$|[,， ])");
    private static final Pattern PAGE_FRACTION = Pattern.compile("^\\s*(\\d{1,2})\\s*/\\s*(\\d{1,2})\\s*$");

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

    static final class CarouselInfo {
        final int currentPage;
        final int totalPages;
        final int l, t, r, b;
        CarouselInfo(int currentPage, int totalPages, int l, int t, int r, int b) {
            this.currentPage = currentPage;
            this.totalPages = totalPages;
            this.l = l;
            this.t = t;
            this.r = r;
            this.b = b;
        }
        boolean canSwipeNext() {
            return totalPages >= 2 && currentPage < totalPages;
        }
    }

    private static final Pattern HARD_BLOCK = Pattern.compile(
        "验证码登录|滑动验证|安全验证|完成验证|拼图验证|拖动滑块|验证你的身份|"
        + "手机号登录|登录小红书|同意并登录|一键登录|账号存在风险|登录已失效|请先登录|去登录|请完成下列验证");

    private static final Pattern TEMP_LIMIT = Pattern.compile(
        "操作过于频繁|操作频繁|访问异常|网络异常，请|系统繁忙|已被禁言|今日(?:点赞|关注|评论)已达");

    private static final Pattern PROMO = Pattern.compile(
        "广告|推广|正在直播|直播中|进直播间|领券|去购买|立即购买|立即下载|安装应用|进店|去逛逛|立即抢购");

    private static final Pattern CLEAN = Pattern.compile("[^\\p{L}\\p{N}]");
    private static final Pattern TEXT = Pattern.compile("[\\p{L}]");
    private static final String TAIL = "(?:[,， ·]*+\\d++(?:\\.\\d++)?[万wWkK+]*+|[,， ]*+按钮|[,， ]*+(?:已|未)?选中){0,3}";
    private static final String PROMPT = "(?:说点(?:什么|啥)|写(?:下|个)?评论|发表评论|留下你的评论|友善评论|发条评论|来评论|参与讨论)(?:吧)?[~～.。…！! ]*";
    private static final String LIKE = "(?:未点赞|未赞|点赞|赞|喜欢)" + TAIL;
    private static final String LIKED = "(?:已点赞|已赞|取消点赞|取消赞|取消喜欢|已喜欢)" + TAIL;
    private static final String SAVE = "(?:未收藏|收藏|加入收藏)" + TAIL;
    private static final String SAVED = "(?:已收藏|取消收藏)" + TAIL;
    private static final String FOLLOW = "(?:[+＋]\\s*)?关注(?:作者|TA)?" + TAIL;
    private static final String FOLLOWED = "(?:已关注|互相关注|取消关注|已申请|请求中)" + TAIL;
    private static final String COMMENT = "(?:评论|评论区|查看评论)" + TAIL;
    private static final String DETAIL_TITLE_ID = ".*(?:note_title|note_desc|note_content|note_text|feed_title|feed_desc|detail_title|detail_desc|caption|content).*";

    final List<Node> nodes = new ArrayList<>();
    int window;

    static String norm(String text) { return CLEAN.matcher(text).replaceAll(""); }

    boolean hardBlocked() {
        for (Node n : nodes) {
            if (!n.visible) continue;
            if (HARD_BLOCK.matcher(n.all()).find() || n.matches("登录|注册/登录|身份验证|重新登录|重试登录|申诉")) return true;
        }
        return false;
    }

    boolean tempLimited() {
        for (Node n : nodes) {
            if (!n.visible) continue;
            if (TEMP_LIMIT.matcher(n.all()).find()) return true;
        }
        return false;
    }

    /**
     * 严格检测图文详情页是否确实为【多图笔记】且未滑到最后一张。
     * 必须同时存在轮播容器与分页指示，彻底防止单图正文出现“1/2”被误横滑进作者主页。
     */
    CarouselInfo detectMultiImageCarousel() {
        if (!detail() || isVideoNote()) return null;

        int imgL = -1, imgT = -1, imgR = -1, imgB = -1;
        int bestArea = 0;
        for (Node n : nodes) {
            if (!n.visible || n.t < 90 || n.b > 780) continue;
            boolean isPager = n.cls.contains("ViewPager")
                    || n.id.matches(".*(?:viewpager|image_pager|media_pager|photo_pager|note_image|gallery).*");
            if (isPager && n.w() >= 750 && n.h() >= 220) {
                int area = n.w() * n.h();
                if (area > bestArea) {
                    bestArea = area;
                    imgL = Math.max(40, n.l);
                    imgT = Math.max(120, n.t);
                    imgR = Math.min(960, n.r);
                    imgB = Math.min(740, n.b);
                }
            }
        }
        if (bestArea == 0) return null;

        int curPage = -1;
        int totalPages = -1;

        for (Node n : nodes) {
            if (!n.visible || n.y() < 90 || n.y() > 740) continue;
            String combined = n.label().trim();
            if (combined.isEmpty() || combined.length() > 14) continue;

            Matcher m = PAGE_FRACTION.matcher(combined);
            if (m.find()) {
                try {
                    int c = Integer.parseInt(m.group(1));
                    int t = Integer.parseInt(m.group(2));
                    if (c >= 1 && t >= 2 && t <= 18 && c <= t) {
                        curPage = c;
                        totalPages = t;
                        break;
                    }
                } catch (NumberFormatException ignored) {}
            }
        }

        if (totalPages < 2) {
            for (int i = 0; i < nodes.size(); i++) {
                Node n = nodes.get(i);
                if (!n.visible || n.y() < 260 || n.y() > 780) continue;
                if (n.id.matches(".*(?:indicator|page_dot|dot_container|banner_dot|image_indicator).*")
                        && n.w() >= 30 && n.w() <= 450 && n.h() <= 60) {
                    int dotCount = 0;
                    int selectedIdx = 1;
                    for (int j = i + 1; j < nodes.size(); j++) {
                        if (!inside(j, i)) break;
                        Node child = nodes.get(j);
                        if (child.visible && child.w() <= 45 && child.h() <= 45) {
                            dotCount++;
                            if (child.selected || child.checked) {
                                selectedIdx = dotCount;
                            }
                        }
                    }
                    if (dotCount >= 2 && dotCount <= 18) {
                        curPage = selectedIdx;
                        totalPages = dotCount;
                        break;
                    }
                }
            }
        }

        if (totalPages < 2 || curPage >= totalPages) {
            return null;
        }

        return new CarouselInfo(curPage, totalPages, imgL, imgT, imgR, imgB);
    }

    int dismissPopup() {
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible || !n.enabled) continue;
            if (n.matches("(?:我知道了|知道了|暂不开启|以后再说|残忍拒绝|暂不升级|暂不使用|残忍离开|下次再说|先逛逛|暂不绑定|暂不关联|跳过|关闭弹窗|关闭广告)(?:[,， ]*按钮)?")) {
                int target = clickable(i, 650, 220);
                if (target >= 0) return target;
            }
        }

        boolean hasDialogHint = false;
        for (Node n : nodes) {
            if (!n.visible) continue;
            if (n.matches(".*(?:青少年模式|未成年人模式|立即升级|发现新版本|开启通知|打开推送|领红包|新人福利|开启定位|个性化推荐|通讯录|可能认识的人|发现好友|选择你感兴趣|开启悬浮窗|快捷方式|添加到桌面|专属优惠|限时福利|评价小红书|喜欢小红书吗).*")) {
                hasDialogHint = true;
                break;
            }
        }

        if (hasDialogHint) {
            for (int i = 0; i < nodes.size(); i++) {
                Node n = nodes.get(i);
                if (!n.visible || !n.enabled) continue;
                if (n.matches("(?:取消|关闭|跳过|不了|不用了|忽略|close|Close|×|✕)(?:[,， ]*按钮)?")
                        || (n.id.matches(".*(?:close|cancel|dismiss|skip).*") && n.w() < 220 && n.h() < 220)) {
                    int target = clickable(i, 600, 200);
                    if (target >= 0) return target;
                }
            }
        }

        if (!detail() && !inEditor()) {
            for (int i = 0; i < nodes.size(); i++) {
                Node n = nodes.get(i);
                if (!n.visible || !n.enabled) continue;
                if ((n.id.matches(".*(?:iv_close|btn_close|dialog_close|popup_close|close_btn).*")
                        || n.matches("关闭(?:弹窗|广告|浮窗)?(?:[,， ]*按钮)?"))
                        && n.w() < 180 && n.h() < 180 && n.y() > 120) {
                    int target = clickable(i, 220, 220);
                    if (target >= 0) return target;
                }
            }
        }

        return -1;
    }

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

    boolean feed() {
        if (inEditor() || videoRail()) return false;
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

    boolean onHomeScreen() {
        if (inEditor()) return false;
        for (Node n : nodes) {
            if (n.visible && n.y() > 820 && n.matches("(?:(?:已|未)?选中[,， ]*)?首页" + TAIL)) {
                return true;
            }
        }
        return false;
    }

    int homeNavTab() {
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (n.visible && n.enabled && n.y() > 820 && n.x() < 260
                    && n.matches("(?:(?:已|未)?选中[,， ]*)?首页" + TAIL)) {
                int target = clickable(i, 280, 180);
                if (target >= 0) return target;
            }
        }
        return -1;
    }

    int recommendTab() {
        int discoveryIdx = -1;
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible || !n.enabled || n.y() > 220) continue;
            if (n.matches("(?:(?:已|未)?选中[,， ]*)?推荐" + TAIL)) {
                int target = clickable(i, 280, 140);
                if (target >= 0) return target;
            }
            if (n.matches("(?:(?:已|未)?选中[,， ]*)?发现" + TAIL)) {
                discoveryIdx = clickable(i, 280, 140);
            }
        }
        return discoveryIdx;
    }

    boolean searchResultsFeed() {
        if (inEditor() || videoRail() || feed()) return false;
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

    boolean activeFeed(boolean searchMode) {
        return searchMode ? searchResultsFeed() : feed();
    }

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

    int cardTarget(String key) {
        int target = -1;
        for (Card card : visibleCards(Collections.emptySet())) {
            if (card.key.equals(key)) {
                if (target >= 0) return -1;
                target = card.target;
            }
        }
        return target;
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

    String listSignature() {
        List<Card> cards = visibleCards(Collections.emptySet());
        StringBuilder signature = new StringBuilder();
        for (Card card : cards) {
            Node n = nodes.get(card.target);
            signature.append(card.key).append('@').append(n.l / 20).append(':').append(n.t / 24).append(';');
        }
        return signature.toString();
    }

    int listRegion(boolean searchMode) {
        if (!activeFeed(searchMode) || isVideoNote() || inEditor()) return -1;
        int best = -1, bestMatches = 0, bestArea = 0;
        List<Card> cards = visibleCards(Collections.emptySet());
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible || !n.enabled || n.w() < 680 || n.h() < 330 || n.t > 410 || n.b < 620) continue;
            boolean container = n.scroll || n.cls.matches(".*(?:RecyclerView|ScrollView|ListView)$")
                    || n.id.matches(".*(?:recycler|waterfall|feed_list|result_list).*");
            if (!container) continue;
            int matches = 0;
            for (Card card : cards) if (insideNode(card.target, i)) matches++;
            // Prefer the real result container, not an unrelated full-page scroller.
            if (matches == 0 && (!n.scroll || !cards.isEmpty())) continue;
            int area = n.w() * n.h();
            if (best < 0 || matches > bestMatches || (matches == bestMatches && area > bestArea)) {
                best = i; bestMatches = matches; bestArea = area;
            }
        }
        return best;
    }

    boolean hasTwoListCards(int region) {
        Set<String> keys = new HashSet<>();
        for (Card card : visibleCards(Collections.emptySet())) {
            if (insideNode(card.target, region)) keys.add(card.key);
        }
        return keys.size() >= 2;
    }

    boolean sameListBounds(UiProbe previous, int current, int old) {
        Node a = nodes.get(current), b = previous.nodes.get(old);
        return Math.abs(a.l - b.l) <= 10 && Math.abs(a.t - b.t) <= 10 &&
                Math.abs(a.r - b.r) <= 10 && Math.abs(a.b - b.b) <= 10;
    }

    private boolean insideNode(int index, int container) {
        for (int limit = 0, i = index; i >= 0 && limit < 24; limit++, i = nodes.get(i).parent) {
            if (i == container) return true;
        }
        return false;
    }

    boolean isVideoNote() {
        return videoRail();
    }

    /**
     * 增强版视频全屏页识别：
     * 检测右侧竖排操作栏（赞/藏/评任意命中2项，或存在视频进度条/播放器节点）。
     */
    private boolean videoRail() {
        int rightRailHits = 0;
        boolean hasSeekOrPlayer = false, fullScreenPlayer = false;
        for (Node n : nodes) {
            if (!n.visible) continue;
            if (n.x() > 780 && n.y() > 240 && n.y() < 920) {
                if (n.matches(LIKE + "|" + LIKED + "|" + SAVE + "|" + SAVED + "|" + COMMENT)) {
                    rightRailHits++;
                }
            }
            if (n.w() >= 720 && n.h() >= 550 &&
                    (n.id.matches(".*(?:video_player|player_view|surface_view|texture_view|ijk_player).*")
                    || n.cls.endsWith("SurfaceView") || n.cls.endsWith("TextureView"))) {
                fullScreenPlayer = true;
            }
            if (n.cls.contains("SeekBar")
                    || n.id.matches(".*(?:video_player|player_view|seek_bar|video_progress|surface_view|texture_view|ijk_player).*")
                    || n.matches("(?:暂停|播放|视频进度|快进|倍速)(?:[,， ]*按钮)?")) {
                hasSeekOrPlayer = true;
            }
        }
        return fullScreenPlayer || rightRailHits >= 2 || (hasSeekOrPlayer && rightRailHits >= 1);
    }

    private boolean inActions(Node n, boolean video) {
        if (video) {
            // 视频全屏页赞藏评在右侧竖排 (x > 780, y > 240)
            return n.x() > 780 && n.y() > 240 && n.y() < 950;
        }
        // 图文笔记赞藏评在底部横排 (y > 800, x > 320)
        return n.y() > 800 && n.x() > 320;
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
        return (prompt && (actions || header)) || (comment && actions && (header || video)) || video;
    }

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

    Note noteMatchingCard(String key) {
        if (key == null || key.length() < 3) return null;
        Note match = note(key);
        return match != null && stableMatch(key, match.anchor) ? match : null;
    }

    private static boolean stableMatch(String a, String b) {
        if (a.equals(b)) return a.length() >= 3;
        int k = Math.min(a.length(), b.length());
        return k >= 8 && (a.contains(b) || b.contains(a));
    }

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
        if (anchor == null || anchor.isEmpty()) return false;
        for (Node n : nodes) {
            if (contentNode(n) && stableMatch(anchor, norm(n.label()))) return true;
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

    private int unique(String regex, int role) {
        int found = -1;
        boolean video = videoRail();
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible || !n.enabled || !n.matches(regex)) continue;
            if ((role == 0 || role == 5) && !inActions(n, video)) continue;
            if (role == 1) {
                if (video) {
                    // 视频页关注按钮在右侧头像下方 (x > 780, y 在 220~660 之间)
                    if (n.x() < 780 || n.y() < 220 || n.y() > 660) continue;
                } else {
                    // 图文页关注按钮在顶部导航栏 (y <= 210, x >= 440)
                    if (n.y() > 210 || n.x() < 440) continue;
                }
            }
            if (role == 2 && (n.y() < 800 || n.x() > 680)) continue;
            if (role == 3 && (n.x() < 550 || n.y() < 250)) continue;
            if (role == 4 && (n.y() > 180 || n.x() > 240)) continue;
            int target = clickable(i, role == 2 ? 850 : 360, 180);
            if (target < 0) continue;
            if ((role == 0 || role == 1 || role == 5) && (marked(i)
                    || n.all().matches(".*(?:已赞|已点赞|已收藏|已关注|取消|已喜欢|互相关注|回关|已申请).*"))) {
                return -1;
            }
            if (found < 0) {
                found = target;
            }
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
        boolean video = videoRail();
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.visible) continue;
            if (video) {
                if (n.x() < 780 || n.y() < 220 || n.y() > 660) continue;
            } else {
                if (n.y() > 210 || n.x() < 440) continue;
            }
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
