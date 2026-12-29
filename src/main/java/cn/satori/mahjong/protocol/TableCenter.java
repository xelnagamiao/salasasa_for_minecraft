package cn.satori.mahjong.protocol;

import java.util.ArrayList;
import java.util.List;

/** Authorized center-panel presentation, using MahjongBoard3D's 448px reference layout. */
public record TableCenter(
        int viewer,
        String ruleMode,
        String openingPhase,
        int matchRound,
        int roundWind,
        int round,
        int remaining,
        int honba,
        int kyotaku,
        List<Seat> seats,
        List<Integer> displaySeats) {
    public TableCenter(int viewer, String ruleMode, String openingPhase, int matchRound,
            int roundWind, int round, int remaining, int honba, int kyotaku, List<Seat> seats) {
        this(viewer, ruleMode, openingPhase, matchRound, roundWind, round, remaining, honba,
                kyotaku, seats, List.of());
    }

    public int displaySeat(int seat) {
        return displaySeats.size() == seats.size()
                ? displaySeats.get(seat) : TableOrientation.displayedSeat(viewer, seat, seats.size());
    }

    public static final float UNIT = TileGeometry.CENTER_HALF * 2 / 448;
    public static final float INNER_HALF = Math.round(448f / 3.72f) * UNIT;
    public static final float SCORE_RADIUS = INNER_HALF + 34 * UNIT;
    public static final float SCORE_SURFACE_Y = 1.043f;
    // Thin depth spacing for overlapping print layers on the same screen surface.
    public static final float PRINT_LAYER_STEP = .0004f;
    public static final float GLYPH_Y = SCORE_SURFACE_Y + 3 * PRINT_LAYER_STEP;
    public static final float RIICHI_STICK_BASE_Y = SCORE_SURFACE_Y + PRINT_LAYER_STEP;
    public static final float RIICHI_STICK_HALF_MODEL_HEIGHT = .03f;

    public record Seat(
            int score,
            int wind,
            boolean dealer,
            boolean riichi,
            boolean active,
            int voidSuit,
            boolean won) {}

    public record ScoreParts(String high, String low) {
        public boolean split() {
            return !low.isEmpty();
        }
    }

    /** Only Riichi mahjong uses 100-point units whose trailing two digits shrink on the center readout. */
    public static boolean shrinksScoreTrailingTwoDigits(String ruleMode) {
        return "riichi".equals(ruleMode);
    }

    public static ScoreParts splitScore(int value, String ruleMode) {
        String all = Integer.toString(value);
        if (shrinksScoreTrailingTwoDigits(ruleMode) && Math.abs((long) value) >= 100) {
            return new ScoreParts(all.substring(0, all.length() - 2), all.substring(all.length() - 2));
        }
        return new ScoreParts(all, "");
    }

    public int activeSeat() {
        for (int seat = 0; seat < seats.size(); seat++) if (seats.get(seat).active()) return seat;
        return -1;
    }

    public TableCenter withOpeningPhase(String phase) {
        return new TableCenter(
                viewer,
                ruleMode,
                phase,
                matchRound,
                roundWind,
                round,
                remaining,
                honba,
                kyotaku,
                seats,
                displaySeats);
    }

    public TableCenter withActiveSeat(int active) {
        var displayed = new ArrayList<Seat>();
        for (int seat = 0; seat < seats.size(); seat++) {
            var info = seats.get(seat);
            displayed.add(
                    new Seat(
                            info.score(),
                            info.wind(),
                            info.dealer(),
                            info.riichi(),
                            seat == active,
                            info.voidSuit(),
                            info.won()));
        }
        return new TableCenter(
                viewer,
                ruleMode,
                openingPhase,
                matchRound,
                roundWind,
                round,
                remaining,
                honba,
                kyotaku,
                List.copyOf(displayed),
                displaySeats);
    }

    public static TableCenter from(CloudView view) {
        var p = view.publicData();
        int dealer = p.get("oya").getAsInt();
        int active = view.decisionSeat();
        var seats = new ArrayList<Seat>();
        for (int seat = 0; seat < 4; seat++)
            seats.add(
                    new Seat(
                            p.getAsJsonArray("scores").get(seat).getAsInt(),
                            Math.floorMod(seat - dealer, 4),
                            seat == dealer,
                            p.getAsJsonArray("riichi_accepted").get(seat).getAsBoolean(),
                            seat == active && view.status().equals("playing"),
                            view.ruleMode().equals("sichuan")
                                            && !p.getAsJsonObject("sichuan")
                                                    .getAsJsonArray("void_suits")
                                                    .get(seat)
                                                    .isJsonNull()
                                    ? p.getAsJsonObject("sichuan")
                                            .getAsJsonArray("void_suits")
                                            .get(seat)
                                            .getAsInt()
                                    : -1,
                            view.ruleMode().equals("sichuan")
                                    && p.getAsJsonObject("sichuan")
                                            .getAsJsonArray("won")
                                            .get(seat)
                                            .getAsBoolean()));
        return new TableCenter(
                view.viewerSeat,
                view.ruleMode(),
                view.ruleMode().equals("sichuan")
                        ? p.getAsJsonObject("sichuan").get("opening_phase").getAsString()
                        : "",
                view.ruleMode().equals("sichuan")
                        ? p.getAsJsonObject("sichuan").get("round").getAsInt()
                        : 0,
                p.get("bakaze").getAsInt() - 27,
                p.get("kyoku").getAsInt(),
                p.get("tiles_left").getAsInt(),
                p.get("honba").getAsInt(),
                p.get("kyotaku").getAsInt(),
                List.copyOf(seats));
    }
}
