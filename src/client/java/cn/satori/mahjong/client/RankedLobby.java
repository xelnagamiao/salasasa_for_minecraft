package cn.satori.mahjong.client;

import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.*;
import java.util.*;
import net.minecraft.network.chat.Component;

final class RankedLobby {
  final SalasasaClient client;
  final Set<String> joined = new LinkedHashSet<>();
  JsonObject queues = new JsonObject();
  String group = "guobiao", pending = "", winner = "", serverDetail = "";
  boolean committed, open;
  int revision = -1, elapsed;
  long queueStartedAt;
  private long pendingSince;
  private boolean reconciling;
  Component status = Component.empty();

  RankedLobby(SalasasaClient client) {
    this.client = client;
  }

  void open(String selected) {
    group = selected;
    open = true;
    elapsed = 0;
    client.mc.setScreen(new RankedLobbyScreen(this));
    poll();
  }

  void poll() {
    client.send(SalasasaProtocol.rankedStatus());
  }

  String elapsedText() {
    if (joined.isEmpty()) return "";
    if (queueStartedAt == 0L) queueStartedAt = System.nanoTime();
    long sec = Math.max(0L, (System.nanoTime() - queueStartedAt) / 1_000_000_000L);
    return String.format("%02d:%02d", sec / 60, sec % 60);
  }

  void tick() {
    if (joined.isEmpty()) queueStartedAt = 0L;
    else if (queueStartedAt == 0L) queueStartedAt = System.nanoTime();
    if (!pending.isEmpty() && System.nanoTime() - pendingSince > 10_000_000_000L) {
      if (!reconciling) {
        reconciling = true;
        pendingSince = System.nanoTime();
        poll();
      } else {
        pending = "";
        reconciling = false;
        status = RankedLobbyScreen.label("retry");
        refresh();
      }
    }
    if (++elapsed % 100 == 0) poll();
  }

  void change(String queue, boolean join) {
    if (!pending.isEmpty() || committed || join && (joined.size() >= 4 || !playable(queue))) return;
    var request = SalasasaProtocol.rankedQueue(queue, join);
    pending = request.get("match_request_id").getAsString();
    pendingSince = System.nanoTime();
    reconciling = false;
    serverDetail = "";
    client.send(request);
    refresh();
  }

  private void refresh() {
    if (client.mc.screen instanceof RankedLobbyScreen screen) screen.refresh();
    else if (client.mc.screen instanceof SalasasaScreen screen && client.page == SalasasaClient.Page.ROOMS) screen.refresh();
  }

  boolean receive(String type, JsonObject packet) {
    if (!open
        || !Set.of(
                "match/queue_status",
                "match/join_queue_done",
                "match/leave_queue_done",
                "match/match_found")
            .contains(type)) return false;
    boolean visible = client.mc.screen instanceof RankedLobbyScreen
        || (client.mc.screen instanceof SalasasaScreen
            && client.page == SalasasaClient.Page.ROOMS
            && client.lobbyTab == SalasasaClient.LobbyTab.MATCH);
    String returned = SalasasaClient.str(packet, "match_request_id", "");
    if (!returned.isEmpty() && returned.equals(pending)) {
      pending = "";
      reconciling = false;
      if (SalasasaClient.flag(packet, "success")) {
        status = RankedLobbyScreen.label(type.equals("match/join_queue_done") ? "joined" : "left");
        serverDetail = "";
      } else {
        serverDetail = SalasasaClient.str(packet, "message", "");
        status = RankedLobbyScreen.label(serverDetail.contains("段位不足") ? "low_rank" : "refused");
      }
    }
    int version = TableTools.integer(packet, "match_revision", revision);
    if (version >= revision) {
      revision = version;
      if (packet.has("my_queues")) {
        joined.clear();
        for (var value : packet.getAsJsonArray("my_queues")) joined.add(value.getAsString());
      } else if (packet.has("my_queue")) {
        joined.clear();
        String one = SalasasaClient.str(packet, "my_queue", "");
        if (!one.isEmpty()) joined.add(one);
      }
      committed =
          SalasasaClient.flag(packet, "match_committed") || type.equals("match/match_found");
      winner = SalasasaClient.str(packet, "match_queue_type", winner);
      if (type.equals("match/queue_status") && reconciling) {
        reconciling = false;
        pending = "";
        status = RankedLobbyScreen.label("synchronized");
      }
    }
    if (packet.has("queue_status")) queues = packet.getAsJsonObject("queue_status");
    if (!type.equals("match/queue_status") && visible) poll();
    if (type.equals("match/match_found")
        && version >= revision
        && committed
        && !client.board.active
        && !visible) client.mc.setScreen(new RankedLobbyScreen(this));
    else if (!visible && !committed && joined.isEmpty() && pending.isEmpty()) open = false;
    refresh();
    return true;
  }

  static String groupOf(String key) {
    if (key.matches("(beginner|intermediate|advanced|mcrpl)_(dongfeng|banzhuang|quanzhuang)"))
      return "guobiao";
    if (key.matches("riichi_(beginner|intermediate|advanced)_(dongfeng|banzhuang)"))
      return "riichi";
    if (key.equals("sichuan_elo_xuezhan")) return "sichuan";
    return "other";
  }

  static boolean playable(String queue) {
    return !groupOf(queue).equals("other");
  }

  void back() {
    if (committed) return;
    if (joined.isEmpty() && pending.isEmpty()) open = false;
    client.show(SalasasaClient.Page.ROOMS);
  }

  void reset() {
    open = committed = reconciling = false;
    pending = winner = serverDetail = "";
    joined.clear();
    queues = new JsonObject();
    revision = -1;
    status = Component.empty();
  }
}
