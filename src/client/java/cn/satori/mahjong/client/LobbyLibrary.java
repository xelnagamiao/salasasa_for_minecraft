package cn.satori.mahjong.client;

import cn.salasasa.platform.*;
import com.google.gson.*;
import java.util.*;
import net.minecraft.network.chat.Component;

/**
 * Lobby-owned delayed subscriptions and cloud records. A table-seat's realtime watch is
 * independent.
 */
final class LobbyLibrary {
  enum Mode {
    WATCH,
    RECORD
  }

  final SalasasaClient client;
  final List<JsonObject> entries = new ArrayList<>();
  Mode mode;
  boolean supported, listing, more, following, auto;
  boolean openHands = true, showDrawnDiscards = true, anonymous, toolsCollapsed = true;
  String id = "";
  Component status = Component.empty();
  RecordedTable table;
  int round, step, viewer, listPage;
  private int loaded, waitTicks;

  LobbyLibrary(SalasasaClient client) {
    this.client = client;
  }

  static Component label(String key, Object... args) {
    return Component.translatable("salasasa.library." + key, args);
  }

  void open(Mode next) {
    reset();
    mode = next;
    supported = true;
    screen();
    fetch(false);
  }

  void screen() {
    client.mc.setScreen(new LobbyLibraryScreen(this));
  }

  void refresh() {
    if (client.mc.screen instanceof LobbyLibraryScreen view) view.refresh();
    else if (client.mc.screen instanceof SalasasaScreen screen && client.page == SalasasaClient.Page.ROOMS) screen.refresh();
  }

  void fetch(boolean next) {
    if (listing || mode == null) return;
    if (!next) {
      entries.clear();
      loaded = 0;
      listPage = 0;
      more = false;
    }
    listing = true;
    status = label("loading");
    client.send(
        mode == Mode.WATCH
            ? SalasasaProtocol.spectatorGames()
            : SalasasaProtocol.recordList(loaded));
    refresh();
  }

  boolean supported(JsonObject entry) {
    if (entry.has("match_id") && !entry.get("match_id").isJsonNull()) return false;
    var source = rules(entry);
    if (entry.has("players") && entry.get("players").isJsonArray()) {
      int seats = entry.getAsJsonArray("players").size();
      if (seats > 0) source.addProperty("max_player", seats);
    }
    var summary = source.getAsJsonObject("match_summary");
    if (summary != null && summary.has("tables")) {
      var tables = summary.get("tables");
      if (tables.isJsonObject() && tables.getAsJsonObject().size() > 1
          || tables.isJsonArray() && tables.getAsJsonArray().size() > 1) return false;
    }
    return LobbyRules.supported(source);
  }

  static JsonObject rules(JsonObject entry) {
    var source = entry.deepCopy();
    String rule = SalasasaClient.str(entry, "rule", "").toLowerCase(Locale.ROOT);
    if (rule.equals("gb")) rule = "guobiao";
    if (rule.equals("jp")) rule = "riichi";
    source.addProperty("room_rule", rule);
    return source;
  }

  void enter(JsonObject row) {
    if (!supported(row)) return;
    enter(SalasasaClient.str(row, mode == Mode.WATCH ? "gamestate_id" : "game_id", ""));
  }

  void enter(String target) {
    if (target.isBlank() || !id.isEmpty()) return;
    id = target;
    status = label("loading");
    refresh();
    client.send(
        mode == Mode.WATCH ? SalasasaProtocol.delayedWatch(id, true) : SalasasaProtocol.record(id));
  }

  void clearGame(boolean sendLeave) {
    if (mode == Mode.WATCH && sendLeave && !id.isEmpty())
      client.send(SalasasaProtocol.delayedWatch(id, false));
    if (table != null) client.board.clear();
    id = "";
    table = null;
    auto = false;
    following = false;
    round = step = viewer = waitTicks = 0;
  }

  void back() {
    if (!id.isEmpty()) {
      clearGame(true);
      status = Component.empty();
      if (client.online) client.show(SalasasaClient.Page.ROOMS);
      else screen();
    } else {
      reset();
      client.show(SalasasaClient.Page.ROOMS);
    }
  }

  void reset() {
    clearGame(true);
    entries.clear();
    mode = null;
    listing = false;
    more = false;
    loaded = 0;
    status = Component.empty();
  }

  private void fail(Component reason) {
    clearGame(true);
    status = reason;
    screen();
  }

  boolean receive(JsonObject message, String type) {
    if (type.equals("gamestate/get_spectator_list") || type.equals("data/get_record_list")) {
      if (!listing || mode == null || type.startsWith("data/") != (mode == Mode.RECORD))
        return true;
      listing = false;
      var rows = message.getAsJsonArray(mode == Mode.WATCH ? "spectator_list" : "record_list");
      if (rows == null) {
        status = PlatformText.notice(SalasasaClient.str(message, "message", ""));
        refresh();
        return true;
      }
      for (var item : rows) if (item.isJsonObject()) entries.add(item.getAsJsonObject());
      loaded += rows.size();
      more = mode == Mode.RECORD && rows.size() == 20;
      status = Component.empty();
      refresh();
      return true;
    }
    if (type.equals("data/get_record_by_id") && mode == Mode.RECORD && !id.isEmpty()) {
      if (!SalasasaClient.flag(message, "success")) {
        fail(PlatformText.notice(SalasasaClient.str(message, "message", "")));
        return true;
      }
      var detail = message.getAsJsonObject("record_detail");
      if (detail == null || !id.equals(SalasasaClient.str(detail, "game_id", ""))) return true;
      if (!supported(detail)) {
        fail(label("unsupported"));
        return true;
      }
      try {
        var payload = detail.getAsJsonObject("record");
        if (payload.has("tables")) {
          var tables = payload.getAsJsonObject("tables");
          if (tables.size() != 1) {
            fail(label("unsupported"));
            return true;
          }
          payload =
              tables
                  .entrySet()
                  .iterator()
                  .next()
                  .getValue()
                  .getAsJsonObject()
                  .getAsJsonObject("payload");
        }
        init(payload, false);
      } catch (RuntimeException malformed) {
        fail(label("unreadable"));
      }
      return true;
    }
    if (!type.startsWith("spectator/") || mode != Mode.WATCH || id.isEmpty()) return false;
    if (type.equals("spectator/add_spectator")) {
      if (!SalasasaClient.flag(message, "success"))
        fail(PlatformText.notice(SalasasaClient.str(message, "message", "")));
      return true;
    }
    if (!type.startsWith("spectator/record_")) return false;
    var info = message.getAsJsonObject("message_info");
    if (info == null || !id.equals(SalasasaClient.str(info, "title", ""))) return true;
    try {
      var data = JsonParser.parseString(info.get("content").getAsString());
      switch (type) {
        case "spectator/record_init" -> init(data.getAsJsonObject(), true);
        case "spectator/record_update" -> {
          if (table != null) {
            table.update(data.getAsJsonArray());
            if (following) followUpdate();
            else refresh();
          }
        }
        case "spectator/record_complete" -> {
          init(data.getAsJsonObject(), true);
          following = false;
          status = label("finished");
          refresh();
        }
      }
    } catch (RuntimeException malformed) {
      fail(label("unreadable"));
    }
    return true;
  }

  private void init(JsonObject body, boolean live) {
    if (live && body.has("game_title")) {
      var title = body.getAsJsonObject("game_title").deepCopy();
      if (title.has("player_count")) title.add("max_player", title.get("player_count"));
      if (!supported(title)) {
        fail(label("unsupported"));
        return;
      }
    }
    table = new RecordedTable(id, body);
    client.board.clearRecordCues();
    auto = false;
    following = live;
    status = Component.empty();
    round = live ? table.roundCount() - 1 : 0;
    step = live ? table.steps(round) : 0;
    viewer = 0;
    if (renderFrame()) screen();
  }

  void latest() {
    client.board.clearRecordCues();
    round = table.roundCount() - 1;
    step = table.steps(round);
    following = true;
    auto = false;
    renderFrame();
    refresh();
  }

  private void followUpdate() {
    int previousRound = round, previousStep = step;
    round = table.roundCount() - 1;
    step = table.steps(round);
    if (round != previousRound) client.board.clearRecordCues();
    if (renderFrame())
      client.board.playRecordCues(table.watchCalls(round, round == previousRound ? previousStep + 1 : 1, step));
    refresh();
  }

  void move(int rounds, int steps) {
    if (rounds != 0 && (round + rounds < 0 || round + rounds >= table.roundCount())) return;
    following = false;
    int oldStep = step;
    int turn = client.board.currentTurn();
    if (rounds != 0) {
      round = Math.clamp(round + rounds, 0, table.roundCount() - 1);
      step = 0;
    } else {
      step = Math.clamp(step + steps, 0, table.steps(round));
    }
    boolean next = rounds == 0 && step == oldStep + 1;
    if (!next && (rounds != 0 || step != oldStep)) client.board.clearRecordCues();
    if (renderFrame() && next)
      table.actionCue(round, step, turn).ifPresent(cue -> client.board.playRecordCues(List.of(cue)));
    refresh();
  }

  void viewpoint(int player) {
    client.board.clearRecordCues();
    viewer = player;
    renderFrame();
    refresh();
  }

  String name(int player) {
    return anonymous ? label("anonymous_" + player).getString() : table.playerName(player);
  }

  String identity(int player) {
    return anonymous ? name(player) : table.playerIdentity(player);
  }

  void togglePlay() {
    auto = !auto;
    following = false;
    waitTicks = 0;
    refresh();
  }

  boolean renderFrame() {
    try {
      var packet = table.frame(round, step, table.playerSeat(round, viewer));
      var info = packet.getAsJsonObject("game_info");
      info.addProperty("show_moqie_hint", showDrawnDiscards);
      info.addProperty("dora_tips", PlayPreferences.replayDoraHints());
      if (anonymous) {
        var players = info.getAsJsonArray("players_info");
        for (int i = 0; i < players.size(); i++)
          players.get(i).getAsJsonObject().addProperty("username", name(i));
      }
      client.board.accept(packet);
      return true;
    } catch (RuntimeException malformed) {
      fail(label("unreadable"));
      return false;
    }
  }

  void tick() {
    if (!auto || table == null || ++waitTicks < 14) return;
    waitTicks = 0;
    if (step < table.steps(round)) move(0, 1);
    else if (round + 1 < table.roundCount()) move(1, 0);
    else {
      auto = false;
      refresh();
    }
  }
}
