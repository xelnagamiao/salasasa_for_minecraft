package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Standalone Unity-style round settlement / Hu panel with sorted hand, compass 4-seat layout, and hide/show toggle. */
final class RoundResultPanel {
    record SeatScore(int seat, String wind, String name, int total, int delta, boolean winner, boolean tsumoLoss) {}
    private record RevealedKongs(String player, List<Integer> tiles) {}

    private static final long WIN_REVEAL_DELAY_NS = 1_700_000_000L;
    private static final long DRAW_REVEAL_DELAY_NS = 450_000_000L;
    private static final long POPUP_DURATION_NS = 350_000_000L;
    private static final long FAN_STEP_NS = 500_000_000L;
    private static final long FAN_FADE_NS = 140_000_000L;
    private static final long DRAW_CAPTION_NS = 2_000_000_000L;
    private static final long NOTEN_PENALTY_NS = 3_000_000_000L;
    private static final int SEAT_CARD_HEIGHT = 22;
    private static final int FAN_ROW_HEIGHT = 17;
    private static final int FAN_VALUE_HEIGHT = 12;
    private static final int FAN_VERTICAL_PADDING = 6;
    private static final int FANS_PER_PAGE = 12;
    private static final int DORA_SLOTS = 5;
    private static final int KONGS_PER_LINE = 2;
    private static final int KONG_GROUP_GAP = 7;
    private static final int KONG_PLAYER_HEADER = 13;
    private static final int KONG_PLAYER_GAP = 5;

    final String heading;
    final String summary;
    final String channel;
    final int viewer;
    final List<Integer> concealed;
    final List<List<Integer>> melds;
    final int winTile;
    final List<Integer> flowers;
    final List<Integer> dora;
    final List<Integer> uraDora;
    final List<FanValueLookup.FanEntry> fans;
    final List<SeatScore> seats;
    final boolean isWin;
    private Map<Integer, List<Integer>> waits = Map.of();
    private List<RevealedKongs> revealedKongs = List.of();
    private List<Integer> birds = List.of();
    private int birdHits;
    private record FuTotal(String player, int total, List<String> names) {}
    private List<FuTotal> fuTotals = List.of();
    private boolean draw, penalty, staged, finalStep;
    private boolean refund;
    private int focus = -1;
    private long revealDelay;
    private long createdAt = System.nanoTime();
    private boolean widgetsRevealed;
    private boolean winGong;
    private boolean confirmRevealed;
    private int fanPage = -1;
    boolean hidden;

    boolean isReadyToShow() {
        return System.nanoTime() - createdAt >= delay();
    }

    boolean needsWidgetRefresh() {
        if (!widgetsRevealed && isReadyToShow()) {
            widgetsRevealed = true;
            if (winGong) TableCalls.play("ui.win_gong", .75f);
            return true;
        }
        if (widgetsRevealed && !confirmRevealed && revealFinished(System.nanoTime())) {
            confirmRevealed = true;
            return true;
        }
        return false;
    }

    void skipAnimation() {
        winGong = false;
        createdAt = System.nanoTime() - delay() - POPUP_DURATION_NS - drawHold()
                - (fans.size() + 2L) * FAN_STEP_NS;
    }

    void deferForTable(long additionalDelay) {
        createdAt += additionalDelay;
    }

    private long delay() {
        if (revealDelay != 0) return revealDelay;
        if (staged) return DRAW_REVEAL_DELAY_NS;
        return isWin ? WIN_REVEAL_DELAY_NS : DRAW_REVEAL_DELAY_NS;
    }

    boolean allowsAcknowledgement() {
        return !staged || finalStep;
    }

    boolean isStaged() { return staged; }

    boolean isDraw() { return draw; }

    void markLastStep() { finalStep = true; }

    boolean stepComplete() {
        long hold = draw ? drawHold() : 2_500_000_000L + (refund ? 500_000_000L : 0);
        return sincePopup(System.nanoTime()) >= fans.size() * FAN_STEP_NS + hold;
    }

    private long drawHold() { return DRAW_CAPTION_NS + (penalty ? NOTEN_PENALTY_NS : 0); }

    private boolean waitingCaption() {
        return draw && sincePopup(System.nanoTime()) < DRAW_CAPTION_NS;
    }

    RoundResultPanel(String heading, String summary, String channel, int viewer,
                     List<Integer> concealed, List<List<Integer>> melds,
                     int winTile, List<Integer> flowers, List<Integer> dora, List<Integer> uraDora,
                     List<FanValueLookup.FanEntry> fans, List<SeatScore> seats, boolean isWin) {
        this.heading = heading;
        this.summary = summary;
        this.channel = channel;
        this.viewer = viewer;
        this.concealed = concealed;
        this.melds = melds;
        this.winTile = winTile;
        this.flowers = flowers;
        this.dora = dora;
        this.uraDora = uraDora;
        this.fans = fans;
        this.seats = seats;
        this.isWin = isWin;
    }

    static RoundResultPanel fromPacket(PlayBoard board, JsonObject j, boolean sichuan, int[] prevScores) {
        int winner = PlayBoard.number(j, "hepai_player_index", -1);
        String step = PlayBoard.text(j, "liuju_step");
        boolean check = sichuan && step.equals("chajiao");
        boolean staged = sichuan && !step.isEmpty();
        if (check && winner < 0) {
            var findings = cn.salasasa.platform.HongqueWire.object(j, "liuju_status");
            winner = PlayBoard.number(j, "win_player_index", -1);
            if (winner < 0 && findings != null && findings.size() == 1) {
                for (int seat = 0; seat < board.playerCount(); seat++)
                    if (findings.has(Integer.toString(seat))) winner = seat;
            }
        }
        boolean hasWinner = winner >= 0 && winner < 4;
        String huClass = PlayBoard.text(j, "hu_class");
        boolean draw = !staged && List.of("ryuukyoku", "liuju", "jiuzhongjiupai", "four_wind_abort",
                "four_kan_abort", "four_riichi_abort", "three_ron_abort").contains(huClass);
        boolean isZimo = PlayBoard.bool(j, "is_zimo") || huClass.equals("hu_self");
        String heading;
        if (check) {
            heading = tr("salasasa.result.check") + (hasWinner ? " · " + board.seatName(winner) : "");
        } else if (sichuan && step.equals("settle_gang")) {
            heading = tr("salasasa.ui.kong_payments");
        } else if (sichuan && step.equals("cha_refund")) {
            heading = tr("salasasa.result.kong_refund");
        } else if (hasWinner) {
            String winType = isZimo ? tr("salasasa.ui.self_draw") : tr("salasasa.ui.ron");
            heading = board.seatName(winner) + " · " + winType;
        } else if (!huClass.isEmpty()) {
            heading = board.resultTitle(huClass);
        } else {
            heading = tr("salasasa.ui.round_result");
        }
        if (board.resultChannel().equals("GB") && huClass.equals("liuju"))
            heading = tr("salasasa.result.draw");
        if (draw && !PlayBoard.ints(j, "nagashi_mangan_winners").isEmpty()) heading = tr("salasasa.result.nagashi");

        String channel = sichuan ? "sichuan" : board.resultChannel();
        List<FanValueLookup.FanEntry> fans = new ArrayList<>();
        var classicalFu = cn.salasasa.platform.HongqueWire.object(j, "classical_fu_types");
        if (channel.equals("classical") && hasWinner && classicalFu != null)
            for (String label : PlayBoard.strings(classicalFu, Integer.toString(winner)))
                fans.add(FanValueLookup.classicalFu(label));
        for (String f : PlayBoard.strings(j, "hu_fan")) {
            fans.add(FanValueLookup.format(channel, board.handPattern(f)));
        }
        String summary = "";
        if (check) {
            var findings = cn.salasasa.platform.HongqueWire.object(j, "liuju_status");
            String finding = findings == null ? "" : PlayBoard.text(findings, Integer.toString(winner));
            summary = tr("salasasa.result.check." + switch (finding) {
                case "ting", "hua_zhu", "hua_zhu_active", "hua_zhu_passive",
                        "hua_zhu_no_payee", "no_ting_no_payee" -> finding;
                default -> "no_ting";
            });
            if (PlayBoard.bool(j, "liuju_refund")) summary += "  ·  " + tr("salasasa.result.kong_refund");
        } else if (j.has("hongque_base") && hasWinner) {
            summary = tr("salasasa.hongque.score", PlayBoard.number(j, "hongque_base", 0),
                    PlayBoard.number(j, "hongque_fan", 0), PlayBoard.number(j, "hu_score", 0));
        } else if (j.has("han")) {
            summary = tr("salasasa.score.riichi", PlayBoard.number(j, "han", 0), PlayBoard.number(j, "fu", 0));
            if (j.has("hu_score") && PlayBoard.number(j, "hu_score", 0) > 0) {
                summary += "  " + PlayBoard.number(j, "hu_score", 0) + net.minecraft.client.resources.language.I18n.get("salasasa.ui.points_unit");
            }
        } else if (j.has("hu_score") && hasWinner) {
            int score = PlayBoard.number(j, "hu_score", 0);
            summary = switch (channel) {
                case "classical" -> tr("salasasa.regional.fu", score);
                case "hongzhong" -> tr("salasasa.regional.hongzhong_score", score, 1 << Math.clamp(score, 0, 4));
                case "beijing", "shanghai" -> tr("salasasa.regional.base_points", score);
                case "nanchang", "zhongyong" -> tr("salasasa.regional.win_points", score);
                case "wuhan" -> tr("salasasa.regional.wuhan_minimum", score);
                default -> tr("salasasa.score.guobiao", PlayBoard.text(j, "hu_score"));
            };
            if (channel.equals("qingque")) {
                var scoreChanges = j.getAsJsonObject("score_changes");
                if (scoreChanges != null) {
                    int delta = PlayBoard.number(scoreChanges, "" + board.seatOriginalIndex(winner), 0);
                    summary += "  " + tr("salasasa.qingque.score", delta > 0 ? "+" + delta : delta);
                }
            }
        }

        List<Integer> hand = new ArrayList<>();
        var checkHands = cn.salasasa.platform.HongqueWire.object(j, "liuju_hands");
        if (check) {
            if (checkHands != null) hand.addAll(PlayBoard.ints(checkHands, Integer.toString(winner)));
        } else if (j.has("hepai_player_hand")) {
            hand.addAll(PlayBoard.ints(j, "hepai_player_hand"));
        } else if (hasWinner) {
            hand.addAll(board.seatHand(winner));
        }
        int winTile = check ? 0 : PlayBoard.number(j, "win_tile", PlayBoard.number(j, "hepai_tile", 0));
        if (winTile <= 0 && step.equals("settle_hu") && j.has("hepai_player_hand") && !hand.isEmpty())
            winTile = cn.satori.mahjong.Java17Compat.last(hand); // The Python end-of-hand payload puts the winning tile last.
        if (winTile > 0) {
            int idx = hand.lastIndexOf(winTile);
            if (idx >= 0) hand.remove(idx);
        }
        // Sort concealed tiles cleanly in ascending mahjong order
        hand.sort(Comparator.comparingInt(PlayBoard::normal));

        List<List<Integer>> melds = new ArrayList<>();
        if (j.has("hepai_player_combination_mask") && j.get("hepai_player_combination_mask").isJsonArray()) {
            for (JsonElement el : j.getAsJsonArray("hepai_player_combination_mask")) {
                if (!el.isJsonArray()) continue;
                List<Integer> group = new ArrayList<>();
                var arr = el.getAsJsonArray();
                for (int i = 1; i < arr.size(); i += 2) {
                    int flag = arr.get(i - 1).getAsInt();
                    if (flag != 4) group.add(arr.get(i).getAsInt());
                }
                if (!group.isEmpty()) melds.add(group);
            }
        } else if (hasWinner) {
            melds.addAll(board.seatMeldsTiles(winner));
        }

        List<Integer> flowers = j.has("hepai_player_huapai")
                ? PlayBoard.ints(j, "hepai_player_huapai")
                : hasWinner ? board.seatFlowers(winner) : List.of();
        List<Integer> dora = new ArrayList<>();
        if (j.has("dora_indicators")) {
            dora.addAll(PlayBoard.ints(j, "dora_indicators"));
            dora.addAll(PlayBoard.ints(j, "kan_dora_indicators"));
        } else {
            dora.addAll(board.currentDora());
        }
        List<Integer> uraDora = new ArrayList<>();
        if (j.has("ura_dora_indicators")) uraDora.addAll(PlayBoard.ints(j, "ura_dora_indicators"));
        if (j.has("ura_kan_dora_indicators")) uraDora.addAll(PlayBoard.ints(j, "ura_kan_dora_indicators"));
        if (uraDora.isEmpty() && j.has("li_dora_indicators")) uraDora.addAll(PlayBoard.ints(j, "li_dora_indicators"));

        JsonObject changes = j.has("score_changes") && j.get("score_changes").isJsonObject()
                ? j.getAsJsonObject("score_changes")
                : j.has("score_history_changes") && j.get("score_history_changes").isJsonObject()
                        ? j.getAsJsonObject("score_history_changes") : null;
        String winds = tr("salasasa.ui.eswn");
        List<SeatScore> seatScores = new ArrayList<>(4);
        for (int i = 0; i < board.playerCount(); i++) {
            int currentScore = board.seatScore(i);
            int delta = 0;
            if (prevScores != null && i < prevScores.length && currentScore != prevScores[i]) {
                delta = currentScore - prevScores[i];
            } else if (changes != null) {
                // Riichi & Guobiao key score_changes by original_player_index; Sichuan keys by player_index.
                String origKey = Integer.toString(board.seatOriginalIndex(i));
                String seatKey = Integer.toString(i);
                if (!sichuan && changes.has(origKey)) {
                    delta = PlayBoard.number(changes, origKey, 0);
                } else if (changes.has(seatKey)) {
                    delta = PlayBoard.number(changes, seatKey, 0);
                }
            }
            String wind = i < winds.length() ? String.valueOf(winds.charAt(i)) : "";
            seatScores.add(new SeatScore(
                    i,
                    wind,
                    board.seatName(i),
                    currentScore,
                    delta,
                    !check && i == winner,
                    isZimo && delta < 0));
        }

        var panel = new RoundResultPanel(heading, summary, channel, board.viewer, hand, melds, winTile, flowers,
                List.copyOf(dora), List.copyOf(uraDora), fans, seatScores, hasWinner && !check);
        var totals = cn.salasasa.platform.HongqueWire.object(j, "classical_fu");
        if (channel.equals("classical") && totals != null) {
            var rows = new ArrayList<FuTotal>();
            for (var seat : seatScores) {
                String key = Integer.toString(seat.seat());
                var names = classicalFu == null ? List.<String>of() : PlayBoard.strings(classicalFu, key);
                if (totals.has(key)) rows.add(new FuTotal(seat.name(), PlayBoard.number(totals, key, 0), names));
            }
            panel.fuTotals = List.copyOf(rows);
        }
        var hongzhong = cn.salasasa.platform.HongqueWire.object(j, "hongzhong_info");
        if (hongzhong != null) {
            panel.birds = PlayBoard.ints(hongzhong, "bird_tiles");
            panel.birdHits = PlayBoard.number(hongzhong, "bird_hits", 0);
        }
        double score = j.has("hu_score") && !j.get("hu_score").isJsonNull() ? j.get("hu_score").getAsDouble() : 0;
        panel.winGong = panel.isWin && switch (channel) {
            case "hongque" -> score >= 30;
            case "qingque" -> score > 18.5;
            case "GB" -> score - flowers.size() >= 64;
            case "riichi" -> fans.stream().anyMatch(fan -> fan.value().contains("役满"));
            default -> false;
        };
        if (channel.equals("GB") && !huClass.equals("cuohe"))
            panel.revealedKongs = revealedKongs(j, seatScores);
        panel.draw = draw;
        panel.penalty = draw && (PlayBoard.bool(j, "exhaustive_penalty") || seatScores.stream().anyMatch(s -> s.delta != 0));
        panel.staged = staged;
        panel.refund = PlayBoard.bool(j, "liuju_refund");
        panel.finalStep = PlayBoard.bool(j, "liuju_status_final")
                || List.of("round_end_by_ready", "match_end").contains(PlayBoard.text(j, "next_status"));
        panel.focus = staged ? winner : -1;
        panel.waits = waits(j, board.playerCount());
        var tenpai = cn.salasasa.platform.HongqueWire.object(j, "tenpai_hands");
        if (draw && tenpai != null && tenpai.size() > 0)
            panel.revealDelay = 1_500_000_000L;
        return panel;
    }

    private static Map<Integer, List<Integer>> waits(JsonObject packet, int players) {
        var data = cn.salasasa.platform.HongqueWire.object(packet, "tenpai_tiles");
        if (data == null) return Map.of();
        var waits = new LinkedHashMap<Integer, List<Integer>>();
        for (int i = 0; i < players; i++) {
            var tiles = PlayBoard.ints(data, Integer.toString(i)).stream().filter(tile -> tile > 0)
                    .map(PlayBoard::normal).distinct().sorted().toList();
            if (!tiles.isEmpty()) waits.put(i, tiles);
        }
        return Map.copyOf(waits);
    }

    private static List<RevealedKongs> revealedKongs(JsonObject packet, List<SeatScore> seats) {
        var masks = cn.salasasa.platform.HongqueWire.object(packet, "revealed_angang_masks");
        if (masks == null) return List.of();
        var revealed = new ArrayList<RevealedKongs>();
        for (var seat : seats) {
            var tiles = new ArrayList<Integer>();
            for (var group : cn.salasasa.platform.HongqueWire.array(masks, Integer.toString(seat.seat()))) {
                if (!group.isJsonArray() || group.getAsJsonArray().size() != 8) continue;
                var mask = group.getAsJsonArray();
                if (!mask.asList().stream().allMatch(el -> el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()))
                    continue;
                int tile = mask.get(1).getAsInt();
                if (tile > 0 && PlayBoard.face(tile) != 37
                        && mask.get(0).getAsInt() == 2 && mask.get(2).getAsInt() == 2
                        && mask.get(4).getAsInt() == 2 && mask.get(6).getAsInt() == 2
                        && mask.get(3).getAsInt() == tile && mask.get(5).getAsInt() == tile
                        && mask.get(7).getAsInt() == tile) tiles.add(tile);
            }
            if (!tiles.isEmpty()) revealed.add(new RevealedKongs(seat.name(), List.copyOf(tiles)));
        }
        return List.copyOf(revealed);
    }

    int panelWidth(int screenWidth) {
        return Math.min(410, screenWidth - 24);
    }

    int panelHeight() {
        boolean hasTiles = !concealed.isEmpty() || !melds.isEmpty() || winTile > 0;
        return 26
                + (hasTiles ? 30 : 0)
                + settlementDetailsHeight()
                + (!summary.isEmpty() ? 16 : 0)
                + (seats.size() == 3 ? 1 : 2) * seatRowStep() + seatCardHeight()
                + 30;
    }

    private boolean showIndicators() {
        return channel.equals("riichi") && (!dora.isEmpty() || !uraDora.isEmpty());
    }

    private int settlementDetailsHeight() {
        // The section starts 2 px above y and leaves 4 px before the following content.
        int fanHeight = fans.isEmpty() ? 0 : fanBackgroundHeight(Math.min(FANS_PER_PAGE, fans.size())) + 2;
        int sideHeight = !fuTotals.isEmpty() ? 18 + 22 * fuTotals.size()
                : showIndicators() || !birds.isEmpty() ? 47 : kongCheckHeight();
        return Math.max(fanHeight, sideHeight);
    }

    private static int fanBackgroundHeight(int entries) {
        int rows = (entries + 1) / 2;
        return 2 * FAN_VERTICAL_PADDING + (rows - 1) * FAN_ROW_HEIGHT + FAN_VALUE_HEIGHT;
    }

    private int kongCheckHeight() {
        if (revealedKongs.isEmpty()) return 0;
        return 21 + revealedKongs.size() * (KONG_PLAYER_HEADER + KONG_PLAYER_GAP)
                + kongLineCount() * (kongTileHeight() + 2);
    }

    private int kongLineCount() {
        return revealedKongs.stream().mapToInt(row -> Math.ceilDiv(row.tiles().size(), KONGS_PER_LINE)).sum();
    }

    private int kongTileHeight() {
        return Math.clamp(72 / Math.max(1, kongLineCount()), 12, 18);
    }

    private int seatCardHeight() { return SEAT_CARD_HEIGHT + (waits.isEmpty() ? 0 : 14); }

    private int seatRowStep() { return (seatCardHeight() + 5) / 2; }

    void populate(SalasasaScreen screen, Runnable confirmAction, boolean hasReady, boolean selfReady) {
        if (!isReadyToShow()) return;
        widgetsRevealed = true;
        int w = panelWidth(screen.width);
        int h = panelHeight();
        int left = (screen.width - w) / 2;
        int top = Math.max(26, (screen.height - h) / 2 - 4);
        String toggleLabel = tr(hidden ? "salasasa.ui.show_panel" : "salasasa.ui.hide_panel");
        int toggleW = Math.max(56, net.minecraft.client.Minecraft.getInstance().font.width(toggleLabel) + 12);
        int toggleX = hidden ? (screen.width - toggleW) / 2 : (left + w - toggleW - 6);
        int toggleY = hidden ? 28 : (top + 5);
        screen.button(toggleLabel, toggleX, toggleY, toggleW, () -> {
            hidden = !hidden;
            screen.refresh();
        });
        if (hidden) return;
        confirmRevealed = revealFinished(System.nanoTime());
        if (confirmAction != null && confirmRevealed) {
            String btnLabel = selfReady ? tr("salasasa.ui.round_ready")
                    : hasReady && !staged ? tr("salasasa.ui.ready_label") : tr("salasasa.ui.confirm");
            int btnW = Math.max(76, Math.min(108, (w - 30) / 3 - 8));
            screen.button(btnLabel, left + w - btnW - 10, top + h - 26, btnW, confirmAction).active = !selfReady;
        }
    }

    boolean scroll(double motion) {
        if (hidden || !isReadyToShow() || fans.size() <= FANS_PER_PAGE || motion == 0) return false;
        int newestPage = Math.max(0, (visibleFans(System.nanoTime()) - 1) / FANS_PER_PAGE);
        fanPage = Math.clamp((fanPage < 0 ? newestPage : fanPage) + (motion < 0 ? 1 : -1), 0, newestPage);
        return true;
    }

    private int visibleFans(long now) {
        return (int) Math.clamp(sincePopup(now) / FAN_STEP_NS, 0, fans.size());
    }

    private long sincePopup(long now) {
        return now - createdAt - delay() - POPUP_DURATION_NS;
    }

    private boolean revealFinished(long now) {
        return sincePopup(now) >= (draw ? drawHold() : (fans.size() + 1L) * FAN_STEP_NS);
    }

    boolean finishedReveal() {
        return revealFinished(System.nanoTime() - 650_000_000L);
    }

    void render(GuiGraphics g, Font font, int screenWidth, int screenHeight, BitSet readySeats) {
        if (hidden || !isReadyToShow()) return;
        long delay = delay();
        float k = Math.clamp((System.nanoTime() - createdAt - delay) / (float) POPUP_DURATION_NS, 0f, 1f);
        float ease = k * k * (3f - 2f * k);
        float scale = 1.18f - 0.18f * ease;
        int w = panelWidth(screenWidth);
        int h = panelHeight();
        int left = (screenWidth - w) / 2;
        int top = Math.max(26, (screenHeight - h) / 2 - 4);
        int right = left + w;
        int bottom = top + h;
        boolean animating = ease < 0.999f;
        if (animating) {
            float cx = left + w / 2f;
            float cy = top + h / 2f;
            GuiCompat.pushPose(g);
            GuiCompat.translate(g, cx, cy);
            GuiCompat.scale(g, scale, scale);
            GuiCompat.translate(g, -cx, -cy);
        }

        // Card background + warm gold accent bar (classic blue-slate palette)
        g.fill(left - 1, top - 1, right + 1, bottom + 1, 0xff3b5463);
        g.fill(left, top, right, bottom, 0xf2172530);
        g.fill(left, top, right, top + 2, isWin ? 0xffffa63a : 0xff7fb6c4);

        // Header
        String phaseHeading = penalty && !waitingCaption() && !heading.equals(tr("salasasa.result.nagashi"))
                ? tr("salasasa.result.noten_penalty") : heading;
        g.drawString(font, phaseHeading, left + 10, top + 9, isWin ? 0xffffd479 : 0xffe4ede9, false);
        int y = top + 26;

        // Visual tiles row: sorted concealed + gap + melds + gap + winTile
        boolean hasTiles = !concealed.isEmpty() || !melds.isEmpty() || winTile > 0;
        if (hasTiles) {
            int totalTiles = concealed.size()
                    + melds.stream().mapToInt(List::size).sum()
                    + (winTile > 0 ? 1 : 0);
            int gaps = (melds.isEmpty() ? 0 : melds.size() * 5) + (winTile > 0 ? 7 : 0);
            int tileW = Math.min(18, Math.max(10, (w - 20 - gaps) / Math.max(1, totalTiles)));
            int tileH = Math.round(tileW * 1.35f);
            int tx = left + 10;
            for (int t : concealed) {
                GuiTile.draw(g, PlayBoard.face(t), tx, y, tileW, tileH);
                tx += tileW;
            }
            for (List<Integer> group : melds) {
                tx += 5;
                for (int t : group) {
                    GuiTile.draw(g, PlayBoard.face(t), tx, y, tileW, tileH);
                    tx += tileW;
                }
            }
            if (winTile > 0) {
                tx += 7;
                g.fill(tx - 1, y - 1, tx + tileW + 1, y + tileH + 1, 0xffffa63a);
                GuiTile.draw(g, PlayBoard.face(winTile), tx, y, tileW, tileH);
            }
            y += tileH + 6;
        }

        long frameTime = System.nanoTime();
        long sincePopup = sincePopup(frameTime);
        int detailsHeight = settlementDetailsHeight();
        if (detailsHeight > 0)
            renderDetails(g, font, left + 8, right - 8, y, detailsHeight, visibleFans(frameTime), sincePopup);
        y += detailsHeight;

        // Fan / score summary appears right after all fan entries finish revealing
        int centerX = left + w / 2;
        if (!summary.isEmpty()) {
            long sumElapsed = sincePopup - (fans.size() + 1L) * FAN_STEP_NS;
            if (sumElapsed >= 0 || fans.isEmpty()) {
                float sk = fans.isEmpty() ? 1f : Math.clamp(sumElapsed / (float) FAN_FADE_NS, 0f, 1f);
                int sAlpha = Math.clamp(Math.round(sk * 255f), 24, 255);
                g.drawCenteredString(font, Component.literal(summary), centerX, y + 2, (sAlpha << 24) | 0xffc468);
            }
            y += 16;
        }

        // Keep the relative seats, with the local seat directly below the opposite seat.
        int cardW = (w - 32) / 3;
        int cardH = seatCardHeight();
        int topRowY = y;
        int midRowY = seats.size() == 3 ? y : y + seatRowStep();
        int botRowY = midRowY + seatRowStep();

        for (SeatScore s : seats) {
            int rel = cn.satori.mahjong.protocol.TableOrientation.relativeSeat(viewer, s.seat, seats.size());
            int cx;
            int cy;
            if (rel == 2) { // Opposite (top)
                cx = centerX - cardW / 2;
                cy = topRowY;
            } else if (rel == 3) { // Upstream (left)
                cx = left + 10;
                cy = midRowY;
            } else if (rel == 1) { // Downstream (right)
                cx = right - 10 - cardW;
                cy = midRowY;
            } else { // Self (bottom)
                cx = centerX - cardW / 2;
                cy = botRowY;
            }
            boolean ready = readySeats.get(s.seat);
            boolean focused = s.seat == focus;
            int bg = focused ? 0xff562c36 : ready ? 0xff21483e : s.winner ? 0xff29425a : 0xff1e303d;
            g.fill(cx, cy, cx + cardW, cy + cardH, bg);
            g.fill(cx, cy, cx + cardW, cy + 2, focused ? 0xffd87786 : ready ? 0xff63d7a4 : s.winner ? 0xffffa63a : 0xff466273);
            String readyLabel = ready ? tr("salasasa.ui.round_ready") : "";
            int readyWidth = ready ? font.width(readyLabel) + 5 : 0;
            String label = font.plainSubstrByWidth(s.wind + " " + s.name, Math.max(0, cardW - 8 - readyWidth));
            g.drawString(font, label, cx + 4, cy + 3, 0xffe4ede9, false);
            if (ready) g.drawString(font, readyLabel, cx + cardW - readyWidth, cy + 3, 0xff9af0b8, false);
            boolean showDelta = !waitingCaption();
            String totalStr = Integer.toString(showDelta ? s.total : s.total - s.delta);
            g.drawString(font, totalStr, cx + 4, cy + 13, 0xffc6d4d8, false);
            String deltaStr = s.delta > 0 ? "+" + s.delta : Integer.toString(s.delta);
            int deltaColor = s.delta > 0 ? 0xff66e078 : s.delta < 0 ? (s.tsumoLoss ? 0xff55b8ff : 0xffff6b6b) : 0xff9fb0b5;
            if (showDelta)
                g.drawString(font, deltaStr, cx + cardW - font.width(deltaStr) - 4, cy + 13, deltaColor, false);
            var tiles = waits.getOrDefault(s.seat, List.of());
            if (!tiles.isEmpty()) drawWaits(g, font, tiles, cx, cy, cardW);
        }
        if (animating) GuiCompat.popPose(g);
    }

    private void renderDetails(GuiGraphics g, Font font, int left, int right, int y, int height,
                               int shownFans, long sincePopup) {
        int width = right - left;
        boolean indicators = showIndicators();
        int sideWidth = (width * 42) / 100;
        int sideX = right - sideWidth;
        int fanWidth = sideX - left - 6;
        if (!fans.isEmpty()) {
            int columnWidth = (fanWidth - 10) / 2;
            int valueWidth = Math.min(columnWidth / 3, Math.max(19,
                    fans.stream().mapToInt(fan -> font.width(fan.value())).max().orElse(0) + 6));
            int nameWidth = Math.min(columnWidth - valueWidth - 7, Math.max(34,
                    fans.stream().mapToInt(fan -> font.width(fan.name())).max().orElse(0)));
            int valueOffset = nameWidth + 5;
            int newestPage = Math.max(0, (shownFans - 1) / FANS_PER_PAGE);
            int firstFan = (fanPage < 0 ? newestPage : fanPage) * FANS_PER_PAGE;
            int pageEnd = Math.min(fans.size(), firstFan + FANS_PER_PAGE);
            int backgroundTop = y - 2;
            g.fill(left, backgroundTop, left + fanWidth,
                    backgroundTop + fanBackgroundHeight(pageEnd - firstFan), 0x55101b24);
            for (int i = firstFan; i < Math.min(shownFans, pageEnd); i++) {
                float f = Math.clamp((sincePopup - (i + 1L) * FAN_STEP_NS) / (float) FAN_FADE_NS, 0f, 1f);
                float eased = f * f * (3f - 2f * f);
                int alpha = Math.clamp(Math.round(eased * 255), 24, 255);
                var entry = fans.get(i);
                int slot = i - firstFan;
                int x = left + 5 + slot % 2 * columnWidth;
                int valueTop = backgroundTop + FAN_VERTICAL_PADDING + slot / 2 * FAN_ROW_HEIGHT;
                int rowY = valueTop + 2;
                g.drawString(font, fitText(font, entry.name(), nameWidth), x, rowY,
                        (alpha << 24) | 0xf3eee4, false);
                if (!entry.value().isEmpty()) {
                    int valueX = x + valueOffset;
                    g.fill(valueX, valueTop, valueX + valueWidth, valueTop + FAN_VALUE_HEIGHT,
                            ((alpha * 100 / 255) << 24) | 0x3c5365);
                    g.drawCenteredString(font, fitText(font, entry.value(), valueWidth - 4),
                            valueX + valueWidth / 2, rowY, (alpha << 24) | 0xffc468);
                }
            }
        }
        if (indicators || !birds.isEmpty() || !revealedKongs.isEmpty() || !fuTotals.isEmpty()) {
            g.fill(sideX, y - 2, right, y + height - 4, 0xff1e3444);
            if (indicators) {
                int groupWidth = (sideWidth - 13) / 2;
                int x = sideX + 5;
                renderIndicators(g, font, dora, tr("salasasa.ui.dora_prefix"), 0xffb8d4dc, x, y + 4, groupWidth);
                renderIndicators(g, font, uraDora, tr("salasasa.ui.ura_dora_prefix"), 0xffd7b8ff,
                        x + groupWidth + 3, y + 4, groupWidth);
            } else if (!birds.isEmpty()) {
                g.drawString(font, fitText(font, tr("salasasa.regional.birds", birdHits), sideWidth - 10),
                        sideX + 5, y + 4, 0xffeed5a1, false);
                for (int i = 0; i < birds.size(); i++)
                    GuiTile.draw(g, PlayBoard.face(birds.get(i)), sideX + 5 + i * 16, y + 19, 14, 19);
            } else if (!fuTotals.isEmpty()) {
                renderFuTotals(g, font, sideX + 5, right - 5, y + 3, sincePopup);
            } else {
                renderRevealedKongs(g, font, sideX + 5, right - 5, y + 4);
            }
        }
    }

    private void renderFuTotals(GuiGraphics g, Font font, int left, int right, int y, long elapsed) {
        g.drawString(font, tr("salasasa.regional.shuhewei"), left, y, 0xffeed5a1, false);
        int row = y + 13;
        for (int i = 0; i < fuTotals.size(); i++) {
            if (elapsed < (i + 1L) * FAN_STEP_NS) break;
            var entry = fuTotals.get(i);
            String total = tr("salasasa.regional.fu", entry.total());
            int width = font.width(total);
            g.drawString(font, fitText(font, entry.player(), right - left - width - 4), left, row, 0xfff3eee4, false);
            g.drawString(font, total, right - width, row, 0xffffc468, false);
            if (!entry.names().isEmpty())
                g.drawString(font, fitText(font, String.join(" · ", entry.names()), right - left), left, row + 9, 0xffafc5d3, false);
            row += 22;
        }
    }

    private static void renderIndicators(GuiGraphics g, Font font, List<Integer> indicators,
                                         String label, int color, int x, int y, int width) {
        int tileWidth = Math.min(14, (width - DORA_SLOTS + 1) / DORA_SLOTS);
        int groupWidth = DORA_SLOTS * (tileWidth + 1) - 1;
        int start = x + (width - groupWidth) / 2;
        g.drawString(font, fitText(font, label.strip(), width), start, y, color, false);
        for (int i = 0; i < DORA_SLOTS; i++) {
            int face = i < indicators.size() ? PlayBoard.face(indicators.get(i)) : 37;
            GuiTile.draw(g, face, start + i * (tileWidth + 1), y + 15, tileWidth, Math.round(tileWidth * 1.35f));
        }
    }

    private void renderRevealedKongs(GuiGraphics g, Font font, int left, int right, int y) {
        g.drawString(font, tr("salasasa.result.concealed_kong_check"), left, y, 0xffb8d4dc, false);
        int width = right - left;
        int tileHeight = kongTileHeight();
        int tileWidth = Math.min(tileHeight * 3 / 4, (width - KONG_GROUP_GAP - 6) / 8);
        int groupStride = 4 * tileWidth + 3 + KONG_GROUP_GAP;
        int playerY = y + 13;
        for (var row : revealedKongs) {
            g.drawString(font, fitText(font, row.player(), width), left, playerY, 0xfff3eee4, false);
            int firstTileY = playerY + KONG_PLAYER_HEADER;
            for (int i = 0; i < row.tiles().size(); i++) {
                int x = left + (i % KONGS_PER_LINE) * groupStride;
                int tileY = firstTileY + (i / KONGS_PER_LINE) * (tileHeight + 2);
                int face = PlayBoard.face(row.tiles().get(i));
                for (int tile = 0; tile < 4; tile++) {
                    GuiTile.draw(g, tile == 0 || tile == 3 ? 37 : face,
                            x + tile * (tileWidth + 1), tileY, tileWidth, tileHeight);
                }
            }
            playerY = firstTileY + Math.ceilDiv(row.tiles().size(), KONGS_PER_LINE) * (tileHeight + 2)
                    + KONG_PLAYER_GAP;
        }
    }

    private static String fitText(Font font, String text, int width) {
        if (font.width(text) <= width) return text;
        int ellipsis = font.width("…");
        return width < ellipsis ? "" : font.plainSubstrByWidth(text, width - ellipsis) + "…";
    }

    private static void drawWaits(GuiGraphics g, Font font, List<Integer> tiles, int x, int y, int width) {
        String label = tr("salasasa.result.waits");
        boolean showLabel = width - font.width(label) - 11 >= tiles.size() * 6;
        if (showLabel) g.drawString(font, label, x + 4, y + 25, 0xffc6e4d8, false);
        int xTile = x + (showLabel ? 7 + font.width(label) : 4);
        int tileW = Math.min(10, (x + width - 4 - xTile) / tiles.size());
        if (tileW < 4) return;
        for (int tile : tiles) {
            GuiTile.draw(g, PlayBoard.face(tile), xTile, y + 22, tileW - 1, Math.min(13, tileW + 3));
            xTile += tileW;
        }
    }
}
