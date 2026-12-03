package cn.satori.mahjong.client;

import com.google.gson.*;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;

public final class ThreeHumanTable {
    private static final Gson GSON = new Gson();
    private static ThreeHumanTable running;
    private final int peer;
    private final Path report;
    private final Consumer<String> note;
    private final int humans = Integer.getInteger("salasasa.qa.humans", 3);
    private final boolean smoke = Boolean.getBoolean("salasasa.qa.turnSmoke");
    private final ClaimVoteCapture claimVote;
    private int ticks, lastTick = -1, ownCuts, firstGameTick, openingAt = -1;
    private int shownWindow = -1, windowSince;
    private int southDrawAt = -1;
    private boolean southPhoto;
    private long openingSince, southDrawSince;
    private long settledSince;
    private boolean photographed, finished;
    private boolean dropPrompt, injected, restored, privateSnapshot, openingPhoto, flowerToggle;

    ThreeHumanTable(int peer, Path report, Consumer<String> note) {
        this.peer = peer;
        this.report = report;
        this.note = note;
        claimVote = System.getProperty("salasasa.qa.claim") == null ? null
                : new ClaimVoteCapture(peer,humans,report,note,this::photo);
        running = this;
    }

    public static boolean dropOrMask(JsonObject packet) {
        return running != null && running.intercept(packet);
    }

    @SuppressWarnings("unchecked")
    private boolean intercept(JsonObject packet) {
        var board = SalasasaClient.INSTANCE.board;
        if (!board.active) return false;
        var action = packet.getAsJsonObject("do_action_info");
        var prompt = packet.getAsJsonObject("ask_hand_action_info");
        if (claimVote == null && !smoke
                && peer <= 1
                && action != null
                && !injected
                && ownCuts >= 2
                && num(action, "action_player") == board.viewer
                && action.has("deal_tile")
                && action.getAsJsonArray("action_list").contains(new JsonPrimitive("deal_tile"))) {
            injected = dropPrompt = true;
            if (peer == 0) action.remove("deal_tile");
            note.accept(
                    "FAULT peer="
                            + peer
                            + " tick="
                            + num(action, "action_tick")
                            + (peer == 0 ? " hide own draw and drop prompt" : " drop prompt only"));
        }
        if (dropPrompt
                && prompt != null
                && num(prompt, "player_index") == board.viewer
                && prompt.getAsJsonArray("action_list").contains(new JsonPrimitive("cut"))) {
            dropPrompt = false;
            return true;
        }
        if (SalasasaClient.str(packet, "type", "").endsWith("/hand_resync")) {
            if (injected && !restored && !dropPrompt) privateSnapshot = true;
            note.accept("RESYNC snapshot peer=" + peer);
        }
        return false;
    }

    public static void afterPacket(JsonObject packet) {
        if (running != null) running.trace(packet);
    }

    @SuppressWarnings("unchecked")
    private void trace(JsonObject packet) {
        var board = SalasasaClient.INSTANCE.board;
        if (!board.active) return;
        if (claimVote != null) { claimVote.observe(board,packet); return; }
        Object[] seats = (Object[]) get(board, "seats");
        var ask = packet.getAsJsonObject("ask_hand_action_info");
        var own = (List<Integer>) get(seats[board.viewer], "hand");
        if (privateSnapshot
                && !restored
                && ask != null
                && num(ask, "player_index") == board.viewer
                && ask.getAsJsonArray("action_list").contains(new JsonPrimitive("cut"))) {
            if (own.stream().anyMatch(t -> t <= 0)
                    || !own.equals(
                            ask.getAsJsonArray("local_hand_tiles").asList().stream()
                                    .map(JsonElement::getAsInt)
                                    .toList()))
                throw new AssertionError("Incorrect hand after authoritative repair");
            restored = true;
            mark("recovered-" + peer, board.id);
            note.accept("RESYNC restored peer=" + peer + " tick=" + num(ask, "action_tick"));
        }
        if ((int) get(board, "round") != 1 || ownCuts >= 3) return;
        var data = packet.getAsJsonObject("do_action_info");
        boolean complete = ask != null && SalasasaClient.flag(ask, "opening_buhua_complete");
        if (data == null && !complete && !packet.has("game_info")) return;
        var j = new JsonObject();
        j.addProperty("round", (int) get(board, "round"));
        j.addProperty("tick", (int) get(board, "tick"));
        j.addProperty("viewer", board.viewer);
        j.addProperty("wall", (int) get(board, "remaining"));
        j.addProperty("physicalDraw", (int) get(get(board, "wall"), "drawn"));
        j.addProperty("manualFlowers", !(boolean) get(board, "autoFlower"));
        if (complete) {
            j.addProperty("event", "opening_complete");
            openingAt = ticks;
            openingSince = System.nanoTime();
        } else if (data == null) j.addProperty("event", "snapshot");
        else {
            j.addProperty("event", data.getAsJsonArray("action_list").get(0).getAsString());
            j.addProperty("actor", num(data, "action_player"));
            if (data.has("deal_tile")) j.add("face", data.get("deal_tile"));
        }
        var rows = new JsonArray();
        for (var seat : seats) {
            var row = new JsonObject();
            row.addProperty("hand", ((List<?>) get(seat, "hand")).size());
            row.addProperty("draw", (boolean) get(seat, "draw"));
            row.add("river", GSON.toJsonTree(get(seat, "river")));
            row.add("flowers", GSON.toJsonTree(get(seat, "flowers")));
            row.addProperty("uid", (int) get(seat, "uid"));
            rows.add(row);
        }
        j.add("seats", rows);
        if (data != null && num(data, "action_player") == 1 && j.get("wall").getAsInt() == 83
                && "deal_tile".equals(j.get("event").getAsString())
                && rows.get(1).getAsJsonObject().getAsJsonArray("flowers").size() == 2
                && java.util.stream.IntStream.range(0,4).allMatch(i ->
                        rows.get(i).getAsJsonObject().getAsJsonArray("river").size() == (i==0?2:1))) {
            southDrawAt = ticks;
            southDrawSince = System.nanoTime();
        }
        try {
            Files.writeString(
                    report.resolve("opening-" + peer + ".jsonl"),
                    j + "\n",
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException ex) {
            throw new java.io.UncheckedIOException(ex);
        }
    }

    private static Object get(Object o, String name) {
        try {
            Field f = o.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(o);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static int num(JsonObject j, String key) {
        return TableTools.integer(j, key, -1);
    }

    private void mark(String name, String msg) {
        try {
            Files.writeString(report.resolve(name), msg);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private void photo(Minecraft mc, String label) {
        Screenshot.takeScreenshot(
                mc.getMainRenderTarget(),
                image -> {
                    try (image) {
                        image.writeToFile(report.resolve(label + "-" + peer + ".png"));
                    } catch (IOException ex) {
                        throw new java.io.UncheckedIOException(ex);
                    }
                });
    }

    @SuppressWarnings("unchecked")
    void drive(Minecraft mc) {
        ticks++;
        var c = SalasasaClient.INSTANCE;
        if (claimVote != null && c.board.active && c.page == SalasasaClient.Page.GAME) {
            claimVote.drive(mc,c);
            return;
        }
        if (!(mc.screen instanceof SalasasaScreen page)) return;
        if (c.page == SalasasaClient.Page.SEAT && ticks % 12 == 0 && c.seat.has("seats")) {
            var seats = c.seat.getAsJsonArray("seats");
            long count =
                    seats.asList().stream().filter(s -> s.getAsJsonObject().has("name")).count();
            boolean host = SalasasaClient.flag(c.seat, "host");
            var cmd = new JsonObject();
            cmd.add("roster_revision", c.seat.get("roster_revision"));
            if (!SalasasaClient.flag(c.seat, "created") && host && count == humans) {
                cmd.addProperty("preset", System.getProperty("salasasa.qa.claim","beginner"));
                var config = new JsonObject();
                config.addProperty(
                        "random_seed",
                        "%064x".formatted(Integer.getInteger("salasasa.qa.seed", 707)));
                config.addProperty("bot_speed", "slow");
                if (fullPhoto()) config.addProperty("round_timer", 120);
                if (claimVote != null) {
                    config.addProperty("use_flowers", false);
                    config.addProperty("round_timer", 160);
                    config.addProperty("step_timer", 10);
                    config.addProperty("bot_speed","fast");
                    if(Boolean.getBoolean("salasasa.qa.rejoinWait")){
                        config.addProperty("tips",true);
                        config.addProperty("count_tips",true);
                        config.addProperty("round_timer",360);
                    }
                }
                cmd.add("options", config);
                c.local("createLocalRoom", cmd);
                return;
            }
            if (!SalasasaClient.flag(c.seat, "created")) return;
            if (humans == 3 && host && count == 3) {
                for (int i = 0; i < 4; i++)
                    if (!seats.get(i).getAsJsonObject().has("name")) {
                        cmd.addProperty("chair", i);
                        cmd.addProperty("botKind", Integer.getInteger("salasasa.qa.botKind", 0));
                        c.local("addLocalBot", cmd);
                        return;
                    }
            }
            if (count == 4) {
                boolean mineReady = false;
                if (c.seat.has("myChair"))
                    mineReady =
                            SalasasaClient.flag(
                                    seats.get(num(c.seat, "myChair")).getAsJsonObject(), "ready");
                if (host) c.local("startLocalRoom", cmd);
                else if (!mineReady) c.local("ready", cmd);
            }
            return;
        }
        if (c.page != SalasasaClient.Page.GAME || !c.board.active) return;
        if (firstGameTick == 0) firstGameTick = ticks;
        int view = c.board.viewer, tick = (int) get(c.board, "tick");
        var desks = (Object[]) get(c.board, "seats");
        var self = desks[view];
        var hand = (List<Integer>) get(self, "hand");
        boolean revealed = (boolean) get(self, "revealed");
        String name = (String) get(self, "name");
        if (!name.equals(mc.player.getGameProfile().name()))
            throw new AssertionError("Wrong player view " + name + " peer=" + peer);
        if (!revealed && hand.stream().anyMatch(i -> i <= 0))
            throw new AssertionError("Masked tile in own hand peer=" + peer + " tick=" + tick);
        for (int i = 0; i < 4; i++)
            if (i != view && !(boolean) get(desks[i], "revealed")) {
                if (((List<Integer>) get(desks[i], "hand")).stream().anyMatch(t -> t != 0))
                    throw new AssertionError(
                            "Opponent hand leaked to " + peer + " seat=" + i + " tick=" + tick);
            }
        var buttons = SalasasaClientCapture.buttons(mc);
        var options = (List<String>) get(c.board, "options");
        var ask = (JsonObject) get(c.board, "ask");
        int actor = num(ask, "player_index");
        boolean ownWindow = !options.isEmpty();
        if (ownWindow && actor != view)
            throw new AssertionError("Off-seat action " + actor + " " + view);
        ownCuts = ((List<Integer>) get(self, "river")).size();
        if (peer == 1 && !flowerToggle) {
            for (var b : buttons)
                if (b.getMessage()
                        .getString()
                        .contains(cn.salasasa.platform.PlatformText.tr("salasasa.auto.flower"))) {
                    SalasasaClientCapture.press(mc, b);
                    flowerToggle = true;
                    note.accept("manual flower button selected");
                    break;
                }
        }
        if (fullPhoto() && openingAt >= 0 && !openingPhoto) {
            if (settledFrame(c.board,89,0,"opening",mc)) openingPhoto=true;
        } else if (!openingPhoto
                && openingAt >= 0
                && System.nanoTime()-openingSince >= 800_000_000L
                && (int) get(c.board, "remaining") == 89
                && ownCuts == 0) {
            photo(mc, "opening");
            openingPhoto = true;
        }
        if (openingAt >= 0 && (fullPhoto() || ticks - openingAt < 50) && (int)get(c.board,"remaining") == 89
                && !java.util.stream.IntStream.range(0,humans).allMatch(i ->
                        Files.isRegularFile(report.resolve("opening-" + i + ".png"))))
            return;
        if (southDrawAt >= 0) {
            if (fullPhoto() && !southPhoto) {
                if (settledFrame(c.board,83,1,"south-draw-83",mc)) southPhoto=true;
            } else if (!southPhoto && System.nanoTime()-southDrawSince >= 800_000_000L) {
                photo(mc, "south-draw-83");
                southPhoto = true;
            }
            boolean done = southPhoto && java.util.stream.IntStream.range(0, humans)
                    .allMatch(i -> Files.isRegularFile(report.resolve("south-draw-83-" + i + ".png")));
            if (!done && (fullPhoto() || ticks - southDrawAt < 40)) return;
            southDrawAt = -1;
        }
        if (lastTick != tick) {
            note.accept(
                    "game="
                            + c.board.id
                            + " peer="
                            + peer
                            + " viewer="
                            + view
                            + " tick="
                            + tick
                            + " actor="
                            + actor
                            + " ownHand="
                            + hand.size()
                            + " actionable="
                            + ownWindow
                            + " options="
                            + options
                            + " river="
                            + ownCuts
                            + " wall="
                            + get(c.board, "remaining"));
            lastTick = tick;
        }
        if (!smoke && ownCuts >= 4 && peer == 2 && !Files.exists(report.resolve("peer2-rejoin"))) {
            mark("peer2-rejoin", c.board.id);
            note.accept("disconnecting real TCP client");
            mc.stop();
            return;
        }
        if (options.contains("cut") && shownWindow != tick) {
            shownWindow = tick;
            windowSince = ticks;
        }
        boolean realFrame =
                ticks - firstGameTick >= 30
                        && ticks - windowSince >= 3
                        && mc.levelRenderer.isSectionCompiledAndVisible(c.pos);
        if (!smoke
                && peer == 2
                && Files.exists(report.resolve("peer2-rejoin"))
                && (boolean) get(c.board, "timeoutHosted")
                && ticks % 4 == 0) {
            for (var b : buttons)
                if (b.getMessage()
                        .getString()
                        .contains(cn.salasasa.platform.PlatformText.tr("salasasa.auto.cut"))) {
                    SalasasaClientCapture.press(mc, b);
                    break;
                }
        }
        if (ownCuts >= (smoke ? 2 : 7) && options.contains("cut") && realFrame && !photographed) {
            photo(mc, "private-turn");
            photographed = true;
        }
        if (ownCuts >= (smoke ? 3 : 10) && options.contains("cut") && realFrame && !finished) {
            photo(mc, "board");
            mark("verified-" + peer, c.board.id);
            finished = true;
        }
        if (!ownWindow || ticks % 6 != 0 || options.contains("cut") && ticks - windowSince < 4)
            return;
        if (restored
                && realFrame
                && !Files.exists(report.resolve("repaired-turn-" + peer + ".png"))
                && options.contains("cut")) photo(mc, "repaired-turn");
        Optional<Button> cut =
                buttons.stream().filter(b -> b.active && b.getY() == page.height - 24).findFirst();
        Optional<Button> pass =
                buttons.stream()
                        .filter(
                                b ->
                                        b.active
                                                && Set.of(
                                                                "跳过",
                                                                "过",
                                                                "补花",
                                                                "碰",
                                                                "吃（左）",
                                                                "Pass",
                                                                "Replace flower",
                                                                "Pung")
                                                        .contains(b.getMessage().getString()))
                        .findFirst();
        var flower =
                buttons.stream()
                        .filter(
                                b ->
                                        b.active
                                                && options.contains("buhua")
                                                && b.getMessage()
                                                        .getString()
                                                        .startsWith(
                                                                cn.salasasa.platform.PlatformText
                                                                        .tr("salasasa.ui.flw")))
                        .findFirst();
        var pick = flower.or(() -> cut).or(() -> pass);
        if (pick.isPresent()) SalasasaClientCapture.press(mc, pick.get());
    }

    private boolean fullPhoto() {
        return !smoke && humans == 3 && Integer.getInteger("salasasa.qa.seed",707)==1595;
    }

    private boolean settledFrame(PlayBoard board, int expected, int actor, String label, Minecraft mc) {
        long now=board.scene().now();
        var center=board.scene().center(now);
        if (board.scene().animating(now) || center==null || center.remaining()!=expected
                || (int)get(board,"remaining")!=expected) {
            settledSince=0;
            return false;
        }
        var hands=board.scene().sample(now).stream().filter(t->t.key().startsWith("hand-")).toList();
        for (int i=0;i<4;i++) {
            int index=i;
            long count=hands.stream().filter(t->t.seat()==index).count();
            if(count!=(i==actor?14:13)) throw new AssertionError("Settled tile count "+i+" "+count);
        }
        if(settledSince==0) settledSince=System.nanoTime();
        if(System.nanoTime()-settledSince<500_000_000L)return false;
        note.accept("settled "+label+" HUD="+expected+" center="+center.remaining()
                +" actor="+actor+" 3D tiles="+hands.size()+" animations=0");
        photo(mc,label);
        settledSince=0;
        return true;
    }
}
