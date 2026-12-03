package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;

import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.SalasasaProtocol;
import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.TableAssembly;
import cn.satori.mahjong.TableSeating;
import com.google.gson.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;

/** A real platform hosts the room, all bot seats, rules and public action broadcasts. */
final class PlatformBotCapture {
  static void run(ClientGameTestContext ctx) {
    URI endpoint = URI.create(System.getProperty("salasasa.endpoint"));
    if (!"ws".equals(endpoint.getScheme()) || !"127.0.0.1".equals(endpoint.getHost()))
      throw new AssertionError("Loopback service required");
    String rule = System.getProperty("salasasa.botPreset", "beginner");
    int humans = Integer.getInteger("salasasa.botHumans", 1);
    if (humans < 1 || humans > 4) throw new IllegalArgumentException("Expected 1–4 human seats");
    var guests = new ArrayList<PlatformMatchTest.Peer>();
    var tag = rule + "-" + humans;
    try {
      var ids =
          JsonParser.parseString(
                  Files.readString(Path.of(System.getProperty("salasasa.platformBots"))))
              .getAsJsonArray();
      Set<Integer> humanIds = new HashSet<>();
      for (int i = 0; i < humans; i++)
        humanIds.add(ids.get(i).getAsJsonObject().get("id").getAsInt());
      var host = ids.get(0).getAsJsonObject();
      for (int i = 1; i < humans; i++)
        guests.add(new PlatformMatchTest.Peer(endpoint, ids.get(i).getAsJsonObject(), false));
      try (var watcher = new PlatformMatchTest.Peer(endpoint, ids.get(4).getAsJsonObject(), false);
          var world = ctx.worldBuilder().create()) {
        prepareWindow(ctx);
        world.getClientWorld().waitForChunksRender();
        var pos = new BlockPos(0, -60, 0);
        world.getServer().runCommand("gamemode creative @a");
        world
            .getServer()
            .runOnServer(
                server -> {
                  var level = server.overworld();
                  level.getChunkAt(pos);
                  level.setBlockAndUpdate(pos, SatoriMahjong.table().defaultBlockState());
                  TableAssembly.assemble(level, pos);
                });
        world.getServer().runCommand("tp @a 0.5 -60 4.5 180 18");
        ctx.waitTicks(12);
        world
            .getServer()
            .runOnServer(
                s -> {
                  if (!TableSeating.sit(s.getPlayerList().getPlayers().getFirst(), pos, 0))
                    throw new AssertionError("Cannot sit");
                });
        var c = SalasasaClient.INSTANCE;
        waitPage(ctx, SalasasaClient.Page.SEAT);
        ctx.runOnClient(mc -> c.command("online"));
        waitPage(ctx, SalasasaClient.Page.LOGIN);
        ctx.runOnClient(
            mc -> {
              var fields =
                  mc.screen.children().stream()
                      .filter(EditBox.class::isInstance)
                      .map(EditBox.class::cast)
                      .toList();
              fields.get(0).setValue(host.get("name").getAsString());
              fields.get(1).setValue(host.get("password").getAsString());
              click(mc, "登录");
            });
        waitPage(ctx, SalasasaClient.Page.ROOMS);
        ctx.runOnClient(mc -> click(mc, "创建房间"));
        waitPage(ctx, SalasasaClient.Page.RULES);
        ctx.runOnClient(
            mc -> {
              selectRoomPreset(mc, rule);
              click(mc, "创建房间");
            });
        waitPage(ctx, SalasasaClient.Page.ROOM);
        JsonObject confirmedRule = ctx.computeOnClient(mc -> confirmPreset(rule, c.room));
        String room = ctx.computeOnClient(mc -> c.room.get("room_id").getAsString());
        for (var guest : guests) guest.send(SalasasaProtocol.join(room, ""));
        ctx.waitFor(
            mc ->
                c.room.getAsJsonArray("player_list").asList().stream()
                        .mapToInt(JsonElement::getAsInt)
                        .filter(id -> id > 10)
                        .count()
                    == humans);
        List<Integer> kinds =
            switch (humans) {
              case 1 -> List.of(0, 2, 3);
              case 2 -> List.of(2, 3);
              case 3 -> List.of(3);
              case 4 -> List.of();
              default -> throw new AssertionError("human seats");
            };
        for (int kind : kinds) {
          ctx.runOnClient(
              mc -> {
                click(mc, "添加机器人");
                click(mc, RoomBotPicker.name(kind));
              });
          ctx.waitFor(mc -> c.room.getAsJsonArray("player_list").contains(new JsonPrimitive(kind)));
        }
        for (var guest : guests) guest.send(SalasasaProtocol.ready(room, true, null));
        ctx.waitFor(
            mc ->
                buttons(mc).stream()
                    .anyMatch(b -> b.active && b.getMessage().getString().startsWith("开始对局")));
        ctx.takeScreenshot("platform-bots-" + tag + "-room");
        ctx.runOnClient(mc -> click(mc, "开始对局"));
        waitPage(ctx, SalasasaClient.Page.GAME);
        ctx.waitFor(mc -> c.online && c.board.active && !c.published.isEmpty());
        String game = ctx.computeOnClient(mc -> c.board.id);
        int self = ctx.computeOnClient(mc -> c.board.viewer);
        var inputs = guests.stream().map(g -> new HumanInput(g, rule, game)).toList();
        watcher.send(SalasasaProtocol.watchSeat(host.get("id").getAsInt(), game));
        ctx.waitFor(mc -> watcher.received("friend/minecraft_watch"));
        var snapshot =
            watcher.history.stream()
                .filter(p -> p.has("game_info"))
                .findFirst()
                .orElseThrow()
                .getAsJsonObject("game_info");
        var seats = new TreeMap<Integer, Integer>();
        for (var p : snapshot.getAsJsonArray("players_info")) {
          var seat = p.getAsJsonObject();
          seats.put(seat.get("player_index").getAsInt(), seat.get("user_id").getAsInt());
        }
        var expectedSeats = new HashSet<>(humanIds);
        expectedSeats.addAll(kinds);
        if (!seats.keySet().equals(Set.of(0, 1, 2, 3))
            || !new HashSet<>(seats.values()).equals(expectedSeats)
            || !Objects.equals(seats.get(self), host.get("id").getAsInt()))
          throw new AssertionError("Wrong seated humans or bots " + seats);
        if (!confirmedRule.get("room_rule").equals(snapshot.get("room_rule")))
          throw new AssertionError("Game changed room family");
        var cuts = new TreeMap<Integer, JsonObject>();
        var clicked = new ArrayList<String>();
        int consumed = 0;
        boolean checkedClick = false, exchanged = !rule.equals("sichuan_exchange");
        for (int iteration = 0;
            iteration < 1100 && (cuts.size() != 4 || !checkedClick);
            iteration++) {
          inputs.forEach(HumanInput::pump);
          final boolean needsExchange = !exchanged;
          String action = ctx.computeOnClient(mc -> choose(mc, needsExchange));
          if (action.equals("exchange")) exchanged = true;
          else if (action.startsWith("cut:")) clicked.add(action.substring(4));
          while (consumed < watcher.history.size()) {
            var packet = watcher.history.get(consumed++);
            if (!packet.has("do_action_info")) continue;
            var pub = packet.getAsJsonObject("do_action_info");
            if (!pub.getAsJsonArray("action_list").contains(new JsonPrimitive("cut"))) continue;
            int seat = pub.get("action_player").getAsInt(), tile = pub.get("cut_tile").getAsInt();
            if (tile <= 0 || !seats.containsKey(seat))
              throw new AssertionError("Invalid public discard");
            cuts.putIfAbsent(seat, pub.deepCopy());
            if (seat == self && clicked.contains(PlayBoard.label(tile))) checkedClick = true;
          }
          ctx.waitTicks(2);
        }
        if (cuts.size() != 4 || !checkedClick)
          throw new AssertionError(
              tag
                  + " missing committed cuts "
                  + cuts.keySet()
                  + " or native press "
                  + clicked
                  + "; "
                  + c.message);
        var sources = new JsonObject();
        for (var entry : seats.entrySet()) {
          int seat = entry.getKey(), uid = entry.getValue();
          var proof = new JsonObject();
          proof.addProperty("uid", uid);
          var committed = cuts.get(seat);
          int tick = committed.get("action_tick").getAsInt();
          int tile = committed.get("cut_tile").getAsInt();
          if (seat == self) {
            proof.addProperty("source", "native_minecraft");
            if (!clicked.contains(PlayBoard.label(tile))) throw new AssertionError("First native cut was not clicked");
          } else if (humanIds.contains(uid)) {
            var input = inputs.stream().filter(i -> i.seat == seat).findFirst().orElseThrow();
            if (!Objects.equals(input.sentCuts.get(tick - 1), tile))
              throw new AssertionError("Platform seat's private request disagrees with public commit: " + seat);
            proof.addProperty("source", "authenticated_platform_player");
            proof.addProperty("private_request_tick", tick - 1);
          } else {
            proof.addProperty("source", "platform_bot");
            proof.addProperty("bot_kind", uid);
          }
          proof.addProperty("committed_tick", tick);
          proof.addProperty("committed_tile", tile);
          sources.add(Integer.toString(seat), proof);
        }
        ctx.takeScreenshot("platform-bots-" + tag + "-four-discards");
        var report = new JsonObject();
        report.addProperty("case", tag);
        report.addProperty("game", game);
        report.addProperty("mc_seat", self);
        report.add("confirmed_room_preset", confirmedRule);
        report.add("discard_sources", sources);
        report.add("expected_bot_kinds", new Gson().toJsonTree(kinds));
        report.add("seat_ids", new Gson().toJsonTree(seats));
        report.add("server_discards", new Gson().toJsonTree(cuts));
        report.add("mc_clicked", new Gson().toJsonTree(clicked));
        Files.writeString(Path.of("platform-bots-proof.json"), report.toString());
      }
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    } finally {
      guests.forEach(PlatformMatchTest.Peer::close);
    }
  }

  private static JsonObject confirmPreset(String preset, JsonObject room) {
    var expected = LobbyRules.tableConfig(preset, new JsonObject());
    var actual = new JsonObject();
    String family = expected.get("sub_rule").getAsString().split("/")[0];
    if (!family.equals(room.get("room_rule").getAsString())) throw new AssertionError("Room family mismatch");
    actual.addProperty("room_rule", family);
    actual.addProperty("preset", preset);
    var fields = new ArrayList<>(List.of("sub_rule"));
    switch (family) {
      case "guobiao" -> fields.addAll(List.of("tips", "open_cuohe", "step_timer"));
      case "sichuan" -> fields.add("blood_battle");
      case "riichi" -> fields.addAll(List.of("hepai_way", "starting_score"));
      default -> throw new AssertionError("Unknown room family " + family);
    }
    for (String key : fields) {
      JsonElement received = room.get(key), requested = expected.get(key.equals("step_timer") ? "stepTimerValue" : key);
      if (received == null || !received.equals(requested))
        throw new AssertionError(preset + ": room " + key + " = " + received + ", expected " + requested);
      actual.add(key, received.deepCopy());
    }
    if (family.equals("riichi")) {
      var detail = new JsonObject();
      for (var entry : expected.getAsJsonObject("detailed_config").entrySet()) {
        var received = room.getAsJsonObject("detailed_config").get(entry.getKey());
        if (!entry.getValue().equals(received)) throw new AssertionError("Unexpected Riichi option " + entry);
        detail.add(entry.getKey(), received.deepCopy());
      }
      actual.add("detailed_config", detail);
    }
    return actual;
  }

  /** Use only messages delivered to this particular signed-in platform player. */
  private static final class HumanInput {
    final PlatformMatchTest.Peer peer;
    final String channel, game;
    final List<Integer> hand = new ArrayList<>();
    final Map<Integer, Integer> sentCuts = new HashMap<>();
    int seen, seat = -1, missing;
    boolean draw;

    HumanInput(PlatformMatchTest.Peer peer, String preset, String game) {
      this.peer = peer;
      this.game = game;
      channel =
          preset.startsWith("sichuan")
              ? "sichuan"
              : Set.of("majsoul", "tenhou").contains(preset) ? "riichi" : "GB";
    }

    void pump() {
      while (seen < peer.history.size()) {
        JsonObject p = peer.history.get(seen++);
        if (p.has("game_info"))
          for (var el : p.getAsJsonObject("game_info").getAsJsonArray("players_info")) {
            var row = el.getAsJsonObject();
            if (!peer.name.equals(row.get("username").getAsString())) continue;
            seat = row.get("player_index").getAsInt();
            hand.clear();
            hand.addAll(numbers(row, "hand_tiles"));
            draw = hand.size() % 3 == 2;
            missing = TableTools.integer(row, "dingque_suit", 0);
          }
        if (seat < 0) continue;
        if (p.has("do_action_info")) {
          var a = p.getAsJsonObject("do_action_info");
          if (a.get("action_player").getAsInt() == seat)
            for (var word : a.getAsJsonArray("action_list"))
              switch (word.getAsString()) {
                case "cut", "buhua" -> {
                  int tile =
                      TableTools.integer(
                          a, word.getAsString().equals("cut") ? "cut_tile" : "buhua_tile", 0);
                  hand.remove(Integer.valueOf(tile));
                  draw = false;
                }
                case "deal_tile", "deal_buhua_tile", "deal_gang_tile" -> {
                  int tile = TableTools.integer(a, "deal_tile", 0);
                  if (tile > 0) {
                    hand.add(tile);
                    draw = true;
                  }
                }
              }
        }
        if (p.has("ask_hand_action_info")) {
          var ask = p.getAsJsonObject("ask_hand_action_info");
          if (ask.get("player_index").getAsInt() != seat) continue;
          int tick = ask.get("action_tick").getAsInt();
          var authoritative = numbers(ask, "local_hand_tiles");
          if (!authoritative.isEmpty()) {
            hand.clear();
            hand.addAll(authoritative);
          }
          var options = ask.getAsJsonArray("action_list");
          if (options.contains(new JsonPrimitive(SichuanBoard.EXCHANGE))) {
            var group =
                hand.stream()
                    .filter(t -> t < 40)
                    .collect(java.util.stream.Collectors.groupingBy(t -> t / 10))
                    .values()
                    .stream()
                    .filter(g -> g.size() >= 3)
                    .findFirst()
                    .orElseThrow();
            peer.send(
                SalasasaProtocol.action(
                    channel,
                    game,
                    SichuanBoard.EXCHANGE,
                    0,
                    0,
                    List.copyOf(group.subList(0, 3)),
                    null,
                    tick,
                    null));
          } else if (options.contains(new JsonPrimitive("dingque"))) {
            missing =
                java.util.stream.IntStream.rangeClosed(1, 3)
                    .boxed()
                    .min(
                        Comparator.comparingLong(
                            s -> hand.stream().filter(t -> t / 10 == s).count()))
                    .orElseThrow();
            peer.send(
                SalasasaProtocol.action(
                    channel, game, "dingque", missing, 0, null, null, tick, null));
          } else if (options.contains(new JsonPrimitive("cut")) && !hand.isEmpty()) {
            var forced = numbers(ask, "forced_cut_tiles");
            var blocked = numbers(ask, "forbidden_cut_tiles");
            boolean voidTiles = missing > 0 && hand.stream().anyMatch(t -> t / 10 == missing);
            for (int i = hand.size() - 1; i >= 0; i--) {
              int tile = hand.get(i);
              if ((!voidTiles || tile / 10 == missing)
                  && (forced.isEmpty() || forced.contains(tile))
                  && !blocked.contains(tile)) {
                peer.send(
                    SalasasaProtocol.cut(
                        channel, game, tile, i, draw && i == hand.size() - 1, tick));
                sentCuts.put(tick, tile);
                break;
              }
            }
          }
        } else if (p.has("ask_other_action_info")) {
          var ask = p.getAsJsonObject("ask_other_action_info");
          if (ask.getAsJsonArray("action_list").contains(new JsonPrimitive("pass")))
            peer.send(
                SalasasaProtocol.action(
                    channel,
                    game,
                    "pass",
                    TableTools.integer(ask, "cut_tile", 0),
                    0,
                    null,
                    null,
                    ask.get("action_tick").getAsInt(),
                    null));
        }
      }
    }

    List<Integer> numbers(JsonObject p, String key) {
      return p.has(key) && p.get(key).isJsonArray()
          ? p.getAsJsonArray(key).asList().stream().map(JsonElement::getAsInt).toList()
          : List.of();
    }
  }

  private static String choose(Minecraft mc, boolean exchange) {
    if (mc.screen == null) return "";
    var visible = buttons(mc).stream().filter(b -> b.active).toList();
    for (var b : visible) {
      String label = b.getMessage().getString();
      if (label.equals(cn.salasasa.platform.PlatformText.tr("salasasa.ui.confirm_exchange"))) {
        mouse(mc, b);
        return "exchange";
      }
      if (label.startsWith("缺")
          || label.startsWith("定缺")
          || label.equals(cn.salasasa.platform.PlatformText.tr("salasasa.ui.pass"))) {
        mouse(mc, b);
        return "option";
      }
    }
    var hand =
        visible.stream()
            .filter(
                b ->
                    b.getY() == mc.screen.height - 24
                        && !b.getMessage().getString().startsWith("✓"))
            .toList();
    if (hand.isEmpty()) return "";
    Button pick = hand.getFirst();
    if (exchange) {
      var groups = new LinkedHashMap<Integer, List<Button>>();
      for (var b : hand)
        for (int t = 11; t <= 39; t++)
          if (b.getMessage().getString().equals(PlayBoard.label(t))) {
            groups.computeIfAbsent(t / 10, k -> new ArrayList<>()).add(b);
            break;
          }
      pick =
          groups.values().stream()
              .max(Comparator.comparingInt(List::size))
              .filter(g -> !g.isEmpty())
              .map(List::getFirst)
              .orElse(pick);
    }
    String label = pick.getMessage().getString();
    mouse(mc, pick);
    return exchange ? "selection" : "cut:" + label;
  }

  private static void mouse(Minecraft mc, Button b) {
    var e =
        new MouseButtonEvent(
            b.getX() + b.getWidth() / 2.0,
            b.getY() + b.getHeight() / 2.0,
            new MouseButtonInfo(0, 0));
    if (!mc.screen.mouseClicked(e, false))
      throw new AssertionError("Button refused click " + b.getMessage());
    mc.screen.mouseReleased(e);
  }
}
