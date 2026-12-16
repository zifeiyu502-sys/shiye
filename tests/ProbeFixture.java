package cn.leafloop.app;

import java.util.*;
import static cn.leafloop.app.UiProbe.*;

public class ProbeFixture {
    static int checks;
    static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        checks++;
    }
    static Node node(UiProbe p, int parent, int x, int y, int w, int h, String label, boolean clickable) {
        Node n = new Node();
        n.parent = parent; n.l = x; n.t = y; n.r = x + w; n.b = y + h;
        n.text = label;
        n.visible = n.enabled = true; n.click = clickable;
        p.nodes.add(n);
        return n;
    }
    static UiProbe base() {
        UiProbe p = new UiProbe();
        node(p, -1, 0, 0, 1000, 1000, "", false);
        return p;
    }
    public static void main(String[] args) {
        UiProbe home = base();
        node(home, 0, 0, 904, 155, 66, "首页", true);
        node(home, 0, 400, 58, 100, 37, "发现", true);
        node(home, 0, 12, 104, 126, 40, "推荐", true);
        Node other = node(home, 0, 248, 58, 100, 37, "关注", true);
        node(home, 0, 0, 162, 1000, 725, "", false).scroll = true;
        node(home, 5, 14, 169, 464, 365, "", true);
        node(home, 6, 18, 440, 432, 43, "桂花米酒怎么泡更香", false).id = "note_title";
        node(home, 6, 18, 485, 345, 39, "一个会做饭的女孩", false).id = "nickname";
        node(home, 5, 524, 169, 460, 365, "", true);
        node(home, 9, 529, 440, 424, 43, "超级美味的西红柿", false);
        Node ad = node(home, 9, 541, 477, 104, 24, "广告", false);
        check(home.feed() && !home.detail(), "feed detected");
        check(home.scroller() == 5, "scroll container");
        Set<String> seen = new HashSet<>();
        List<Card> initial = home.visibleCards(seen);
        check(initial.size() == 1, "first non-advert card only");
        Card card = initial.get(0);
        check(card.target == 6 && card.key.equals("桂花米酒怎么泡更香"), "first title");
        seen.add(card.key);
        check(home.visibleCards(seen).isEmpty(), "skip seen and advert");
        ad.visible = false;
        List<Card> remaining = home.visibleCards(seen);
        check(remaining.size() == 1 && remaining.get(0).target == 9, "choose second card");
        other.selected = true;
        check(!home.feed(), "reject following tab");
        other.selected = false;

        UiProbe p = base();
        node(p, 0, 30, 43, 88, 64, "返回", true);
        Node follow = node(p, 0, 625, 47, 127, 59, "+ 关注", true);
        node(p, 0, 30, 648, 797, 58, "桂花米酒怎么泡更香？", false);
        node(p, 0, 38, 729, 850, 68, "这次放了好多桂花。", false).id = "detail_desc";
        node(p, 0, 30, 805, 367, 31, "共 19 条评论", false);
        node(p, 0, 30, 916, 384, 54, "说点什么...", true);
        Node heart = node(p, 0, 445, 915, 168, 60, "", true);
        Node like = node(p, 7, 448, 918, 142, 51, "72", false);
        like.desc = "点赞,72";
        Node star = node(p, 0, 626, 923, 151, 67, "收藏", true);
        node(p, 0, 801, 913, 173, 67, "评论", true);
        check(p.detail() && !p.feed(), "detail detected");
        Note n = p.note(card.key);
        check(n != null && n.content.equals("桂花米酒怎么泡更香？\n这次放了好多桂花。"), "title + body");
        check(p.toggleLike() == 7 && p.toggleSave() == 9 && p.toggleFollow() == 2 && p.prompt() == 6, "actions found");
        heart.selected = true;
        check(p.confirmedLike() && p.toggleLike() == -1, "like confirmed");
        star.selected = true;
        check(p.confirmedSave() && p.toggleSave() == -1, "save confirmed");
        follow.text = "已关注";
        check(p.confirmedFollow() && p.toggleFollow() == -1, "follow confirmed");
        System.out.println("PASS - " + checks + " synthetic screen checks");
    }
}
