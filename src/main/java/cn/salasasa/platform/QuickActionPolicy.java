package cn.salasasa.platform;

import java.util.List;
import java.util.Set;

/** Decisions use only the actions offered to the current player by the rules engine. */
public final class QuickActionPolicy {
    private static final Set<String> WINS = Set.of("hu", "hu_first", "hu_second", "hu_third",
            "hu_self", "hu_flower", "initial_hu");
    private static final Set<String> STOP_DISCARD = Set.of("buzhang", "angang", "jiagang",
            "buhua", "sea_bottom", "nuki");
    private static final Set<String> CALLS = Set.of("chi_left", "chi_mid", "chi_right",
            "peng", "gang", "zhigang", "minggang", "claim");

    private QuickActionPolicy() {}

    public enum Draw { NONE, NORMAL, KONG }

    /** A prompt can veto a draw, but cannot prove one. Ticks may read the same decision repeatedly. */
    public static final class DrawWindow {
        private Draw pending = Draw.NONE;
        private Draw current = Draw.NONE;

        public void reset() {
            pending = current = Draw.NONE;
        }

        public void action(boolean own, String action, int tile) {
            reset();
            if (!own || tile <= 0) return;
            if ("deal_tile".equals(action)) pending = Draw.NORMAL;
            if ("deal_gang_tile".equals(action)) pending = Draw.KONG;
        }

        public void prompt(boolean ownHand, String source) {
            current = Draw.NONE;
            if (ownHand) {
                if (pending == Draw.KONG || "deal_gang_tile".equals(source)) current = Draw.KONG;
                else if (source.isEmpty() || "deal_tile".equals(source)) current = pending;
            }
            pending = Draw.NONE;
        }

        public Draw current() { return current; }
    }

    public static String choose(List<String> offered, boolean handAsk, Draw draw,
                                boolean autoWin, boolean autoFlower, boolean autoCut, boolean legalDraw) {
        return choose(offered, handAsk, draw, autoWin, autoFlower, false, autoCut, legalDraw);
    }

    public static String choose(List<String> offered, boolean handAsk, Draw draw,
                                boolean autoWin, boolean autoFlower, boolean autoPass,
                                boolean autoCut, boolean legalDraw) {
        if (handAsk && draw == Draw.KONG) return "";
        if (autoWin) {
            if (handAsk && offered.contains("initial_hu")) return "initial_hu";
            // Keep a manual win available even when automatic flower replacement is enabled.
            if ((!handAsk || draw != Draw.NORMAL) && (offered.contains("hu_self") || offered.contains("hu_flower")))
                return "";
            for (String action : offered)
                if (WINS.contains(action)) return action;
        }
        if (!handAsk) {
            if (autoPass && offered.contains("pass")
                    && offered.stream().noneMatch(WINS::contains)
                    && offered.stream().anyMatch(CALLS::contains))
                return "pass";
            return "";
        }
        if (autoFlower && offered.contains("buhua")) return "buhua";
        if (autoCut && legalDraw && offered.contains("cut")
                && offered.stream().noneMatch(a -> WINS.contains(a) || STOP_DISCARD.contains(a)))
            return "cut";
        return "";
    }
}
