package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;
import static cn.satori.mahjong.client.PlayBoard.ints;
import static cn.satori.mahjong.client.PlayBoard.number;
import static cn.satori.mahjong.client.PlayBoard.strings;
import static cn.satori.mahjong.client.PlayBoard.text;

import cn.salasasa.platform.HongqueWire;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;

/** The team settlement uses the server's event ledger and its action-time hand snapshots. */
final class SichuanSettlementLedger {
    private static final long EVENT_NANOS = 2_500_000_000L;
    private static final int BLUE = 0xff2d5da7, RED = 0xffab2e42;
    private static final int NEUTRAL = 0xff27313f, TEXT = 0xfff2eee8, MUTED = 0xffa8c0dc;
    private static final int ROW = 16;
    private final JsonObject summary;
    private final List<JsonObject> players, events;
    private int index, revealed, first;
    private long nextEvent;
    private boolean playing, complete, details;
    boolean hidden;

    SichuanSettlementLedger(JsonObject summary, boolean animate) {
        this.summary = summary;
        players = rows(summary, "players").stream()
                .sorted(Comparator.comparingInt((JsonObject p) -> number(p, "team_id", 0))
                        .thenComparingInt(p -> number(p, "original_seat", 0))).toList();
        events = rows(summary, "events");
        playing = animate && !events.isEmpty();
        complete = !playing;
        index = complete ? events.size() - 1 : 0;
        revealed = complete ? events.size() : 1;
        nextEvent = System.nanoTime() + EVENT_NANOS;
    }

    private static List<JsonObject> rows(JsonObject parent, String key) {
        return HongqueWire.array(parent, key).asList().stream().filter(JsonElement::isJsonObject)
                .map(JsonElement::getAsJsonObject).toList();
    }

    boolean complete() { return complete; }

    boolean tick() {
        if (!playing || hidden || details || System.nanoTime() < nextEvent) return false;
        if (index + 1 < events.size()) select(index + 1);
        else {
            playing = false;
            complete = true;
        }
        return true;
    }

    private void select(int row) {
        index = row;
        revealed = Math.max(revealed, row + 1);
        nextEvent = System.nanoTime() + EVENT_NANOS;
    }

    private int width(int screenWidth) { return Math.min(550, screenWidth - 22); }
    private int top(int height) { return Math.max(26, (height - 250) / 2); }
    private int bottom(int height) { return Math.min(height - 25, top(height) + 250); }
    private int capacity(int height) { return Math.max(1, (bottom(height) - top(height) - 135) / ROW); }

    void populate(SalasasaScreen screen, Runnable confirm, boolean selfReady) {
        int w = width(screen.width), left = (screen.width - w) / 2, bottom = bottom(screen.height);
        int button = Math.min(93, (w - 20) / 4);
        screen.button(tr(hidden ? "salasasa.ui.show_panel" : "salasasa.ui.hide_panel"),
                left + w - button - 6, bottom - 23, button, () -> { hidden = !hidden; screen.refresh(); });
        if (hidden) return;
        screen.button(tr(details ? "salasasa.result.ledger" : "salasasa.result.hand_details"),
                left + 6, bottom - 23, button, () -> { details = !details; screen.refresh(); });
        if (!details && !events.isEmpty()) {
            String caption = playing ? "pause" : complete ? "replay" : "play";
            screen.button(tr("salasasa.result." + caption), left + 10 + button, bottom - 23, button, () -> {
                if (complete) {
                    complete = false;
                    revealed = first = 0;
                    select(0);
                }
                playing = !playing;
                nextEvent = System.nanoTime() + EVENT_NANOS;
                screen.refresh();
            });
        }
        if (confirm != null && complete)
            screen.button(tr(selfReady ? "salasasa.ui.round_ready" : "salasasa.ui.confirm"),
                    left + w - 2 * button - 10, bottom - 23, button, confirm).active = !selfReady;
        if (!details) {
            int cap = capacity(screen.height);
            first = playing ? Math.max(0, index - cap + 1) : Math.clamp(first, 0, Math.max(0, revealed - cap));
            for (int row = 0; row < Math.min(cap, revealed - first); row++) {
                int selected = first + row;
                GuiCompat.setHeight(screen.button(Integer.toString(selected + 1), left + 7, top(screen.height) + 91 + row * ROW, 20,
                        () -> { playing = false; select(selected); screen.refresh(); }), ROW - 1);
            }
        }
    }

    boolean scroll(double direction, int height) {
        if (hidden || details || direction == 0 || revealed <= capacity(height)) return false;
        playing = false;
        first = Math.clamp(first + (direction > 0 ? -1 : 1), 0, revealed - capacity(height));
        return true;
    }

    void render(GuiGraphics g, Font font, int screenWidth, int screenHeight, BitSet ready) {
        if (hidden || players.isEmpty()) return;
        int w = width(screenWidth), left = (screenWidth - w) / 2, top = top(screenHeight);
        int right = left + w, bottom = bottom(screenHeight), x = left + 7, span = w - 14;
        g.fill(left, top, right, bottom, 0xff171d25);
        g.fill(left, top, right, top + 2, 0xff7295ba);
        fitted(g, font, tr("salasasa.result.ledger") + " · " + number(summary, "round", 0)
                + "/" + number(summary, "max_rounds", 0), x, top + 8, span, TEXT);
        var event = index >= 0 ? events.get(index) : null;
        if (details) {
            int y = top + 24;
            for (var p : players) {
                fitted(g, font, text(p, "username") + " · " + finding(text(p, "status")), x, y, span, TEXT);
                hand(g, p, x, y + 10, span);
                y += 39;
            }
            return;
        }
        if (event != null) {
            if (!ints(event, "hand").isEmpty()) hand(g, event, x, top + 22, span);
            else {
                var player = players.stream().filter(p -> seat(p) == seat(event)).findFirst().orElse(cn.satori.mahjong.Java17Compat.first(players));
                hand(g, player, x, top + 22, span);
            }
        }
        int[] partial = new int[4];
        for (int i = 0; i < revealed; i++)
            for (var p : players) {
                int s = seat(p);
                partial[s] += value(events.get(i), "changes", s);
            }
        var totals = ints(summary, "team_totals");
        var deltas = ints(summary, "team_changes");
        for (int team = 0; team < 2; team++) {
            int bx = x + team * (span / 2 + 2), teamDelta = 0;
            for (var p : players) if (number(p, "team_id", 0) == team) teamDelta += partial[seat(p)];
            int total = totals.size() > team && deltas.size() > team
                    ? totals.get(team) - deltas.get(team) + teamDelta : teamDelta;
            g.fill(bx, top + 48, bx + span / 2 - 2, top + 63, team == 0 ? BLUE : RED);
            String key = team == 0 ? "blue" : "red";
            fitted(g, font, tr("salasasa.result." + key) + "  " + signed(teamDelta) + "  ·  " + total,
                    bx + 4, top + 51, span / 2 - 9, TEXT);
        }
        int scoreWidth = Math.max(21, span * 12 / 100);
        int startScores = x + span - players.size() * scoreWidth;
        int description = x + 24 + (startScores - x - 24) / 2;
        g.fill(x, top + 69, x + span, top + 88, NEUTRAL);
        fitted(g, font, tr("salasasa.result.event"), x + 23, top + 74, description - x - 25, MUTED);
        fitted(g, font, tr("salasasa.result.event_details"), description, top + 74, startScores - description, MUTED);
        for (int i = 0; i < players.size(); i++) {
            var p = players.get(i);
            int sx = startScores + i * scoreWidth, s = seat(p);
            g.fill(sx, top + 69, sx + scoreWidth - 1, top + 88, i < 2 ? BLUE : RED);
            if (event != null && seat(event) == s) g.renderOutline(sx, top + 69, scoreWidth - 1, 19, TEXT);
            fitted(g, font, ready.get(s) ? tr("salasasa.ui.round_ready") : text(p, "username"), sx + 3,
                    top + 74, scoreWidth - 5, TEXT);
        }
        for (int row = first; row < Math.min(revealed, first + capacity(screenHeight)); row++) {
            var entry = events.get(row);
            int y = top + 91 + (row - first) * ROW;
            g.fill(x + 22, y, right - 7, y + ROW - 1, row == index ? 0xff476581 : NEUTRAL);
            String name = players.stream().filter(p -> seat(p) == seat(entry)).map(p -> text(p, "username"))
                    .findFirst().orElse("");
            fitted(g, font, name + " · " + eventName(text(entry, "kind")), x + 25, y + 4,
                    description - x - 28, TEXT);
            String detail = text(entry, "detail");
            if (detail.isEmpty()) detail = String.join("、", strings(entry, "fans"));
            fitted(g, font, detail, description, y + 4, startScores - description - 2, MUTED);
            for (int i = 0; i < players.size(); i++)
                score(g, font, value(entry, "changes", seat(players.get(i))), startScores + i * scoreWidth + 3, y + 4);
        }
        if (complete) {
            fitted(g, font, tr("salasasa.result.board_total"), x + 4, bottom - 37, span, TEXT);
            for (int i = 0; i < players.size(); i++)
                score(g, font, value(summary, "changes", seat(players.get(i))), startScores + i * scoreWidth + 3, bottom - 37);
        }
    }

    private static int value(JsonObject row, String key, int seat) {
        var map = HongqueWire.object(row, key);
        return map == null ? 0 : number(map, Integer.toString(seat), 0);
    }

    private static int seat(JsonObject row) { return Math.clamp(number(row, "seat", 0), 0, 3); }
    private static String signed(int value) { return (value > 0 ? "+" : "") + value; }

    private static void score(GuiGraphics g, Font font, int value, int x, int y) {
        g.drawString(font, signed(value), x, y,
                value > 0 ? 0xff89f0a9 : value < 0 ? 0xffffa6af : MUTED, false);
    }

    private static void fitted(GuiGraphics g, Font font, String text, int x, int y, int max, int colour) {
        if (max > 0) g.drawString(font, font.plainSubstrByWidth(text, max), x, y, colour, false);
    }

    private static String eventName(String kind) {
        return tr("salasasa.result.event." + switch (kind) {
            case "zimo", "ron", "chajiao", "refund", "kong", "penalty" -> kind;
            default -> "other";
        });
    }

    private static String finding(String status) {
        return switch (status) {
            case "ting", "no_ting", "hua_zhu", "hua_zhu_active", "hua_zhu_passive",
                    "hua_zhu_no_payee", "no_ting_no_payee" -> tr("salasasa.result.check." + status);
            default -> eventName(status);
        };
    }

    private static void hand(GuiGraphics g, JsonObject row, int x, int y, int span) {
        var hand = new ArrayList<>(ints(row, "hand"));
        int winning = number(row, "win_tile", 0);
        if (winning > 0) hand.remove(Integer.valueOf(winning));
        hand.sort(Comparator.comparingInt(PlayBoard::normal));
        var pieces = new ArrayList<>(hand);
        for (var group : HongqueWire.array(row, "melds")) {
            if (!group.isJsonArray()) continue;
            pieces.add(0);
            var mask = group.getAsJsonArray();
            for (int i = 1; i < mask.size(); i += 2) pieces.add(mask.get(i).getAsInt());
        }
        if (winning > 0) { pieces.add(0); pieces.add(winning); }
        int w = Math.min(16, span / Math.max(1, pieces.size()));
        for (int tile : pieces) {
            if (tile > 0) GuiTile.draw(g, PlayBoard.face(tile), x, y, w, 22);
            x += tile == 0 ? w / 2 : w;
        }
    }
}
