package cn.leafloop.app;

/** Bounded retries for a single viewport advance. Never carries forward across successful advances. */
final class ScrollRecovery {
    enum Action { FORWARD, DOWN, GESTURE, RESET, STOP }
    private static final Action[] STEPS = {
            Action.FORWARD, Action.DOWN, Action.GESTURE, Action.RESET, Action.FORWARD, Action.GESTURE
    };
    private int next;
    Action take() { return next < STEPS.length ? STEPS[next++] : Action.STOP; }

    static boolean viewportChanged(String before, String after) {
        return after != null && !after.isEmpty() && !after.equals(before);
    }

    static boolean allowGesture(boolean list, boolean blocked, boolean sameWindow, boolean stableCards,
                                boolean boundedRegion, boolean overlayClear) {
        return list && !blocked && sameWindow && stableCards && boundedRegion && overlayClear;
    }
}
