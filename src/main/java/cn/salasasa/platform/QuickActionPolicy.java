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

    public static String choose(List<String> offered, boolean handAsk, boolean kongDraw,
                                boolean autoWin, boolean autoFlower, boolean autoCut, boolean legalDraw) {
        return choose(offered, handAsk, kongDraw, autoWin, autoFlower, false, autoCut, legalDraw);
    }

    public static String choose(List<String> offered, boolean handAsk, boolean kongDraw,
                                boolean autoWin, boolean autoFlower, boolean autoPass,
                                boolean autoCut, boolean legalDraw) {
        if (handAsk && kongDraw) return "";
        if (autoWin)
            for (String action : offered)
                if (WINS.contains(action)) return action;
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
