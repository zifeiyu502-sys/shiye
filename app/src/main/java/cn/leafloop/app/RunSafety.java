package cn.leafloop.app;

final class RunSafety {
    private RunSafety() {}

    /** A placeholder is not a draft. Never replace text that differs from the previous value. */
    static boolean draftUnchanged(String current, boolean showingHint, String expected) {
        if (current == null || expected == null) return false;
        return showingHint ? expected.isEmpty() : current.equals(expected);
    }
}
