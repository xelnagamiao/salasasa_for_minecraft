package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;
import static cn.satori.mahjong.client.SalasasaClientCapture.*;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;

/** Exercises final packets, Minecraft font metrics, native click dispatch, and scoreboard text. */
final class FinalStandingsCapture {
    private static final int[] SEATS = {2, 0, 3, 1};
    private static final int[] SCORES = {60, 21, -36, -45};

    static void run(ClientGameTestContext ctx) {
        var c = SalasasaClient.INSTANCE;
        ctx.runOnClient(mc -> {
            mc.getWindow().setWindowed(854, 480);
            mc.options.guiScale().set(2);
            mc.resizeDisplay();
        });
        ctx.waitFor(mc -> mc.screen != null && mc.screen.width == 427 && mc.screen.height == 240);
        for (int rows : new int[]{2, 3, 0}) {
            var names = ctx.computeOnClient(mc -> namesFor(mc, rows));
            var ranks = ranks(names);
            ctx.runOnClient(mc -> {
                var start = CurrentWaitCapture.packet("guobiao",
                        new int[]{11,12,13,14,15,16,17,18,19,21,22,23,24}, 0, false, false);
                var seats = start.getAsJsonObject("game_info").getAsJsonArray("players_info");
                var packet = new JsonObject();
                var end = new JsonObject();
                var data = new JsonObject();
                packet.addProperty("type", "gamestate/guobiao/game_end");
                packet.add("game_end_info", end);
                end.add("player_final_data", data);
                for (int i = 3; i >= 0; i--) {
                    int seat = SEATS[i];
                    var player = seats.get(seat).getAsJsonObject();
                    player.addProperty("username", names.get(i));
                    var finalRow = new JsonObject();
                    finalRow.addProperty("rank", i + 1);
                    finalRow.addProperty("original_player_index", seat);
                    finalRow.addProperty("username", names.get(i));
                    finalRow.addProperty("user_id", 301 + seat);
                    finalRow.addProperty("score", SCORES[i]);
                    data.add(String.valueOf(seat), finalRow);
                }
                c.onGame(start);
                c.onGame(packet);
                if (!c.board.finished() || !c.board.finalRanks().equals(ranks))
                    throw new AssertionError("Settlement lost original rank, name or score: " + c.board.finalRanks());
                var hud = FinalStandingsHud.layout(mc.font, c.board.finalRanks(), mc.screen.width, mc.screen.height);
                assertLayout(mc, hud, rows, ranks);
            });
            String scenario = rows == 0 ? "overlong" : rows + "-lines";
            ctx.waitTicks(3);
            ctx.takeScreenshot("clip-final-standings-" + scenario);
            ctx.runOnClient(mc -> {
                click(mc, tr("salasasa.ui.scoreboard"));
                if (!(mc.screen instanceof TableToolsScreen screen)
                        || !screen.getTitle().getString().equals(tr("salasasa.ui.scoreboard")))
                    throw new AssertionError("Scoreboard did not open from the terminal table");
                var expected = new ArrayList<String>();
                int width = Math.min(364, screen.width - 28) - 6;
                for (String rank : ranks) expected.addAll(FinalStandingsHud.wrap(mc.font, rank, width));
                var shown = labels(screen);
                if (shown.size() < expected.size() || !shown.subList(0, expected.size()).equals(expected))
                    throw new AssertionError("Scoreboard did not retain all four ordered ranks: " + shown);
                if (!String.join("", expected).equals(String.join("", ranks)))
                    throw new AssertionError("Scoreboard wrapped away a character");
            });
            ctx.waitTicks(3);
            ctx.takeScreenshot("clip-final-standings-" + scenario + "-scoreboard");
            ctx.runOnClient(mc -> mc.screen.onClose());
            waitPage(ctx, SalasasaClient.Page.GAME);
        }
    }

    private static List<String> namesFor(Minecraft mc, int rows) {
        if (rows == 0) return List.of("东家" + "星".repeat(84), "南家" + "月".repeat(72),
                "西家" + "雪".repeat(60), "北家" + "风".repeat(48));
        for (int n = 0; n < 32; n++) {
            var names = List.of("高性能罗伯特" + "东".repeat(n), "牌效罗伯特",
                    "麻雀罗伯特" + "西".repeat(n), "SaturnTraveler");
            var hud = FinalStandingsHud.layout(mc.font, ranks(names), mc.screen.width, mc.screen.height);
            if (hud.lines().size() == rows && !hud.lines().contains(tr("salasasa.hud.open_final_scores")))
                return names;
        }
        throw new AssertionError("No long-name fixture for " + rows + " visual rows");
    }

    private static List<String> ranks(List<String> names) {
        var ranks = new ArrayList<String>();
        for (int i = 0; i < names.size(); i++) ranks.add(tr("salasasa.hud.rank", i + 1, names.get(i), SCORES[i]));
        return ranks;
    }

    private static void assertLayout(Minecraft mc, FinalStandingsHud hud, int rows, List<String> ranks) {
        if (rows == 0) {
            if (!String.join("", hud.lines()).equals(tr("salasasa.hud.open_final_scores")))
                throw new AssertionError("Missing scoreboard fallback");
        } else if (hud.lines().size() != rows
                || !String.join("", hud.lines()).replace(" · ", "").equals(String.join("", ranks))) {
            throw new AssertionError("Incomplete terminal ranks: " + hud.lines());
        }
        if (hud.left() < 65 || hud.left() + hud.width() > mc.screen.width - 65
                || hud.top() < 50 || hud.top() + hud.height() > mc.screen.height * .68)
            throw new AssertionError("Standings overlap side panels, hands or footer: " + hud);
        for (String line : hud.lines())
            if (mc.font.width(line) > hud.width() - 12) throw new AssertionError("Row extends beyond panel");
    }

    private static List<String> labels(TableToolsScreen screen) {
        try {
            var entries = TableToolsScreen.class.getDeclaredField("entries");
            entries.setAccessible(true);
            var labels = new ArrayList<String>();
            for (var entry : (List<?>) entries.get(screen)) {
                var label = entry.getClass().getDeclaredMethod("label");
                label.setAccessible(true);
                labels.add((String) label.invoke(entry));
            }
            return labels;
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }
}
