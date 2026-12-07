package cn.satori.mahjong.client;

import cn.salasasa.platform.SalasasaProtocol;
import cn.salasasa.platform.RankedQueues;
import com.google.gson.*;
import java.util.*;
import net.minecraft.network.chat.Component;

final class RankedLobby {
  final SalasasaClient client;
  final Set<String> joined = new LinkedHashSet<>();
  final Map<String, String> ineligible = new HashMap<>();
  JsonObject queues = new JsonObject();
  private JsonObject loginInfo = new JsonObject();
  String group = "guobiao", pending = "", pendingQueue = "", winner = "", serverDetail = "";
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

  void setLoginInfo(JsonObject info) {
    loginInfo = info == null ? new JsonObject() : info.deepCopy();
    ineligible.clear();
  }

  /**
   * Returns empty string if the player can join the given queue, or a Chinese lock reason
   * (e.g. "段位不足") when either queue_status, login rank, or a previous server rejection blocks it.
   */
  String lockReason(String key, JsonObject stat) {
    if (!playable(key)) return net.minecraft.client.resources.language.I18n.get("salasasa.ranked.unavailable");
    if (key.equals(RankedQueues.DOUBLES)) return "";
    if (stat != null) {
      if ((stat.has("eligible") && !stat.get("eligible").getAsBoolean())
          || (stat.has("can_join") && !stat.get("can_join").getAsBoolean())
          || (stat.has("allow_join") && !stat.get("allow_join").getAsBoolean())
          || (stat.has("locked") && stat.get("locked").getAsBoolean())) {
        String reason = SalasasaClient.str(stat, "reason", SalasasaClient.str(stat, "lock_reason", ""));
        return reason.isBlank() ? net.minecraft.client.resources.language.I18n.get("salasasa.ranked.low_rank") : reason;
      }
    }
    String cached = ineligible.get(key);
    if (cached != null && !cached.isBlank()) return cached;
    int required = requiredGradeLevel(key);
    if (required > 0) {
      int actual = playerGradeLevel(RankedQueues.ALL.get(key).ratingRule());
      boolean qualified = SalasasaClient.flag(loginInfo, "is_" + RankedQueues.ALL.get(key).tier() + "_qualified");
      if (required == 10 && actual >= 17) return net.minecraft.client.resources.language.I18n.get("salasasa.ranked.mid_cap");
      if (actual >= 0 && actual < required && !qualified) return net.minecraft.client.resources.language.I18n.get("salasasa.ranked.low_rank");
    }
    return "";
  }

  boolean eligible(String key, JsonObject stat) {
    return lockReason(key, stat).isEmpty();
  }

  private static int requiredGradeLevel(String key) {
    var queue = RankedQueues.ALL.get(key);
    if (queue == null) return 0;
    return switch (queue.tier()) {
      case "intermediate" -> 10;
      case "advanced" -> 14;
      case "mcrpl" -> 17;
      default -> 0;
    };
  }

  private int playerGradeLevel(String ruleGroup) {
    if (loginInfo == null || loginInfo.size() == 0) return -1;
    String rankName = "";
    if (loginInfo.has("ratings") && loginInfo.get("ratings").isJsonObject()) {
      var ratings = loginInfo.getAsJsonObject("ratings");
      if (ratings.has(ruleGroup) && ratings.get(ruleGroup).isJsonObject()) {
        rankName = SalasasaClient.str(ratings.getAsJsonObject(ruleGroup), "rank_name", "");
      }
    }
    if (rankName.isEmpty() && !ruleGroup.equals("riichi_sanma")) {
      String key = "riichi".equals(ruleGroup) ? "riichi_rank" : "gb_rank";
      rankName = SalasasaClient.str(loginInfo, key, SalasasaClient.str(loginInfo, "rank_name", ""));
    }
    return parseRankLevel(rankName);
  }

  static int parseRankLevel(String rank) {
    if (rank == null || rank.isBlank()) return -1;
    String s = rank.trim();
    if (s.contains("初心") || s.equalsIgnoreCase("beginner")) return 1;
    if (s.endsWith("级")) {
      int kyu = parseChineseOrArabic(s.substring(0, s.length() - 1));
      if (kyu >= 1 && kyu <= 10) return 11 - kyu; // 10级=1 .. 1级=10
    }
    if (s.equals("初段")) return 11;
    if (s.endsWith("段")) {
      int dan = parseChineseOrArabic(s.substring(0, s.length() - 1));
      if (dan >= 1 && dan <= 10) return 10 + dan; // 初段/一段=11 .. 四段=14 .. 七段=17
    }
    if (s.contains("魂天") || s.contains("雀圣") || s.contains("大师") || s.contains("天凤")) return 25;
    return -1;
  }

  private static int parseChineseOrArabic(String text) {
    return switch (text) {
      case "一", "初" -> 1;
      case "二" -> 2;
      case "三" -> 3;
      case "四" -> 4;
      case "五" -> 5;
      case "六" -> 6;
      case "七" -> 7;
      case "八" -> 8;
      case "九" -> 9;
      case "十" -> 10;
      default -> {
        try {
          yield Integer.parseInt(text);
        } catch (NumberFormatException ignored) {
          yield -1;
        }
      }
    };
  }

  void change(String queue, boolean join) {
    if (queue.equals(RankedQueues.DOUBLES)) {
      if (join) client.party.open();
      else client.party.send("cancel");
      return;
    }
    if (!join && queue.isEmpty() && joined.contains(RankedQueues.DOUBLES)) {
      client.party.send("cancel");
      return;
    }
    var stat = queues.has(queue) && queues.get(queue).isJsonObject() ? queues.getAsJsonObject(queue) : null;
    if (!pending.isEmpty() || committed || join && (joined.size() >= 4 || !eligible(queue, stat))) return;
    var request = SalasasaProtocol.rankedQueue(queue, join);
    pending = request.get("match_request_id").getAsString();
    pendingQueue = join ? queue : "";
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
                "match/match_found", "party/state", "party/get", "party/cancel", "party/queue", "party/leave")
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
        boolean lowRank = serverDetail.contains("段位不足") || serverDetail.contains("准入") || serverDetail.contains("资格");
        if (lowRank && !pendingQueue.isEmpty()) {
          ineligible.put(pendingQueue, "段位不足");
        }
        status = RankedLobbyScreen.label(lowRank ? "low_rank" : "refused");
      }
      pendingQueue = "";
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
      if (type.equals("match/match_found")) {
        if (!committed) TableCalls.play("ui.match_found", .4f);
        committed = true;
      }
      else if (packet.has("match_committed")) committed = SalasasaClient.flag(packet, "match_committed");
      winner = SalasasaClient.str(packet, "match_queue_type", winner);
      if (packet.has("queue_status")) queues = packet.getAsJsonObject("queue_status");
      if (type.equals("match/queue_status") && reconciling) {
        reconciling = false;
        pending = "";
        status = RankedLobbyScreen.label("synchronized");
      }
    }
    if (type.startsWith("match/") && !type.equals("match/queue_status") && visible) poll();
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
    return RankedQueues.group(key);
  }

  static boolean playable(String queue) {
    return switch (groupOf(queue)) {
      case "other" -> false;
      default -> true;
    };
  }

  void back() {
    if (committed) return;
    if (joined.isEmpty() && pending.isEmpty()) open = false;
    client.show(SalasasaClient.Page.ROOMS);
  }

  void reset() {
    open = committed = reconciling = false;
    pending = pendingQueue = winner = serverDetail = "";
    joined.clear();
    ineligible.clear();
    queues = new JsonObject();
    revision = -1;
    status = Component.empty();
  }
}
