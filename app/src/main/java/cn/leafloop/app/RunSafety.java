package cn.leafloop.app;

final class RunSafety {
    private RunSafety() {}

    /** A placeholder is not a draft. Never replace text that differs from the previous value. */
    static boolean draftUnchanged(String current, boolean showingHint, String expected) {
        if (current == null || expected == null) return false;
        return showingHint ? expected.isEmpty() : current.equals(expected);
    }

    enum PageStep { CONTINUE, ON_LIST, RETURN_TO_LIST, BACK, WAIT, STOP }

    static PageStep detailDecision(boolean editor, boolean onList, boolean detail,
                                   boolean hasAnchor, boolean sameAnchor) {
        if (editor) return PageStep.STOP;
        if (onList) return PageStep.ON_LIST;
        if (!detail) return PageStep.STOP;
        return hasAnchor && sameAnchor ? PageStep.CONTINUE : PageStep.RETURN_TO_LIST;
    }

    static PageStep returnDecision(boolean editor, boolean onList, boolean detail,
                                   boolean ownedDrawer, int attempts, boolean expired, boolean mayBack) {
        if (editor) return PageStep.STOP;
        if (onList) return PageStep.ON_LIST;
        if (expired) return PageStep.STOP;
        if (mayBack && (detail || ownedDrawer) && attempts < 2) return PageStep.BACK;
        return PageStep.WAIT;
    }
}
