package cn.satori.mahjong.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;

/** Render the same queue statuses that can arrive independently of room membership. */
final class RankedEdgesCapture {
    private static final List<String> GUOBIAO = List.of("beginner_dongfeng", "beginner_banzhuang",
            "intermediate_dongfeng", "advanced_quanzhuang", "mcrpl_banzhuang");

    static void run(ClientGameTestContext ctx) {
        var model = SalasasaClient.INSTANCE.ranked;
        ctx.runOnClient(mc -> {
            mc.getWindow().setWindowed(960, 720);
            mc.options.guiScale().set(3);
            mc.resizeDisplay();
            model.reset();
            model.open("guobiao");
            var available = new JsonObject();
            for (String group : List.of("beginner", "intermediate", "advanced", "mcrpl"))
                for (String length : List.of("dongfeng", "banzhuang", "quanzhuang"))
                    addQueue(available, group + "_" + length);
            for (String queue : List.of("riichi_beginner_dongfeng", "sichuan_elo_xuezhan", "sichuan_doubles_elo_banzhuang",
                    "riichi_sanma_beginner_dongfeng", "sichuan_xueliu_exchange_elo_unlimited",
                    "qingque_elo_quanzhuang", "hongque_elo_dongfeng", "future_league"))
                addQueue(available, queue);
            var packet = status(1, List.of());
            packet.add("queue_status", available);
            model.receive("match/queue_status", packet);
            String next = LobbyLibrary.label("next").getString();
            int pages = 0;
            while (button(mc, next).active) {
                check(++pages < 12, "Unbounded queue paging");
                clickExact(mc, next);
            }
            check(pages > 0, "No next page to exercise");
            check(button(mc, RankedLobbyScreen.name("mcrpl_quanzhuang").getString()).active, "Last page");
        });
        shot(ctx, "01-last-page");
        for (var group : List.of("riichi", "sanma", "qingque", "sichuan", "hongque", "other", "guobiao")) {
            ctx.runOnClient(mc -> {
                clickExact(mc, RankedLobbyScreen.label(group).getString());
                if (group.equals("sanma")) {
                    check(button(mc, RankedLobbyScreen.name("riichi_sanma_beginner_dongfeng").getString()).active,
                            "Sanma queue is disabled");
                }
                if (group.equals("other")) {
                    check(!button(mc, RankedLobbyScreen.name("future_league").getString()).active, "Unknown queue enabled");
                    model.change("future_league", true);
                    check(model.pending.isEmpty(), "Unsupported request submitted");
                }
            });
            shot(ctx, "02-" + group);
        }
        ctx.runOnClient(mc -> {
            model.receive("match/queue_status", status(4, GUOBIAO.subList(0, 4)));
            model.receive("match/queue_status", status(3, List.of()));
            check(model.joined.size() == 4, "Older revision replaced memberships");
            model.change(GUOBIAO.get(4), true);
            check(model.pending.isEmpty(), "Fifth queue accepted");
            check(button(mc, RankedLobbyScreen.name(GUOBIAO.getFirst()).getString()).active, "Cannot withdraw at queue limit");
            model.change("", false);
            String pending = model.pending;
            check(!pending.isEmpty(), "Cancel-all request not registered");
            model.change(GUOBIAO.getFirst(), false);
            check(model.pending.equals(pending), "Concurrent request replaced original");
            var done = status(5, List.of());
            done.addProperty("success", true);
            done.addProperty("match_request_id", pending);
            model.receive("match/leave_queue_done", done);
            check(model.joined.isEmpty() && model.pending.isEmpty(), "Cancel-all acknowledgement not applied");
        });
        shot(ctx, "03-withdrawn");
        for (String error : List.of("当前段位不足", "此队列暂时关闭")) {
            ctx.runOnClient(mc -> {
                model.change(GUOBIAO.getFirst(), true);
                var refused = status(6, List.of());
                refused.addProperty("match_request_id", model.pending);
                refused.addProperty("success", false);
                refused.addProperty("message", error);
                model.receive("match/join_queue_done", refused);
                check(model.serverDetail.equals(error) && model.pending.isEmpty(), "Refusal was lost");
                check(model.status.getString().equals(RankedLobbyScreen.label(error.contains("段位不足") ? "low_rank" : "refused").getString()), "Wrong refusal text");
            });
            shot(ctx, error.contains("段位不足") ? "04-rank" : "05-refused");
        }
        ctx.runOnClient(mc -> {
            model.change(GUOBIAO.getFirst(), true);
            expireRequest(model);
            model.tick();
            model.receive("match/queue_status", status(7, List.of(GUOBIAO.getFirst())));
            check(model.pending.isEmpty() && model.status.getString().equals(RankedLobbyScreen.label("synchronized").getString()), "Lost acknowledgement recovery");
        });
        shot(ctx, "06-reconciled");
        ctx.runOnClient(mc -> {
            model.change(GUOBIAO.getFirst(), false);
            expireRequest(model);
            model.tick();
            expireRequest(model);
            model.tick();
            check(model.pending.isEmpty() && model.status.getString().equals(RankedLobbyScreen.label("retry").getString()), "Unanswered retry");
        });
        shot(ctx, "07-retry");
        ctx.runOnClient(mc -> {
            model.back();
            check(model.open && mc.screen instanceof SalasasaScreen, "Background queue unwatched");
            var found = status(9, List.of());
            found.addProperty("match_committed", true);
            found.addProperty("match_queue_type", GUOBIAO.getFirst());
            model.receive("match/match_found", found);
            check(mc.screen instanceof RankedLobbyScreen && model.committed, "Match found while viewing rooms");
            model.back();
            check(mc.screen instanceof RankedLobbyScreen, "Left a committed queue");
            model.change("", false);
            check(model.pending.isEmpty(), "Cancelled committed match");
        });
        shot(ctx, "08-committed");
        ctx.runOnClient(mc -> {
            model.receive("match/queue_status", status(10, List.of()));
            model.back();
            check(!model.open && !model.receive("match/queue_status", status(11, List.of())), "Closed model consumed an update");
            model.reset();
        });
    }

    private static void expireRequest(RankedLobby model) {
        try {
            var field = RankedLobby.class.getDeclaredField("pendingSince");
            field.setAccessible(true);
            field.setLong(model, System.nanoTime() - 11_000_000_000L);
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    private static void addQueue(JsonObject queues, String key) {
        var entry = new JsonObject();
        entry.addProperty("waiting", 1);
        entry.addProperty("playing", 4);
        queues.add(key, entry);
    }

    private static JsonObject status(int revision, List<String> queues) {
        var packet = new JsonObject();
        var array = new JsonArray();
        queues.forEach(array::add);
        packet.add("my_queues", array);
        packet.addProperty("match_revision", revision);
        return packet;
    }

    private static Button button(Minecraft mc, String prefix) {
        return SalasasaClientCapture.buttons(mc).stream().filter(b -> b.getMessage().getString().startsWith(prefix))
                .findFirst().orElseThrow(() -> new AssertionError("Missing button " + prefix));
    }

    private static void clickExact(Minecraft mc, String text) {
        var widget = SalasasaClientCapture.buttons(mc).stream().filter(b -> b.getMessage().getString().equals(text))
                .findFirst().orElseThrow(() -> new AssertionError("Missing button " + text));
        check(widget.active, "Inactive button " + text);
        SalasasaClientCapture.click(mc, text);
    }

    private static void shot(ClientGameTestContext ctx, String name) {
        ctx.waitTicks(3);
        ctx.takeScreenshot("ranked-" + name);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
