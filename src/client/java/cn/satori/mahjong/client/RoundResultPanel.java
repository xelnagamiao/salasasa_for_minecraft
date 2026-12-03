package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Standalone Unity-style round settlement / Hu panel with sorted hand, compass 4-seat layout, and hide/show toggle. */
final class RoundResultPanel {
    record SeatScore(int seat, String wind, String name, int total, int delta, boolean winner, boolean tsumoLoss) {}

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
    boolean hidden;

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

    static RoundResultPanel fromPacket(PlayBoard board, JsonObject j, boolean sichuan) {
        int winner = PlayBoard.number(j, "hepai_player_index", -1);
        boolean hasWinner = winner >= 0 && winner < 4;
        String huClass = PlayBoard.text(j, "hu_class");
        boolean isZimo = PlayBoard.bool(j, "is_zimo") || huClass.equals("hu_self");
        String heading;
        if (hasWinner) {
            String winType = isZimo ? tr("salasasa.ui.self_draw") : tr("salasasa.ui.ron");
            heading = board.seatName(winner) + " · " + winType;
        } else if (!huClass.isEmpty()) {
            heading = board.resultTitle(huClass);
        } else {
            heading = tr("salasasa.ui.round_result");
        }

        String channel = sichuan ? "sichuan" : board.channel();
        List<FanValueLookup.FanEntry> fans = new ArrayList<>();
        for (String f : PlayBoard.strings(j, "hu_fan")) {
            fans.add(FanValueLookup.format(channel, board.handPattern(f)));
        }
        String summary = "";
        if (j.has("han")) {
            summary = tr("salasasa.score.riichi", PlayBoard.number(j, "han", 0), PlayBoard.number(j, "fu", 0));
            if (j.has("hu_score") && PlayBoard.number(j, "hu_score", 0) > 0) {
                summary += "  " + PlayBoard.number(j, "hu_score", 0) + " pt";
            }
        } else if (j.has("hu_score") && hasWinner) {
            summary = tr("salasasa.score.guobiao", PlayBoard.text(j, "hu_score"));
        }

        List<Integer> hand = new ArrayList<>();
        if (j.has("hepai_player_hand")) {
            hand.addAll(PlayBoard.ints(j, "hepai_player_hand"));
        } else if (hasWinner) {
            hand.addAll(board.seatHand(winner));
        }
        int winTile = PlayBoard.number(j, "win_tile", PlayBoard.number(j, "hepai_tile", 0));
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
        List<Integer> dora = j.has("dora_indicators") ? PlayBoard.ints(j, "dora_indicators") : board.currentDora();
        List<Integer> uraDora = j.has("ura_dora_indicators")
                ? PlayBoard.ints(j, "ura_dora_indicators")
                : PlayBoard.ints(j, "li_dora_indicators");

        JsonObject changes = j.has("score_changes") && j.get("score_changes").isJsonObject()
                ? j.getAsJsonObject("score_changes")
                : j.has("score_history_changes") && j.get("score_history_changes").isJsonObject()
                        ? j.getAsJsonObject("score_history_changes") : null;
        String winds = tr("salasasa.ui.eswn");
        List<SeatScore> seatScores = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) {
            int delta = changes == null ? 0 : PlayBoard.number(changes, Integer.toString(i), 0);
            String wind = i < winds.length() ? String.valueOf(winds.charAt(i)) : "";
            seatScores.add(new SeatScore(
                    i,
                    wind,
                    board.seatName(i),
                    board.seatScore(i),
                    delta,
                    i == winner,
                    isZimo && delta < 0));
        }

        return new RoundResultPanel(heading, summary, channel, board.viewer, hand, melds, winTile, flowers, dora, uraDora, fans, seatScores, hasWinner);
    }

    int panelWidth(int screenWidth) {
        return Math.min(436, screenWidth - 28);
    }

    int panelHeight() {
        boolean hasTiles = !concealed.isEmpty() || !melds.isEmpty() || winTile > 0;
        int fanRows = Math.min(6, (fans.size() + 1) / 2);
        return 28
                + (hasTiles ? 30 : 0)
                + (fanRows > 0 ? fanRows * 14 + 10 : 0)
                + 84  // 3-row compass cross for 4 players + centered fan summary
                + 28;
    }

    void populate(SalasasaScreen screen, Runnable confirmAction, boolean hasReady) {
        int w = panelWidth(screen.width);
        int h = panelHeight();
        int left = (screen.width - w) / 2;
        int top = Math.max(28, (screen.height - h) / 2 - 4);
        String toggleLabel = tr(hidden ? "salasasa.ui.show_panel" : "salasasa.ui.hide_panel");
        int toggleW = Math.max(56, screen.getFont().width(toggleLabel) + 12);
        int toggleX = hidden ? (screen.width - toggleW) / 2 : (left + w - toggleW - 6);
        int toggleY = hidden ? 28 : (top + 5);
        screen.button(toggleLabel, toggleX, toggleY, toggleW, () -> {
            hidden = !hidden;
            screen.refresh();
        });
        if (hidden) return;
        if (confirmAction != null) {
            String btnLabel = hasReady ? tr("salasasa.ui.ready_label") : tr("salasasa.ui.confirm");
            int btnW = Math.min(120, w - 20);
            screen.button(btnLabel, left + (w - btnW) / 2, top + h - 23, btnW, confirmAction);
        }
    }

    void render(GuiGraphics g, Font font, int screenWidth, int screenHeight) {
        if (hidden) return;
        int w = panelWidth(screenWidth);
        int h = panelHeight();
        int left = (screenWidth - w) / 2;
        int top = Math.max(28, (screenHeight - h) / 2 - 4);
        int right = left + w;
        int bottom = top + h;

        // Card background + warm gold accent bar (classic blue-slate palette)
        g.fill(left - 1, top - 1, right + 1, bottom + 1, 0xff3b5463);
        g.fill(left, top, right, bottom, 0xf2172530);
        g.fill(left, top, right, top + 2, isWin ? 0xffffa63a : 0xff7fb6c4);

        // Header
        g.drawString(font, heading, left + 10, top + 9, isWin ? 0xffffd479 : 0xffe4ede9, false);
        int y = top + 27;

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

        // 2-column fan list: {name}*# on left, X番 on right
        if (!fans.isEmpty()) {
            int fanRows = Math.min(6, (fans.size() + 1) / 2);
            int colW = (w - 28) / 2;
            g.fill(left + 8, y - 2, right - 8, y + fanRows * 14 + 3, 0x55101b24);
            for (int i = 0; i < Math.min(fans.size(), 12); i++) {
                int col = i % 2;
                int row = i / 2;
                int fx = left + 12 + col * (colW + 8);
                int fy = y + row * 14 + 2;
                var entry = fans.get(i);
                int valW = entry.value().isEmpty() ? 0 : font.width(entry.value());
                String name = font.plainSubstrByWidth(entry.name(), Math.max(16, colW - valW - 6));
                g.drawString(font, name, fx, fy, 0xfff3eee4, false);
                if (!entry.value().isEmpty()) {
                    g.drawString(font, entry.value(), fx + colW - valW, fy, 0xffffc468, false);
                }
            }
            y += fanRows * 14 + 8;
        }

        // Unity-style 4-player compass layout (Top / Left / Right / Bottom relative to viewer) + centered total summary
        int cardW = Math.min(132, (w - 36) / 3);
        int cardH = 26;
        int centerX = left + w / 2;
        int topRowY = y;
        int midRowY = y + cardH + 2;
        int botRowY = y + (cardH + 2) * 2;

        if (!summary.isEmpty()) {
            g.drawCenteredString(font, Component.literal(summary), centerX, midRowY + 9, 0xffffc468);
        }

        for (SeatScore s : seats) {
            int rel = Math.floorMod(s.seat - viewer, 4);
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
            int bg = s.winner ? 0xff29425a : 0xff1e303d;
            g.fill(cx, cy, cx + cardW, cy + cardH, bg);
            g.fill(cx, cy, cx + cardW, cy + 2, s.winner ? 0xffffa63a : 0xff466273);
            String label = font.plainSubstrByWidth(s.wind + " " + s.name, cardW - 6);
            g.drawString(font, label, cx + 4, cy + 4, 0xffe4ede9, false);
            String totalStr = Integer.toString(s.total);
            g.drawString(font, totalStr, cx + 4, cy + 15, 0xffc6d4d8, false);
            String deltaStr = s.delta > 0 ? "+" + s.delta : Integer.toString(s.delta);
            int deltaColor = s.delta > 0 ? 0xff66e078 : s.delta < 0 ? (s.tsumoLoss ? 0xff55b8ff : 0xffff6b6b) : 0xff9fb0b5;
            g.drawString(font, deltaStr, cx + cardW - font.width(deltaStr) - 4, cy + 15, deltaColor, false);
        }
    }
}
