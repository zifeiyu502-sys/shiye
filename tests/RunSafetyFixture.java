package cn.leafloop.app;

public class RunSafetyFixture {
    private static int checks;

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }

    public static void main(String[] args) {
        check(RunSafety.draftUnchanged("", false, ""), "blank editor");
        check(RunSafety.draftUnchanged("说点什么…", true, ""), "placeholder in blank editor");
        check(!RunSafety.draftUnchanged("自己的草稿", false, ""), "existing draft");
        check(RunSafety.draftUnchanged("未提交内容", false, "未提交内容"), "unchanged draft");
        check(!RunSafety.draftUnchanged("我的修改", false, "未提交内容"), "user changed draft");
        check(!RunSafety.draftUnchanged("", false, "未提交内容"), "user erased draft");
        check(!RunSafety.draftUnchanged("说点什么…", true, "未提交内容"), "draft replaced by a hint");
        check(!RunSafety.draftUnchanged(null, false, ""), "missing editor text");
        check(!RunSafety.draftUnchanged("", false, null), "missing expected text");
        System.out.println("PASS - " + checks + " draft-protection checks");
    }
}
