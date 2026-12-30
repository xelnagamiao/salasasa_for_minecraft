package cn.salasasa.platform;

import cn.satori.mahjong.protocol.SalasasaTableLayout;
import com.google.gson.*;
import java.util.*;

/**
 * The platform's game_title / game_round format is shared by cloud records and delayed spectators.
 */
public final class RecordedTable {
  private final String id;
  private final String rule;
  private final JsonObject title;
  private final TreeMap<Integer, JsonObject> rounds = new TreeMap<>();
  private final boolean riichi, blood, hongque;
  private final int playerCount;

  public RecordedTable(String id, JsonObject payload) {
    this.id = id;
    title = payload.getAsJsonObject("game_title");
    rule = title.get("rule").getAsString();
    riichi = rule.equals("riichi");
    hongque = rule.equals("hongque");
    var subRule = title.get("sub_rule");
    playerCount = subRule != null && !subRule.isJsonNull() && subRule.getAsString().equals("riichi/sanma") ? 3 : 4;
    blood = title.has("blood_battle") ? flag(title, "blood_battle") : rule.equals("sichuan");
    JsonObject rules = title.deepCopy();
    rules.addProperty("room_rule", rule);
    if (title.has("player_count")) rules.add("max_player", title.get("player_count"));
    if (!LobbyRules.supported(rules))
      throw new IllegalArgumentException("Unsupported record rules");
    for (var entry : payload.getAsJsonObject("game_round").entrySet()) {
      var round = entry.getValue().getAsJsonObject();
      int key =
          round.has("round_index")
              ? round.get("round_index").getAsInt()
              : Integer.parseInt(entry.getKey().replace("round_index_", ""));
      putRound(key, round);
    }
    if (rounds.isEmpty()) throw new IllegalArgumentException("No released rounds");
  }

  private void putRound(int key, JsonObject round) {
    for (int i = 0; i < playerCount; i++)
      if (!round.has("p" + i + "_tiles"))
        throw new IllegalArgumentException("Missing recorded hand");
    if (!round.has("action_ticks")) round.add("action_ticks", new JsonArray());
    rounds.put(key, round);
  }

  public void update(JsonArray updates) {
    for (var raw : updates) {
      var update = raw.getAsJsonObject();
      int round = update.get("round_index").getAsInt();
      switch (update.get("type").getAsString()) {
        case "new_round" -> putRound(round, update.getAsJsonObject("round_data"));
        case "ticks" ->
            rounds
                .get(round)
                .getAsJsonArray("action_ticks")
                .addAll(update.getAsJsonArray("new_ticks"));
        default -> throw new IllegalArgumentException("Unknown spectator change");
      }
    }
  }

  public int roundCount() {
    return rounds.size();
  }

  public int playerCount() { return playerCount; }

  public boolean riichi() { return riichi; }

  private JsonObject round(int index) {
    return rounds.values().stream().skip(index).findFirst().orElseThrow();
  }

  public int playerSeat(int roundIndex, int player) {
    return ints(round(roundIndex).get("seats"), 0, 1, 2, 3)[player];
  }

  public String playerName(int player) {
    var name = title.get("p" + player + "_name");
    return name == null || name.isJsonNull() || name.getAsString().isBlank()
        ? "#" + (player + 1) : name.getAsString();
  }

  public String playerIdentity(int player) {
    var uid = title.get("p" + player + "_uid");
    return uid == null || uid.isJsonNull() ? playerName(player) : playerName(player) + "  #" + uid.getAsString();
  }

  public int steps(int index) {
    return round(index).getAsJsonArray("action_ticks").size();
  }

  public JsonArray event(int index, int step) {
    return step == 0
        ? new JsonArray()
        : round(index).getAsJsonArray("action_ticks").get(step - 1).getAsJsonArray();
  }

  public record ActionCue(int seat, String action, String sound) {}

  /** A tactical call step only announces the player's intention. State.apply leaves the tiles intact. */
  public Optional<ActionCue> actionCue(int index, int step, int turn) {
    if (step < 1 || step > steps(index)) return Optional.empty();
    var tick = event(index, step);
    String kind = str(tick, 0);
    int seat = switch (kind) {
      case "ca", "nuki", "riichi" -> num(tick, 1);
      case "bd", "bh", "p", "cl", "cm", "cr", "g" -> num(tick, 2);
      default -> turn;
    };
    if (seat < 0 || seat >= playerCount) return Optional.empty();
    String action = kind.equals("ca") ? str(tick, 2) : kind;
    var presentation = TableActionCatalog.resolve(action, rule);
    String sound = presentation != null ? TableCallSound.voice(presentation, rule) : switch (action) {
      case "bd" -> "tile.draw";
      case "d", "gd", "nd" -> "tile.draw";
      case "c" -> "tile.discard";
      default -> "";
    };
    return presentation != null || !sound.isEmpty()
        ? Optional.of(new ActionCue(seat, action, sound)) : Optional.empty();
  }

  /** One pass over a released watch update so ordered announcements can be played together. */
  public List<ActionCue> watchCalls(int index, int fromStep, int toStep) {
    var round = round(index);
    var state = new State(round);
    var calls = new ArrayList<ActionCue>();
    for (int step = 1; step <= toStep; step++) {
      if (step >= fromStep) actionCue(index, step, state.turn)
          .filter(cue -> TableActionCatalog.resolve(cue.action(), rule) != null).ifPresent(calls::add);
      state.apply(event(index, step));
    }
    return calls;
  }

  public JsonObject frame(int index, int step, int viewer) {
    JsonObject round = round(index);
    State s = new State(round);
    int[] scores = new int[playerCount];
    Arrays.fill(scores, integer(title, "starting_score", playerCount == 3 ? 35000 : 0));
    int[] individual = ints(title.get("starting_scores"));
    if (individual.length == playerCount) System.arraycopy(individual, 0, scores, 0, playerCount);
    for (var previous : rounds.values()) {
      if (previous == round) break;
      int[] order = ints(previous.get("seats"), 0, 1, 2, 3);
      for (var raw : previous.getAsJsonArray("action_ticks"))
        scoreEvent(raw.getAsJsonArray(), scores, order);
    }
    int[] order = ints(round.get("seats"), 0, 1, 2, 3);
    JsonArray ticks = round.getAsJsonArray("action_ticks");
    for (int i = 0; i < Math.min(step, ticks.size()); i++) {
      JsonArray action = ticks.get(i).getAsJsonArray();
      s.apply(action);
      scoreEvent(action, scores, order);
      String kind = str(action, 0);
      if ((kind.equals("liuju") || kind.equals("blood")) && str(action, 1).equals("final")
          && action.size() > 2) {
        int[] absolute = ints(action.get(2));
        if (absolute.length == playerCount) for (int orig = 0; orig < playerCount; orig++) scores[orig] = absolute[order[orig]];
      }
      if (riichi && kind.equals("end") && index == roundCount() - 1) {
        int[] finalScores = ints(title.get("riichi_final_scores"));
        if (finalScores.length == playerCount) {
          scores = finalScores;
          s.sticks = integer(title, "riichi_final_sticks", s.sticks);
        }
      }
    }
    var info = title.deepCopy();
    info.addProperty("room_rule", title.get("rule").getAsString());
    info.addProperty("gamestate_id", id);
    info.addProperty("current_round", integer(round, "current_round", index + 1));
    info.addProperty("max_round", integer(title, "max_round", 1));
    info.addProperty("dealer_index", integer(round, "dealer_index", 0));
    info.addProperty("action_tick", step);
    info.addProperty("view_player_index", viewer);
    info.addProperty("current_player_index", s.turn);
    info.addProperty("tile_count", Math.max(0, s.remaining - s.wuhanReserve));
    info.addProperty("riichi_sticks", s.sticks);
    info.addProperty(
        "honba", round.has("riichi") ? integer(round.getAsJsonObject("riichi"), "honba", 0) : 0);
    info.add("dora_indicators", array(s.dora));
    if (s.regionalInfo != null) {
      if (rule.equals("wuhan")) s.regionalInfo.addProperty("wall_reserve", s.wuhanReserve);
      info.add(rule + "_info", s.regionalInfo);
    }
    var players = new JsonArray();
    for (int orig = 0; orig < playerCount; orig++) {
      int seat = order[orig];
      var hand = s.seats[seat];
      var row = new JsonObject();
      row.addProperty("player_index", seat);
      row.addProperty("original_player_index", orig);
      row.addProperty("user_id", integer(title, "p" + orig + "_uid", -1));
      row.addProperty("username", playerName(orig));
      row.addProperty("score", scores[orig]);
      row.addProperty("has_draw_slot", hand.draw);
      row.add("hand_tiles", array(hand.hand));
      row.add("discard_tiles", array(hand.river));
      row.add("huapai_list", array(hand.flowers));
      row.add("combination_mask", hand.melds);
      row.add("discard_riichi_flags", hand.sideways);
      row.add("discard_moqie_flags", hand.drawnDiscards);
      row.add("combination_moqie_flags", hand.claimedDrawnDiscards);
      row.addProperty("riichi_accepted", hand.riichi);
      row.addProperty("is_hu", hand.won);
      row.addProperty("dingque_suit", hand.suit);
      players.add(row);
    }
    info.add("players_info", players);
    var packet = new JsonObject();
    packet.addProperty("type", "spectator/record_frame");
    packet.add("game_info", info);
    return packet;
  }

  private static void scoreEvent(JsonArray a, int[] scores, int[] order) {
    String kind = str(a, 0);
    int idx =
        switch (kind) {
          case "hu_self", "hu_first", "hu_second", "hu_third" -> 4;
          case "hu_riichi" -> 6;
          case "ryuukyoku" -> 2;
          case "shuhewei" -> 2;
          case "liuju", "blood" ->
              switch (str(a, 1)) {
                case "settle_hu" -> 6;
                case "chajiao" -> 5;
                case "settle_gang", "cha_refund" -> 2;
                default -> -1;
              };
          default -> -1;
        };
    if (kind.equals("riichi"))
      for (int i = 0; i < scores.length; i++) {
        if (order[i] == num(a, 1)) scores[i] -= 1000;
      }
    if ((kind.equals("beijing") || kind.equals("nanchang")) && str(a, 1).equals("state") && a.size() > 3) {
      int[] absolute = ints(a.get(3));
      if (absolute.length == scores.length) for (int i = 0; i < scores.length; i++) scores[i] = absolute[order[i]];
    }
    if (idx >= 0 && idx < a.size() && a.get(idx).isJsonArray()) {
      int[] delta = ints(a.get(idx));
      if (delta.length == scores.length) for (int i = 0; i < scores.length; i++) scores[i] += delta[order[i]];
    }
    for (int i = 1; i + scores.length < a.size(); i++)
      if (str(a, i).equals("gs")) {
        for (int j = 0; j < scores.length; j++) scores[j] += num(a, i + 1 + order[j]);
      }
  }

  private static final class Hand {
    final List<Integer> hand = new ArrayList<>(),
        river = new ArrayList<>(),
        flowers = new ArrayList<>();
    final JsonArray melds = new JsonArray(), sideways = new JsonArray(), drawnDiscards = new JsonArray();
    final JsonArray claimedDrawnDiscards = new JsonArray();
    boolean draw, riichi, won;
    int suit;
  }

  private final class State {
    final Hand[] seats = {new Hand(), new Hand(), new Hand(), new Hand()};
    final List<Integer> dora = new ArrayList<>();
    JsonObject regionalInfo;
    int wuhanReserve;
    int turn, lastDiscard = -1, lastWinnable, lastKong = -1, remaining, sticks, initialSticks;

    State(JsonObject round) {
      turn = integer(round, "start_player_index", 0);
      var wall = round.getAsJsonArray("tiles_list");
      remaining = wall == null ? 0 : Math.max(0, wall.size() - ProjectedWall.reservedTiles(rule));
      regionalInfo = switch (rule) {
        case "beijing", "nanchang" -> HongqueWire.object(round, rule);
        case "wuhan" -> HongqueWire.object(round, "wuhan_info");
        default -> null;
      };
      if (regionalInfo != null) regionalInfo = regionalInfo.deepCopy();
      if (rule.equals("wuhan")) wuhanReserve = 10;
      if (riichi) {
        var field = round.getAsJsonObject("riichi");
        int marker = field == null ? 0 : integer(field, "dora_marker", 0);
        if (marker >= 10) dora.add(marker);
        else if (wall != null && wall.size() >= 6) dora.add(wall.get(wall.size() - 6).getAsInt());
        initialSticks = sticks = field == null ? 0 : integer(field, "riichi_sticks", 0);
      }
      int[] suits = ints(round.get("dingque_suits"));
      for (int i = 0; i < playerCount; i++) {
        for (int tile : ints(round.get("p" + i + "_tiles"))) seats[i].hand.add(tile);
        seats[i].draw = seats[i].hand.size() == (hongque ? 12 : 14);
        if (suits.length == 4) seats[i].suit = suits[i];
        else if (round.has("dingque_suits") && round.get("dingque_suits").isJsonObject())
          seats[i].suit = integer(round.getAsJsonObject("dingque_suits"), String.valueOf(i), 0);
      }
    }

    int next(int player) {
      for (int distance = 1; distance <= playerCount; distance++) {
        int seat = (player + distance) % playerCount;
        if (!blood || !seats[seat].won) return seat;
      }
      return player;
    }

    void apply(JsonArray a) {
      String kind = str(a, 0);
      int tile = num(a, 1);
      Hand h = seats[turn];
      switch (kind) {
        case "beijing", "nanchang", "wuhan" -> applyRegional(a, kind);
        case "reset" -> turn = tile;
        case "bd", "d", "gd", "nd" -> {
          if (kind.equals("bd")) turn = num(a, 2);
          seats[turn].hand.add(tile);
          seats[turn].draw = true;
          remaining = Math.max(0, remaining - 1);
          if (kind.equals("gd") && rule.equals("wuhan") && !flag(regionalInfo, "sea"))
            wuhanReserve = wuhanReserve == 10 ? 9 : 10;
        }
        case "c" -> {
          remove(h.hand, tile, str(a, 2).equals("T"));
          h.river.add(tile);
          h.sideways.add(str(a, 3).equals("H"));
          h.drawnDiscards.add(str(a, 2).equals("T"));
          h.draw = false;
          lastDiscard = turn;
          lastWinnable = tile;
          lastKong = -1;
          turn = next(turn);
        }
        case "bh" -> {
          turn = num(a, 2);
          h = seats[turn];
          remove(h.hand, tile, str(a, 3).equals("T"));
          h.flowers.add(tile);
          h.draw = false;
        }
        case "nuki" -> {
          turn = tile;
          h = seats[turn];
          int north = num(a, 2);
          remove(h.hand, north, str(a, 3).equals("T"));
          h.flowers.add(north);
          h.draw = false;
        }
        case "p", "cl", "cm", "cr", "g" -> {
          turn = num(a, 2);
          h = seats[turn];
          int[] needed =
              switch (kind) {
                case "g" -> new int[] {tile, tile, tile};
                case "cl" -> new int[] {tile - 2, tile - 1};
                case "cm" -> new int[] {tile - 1, tile + 1};
                case "cr" -> new int[] {tile + 1, tile + 2};
                default -> new int[] {tile, tile};
              };
          for (int n = 0; n < needed.length; n++) {
            if (3 + n < a.size() && numeric(a.get(3 + n))) needed[n] = num(a, 3 + n);
            needed[n] = remove(h.hand, needed[n], false);
          }
          var mask = new JsonArray();
          int at = hongque ? 0 : SalasasaTableLayout.claimedTileSlot(turn, lastDiscard, needed.length + 1);
          for (int i = 0, j = 0; i < needed.length + 1; i++) {
            mask.add(i == at ? 1 : 0);
            mask.add(i == at ? tile : needed[j++]);
          }
          h.melds.add(mask);
          h.claimedDrawnDiscards.add(takeDiscard());
          h.draw = false;
          lastWinnable = 0;
          lastKong = -1;
        }
        case "ag" -> {
          var mask = new JsonArray();
          for (int i = 0; i < 4; i++) {
            int real = 3 + i < a.size() && numeric(a.get(3 + i)) ? num(a, 3 + i) : tile;
            mask.add(2);
            mask.add(remove(h.hand, real, false));
          }
          h.melds.add(mask);
          h.claimedDrawnDiscards.add(false);
          h.draw = false;
        }
        case "jg" -> {
          if (hongque) {
            extendHongqueMeld(a, h, tile);
            break;
          }
          int real = 3 < a.size() && numeric(a.get(3)) ? num(a, 3) : tile;
          real = remove(h.hand, real, str(a, 2).equals("T"));
          lastWinnable = real;
          lastKong = turn;
          boolean upgraded = false;
          for (var m : h.melds) {
            var meld = m.getAsJsonArray();
            if (meld.size() != 6 || normal(num(meld, 1)) != normal(tile)
                || normal(num(meld, 3)) != normal(tile) || normal(num(meld, 5)) != normal(tile)) continue;
            for (int k = 0; k < meld.size(); k += 2) {
              if (num(meld, k) != 1) continue;
              meld.asList().add(k, new JsonPrimitive(3));
              meld.asList().add(k + 1, new JsonPrimitive(real));
              upgraded = true;
              break;
            }
            if (upgraded) break;
          }
          if (!upgraded) {
            h.melds.add(array(List.of(0, tile, 3, real, 1, tile, 0, tile)));
            h.claimedDrawnDiscards.add(false);
          }
          h.draw = false;
        }
        case "rk" -> {
          turn = tile;
          boolean fromDraw = num(a, 3) != 0;
          lastWinnable = remove(seats[turn].hand, num(a, 2), fromDraw);
          lastKong = turn;
          if (fromDraw) seats[turn].draw = false;
        }
        case "dora" -> dora.add(tile);
        case "liuju", "blood" -> {
          if (str(a, 1).equals("reveal_hu") && a.size() >= 3) {
            var hands = a.get(2);
            if (hands.isJsonPrimitive()) hands = JsonParser.parseString(hands.getAsString());
            if (hands.isJsonObject()) for (int seat = 0; seat < 4; seat++) {
              var shown = hands.getAsJsonObject().get(String.valueOf(seat));
              if (shown == null || !shown.isJsonArray()) continue;
              seats[seat].hand.clear();
              for (int value : ints(shown)) seats[seat].hand.add(value);
            }
          }
        }
        case "riichi" -> {
          seats[tile].riichi = true;
          sticks++;
        }
        case "hu_self", "hu_first", "hu_second", "hu_third", "hu_riichi" -> {
          boolean japanese = kind.equals("hu_riichi");
          boolean wrongWin = a.size() > (japanese ? 5 : 3) && a.get(japanese ? 5 : 3).isJsonArray()
              && a.get(japanese ? 5 : 3).getAsJsonArray().contains(new JsonPrimitive("错和"));
          boolean self = (japanese ? str(a, 2) : kind).equals("hu_self");
          Hand winner = seats[tile];
          int winningTile = !japanese && num(a, 5) >= 10 ? num(a, 5) : lastWinnable;
          if (japanese && wrongWin) sticks = initialSticks;
          else if (japanese && num(a, 11) > 0) sticks = 0;
          if (wrongWin) break;
          if (!self && !blood && !winner.won && winningTile >= 10 && !(winningTile >= 51 && winningTile <= 58)) {
            if (winner.draw && !winner.hand.isEmpty()) cn.satori.mahjong.Java17Compat.removeLast(winner.hand);
            winner.hand.add(winningTile);
            winner.draw = true;
            if (hongque && lastKong < 0) {
              takeDiscard();
              lastDiscard = -1;
            }
          }
          winner.won = true;
          if (blood) {
            if (kind.equals("hu_self") && seats[tile].hand.size() % 3 == 2)
              cn.satori.mahjong.Java17Compat.removeLast(seats[tile].hand);
            seats[tile].draw = false;
            if (a.size() > 5 && numeric(a.get(5))) seats[tile].flowers.add(num(a, 5));
            if (!self && lastKong < 0 && (num(a, 8) == 1 || num(a, 6) == 0)) takeDiscard();
            turn = next(tile);
          }
        }
      }
    }

    private void applyRegional(JsonArray action, String kind) {
      if (!rule.equals(kind)) return;
      String operation = str(action, 1);
      if (operation.equals("state") && action.size() > 2 && action.get(2).isJsonObject()) {
        var state = action.get(2).getAsJsonObject();
        if (kind.equals("wuhan") && !flag(regionalInfo, "sea") && flag(state, "sea"))
          wuhanReserve = Math.max(0, remaining - 4);
        regionalInfo = state.deepCopy();
      } else if (kind.equals("wuhan") && operation.equals("sea")) {
        if (regionalInfo == null) regionalInfo = new JsonObject();
        regionalInfo.addProperty("sea", true);
        wuhanReserve = Math.max(0, num(action, 2) - 4);
      } else if (kind.equals("wuhan") && operation.equals("indicator")) {
        if (regionalInfo == null) regionalInfo = new JsonObject();
        regionalInfo.addProperty("indicator", num(action, 2));
        remaining = Math.max(0, remaining - 1);
      } else if (kind.equals("nanchang") && operation.equals("meld") && action.size() > 3
          && action.get(3).isJsonArray()) {
        int seat = num(action, 2);
        if (seat >= 0 && seat < playerCount && !seats[seat].melds.isEmpty())
          seats[seat].melds.set(seats[seat].melds.size() - 1, action.get(3));
      }
    }

    private void extendHongqueMeld(JsonArray tick, Hand hand, int tile) {
      int meldIndex = tick.size() > 3 && numeric(tick.get(3)) ? num(tick, 3) : -1;
      if (meldIndex < 0 || meldIndex >= hand.melds.size())
        throw new IllegalArgumentException("Missing recorded Hongque kong target");
      var meld = hand.melds.get(meldIndex).getAsJsonArray();
      int[] additions = tick.size() > 4 ? ints(tick.get(4), tile) : new int[] {tile};
      boolean fromDraw = str(tick, 2).equals("T");
      for (int added : additions) {
        meld.add(0);
        meld.add(remove(hand.hand, added, fromDraw));
        if (fromDraw) hand.draw = false;
        fromDraw = false;
      }
    }

    boolean takeDiscard() {
      if (lastDiscard < 0) return false;
      Hand h = seats[lastDiscard];
      if (h.river.isEmpty()) return false;
      cn.satori.mahjong.Java17Compat.removeLast(h.river);
      h.sideways.remove(h.sideways.size() - 1);
      return h.drawnDiscards.remove(h.drawnDiscards.size() - 1).getAsBoolean();
    }
  }

  private static int remove(List<Integer> tiles, int wanted, boolean fromDraw) {
    if (fromDraw && !tiles.isEmpty() && normal(cn.satori.mahjong.Java17Compat.last(tiles)) == normal(wanted)) return cn.satori.mahjong.Java17Compat.removeLast(tiles);
    int i = tiles.indexOf(wanted);
    if (i < 0)
      for (int n = 0; n < tiles.size(); n++)
        if (normal(wanted) == normal(tiles.get(n))) {
          i = n;
          break;
        }
    if (i < 0) throw new IllegalArgumentException("Recorded tile missing: " + wanted);
    return tiles.remove(i);
  }

  private static int normal(int tile) {
    return switch (tile) {
      case 105 -> 15;
      case 205 -> 25;
      case 305 -> 35;
      default -> tile;
    };
  }

  private static int integer(JsonObject j, String key, int fallback) {
    return j.has(key) && !j.get(key).isJsonNull() ? j.get(key).getAsInt() : fallback;
  }

  private static boolean flag(JsonObject j, String key) {
    return j != null && j.has(key) && !j.get(key).isJsonNull() && j.get(key).getAsBoolean();
  }

  private static boolean numeric(JsonElement v) {
    return v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber();
  }

  private static int[] ints(JsonElement e, int... fallback) {
    if (e == null || !e.isJsonArray()) return fallback;
    return e.getAsJsonArray().asList().stream().mapToInt(JsonElement::getAsInt).toArray();
  }

  private static JsonArray array(List<Integer> list) {
    var a = new JsonArray();
    list.forEach(a::add);
    return a;
  }

  private static String str(JsonArray a, int i) {
    return i < a.size() && a.get(i).isJsonPrimitive() ? a.get(i).getAsString() : "";
  }

  private static int num(JsonArray a, int i) {
    return i < a.size() && numeric(a.get(i)) ? a.get(i).getAsInt() : 0;
  }
}
