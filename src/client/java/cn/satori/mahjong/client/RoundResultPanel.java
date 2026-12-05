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
import java.util.List;

/** Standalone Unity-style round settlement / Hu panel with sorted hand, compass 4-seat layout, and hide/show toggle. */
final class RoundResultPanel {
    record SeatScore(int seat, String wind, String name, int total, int delta, boolean winner, boolean tsumoLoss) {}

    private static final long WIN_REVEAL_DELAY_NS = 1_700_000_000L;
    private static final long DRAW_REVEAL_DELAY_NS = 450_000_000L;
    private static final long POPUP_DURATION_NS = 350_000_000L;
    private static final long FAN_STEP_NS = 500_000_000L;
    private static final long FAN_FADE_NS = 140_000_000L;
    private static final int SEAT_CARD_HEIGHT = 22;
    private static final int SEAT_ROW_STEP = SEAT_CARD_HEIGHT + 3;
    private static final int SEAT_BLOCK_HEIGHT = SEAT_ROW_STEP + SEAT_CARD_HEIGHT;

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
    private long createdAt = System.nanoTime();
    private boolean widgetsRevealed;
    private boolean confirmRevealed;
    private int fanPage = -1;
    boolean hidden;

    boolean isReadyToShow() {
        long delay = isWin ? WIN_REVEAL_DELAY_NS : DRAW_REVEAL_DELAY_NS;
        return System.nanoTime() - createdAt >= delay;
    }

    boolean needsWidgetRefresh() {
        if (!widgetsRevealed && isReadyToShow()) {
            widgetsRevealed = true;
            return true;
        }
        if (widgetsRevealed && !confirmRevealed && revealFinished(System.nanoTime())) {
            confirmRevealed = true;
            return true;
        }
        return false;
    }

    void skipAnimation() {
        createdAt = System.nanoTime() - WIN_REVEAL_DELAY_NS - POPUP_DURATION_NS
                - (fans.size() + 2L) * FAN_STEP_NS;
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

        String channel = sichuan ? "sichuan" : board.resultChannel();
        List<FanValueLookup.FanEntry> fans = new ArrayList<>();
        for (String f : PlayBoard.strings(j, "hu_fan")) {
            fans.add(FanValueLookup.format(channel, board.handPattern(f)));
        }
        String summary = "";
        if (j.has("hongque_base") && hasWinner) {
            summary = tr("salasasa.hongque.score", PlayBoard.number(j, "hongque_base", 0),
                    PlayBoard.number(j, "hongque_fan", 0), PlayBoard.number(j, "hu_score", 0));
        } else if (j.has("han")) {
            summary = tr("salasasa.score.riichi", PlayBoard.number(j, "han", 0), PlayBoard.number(j, "fu", 0));
            if (j.has("hu_score") && PlayBoard.number(j, "hu_score", 0) > 0) {
                summary += "  " + PlayBoard.number(j, "hu_score", 0) + " 点";
            }
        } else if (j.has("hu_score") && hasWinner) {
            summary = tr("salasasa.score.guobiao", PlayBoard.text(j, "hu_score"));
            if (channel.equals("qingque")) {
                var scoreChanges = j.getAsJsonObject("score_changes");
                if (scoreChanges != null) {
                    int delta = PlayBoard.number(scoreChanges, "" + board.seatOriginalIndex(winner), 0);
                    summary += "  " + tr("salasasa.qingque.score", delta > 0 ? "+" + delta : delta);
                }
            }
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
                    i == winner,
                    isZimo && delta < 0));
        }

        return new RoundResultPanel(heading, summary, channel, board.viewer, hand, melds, winTile, flowers,
                List.copyOf(dora), List.copyOf(uraDora), fans, seatScores, hasWinner);
    }

    int panelWidth(int screenWidth) {
        return Math.min(410, screenWidth - 24);
    }

    int panelHeight() {
        boolean hasTiles = !concealed.isEmpty() || !melds.isEmpty() || winTile > 0;
        boolean hasDora = !dora.isEmpty() || !uraDora.isEmpty();
        int fanRows = Math.min(6, (fans.size() + 1) / 2);
        return 26
                + (hasTiles ? 30 : 0)
                + (hasDora ? 24 : 0)
                + (fanRows > 0 ? fanRows * 14 + 8 : 0)
                + (!summary.isEmpty() ? 16 : 0)
                + SEAT_BLOCK_HEIGHT
                + 8;
    }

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
        if (confirmAction != null) {
            String btnLabel = selfReady ? tr("salasasa.ui.round_ready")
                    : hasReady ? tr("salasasa.ui.ready_label") : tr("salasasa.ui.confirm");
            int btnW = Math.max(76, Math.min(108, (w - 30) / 3 - 8));
            confirmRevealed = revealFinished(System.nanoTime());
            screen.button(btnLabel, left + w - btnW - 10, top + h - 26, btnW, confirmAction).active = !selfReady && confirmRevealed;
        }
    }

    boolean scroll(double motion) {
        if (hidden || !isReadyToShow() || fans.size() <= 12 || motion == 0) return false;
        int newestPage = Math.max(0, (visibleFans(System.nanoTime()) - 1) / 12);
        fanPage = Math.clamp((fanPage < 0 ? newestPage : fanPage) + (motion < 0 ? 1 : -1), 0, newestPage);
        return true;
    }

    private int visibleFans(long now) {
        return (int) Math.clamp(sincePopup(now) / FAN_STEP_NS, 0, fans.size());
    }

    private long sincePopup(long now) {
        return now - createdAt - (isWin ? WIN_REVEAL_DELAY_NS : DRAW_REVEAL_DELAY_NS) - POPUP_DURATION_NS;
    }

    private boolean revealFinished(long now) {
        return sincePopup(now) >= (fans.size() + 1L) * FAN_STEP_NS;
    }

    boolean finishedReveal() {
        return revealFinished(System.nanoTime() - 650_000_000L);
    }

    void render(GuiGraphics g, Font font, int screenWidth, int screenHeight, BitSet readySeats) {
        if (hidden || !isReadyToShow()) return;
        long delay = isWin ? WIN_REVEAL_DELAY_NS : DRAW_REVEAL_DELAY_NS;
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
            g.pose().pushPose();
            g.pose().translate(cx, cy, 0f);
            g.pose().scale(scale, scale, 1f);
            g.pose().translate(-cx, -cy, 0f);
            com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1f, 1f, 1f, ease);
        }

        // Card background + warm gold accent bar (classic blue-slate palette)
        g.fill(left - 1, top - 1, right + 1, bottom + 1, 0xff3b5463);
        g.fill(left, top, right, bottom, 0xf2172530);
        g.fill(left, top, right, top + 2, isWin ? 0xffffa63a : 0xff7fb6c4);

        // Header
        g.drawString(font, heading, left + 10, top + 9, isWin ? 0xffffd479 : 0xffe4ede9, false);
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

        // Dora & Ura-Dora indicator visual tiles (Riichi)
        if (!dora.isEmpty() || !uraDora.isEmpty()) {
            int dx = left + 10;
            int dw = 14;
            int dh = 19;
            if (!dora.isEmpty()) {
                String lbl = "宝牌指示 ";
                g.drawString(font, lbl, dx, y + 5, 0xffb8d4dc, false);
                dx += font.width(lbl);
                for (int t : dora) {
                    GuiTile.draw(g, PlayBoard.face(t), dx, y, dw, dh);
                    dx += dw + 1;
                }
                dx += 12;
            }
            if (!uraDora.isEmpty()) {
                String lbl = "里宝牌指示 ";
                g.drawString(font, lbl, dx, y + 5, 0xffd7b8ff, false);
                dx += font.width(lbl);
                for (int t : uraDora) {
                    GuiTile.draw(g, PlayBoard.face(t), dx, y, dw, dh);
                    dx += dw + 1;
                }
            }
            y += dh + 5;
        }

        // 2-column fan list: staggered one-by-one reveal matching Unity settlement animation
        long frameTime = System.nanoTime();
        long sincePopup = sincePopup(frameTime);
        int shownFans = visibleFans(frameTime);
        int firstFan = (fanPage < 0 ? Math.max(0, (shownFans - 1) / 12) : fanPage) * 12;
        if (!fans.isEmpty()) {
            int fanRows = Math.min(6, (fans.size() + 1) / 2);
            int colW = (w - 28) / 2;
            g.fill(left + 8, y - 2, right - 8, y + fanRows * 14 + 3, 0x55101b24);
            for (int i = firstFan; i < Math.min(shownFans, firstFan + 12); i++) {
                long fanElapsed = sincePopup - (i + 1L) * FAN_STEP_NS;
                if (fanElapsed < 0) continue;
                float fk = Math.clamp(fanElapsed / (float) FAN_FADE_NS, 0f, 1f);
                float fease = fk * fk * (3f - 2f * fk);
                int alpha = Math.clamp(Math.round(fease * 255f), 24, 255);
                int slideX = Math.round((1f - fease) * 8f);
                int col = (i - firstFan) % 2;
                int row = (i - firstFan) / 2;
                int fx = left + 12 + col * (colW + 8) + slideX;
                int fy = y + row * 14 + 2;
                var entry = fans.get(i);
                int valW = entry.value().isEmpty() ? 0 : font.width(entry.value());
                String name = font.plainSubstrByWidth(entry.name(), Math.max(16, colW - valW - 6));
                g.drawString(font, name, fx, fy, (alpha << 24) | 0xf3eee4, false);
                if (!entry.value().isEmpty()) {
                    g.drawString(font, entry.value(), fx + colW - valW, fy, (alpha << 24) | 0xffc468, false);
                }
            }
            y += fanRows * 14 + 7;
        }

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
        int cardH = SEAT_CARD_HEIGHT;
        int topRowY = y;
        int midRowY = y + 2;
        int botRowY = y + SEAT_ROW_STEP;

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
            int bg = ready ? 0xff21483e : s.winner ? 0xff29425a : 0xff1e303d;
            g.fill(cx, cy, cx + cardW, cy + cardH, bg);
            g.fill(cx, cy, cx + cardW, cy + 2, ready ? 0xff63d7a4 : s.winner ? 0xffffa63a : 0xff466273);
            String readyLabel = ready ? tr("salasasa.ui.round_ready") : "";
            int readyWidth = ready ? font.width(readyLabel) + 5 : 0;
            String label = font.plainSubstrByWidth(s.wind + " " + s.name, Math.max(0, cardW - 8 - readyWidth));
            g.drawString(font, label, cx + 4, cy + 3, 0xffe4ede9, false);
            if (ready) g.drawString(font, readyLabel, cx + cardW - readyWidth, cy + 3, 0xff9af0b8, false);
            String totalStr = Integer.toString(s.total);
            g.drawString(font, totalStr, cx + 4, cy + 13, 0xffc6d4d8, false);
            String deltaStr = s.delta > 0 ? "+" + s.delta : Integer.toString(s.delta);
            int deltaColor = s.delta > 0 ? 0xff66e078 : s.delta < 0 ? (s.tsumoLoss ? 0xff55b8ff : 0xffff6b6b) : 0xff9fb0b5;
            g.drawString(font, deltaStr, cx + cardW - font.width(deltaStr) - 4, cy + 13, deltaColor, false);
        }
        if (animating) {
            com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            g.pose().popPose();
        }
    }
}
