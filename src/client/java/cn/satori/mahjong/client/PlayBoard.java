package cn.satori.mahjong.client;

import cn.salasasa.platform.PlatformText;

import static cn.salasasa.platform.PlatformText.tr;

import cn.salasasa.platform.ProjectedWall;
import cn.salasasa.platform.BoardPerspective;
import cn.salasasa.platform.HongqueTiles;
import cn.salasasa.platform.HongqueWire;
import cn.salasasa.platform.QuickActionPolicy;
import cn.salasasa.platform.RecordedTable;
import cn.salasasa.platform.RuleCatalog;
import cn.salasasa.platform.SalasasaProtocol;
import cn.salasasa.platform.TableActionCatalog;
import cn.salasasa.platform.TableCallSound;
import cn.satori.mahjong.protocol.TableCenter;
import cn.satori.mahjong.protocol.TableAnnouncements;
import cn.satori.mahjong.protocol.TableLayout;
import cn.satori.mahjong.protocol.TableOrientation;
import cn.satori.mahjong.protocol.TableScene;
import cn.satori.mahjong.protocol.TableScene.Tile;
import cn.satori.mahjong.protocol.SalasasaTableLayout;
import cn.satori.mahjong.protocol.SichuanRobbedKong;
import cn.satori.mahjong.protocol.TableWall;
import cn.satori.mahjong.protocol.TileGeometry;

import com.google.gson.*;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Recipient-specific OMU table projection. Never synthesizes another player's tile identities. */
final class PlayBoard {
    private final SalasasaClient client;
    final PlayHints presentation = new PlayHints();
    final TableStickers stickers = new TableStickers();
    private final HandHints hints = new HandHints();
    private final SichuanBoard sichuan = new SichuanBoard();
    private List<Integer> teamBySeat = List.of();
    private String teamScore = "";
    private boolean fanTips, countTips, hintsDirty;
    private int minimumFan;
    private JsonObject hintRules = new JsonObject();
    boolean active;
    String id = "";
    int viewer;
    private int playerCount = 4;
    private List<Integer> physicalChairs = List.of();
    private boolean qingque, unlimited, withdrew;
    private boolean endingUnlimited;
    private int unlimitedRevision = -1;
    private int hongqueVersion = -1, hongqueEvent = -1, hongqueResultRound = -1;
    private JsonArray hongqueCandidates = new JsonArray();
    private final ArrayDeque<JsonObject> hongqueResults = new ArrayDeque<>();
    private long version;
    private int honba, sticks, dealer;
    private TableScene scene = new TableScene();
    private final ProjectedWall wall = new ProjectedWall();
    private boolean firstActionAfterSnapshot;
    private final TableCalls calls = new TableCalls();

    TableScene scene() {
        return scene;
    }

    private int turn, remaining, round, maxRound, tick, target;
    private int wuhanPhysicalRemaining, wuhanReserve;
    private String channel = "GB", status = "", result = "", resultId = "";
    private JsonObject regionalInfo = new JsonObject();
    private RoundResultPanel roundResult;
    private SichuanSettlementLedger sichuanLedger;
    private final ArrayDeque<JsonObject> sichuanResults = new ArrayDeque<>();
    private long sichuanRevealUntil;
    private List<String> resultsBeforeStandings = List.of();
    private List<String> finalRanks = List.of();
    private boolean choosingRiichi, choosingChi, ended, declareTenpai = true;
    private final LinkedHashSet<Integer> tenhouSelected = new LinkedHashSet<>();
    private int hoveredHandIndex = -1;
    private int lastSentHoverIndex = -1;
    private String displayedHand = "";
    private final BitSet readySeats = new BitSet(4);
    private boolean waitingForReady;
    private int lastDiscardSeat = -1;
    private int dragStartIndex = -1;
    private double dragStartX, dragStartY;
    private boolean draggingHand;
    private long lastDragPacket;
    private final HandDragPreview handDrag = new HandDragPreview();
    private final boolean[] mutedStickers = new boolean[4];
    private int seatMenuOpen = -1;
    private long lastCountdownSecond = -1;
    private int lastDecisionSoundTick = -1;
    private String lastDealtKey = "";
    private boolean openingControlsHidden;
    private boolean autoSort = true, autoFlower = true, autoWin, autoPass, autoCut, timeoutHosted;
    private int discardSelection = -1;
    private boolean handAsk, hasFlowers, quickControlsCollapsed = true;
    private final QuickActionPolicy.DrawWindow drawWindow = new QuickActionPolicy.DrawWindow();
    private int actionRows;
    private boolean pendingHandSync;
    private long handSyncAfter, waitingForAskSince;
    private long autoAfter;
    boolean finished() { return ended; }
    List<String> finalRanks() { return finalRanks; }
    private long actionDeadline;
    private long pausedAt;
    private int stepTime;
    private List<String> options = List.of();
    private List<Integer> dora = List.of();
    private JsonObject ask = new JsonObject();
    private final Seat[] seats = {new Seat(), new Seat(), new Seat(), new Seat()};

    PlayBoard(SalasasaClient client) {
        this.client = client;
    }

    private static final class Seat {
        String name = "";
        int uid = -1, original = -1;
        Integer localBotKind;
        String displayName() { return PlatformText.playerName(localBotKind == null ? uid : localBotKind, name); }
        int score, missingSuit;
        int bloodWinTile = -1;
        boolean bloodWinSelfDraw;
        int sortedPrefix;
        boolean draw, stick, revealed, won, peida, emptySeat, pendingRiichiHorizontal;
        int handRevision = -1;
        List<Integer> handOrder = List.of();
        List<Integer> hand = new ArrayList<>(),
                river = new ArrayList<>(),
                flowers = new ArrayList<>();
        List<Boolean> sideways = new ArrayList<>();
        List<List<Integer>> melds = new ArrayList<>();

        void removeHandTile(int index) {
            hand.remove(index);
            if (!handOrder.isEmpty())
                handOrder = handOrder.stream().filter(i -> i != index).map(i -> i > index ? i - 1 : i).toList();
            if (index < sortedPrefix) sortedPrefix--;
        }

        void appendHandTile(int tile) {
            if (!handOrder.isEmpty()) {
                var order = new ArrayList<>(handOrder);
                order.add(hand.size());
                handOrder = List.copyOf(order);
            }
            hand.add(tile);
        }
    }

    static int number(JsonObject j, String k, int def) {
        return j.has(k) && !j.get(k).isJsonNull() ? j.get(k).getAsInt() : def;
    }

    static boolean bool(JsonObject j, String k) {
        return j.has(k) && !j.get(k).isJsonNull() && j.get(k).getAsBoolean();
    }

    static String text(JsonObject j, String k) {
        return SalasasaClient.str(j, k, "");
    }

    static List<Integer> ints(JsonObject j, String k) {
        List<Integer> out = new ArrayList<>();
        if (j.has(k) && j.get(k).isJsonArray())
            for (JsonElement v : j.getAsJsonArray(k)) out.add(v.getAsInt());
        return out;
    }

    static List<String> strings(JsonObject j, String k) {
        List<String> out = new ArrayList<>();
        if (j.has(k) && j.get(k).isJsonArray())
            for (JsonElement v : j.getAsJsonArray(k)) out.add(v.getAsString());
        return out;
    }

    String seatName(int i) { return i >= 0 && i < 4 ? (seats[i].emptySeat ? tr("salasasa.ui.empty_seat") : seats[i].displayName()) : ""; }
    int seatScore(int i) { return i >= 0 && i < 4 ? seats[i].score : 0; }
    int seatOriginalIndex(int i) { return i >= 0 && i < 4 ? seats[i].original : i; }
    int seatUid(int i) { return i >= 0 && i < 4 ? seats[i].uid : -1; }
    boolean isEmptySeat(int i) { return i >= 0 && i < 4 && seats[i].emptySeat; }
    boolean isBotSeat(int i) {
        if (i < 0 || i >= 4 || seats[i].emptySeat) return false;
        var seat = seats[i];
        return seat.localBotKind == null ? seat.uid >= 0 && seat.uid <= 10 : seat.localBotKind >= 0;
    }
    boolean isStickerMuted(int i) { return i >= 0 && i < 4 && mutedStickers[i]; }
    void toggleMuteSticker(int i) {
        if (i < 0 || i >= 4) return;
        mutedStickers[i] = !mutedStickers[i];
        if (mutedStickers[i]) stickers.clearSeat(i);
    }
    int seatMenuOpen() { return seatMenuOpen; }
    void closeSeatMenu() { seatMenuOpen = -1; }
    void openSeatMenu(int seat) { seatMenuOpen = seatMenuOpen == seat ? -1 : seat; }

    String reactionDiscardKey() {
        if (!active || ended || pausedAt != 0 || handAsk || options.isEmpty() || target <= 0) return null;
        if (lastDiscardSeat >= 0 && lastDiscardSeat < 4 && lastDiscardSeat != viewer) {
            Seat s = seats[lastDiscardSeat];
            if (!s.river.isEmpty() && normal(cn.satori.mahjong.Java17Compat.last(s.river)) == normal(target)) {
                return "river-" + lastDiscardSeat + "-" + (s.river.size() - 1);
            }
        }
        for (int i = 0; i < 4; i++) {
            if (i == viewer) continue;
            Seat s = seats[i];
            if (!s.river.isEmpty() && normal(cn.satori.mahjong.Java17Compat.last(s.river)) == normal(target)) {
                return "river-" + i + "-" + (s.river.size() - 1);
            }
        }
        return null;
    }

    int anyOtherRiverTile() {
        if (lastDiscardSeat >= 0 && lastDiscardSeat < 4 && lastDiscardSeat != viewer
                && !seats[lastDiscardSeat].river.isEmpty()) {
            return cn.satori.mahjong.Java17Compat.last(seats[lastDiscardSeat].river);
        }
        for (int i = 0; i < 4; i++) {
            if (i != viewer && !seats[i].river.isEmpty()) return cn.satori.mahjong.Java17Compat.last(seats[i].river);
        }
        return 0;
    }
    List<Integer> seatHand(int i) { return i >= 0 && i < 4 ? seats[i].hand : List.of(); }
    boolean seatHasDrawSlot(int seat) { return seats[seat].draw; }
    List<Integer> seatFlowers(int i) { return i >= 0 && i < 4 ? seats[i].flowers : List.of(); }
    List<Integer> currentDora() { return dora; }
    String resultTitle(String huClass) { return title(huClass); }
    List<List<Integer>> seatMeldsTiles(int i) {
        if (i < 0 || i >= 4) return List.of();
        List<List<Integer>> out = new ArrayList<>();
        for (var mask : seats[i].melds) {
            List<Integer> group = new ArrayList<>();
            for (int k = 1; k < mask.size(); k += 2) {
                if (mask.get(k - 1) != 4) group.add(mask.get(k));
            }
            if (!group.isEmpty()) out.add(group);
        }
        return out;
    }

    void clear() {
        clearRecordCues();
        stickers.clear();
        hongqueVersion = hongqueEvent = hongqueResultRound = -1;
        clearRound();
    }

    private void clearRound() {
        drawWindow.reset();
        openingControlsHidden = false;
        clearDiscardSelection();
        dragStartIndex = -1;
        draggingHand = false;
        handDrag.clear();
        active = false;
        hongqueCandidates = new JsonArray();
        hongqueResults.clear();
        choosingRiichi = false;
        choosingChi = false;
        tenhouSelected.clear();
        hoveredHandIndex = -1;
        lastSentHoverIndex = -1;
        lastDiscardSeat = -1;
        readySeats.clear();
        waitingForReady = false;
        lastCountdownSecond = -1;
        lastDecisionSoundTick = -1;
        presentation.tenhouState(false, -1, List.of(), List.of());
        ended = false;
        id = "";
        options = List.of();
        status = "";
        result = "";
        resultId = "";
        roundResult = null;
        sichuanLedger = null;
        sichuanResults.clear();
        sichuanRevealUntil = 0;
        resultsBeforeStandings = List.of();
        finalRanks = List.of();
        actionDeadline = 0;
        pausedAt = 0;
        pendingHandSync = false;
        waitingForAskSince = 0;
        hints.clear();
        sichuan.reset("");
        teamBySeat = List.of();
        teamScore = "";
    }

    static int face(int tile) {
        if (tile >= 1000 && HongqueTiles.code(tile) != null) return tile;
        if (tile >= 51 && tile <= 58) return tile - 13;
        if (tile >= 11 && tile <= 19) return tile - 11;
        if (tile >= 21 && tile <= 29) return tile - 12;
        if (tile >= 31 && tile <= 39) return tile - 13;
        return switch (tile) {
            case 41, 42, 43, 44 -> tile - 14;
            case 45 -> 33;
            case 46 -> 31;
            case 47 -> 32;
            case 105 -> 34;
            case 205 -> 35;
            case 305 -> 36;
            default -> 37;
        };
    }

    static int normal(int t) {
        return switch (t) {
            case 105 -> 15;
            case 205 -> 25;
            case 305 -> 35;
            default -> t;
        };
    }

    String handPattern(String name) {
        // A settlement without fan details uses the platform outcome code in the ledger.
        String outcome = title(name);
        return outcome.equals(name) ? PlatformText.handPattern(resultChannel(), name) : outcome;
    }

    static String label(int tile) {
        String rainbow = tile >= 1000 ? HongqueTiles.code(tile) : null;
        if (rainbow != null) return rainbow;
        if (tile >= 11 && tile <= 39)
            return (tile % 10)
                    + switch (tile / 10) {
                        case 1 -> tr("salasasa.ui.m");
                        case 2 -> tr("salasasa.ui.p");
                        default -> tr("salasasa.ui.s_label3");
                    };
        if ((tile >= 41 && tile <= 47) || (tile >= 51 && tile <= 58)) return tr("salasasa.tile." + tile);
        return switch (tile) {
            case 105 -> tr("salasasa.ui.red_5m");
            case 205 -> tr("salasasa.ui.red_5p");
            case 305 -> tr("salasasa.ui.red_5s");
            default -> "?";
        };
    }

    void accept(JsonObject packet) {
        String type = text(packet, "type");
        var hongque = HongqueWire.object(packet, "hongque_state");
        if (hongque != null) {
            acceptHongque(packet, hongque);
            return;
        }
        if (type.equals("gamestate/local_seat_update")) {
            if (!active || !id.equals(text(packet, "gamestate_id"))) return;
            int idx = number(packet, "player_index", -1);
            if (idx >= 0 && idx < 4) {
                boolean empty = bool(packet, "empty");
                seats[idx].emptySeat = empty;
                seats[idx].name = empty ? "" : text(packet, "name");
                seats[idx].localBotKind = number(packet, "bot_kind", -1);
                client.update();
            }
            return;
        }
        if (type.equals("gamestate/local_hand_layout")) {
            if (!active || !id.equals(text(packet, "gamestate_id"))) return;
            int actor = number(packet, "player_index", -1);
            if (actor < 0 || actor >= playerCount) return;
            if (applyHandLayout(actor, packet)) {
                JsonArray events = new JsonArray();
                cue(events, "settle", actor, -1);
                updateScene(projectedCenter(), events, scene.now(), false);
            }
            return;
        }
        hintsDirty = true;
        JsonArray events = new JsonArray();
        boolean snapshot = packet.has("game_info");
        boolean actionAlreadyProjected = false;

        if (packet.has("game_info")) {
            JsonObject j = packet.getAsJsonObject("game_info");
            if (j.has("players_info") && j.has("gamestate_id")) {
                boolean exchanged = number(j, "sbr_exchange_direction", 0) > 0;
                boolean opening = type.endsWith("/game_start") && !client.spectator && !exchanged
                        && !bool(packet, "restore_hand");
                boolean same = active && id.equals(text(j, "gamestate_id"));
                int view = BoardPerspective.resolve(packet,
                        client.online && !client.spectator && client.library.table == null ? client.userId : 0,
                        same ? seats[viewer].original : -1, same ? viewer : 0);
                int regionalHand = cn.salasasa.platform.RegionalGamePackets.roundIdentity(j);
                String dealKey = text(j, "gamestate_id") + "#" + (j.has("hand_serial")
                        ? text(j, "hand_serial")
                        : regionalHand >= 0 ? Integer.toString(regionalHand)
                        : number(j, "current_round", 0) + "/" + number(j, "honba", 0));
                boolean sameRound = same && dealKey.equals(displayedHand) && client.library.table == null;
                boolean openingHands = opening && !sameRound && j.getAsJsonArray("players_info").asList().stream()
                        .map(JsonElement::getAsJsonObject)
                        .allMatch(player -> HongqueWire.array(player, "discard_tiles").isEmpty()
                                && HongqueWire.array(player, "combination_tiles").isEmpty());
                boolean carriesLiveSnapshot = cn.salasasa.platform.RegionalGamePackets
                        .carriesLiveSnapshot(text(j, "room_rule"));
                boolean committedAction = packet.has("do_action_info");
                // This state is after the event. A live table needs its old tile positions
                // to animate that event once. A newly joined table can start at the attached state.
                if (sameRound && carriesLiveSnapshot && (committedAction || packet.has("show_result_info")
                        || packet.has("ask_hand_action_info") || packet.has("ask_other_action_info"))) {
                    updateRegionalInfo(j, events);
                } else {
                    snapshot(j, sameRound, view, openingHands);
                    actionAlreadyProjected = carriesLiveSnapshot && committedAction;
                }
                displayedHand = dealKey;
                if (sameRound) snapshot = false;
                // Reconnect / ESC-reopen snapshots for the same round must NOT replay the opening deal animation.
                if (opening
                        && !dealKey.equals(lastDealtKey)
                        && Arrays.stream(seats)
                                .allMatch(
                                        seat -> seat.original < 0 ||
                                                seat.river.isEmpty()
                                                        && seat.melds.isEmpty()
                                                        && (seat.hand.size() == 13
                                                                || seat.hand.size() == 14))) {
                    lastDealtKey = dealKey;
                    JsonObject startCue = cue(events, "start_kyoku", 0, -1);
                    if (channel.equals("GB")) startCue.addProperty("jump_deal", true);
                }
            }
        }
        if (!active || !snapshot && packet.has("gamestate_id") && !id.equals(text(packet, "gamestate_id"))) return;
        var vote = packet.getAsJsonObject("vote_info");
        if (packet.has("unlimited_info")) updateUnlimited(packet.getAsJsonObject("unlimited_info"));
        if (vote != null) {
            String phase = text(vote, "phase");
            boolean frozen = Set.of("paused","resume_voting","resume_countdown","end_countdown").contains(phase)
                    || "rejected".equals(phase) && "resume".equals(text(vote,"vote_type"));
            long now = System.nanoTime();
            if (frozen && pausedAt == 0) pausedAt = now;
            else if (!frozen && pausedAt != 0) {
                if (actionDeadline > 0) actionDeadline += now - pausedAt;
                pausedAt = 0;
            }
        }
        if (packet.has("settlement_sync")) {
            JsonObject sync = packet.getAsJsonObject("settlement_sync");
            if (!text(sync, "gamestate_id").isEmpty() && !id.equals(text(sync, "gamestate_id")))
                return;
            String incomingId = text(sync, "result_id");
            if (!incomingId.isEmpty() && !incomingId.equals(resultId)) {
                readySeats.clear();
                waitingForReady = false;
                resultId = incomingId;
            }
            String phase = text(sync, "phase");
            if (phase.equals("waiting_ready") && !ended) {
                applyReady(sync.getAsJsonObject("player_to_ready"));
                int remMs = number(sync, "remaining_ms", 0);
                actionDeadline = remMs > 0 ? actionClockNow() + remMs * 1_000_000L : 0L;
            }
        }
        var readyInfo = packet.getAsJsonObject("ready_status_info");
        if (!ended && readyInfo != null) {
            applyReady(readyInfo.getAsJsonObject("player_to_ready"));
            tick = Math.max(tick, number(readyInfo, "action_tick", tick));
        }
        if (waitingForReady && packet.has("settlement_restore") && roundResult == null && sichuanLedger == null) {
            JsonArray restoredCues = new JsonArray();
            var history = packet.getAsJsonArray("settlement_restore");
            for (var value : history) {
                var item = HongqueWire.object(value.getAsJsonObject(), "show_result_info");
                if (item == null) continue;
                revealSettlementHands(HongqueWire.object(item, "tenpai_hands"), restoredCues);
                revealSettlementHands(HongqueWire.object(item, "liuju_hu_hands"), restoredCues);
                revealSettlementHands(HongqueWire.object(item, "liuju_hands"), restoredCues);
            }
            for (int i = history.size() - 1; i >= 0; i--) {
                var saved = history.get(i).getAsJsonObject().getAsJsonObject("show_result_info");
                if (saved == null) continue;
                var summary = HongqueWire.object(saved, "sichuan_settlement");
                if (channel.equals("sichuan") && summary != null) {
                    sichuanLedger = new SichuanSettlementLedger(summary, false);
                    break;
                }
                if (channel.equals("sichuan") && i != 0) {
                    String step = text(saved, "liuju_step");
                    if (Set.of("reveal_hu", "final").contains(step)
                            || step.isEmpty() && text(saved, "hu_class").equals("liuju")) continue;
                }
                roundResult = RoundResultPanel.fromPacket(this, saved, channel.equals("sichuan"), null);
                roundResult.markLastStep();
                roundResult.skipAnimation();
                break;
            }
        }
        if (packet.has("do_action_info") && !actionAlreadyProjected) {
            var action = packet.getAsJsonObject("do_action_info");
            updateRegionalInfo(action, events);
            int cutSource = discardSource(action);
            int actor = number(action, "action_player", -1);
            if (actor == viewer && !bool(action, "is_claim")) {
                clearDiscardSelection();
                cancelHandDrag(false);
            }
            boolean mergeDrawn = actor >= 0 && actor < playerCount && separateDraw(seats[actor])
                    && !bool(action, "cut_class");
            delta(action, cutSource);
            if (actor >= 0 && actor < playerCount && !bool(action, "is_claim")) {
                applyHandProjection(actor, action);
            }
            if (bool(action, "is_claim")) {
                for (String operation : strings(action, "action_list")) {
                    if (!bool(action, "silent")) cueCall(events, actor, actionVisual(operation));
                }
            } else
                for (String operation : strings(action, "action_list")) {
                    if (!bool(action, "silent") && (operation.equals("tianting") || operation.equals("nc_jingdiao")))
                        cueCall(events, actor, actionVisual(operation));
                    String event =
                            switch (operation) {
                                case "cut", "riichi_cut" -> "dahai";
                                case "deal_tile", "deal_buhua_tile", "deal_gang_tile", "deal_nuki_tile" -> "tsumo";
                                case "chi_left", "chi_mid", "chi_right" -> "chi";
                                case "peng" -> "pon";
                                case "gang", "zhigang", "minggang" -> "daiminkan";
                                case "angang" -> "ankan";
                                case "jiagang" -> "kakan";
                                case "buhua", "nuki" -> "buhua";
                                case "hu_self", "hu_first", "hu_second", "hu_third" ->
                                        null; // The result packet owns the confirmed win animation and sound.
                                default -> null;
                            };
                    if (operation.equals("riichi_cut")) {
                        if (!bool(action, "silent")) {
                            if (channel.equals("shanghai")) cueCall(events, actor, actionVisual(operation));
                            else markCall(cue(events, "reach", actor, -1), actionVisual(operation));
                        }
                    }
                    if (event != null) {
                        JsonObject e =
                                cue(
                                        events,
                                        event,
                                        number(action, "action_player", -1),
                                        number(action, "cut_from_player", -1));
                        if (bool(action, "silent")) e.addProperty("silent", true);
                        markCall(e, actionVisual(operation));
                        if (event.equals("dahai")) {
                            int discardActor = number(action, "action_player", -1);
                            lastDiscardSeat = discardActor;
                            if (discardActor == viewer) lastSentHoverIndex = -1;
                            if (discardActor >= 0 && discardActor < 4) presentation.remoteHover(discardActor, null);
                            e.addProperty("tsumogiri", bool(action, "cut_class"));
                            if (cutSource >= 0)
                                e.addProperty("hand_key", "hand-" + discardActor + "-" + cutSource);
                            if (mergeDrawn && !seats[discardActor].hand.isEmpty())
                                e.addProperty("merged_draw_key", handKey(discardActor, seats[discardActor].hand.size() - 1));
                        } else {
                            int actPlayer = number(action, "action_player", -1);
                            if (actPlayer >= 0 && actPlayer < 4) {
                                if (actPlayer == viewer) lastSentHoverIndex = -1;
                                presentation.remoteHover(actPlayer, null);
                                if (event.equals("tsumo") && seats[actPlayer].draw && !seats[actPlayer].hand.isEmpty())
                                    e.addProperty("hand_key", handKey(actPlayer, seats[actPlayer].hand.size() - 1));
                                if (event.equals("buhua") && bool(action, "is_mo_buhua"))
                                    e.addProperty("from_drawn", true);
                            }
                        }
                    }
                }
        }
        if (packet.has("ask_hand_action_info") || packet.has("ask_other_action_info")) {
            boolean isHand = packet.has("ask_hand_action_info");
            handAsk = isHand;
            autoAfter = System.nanoTime();
            ask = packet.getAsJsonObject(isHand ? "ask_hand_action_info" : "ask_other_action_info");
            updateRegionalInfo(ask, events);
            if (channel.equals("wuhan") && isHand && ask.has("remain_tiles")) {
                remaining = number(ask, "remain_tiles", remaining);
                wuhanReserve = Math.max(0, wuhanPhysicalRemaining - remaining);
            }
            if (number(ask, "action_tick", tick) != tick) clearDiscardSelection();
            int actor = number(ask, "player_index", viewer);
            drawWindow.prompt(isHand && actor == viewer && !bool(ask, "opening_buhua_complete"),
                    text(ask, "deal_tile_type"));
            if (actor < 0 || actor >= seats.length) return;
            if (isHand) {
                turn = actor;
                // Hand-action asks describe the clock and legal moves. Only a committed draw
                // or a snapshot changes the projected wall.
                if (bool(ask, "opening_buhua_complete")) {
                    for (int i = 0; i < seats.length; i++) if (i != actor) seats[i].draw = false;
                    status = tr("salasasa.game.first_discard", seats[actor].displayName());
                    waitingForAskSince = 0;
                } else if (bool(ask, "opening_buhua")) {
                    status = tr("salasasa.game.opening_flowers", seats[actor].displayName());
                    waitingForAskSince = 0;
                }
                if (actor == viewer && !client.spectator && ask.has("local_hand_tiles")) {
                    Seat own = seats[viewer];
                    var hand = ints(ask, "local_hand_tiles");
                    boolean draw = ask.has("local_draw_slot") ? bool(ask, "local_draw_slot") : own.draw;
                    if (!hand.equals(own.hand) || draw != own.draw) {
                        own.hand = hand;
                        own.draw = draw;
                        if (own.sortedPrefix > 0) own.sortedPrefix = Math.max(0, hand.size() - (draw ? 1 : 0));
                    }
                    if (!hand.isEmpty() && hand.stream().allMatch(t -> t > 0)) pendingHandSync = false;
                    applyHandLayout(actor, ask);
                }
            }
            options = actor == viewer ? strings(ask, "action_list") : List.of();
            if (actor == viewer && !options.isEmpty()) waitingForAskSince = 0;
            if (channel.equals("sichuan")) {
                if (options.contains(SichuanBoard.EXCHANGE)) {
                    sichuan.phase = "exchange_three";
                    if (tick != number(ask, "action_tick", -1)) sichuan.selected.clear();
                }
                if (options.contains("dingque")) {
                    sichuan.phase = "dingque";
                    sichuan.message = tr("salasasa.ui.choose_a_void_suit");
                }
                var exchange = ask.getAsJsonObject("xueliu_exchange");
                if (exchange != null && actor == viewer) {
                    if (exchange.has("dice")) sichuan.roll(ints(exchange, "dice"), scene.now());
                    var batches = new ArrayList<List<Integer>>();
                    var openBatches = exchange.getAsJsonArray("open_batches");
                    for (int seat = 0; seat < 4; seat++) {
                        if (openBatches != null && openBatches.size() == 4)
                            batches.add(openBatches.get(seat).getAsJsonArray().asList().stream()
                                    .map(JsonElement::getAsInt).toList());
                        else
                            batches.add(seat == viewer ? ints(exchange, "outgoing_tiles") : List.of());
                    }
                    var hands = Arrays.stream(seats).map(s -> s.hand).toList();
                    var orders = Arrays.stream(seats).map(this::displayOrder).toList();
                    var motion = sichuan.animate(number(ask, "action_tick", -1),
                            number(exchange, "direction", 0), viewer, batches, hands, orders);
                    if (motion != null) events.add(motion);
                }
            }
            long main = number(ask, "remaining_time_ms", number(ask, "remaining_time", 0) * 1000);
            long extra =
                    number(
                            ask,
                            "step_remaining_ms",
                            number(ask, "step_remaining", stepTime) * 1000);
            long totalMs = Math.max(0, main + extra);
            actionDeadline = totalMs > 0 ? actionClockNow() + totalMs * 1_000_000L : 0L;
            tick = number(ask, "action_tick", tick);
            target = number(ask, "cut_tile", 0);
            choosingRiichi = false;
            choosingChi = false;
            tenhouSelected.clear();
            lastCountdownSecond = -1;
            syncTenhouHighlights();
        }
        if (packet.has("show_result_info") || packet.has("settlement_sync") || type.endsWith("/game_end"))
            waitingForAskSince = 0;
        if (packet.has("show_result_info") && channel.equals("sichuan")) {
            var detail = packet.getAsJsonObject("show_result_info");
            boolean settlementStep = !text(detail, "liuju_step").isEmpty()
                    || text(detail, "hu_class").equals("liuju");
            if (client.library.table == null && settlementStep
                    && (!sichuanResults.isEmpty() || sichuanRevealUntil > scene.now()
                            || roundResult != null && roundResult.isStaged())) {
                sichuanResults.addLast(detail.deepCopy());
            } else sichuanResult(detail, events);
        } else if (packet.has("show_result_info")) {
            clearDiscardSelection();
            JsonObject j = packet.getAsJsonObject("show_result_info");
            long priorMotion = cn.salasasa.platform.RegionalGamePackets.usesRegionalSettlement(channel)
                    ? scene.prepareSettlement(scene.now()) : 0L;
            updateRegionalInfo(j, events);
            int winner = number(j, "hepai_player_index", -1);
            String huClass = text(j, "hu_class");
            boolean isZimo = bool(j, "is_zimo") || "hu_self".equals(huClass);
            int from = number(j, "ron_discarder_index", lastDiscardSeat);
            int winTile = number(j, "win_tile", number(j, "hepai_tile", 0));
            if (winTile == 0 && channel.equals("classical") && winner >= 0 && winner < playerCount) {
                var winnerHand = ints(j, "hepai_player_hand");
                if (isZimo && winnerHand.size() % 3 == 2) winTile = cn.satori.mahjong.Java17Compat.last(winnerHand);
                else if (!isZimo && from >= 0 && from < playerCount && !seats[from].river.isEmpty())
                    winTile = cn.satori.mahjong.Java17Compat.last(seats[from].river);
                if (winTile > 0) j.addProperty("hepai_tile", winTile);
            }
            if (winner >= 0 && winner < 4) {
                boolean actualWin = huClass.startsWith("hu_");
                JsonObject win = actualWin ? cue(events, channel.equals("riichi") ? "hora" : "hu",
                        winner, isZimo ? winner : from) : null;
                if (win != null && bool(j, "silent"))
                    win.addProperty("silent", true);
                if (j.has("hepai_player_hand")) {
                    seats[winner].hand = ints(j, "hepai_player_hand");
                    seats[winner].revealed = true;
                }
                if (actualWin && !isZimo && winTile > 0 && from >= 0 && from < 4 && from != winner) {
                    var hand = seats[winner].hand;
                    if (!channel.equals("hongque") && hand.size() % 3 == 1) hand.add(winTile);
                    boolean useRiver = !bool(j, "is_qianggang") && (j.has("recycle_discard")
                            ? bool(j, "recycle_discard") : channel.equals("GB") || channel.equals("shanghai"));
                    if (useRiver && !seats[from].river.isEmpty() && normal(cn.satori.mahjong.Java17Compat.last(seats[from].river)) == normal(winTile)) {
                        cn.satori.mahjong.Java17Compat.removeLast(seats[from].river);
                        if (!seats[from].sideways.isEmpty()) cn.satori.mahjong.Java17Compat.removeLast(seats[from].sideways);
                        int index = hand.lastIndexOf(winTile);
                        if (index >= 0) {
                            hand.add(hand.remove(index));
                            seats[winner].draw = true;
                            win.addProperty("hand_key", handKey(winner, hand.size() - 1));
                        }
                    }
                }
            }
            revealSettlementHands(HongqueWire.object(j, "tenpai_hands"), events);
            var revealed = HongqueWire.object(j, "revealed_hands");
            if (revealed == null && (channel.equals("beijing") || channel.equals("nanchang")))
                revealed = HongqueWire.object(j, channel + "_end_hands");
            if (revealed != null) {
                revealed = revealed.deepCopy();
                if (winner >= 0) revealed.remove(Integer.toString(winner));
                revealSettlementHands(revealed, events);
            }
            int[] prevScores = {seats[0].score, seats[1].score, seats[2].score, seats[3].score};
            JsonObject scores = HongqueWire.object(j, "player_to_score");
            if (scores != null)
                for (int i = 0; i < 4; i++) seats[i].score = number(scores, "" + i, seats[i].score);
            result =
                    (winner >= 0 && winner < 4 ? seats[winner].displayName() + tr("salasasa.ui.wins") : tr("salasasa.ui.round_result"))
                            + "  "
                            + String.join(" · ", strings(j, "hu_fan").stream().map(this::handPattern).toList());
            if (j.has("han")) result += " · " + tr("salasasa.score.riichi", number(j, "han", 0), number(j, "fu", 0));
            else if (j.has("hu_score")) result += " · " + tr("salasasa.score.guobiao", text(j, "hu_score"));
            if (winner < 0 && !text(j, "hu_class").isEmpty()) result = title(text(j, "hu_class"));
            if (winner >= 0 && winner < 4 && "cuohe".equals(text(j, "hu_class"))) {
                seats[winner].peida = true;
            }
            roundResult = RoundResultPanel.fromPacket(this, j, false, prevScores);
            roundResult.deferForTable(priorMotion);
            if (!options.contains("ready")) options = List.of();
        }
        if (type.endsWith("/game_end")) {
            ended = true;
            options = List.of();
            status = tr("salasasa.ui.match_over");
            result = "";
            boolean retainPresentation = sichuanLedger != null && !sichuanLedger.complete() || !sichuanResults.isEmpty()
                    || roundResult != null && (roundResult.isDraw() || roundResult.isStaged());
            if (!retainPresentation) roundResult = null;
            finalRanks = List.of();
            if (packet.has("game_end_info")) {
                var data =
                        packet.getAsJsonObject("game_end_info")
                                .getAsJsonObject("player_final_data");
                if (data != null) {
                    var rows =
                            data.entrySet().stream()
                                    .map(e -> e.getValue().getAsJsonObject())
                                    .sorted(Comparator.comparingInt(o -> number(o, "rank", 9)))
                                    .toList();
                    var end = packet.getAsJsonObject("game_end_info");
                    boolean ranked = text(end, "room_type").equals("match");
                    for (var row : rows) {
                        int original = number(row, "original_player_index", -1);
                        String name = text(row, "username");
                        for (var seat : seats) {
                            if (original >= 0 ? seat.original == original : seat.name.equals(name))
                                seat.score = number(row, "score", seat.score);
                        }
                    }
                    finalRanks = rows.stream().map(row -> {
                        String placing = tr("salasasa.hud.rank", number(row, "rank", 0),
                                PlatformText.playerName(number(row, "user_id", -1), text(row, "username")),
                                number(row, "score", 0));
                        String rating = cn.salasasa.platform.RankedSettlement.ratingText(row, ranked);
                        return rating.isEmpty() ? placing : placing + "  " + rating;
                    }).toList();
                }
            }
            if (retainPresentation) {
                resultsBeforeStandings = finalRanks;
                finalRanks = List.of();
            }
        }
        if (type.endsWith("/update_dora") || packet.has("dora_info") || packet.has("kan_dora_indicators")) {
            List<Integer> nextDora = new ArrayList<>();
            if (packet.has("dora_indicators")) nextDora.addAll(ints(packet, "dora_indicators"));
            else if (packet.has("kan_dora_indicators") && !dora.isEmpty()) nextDora.add(cn.satori.mahjong.Java17Compat.first(dora));
            if (packet.has("kan_dora_indicators")) nextDora.addAll(ints(packet, "kan_dora_indicators"));
            if (packet.has("dora_info") && packet.get("dora_info").isJsonObject()) {
                int newInd = number(packet.getAsJsonObject("dora_info"), "new_indicator", 0);
                if (newInd > 0 && nextDora.isEmpty()) {
                    nextDora.addAll(dora);
                    nextDora.add(newInd);
                }
            }
            if (!nextDora.isEmpty() && !nextDora.equals(dora)) {
                dora = nextDora;
                presentation.indicators(dora, playerCount == 3);
                cue(events, "dora", -1, -1);
            }
        }
        if (packet.has("timeout_auto_moqie") && !client.spectator && client.online) {
            timeoutHosted = bool(packet, "timeout_auto_moqie");
        }
        if (packet.has("refresh_player_tag_list_info") && packet.get("refresh_player_tag_list_info").isJsonObject()) {
            JsonObject tags = packet.getAsJsonObject("refresh_player_tag_list_info");
            if (tags.has("player_to_tag_list") && tags.get("player_to_tag_list").isJsonObject()) {
                JsonObject map = tags.getAsJsonObject("player_to_tag_list");
                for (int i = 0; i < 4; i++) {
                    if (map.has("" + i) && map.get("" + i).isJsonArray()) {
                        var list = strings(map, "" + i);
                        seats[i].peida = list.contains("peida");
                        if (list.contains("riichi") || list.contains("declared_ready")) seats[i].stick = true;
                    }
                }
            }
            if (type.endsWith("/riichi_accepted")) {
                int riichi = number(tags, "riichi_accepted_player_index", -1);
                if (riichi >= 0 && riichi < 4) {
                    seats[riichi].stick = true;
                    cue(events, "reach_accepted", riichi, -1);
                }
                sticks = number(tags, "riichi_sticks", sticks);
                var scores = tags.getAsJsonObject("player_to_score");
                if (scores != null)
                    for (int i = 0; i < 4; i++) seats[i].score = number(scores, "" + i, seats[i].score);
            }
        }
        if (packet.has("game_info")
                || snapshot
                || !events.isEmpty()
                || packet.has("do_action_info")
                || packet.has("show_result_info")
                || packet.has("ask_hand_action_info")
                || type.endsWith("/game_end")
                || type.endsWith("/update_dora")) {
            long now = scene.now();
            updateScene(projectedCenter(), events, now, snapshot);
        }
        if (packet.has("ask_hand_action_info") || packet.has("ask_other_action_info")) {
            if (!openingDealPending()) playDecisionSound();
        }
    }

    private TableCenter projectedCenter() {
            var centerSeats = new ArrayList<TableCenter.Seat>();
            for (int i = 0; i < playerCount; i++)
                centerSeats.add(
                        new TableCenter.Seat(
                                seats[i].score,
                                Math.floorMod(i - dealer, playerCount),
                                i == dealer,
                                seats[i].stick,
                                turn == i,
                                seats[i].missingSuit - 1,
                                channel.equals("sichuan") ? seats[i].won : seats[i].revealed));
            return new TableCenter(
                            viewer,
                            channel.equals("GB") ? "guobiao" : standardNanchang() ? RuleCatalog.NANCHANG_STANDARD : channel,
                            sichuan.phase,
                            round,
                            Math.floorMod(Math.max(0, round - 1) / playerCount, 4),
                            Math.max(0, round - 1) % playerCount + 1,
                            remaining,
                            honba,
                            sticks,
                            List.copyOf(centerSeats),
                            physicalChairs.isEmpty() ? List.of()
                                    : java.util.stream.IntStream.range(0, playerCount)
                                            .map(this::displaySeat).boxed().toList());
    }

    private void acceptHongque(JsonObject packet, JsonObject state) {
        String gameId = text(packet, "gamestate_id");
        boolean isSnapshot = state.has("players");
        boolean sameGame = active && channel.equals("hongque") && gameId.equals(id);
        if (gameId.isEmpty() || !isSnapshot && !sameGame) return;
        int packetVersion = number(state, "state_version", -1);
        int packetTick = number(state, "action_tick", -1);
        if (sameGame && !isSnapshot && (packetVersion < hongqueVersion || packetTick < tick)) return;
        if (!sameGame) hongqueVersion = hongqueEvent = hongqueResultRound = -1;
        var pendingEvents = HongqueWire.rows(state, "events")
                .sorted(Comparator.comparingInt(event -> number(event, "id", -1))).toList();
        if (isSnapshot) {
            if (HongqueWire.array(state, "players").size() != 4) return;
            int who = number(state, "you", -1);
            if (who < 0 || who >= 4) return;
            hongqueResultRound = -1;
            var game = HongqueWire.snapshot(gameId, state);
            snapshot(game, false, who, false);
            var ledgerStart = new JsonObject();
            ledgerStart.add("game_info", game);
            client.tools.game(ledgerStart);
            var last = HongqueWire.object(state, "last_discard");
            lastDiscardSeat = last == null ? -1 : number(last, "player", -1);
            target = last == null ? 0 : HongqueTiles.id(last.get("tile"));
            for (var event : pendingEvents) hongqueEvent = Math.max(hongqueEvent, number(event, "id", -1));
            JsonArray cues = new JsonArray();
            if (text(state, "sync_mode").equals("round_start") && !client.spectator)
                cue(cues, "start_kyoku", dealer, -1);
            updateScene(projectedCenter(), cues, scene.now(), cues.isEmpty());
        } else {
            for (var event : pendingEvents) {
                int eventId = number(event, "id", -1);
                if (eventId <= hongqueEvent) continue;
                applyHongqueEvent(event);
                hongqueEvent = eventId;
            }
        }
        hongqueVersion = packetVersion;
        turn = number(state, "current_player", turn);
        dealer = number(state, "dealer", dealer);
        remaining = number(state, "wall_count", remaining);
        String updatedMessage = text(state, "message");
        if (!updatedMessage.isEmpty()) status = updatedMessage;
        options = List.of();
        var controls = packet.deepCopy();
        controls.remove("hongque_state");
        controls.addProperty("type", "gamestate/hongque/control");
        accept(controls);
        String phase = text(state, "phase");
        var legal = new ArrayList<String>();
        boolean activeWindow = phase.equals("claim") || phase.equals("turn");
        drawWindow.prompt(phase.equals("turn") && turn == viewer, "");
        if (activeWindow && !client.spectator) for (String action : strings(state, "legal_actions")) {
            legal.add(switch (action) {
                case "discard" -> "cut";
                case "supplement" -> "nuki";
                case "win" -> "hu_self";
                case "kong" -> "jiagang";
                default -> action;
            });
        }
        hongqueCandidates = HongqueWire.array(state, "candidates");
        if (legal.contains("claim") && HongqueWire.rows(state, "candidates").anyMatch(c -> text(c, "kind").equals("win")))
            legal.add("hu_first");
        if (activeWindow) {
            handAsk = !phase.equals("claim");
            options = List.copyOf(legal);
            long remainingMs = (long) ((seconds(state, "remaining_time") + seconds(state, "step_remaining")) * 1000);
            actionDeadline = !options.isEmpty() && remainingMs > 0 ? actionClockNow() + remainingMs * 1_000_000L : 0L;
        }
        if (packetTick != tick) autoAfter = System.nanoTime();
        tick = packetTick;
        if (!isSnapshot) playDecisionSound();
        waitingForAskSince = 0;
        var ending = HongqueWire.object(state, "round_result");
        if (phase.equals("round_end") && ending != null && hongqueResultRound != round) {
            hongqueResultRound = round;
            prepareHongqueResults(ending, isSnapshot && text(state, "sync_mode").equals("reconnect"));
        } else if (!isSnapshot) updateScene(projectedCenter(), new JsonArray(), scene.now(), false);
        hintsDirty = true;
    }

    private static double seconds(JsonObject state, String key) {
        return state.has(key) && state.get(key).isJsonPrimitive() ? Math.max(0, state.get(key).getAsDouble()) : 0;
    }

    private void applyHongqueEvent(JsonObject event) {
        String kind = text(event, "type");
        int actor = number(event, "player", -1);
        if (actor < 0 || actor >= playerCount) return;
        if (event.has("local_hand_layout") && actor == viewer) cancelHandDrag(false);
        Seat player = seats[actor];
        int from = number(event, "from_player", -1);
        int tile = HongqueTiles.id(event.get("tile"));
        if (!kind.equals("presence") && !kind.equals("claim_apply"))
            drawWindow.action(actor == viewer && kind.equals("draw"), "deal_tile", tile);
        JsonArray cues = new JsonArray();
        switch (kind) {
            case "draw", "supplement" -> {
                wall.draw(kind.equals("supplement"));
                player.appendHandTile(tile);
                player.draw = true;
                remaining = Math.max(0, remaining - 1);
                turn = actor;
                if (kind.equals("supplement")) {
                    markCall(cue(cues, "bupai", actor, -1), TableActionCatalog.SUPPLEMENT);
                    status = player.displayName() + " " + tr("salasasa.hongque.supplement");
                }
                var draw = cue(cues, "tsumo", actor, -1);
                draw.addProperty("hand_key", handKey(actor, player.hand.size() - 1));
            }
            case "discard" -> {
                boolean fromDraw = bool(event, "cut_class");
                boolean mergeDrawn = !fromDraw && separateDraw(player);
                var discard = cue(cues, "dahai", actor, -1);
                int physical = number(event, "local_hand_index", -1);
                if (physical < 0 || physical >= player.hand.size() || player.hand.get(physical) != tile)
                    physical = player.hand.subList(0, player.hand.size() - (player.draw ? 1 : 0)).indexOf(tile);
                if (!fromDraw && physical >= 0 && tile > 0) discard.addProperty("hand_key", handKey(actor, physical));
                discard.addProperty("tsumogiri", fromDraw);
                if (physical >= 0 && !fromDraw) player.removeHandTile(physical);
                else remove(player, tile, fromDraw);
                player.draw = false;
                if (mergeDrawn && !player.hand.isEmpty())
                    discard.addProperty("merged_draw_key", handKey(actor, player.hand.size() - 1));
                presentation.discard(actor, player.river.size(), fromDraw);
                player.river.add(tile);
                player.sideways.add(false);
                lastDiscardSeat = actor;
                target = tile;
            }
            case "sequence", "triplet", "rainbow", "double", "kong" -> {
                boolean extend = kind.equals("kong");
                int index = extend ? number(event, "meld_index", -1) : player.melds.size();
                if (index < 0 || extend && index >= player.melds.size()) return;
                var added = intsOf(HongqueTiles.ids(HongqueWire.array(event, "hand_tiles")));
                for (int held : added) {
                    boolean drawn = player.draw && !player.hand.isEmpty() && cn.satori.mahjong.Java17Compat.last(player.hand) == held;
                    remove(player, held, drawn);
                    if (drawn) player.draw = false;
                }
                var mask = intsOf(HongqueWire.mask(event, extend ? "claimed_tile" : "tile"));
                if (extend) player.melds.set(index, mask);
                else {
                    player.melds.add(mask);
                    if (from >= 0 && from < playerCount && !seats[from].river.isEmpty() && cn.satori.mahjong.Java17Compat.last(seats[from].river) == tile) {
                        presentation.claim(from, seats[from].river.size() - 1, actor, index, mask);
                        cn.satori.mahjong.Java17Compat.removeLast(seats[from].river);
                        cn.satori.mahjong.Java17Compat.removeLast(seats[from].sideways);
                    }
                    player.draw = false;
                }
                var meld = cue(cues, extend ? "kakan" : kind.equals("triplet") ? "pon" : "chi", actor, from);
                meld.addProperty("vertical_claim_face", tile);
                var action = actionVisual(kind);
                if (bool(event, "silent")) meld.addProperty("silent", true);
                else if (action == TableActionCatalog.RAINBOW || action == TableActionCatalog.DOUBLE) {
                    markCall(meld, action);
                    meld.addProperty("voice", "none");
                } else markCall(meld, action);
            }
            case "claim_apply" -> {
                String claim = text(event, "kind");
                if (!bool(event, "silent")) cueCall(cues, actor, actionVisual(claim));
                status = player.displayName() + " " + switch (claim) {
                    case "win" -> title("hu_first");
                    case "triplet" -> title("peng");
                    case "sequence" -> title("chi_mid");
                    default -> tr("salasasa.hongque." + claim);
                };
            }
            default -> { return; }
        }
        applyHandProjection(actor, event);
        presentation.remoteHover(actor, null);
        updateScene(projectedCenter(), cues, scene.now(), false);
    }

    static List<Integer> intsOf(JsonArray array) {
        return array.asList().stream().map(JsonElement::getAsInt).toList();
    }

    private void prepareHongqueResults(JsonObject ending, boolean recovery) {
        var winners = HongqueWire.rows(ending, "winners").toList();
        if (winners.isEmpty()) hongqueResults.add(hongqueResult(ending, new JsonObject(), true));
        else if (recovery) hongqueResults.add(hongqueResult(ending, cn.satori.mahjong.Java17Compat.last(winners), true));
        else for (int i = 0; i < winners.size(); i++)
            hongqueResults.add(hongqueResult(ending, winners.get(i), i + 1 == winners.size()));
        presentNextHongqueResult();
        if (recovery && roundResult != null) roundResult.skipAnimation();
    }

    private void presentNextHongqueResult() {
        var show = cn.satori.mahjong.Java17Compat.removeFirst(hongqueResults);
        var changes = HongqueWire.object(show, "score_changes");
        if (!show.has("player_to_score") && changes != null) {
            var scores = new JsonObject();
            for (int i = 0; i < playerCount; i++) scores.addProperty("" + i, seats[i].score + number(changes, "" + i, 0));
            show.add("player_to_score", scores);
        }
        var step = new JsonObject();
        step.addProperty("type", "gamestate/hongque/show_result");
        step.addProperty("gamestate_id", id);
        step.add("show_result_info", show);
        client.tools.game(step);
        accept(step);
    }

    private JsonObject hongqueResult(JsonObject result, JsonObject winner, boolean last) {
        JsonObject show = new JsonObject();
        String reason = text(result, "reason");
        show.addProperty("hu_class", reason.equals("self_draw") ? "hu_self" : reason.equals("ron") ? "hu_first" : "liuju");
        show.addProperty("action_tick", tick);
        show.addProperty("hepai_player_index", number(winner, "player", -1));
        show.addProperty("win_tile", HongqueTiles.id(winner.get("winning_tile")));
        show.addProperty("silent", bool(winner, "silent") || bool(result, "silent"));
        show.addProperty("hongque_base", number(winner, "base", 0));
        show.addProperty("hongque_fan", number(winner, "fan_total", 0));
        show.addProperty("hu_score", number(winner, "points", 0));
        show.add("hepai_player_hand", HongqueTiles.ids(HongqueWire.array(winner, "hand")));
        show.add("hepai_player_combination_mask", HongqueWire.masks(winner));
        JsonArray fans = new JsonArray();
        for (JsonElement raw : HongqueWire.array(winner, "fans")) {
            JsonObject fan = raw.getAsJsonObject();
            fans.add(text(fan, "name") + " " + number(fan, "total", number(fan, "value", 0)) + tr("salasasa.ui.fan_unit"));
        }
        show.add("hu_fan", fans);
        var changes = HongqueWire.object(winner, "score_changes");
        if (changes == null) changes = HongqueWire.object(result, "score_changes");
        if (changes != null) show.add("score_changes", changes.deepCopy());
        if (last && result.has("scores")) show.add("player_to_score", result.get("scores").deepCopy());
        return show;
    }

    private List<Choice> hongqueChoices() {
        List<Choice> result = new ArrayList<>();
        for (JsonElement raw : hongqueCandidates) {
            JsonObject candidate = raw.getAsJsonObject();
            String kind = text(candidate, "kind");
            String candidateId = text(candidate, "id");
            String action = kind.equals("kong") ? "kong" : kind.equals("win") && handAsk ? "win" : "claim";
            if (candidateId.isEmpty() || !options.contains(switch (action) {
                case "kong" -> "jiagang";
                case "win" -> "hu_self";
                default -> "claim";
            })) continue;
            var tiles = intsOf(HongqueTiles.ids(HongqueWire.array(candidate, "tiles")));
            var visual = kind.equals("win") && handAsk ? TableActionCatalog.TSUMO : actionVisual(kind);
            var style = TableActionButtonStyle.forAction(visual);
            String caption = style == null ? tr("salasasa.hongque." + kind) : style.caption();
            result.add(new Choice(caption,
                    () -> submit(HongqueWire.action(id, tick, action, null, candidateId, null)), tiles, visual));
        }
        if (options.contains("pass")) result.add(actionChoice("pass", () -> submit(HongqueWire.action(id, tick, "pass", null, null, null))));
        if (options.contains("force_pass") && PlayPreferences.showGiveUpButton())
            result.add(actionChoice("force_pass", () -> submit(HongqueWire.action(id, tick, "force_pass", null, null, null))));
        if (options.contains("nuki")) result.add(actionChoice("supplement", () -> respond("supplement", 0, 0, null)));
        return result;
    }

    private void updateScene(TableCenter center, JsonArray events, long now, boolean snapshot) {
        TableWall wallFrame = wall.frame(wallSize(), channel.equals("hongque"));
        if (client.library.table == null) scene.catchUpLive(now);
        scene.updateProjected(UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)),
                ++version, layout(wallFrame), center, reactionDiscardKey(), wallFrame, events, now, snapshot);
    }

    private void applyReady(JsonObject ready) {
        waitingForReady = true;
        if (ready != null) for (int i = 0; i < 4; i++) {
            String key = Integer.toString(i);
            if (ready.has(key)) readySeats.set(i, bool(ready, key));
        }
        options = readySeats.get(viewer) ? List.of() : List.of("ready");
    }

    private static JsonObject cue(JsonArray events, String name, int actor, int target) {
        JsonObject e = new JsonObject();
        e.addProperty("type", name);
        e.addProperty("actor", actor);
        e.addProperty("target", target);
        events.add(e);
        return e;
    }

    private static void cueVoice(JsonArray events, int actor, String voice) {
        cue(events, "voice", actor, -1).addProperty("voice", voice);
    }

    private void playDecisionSound() {
        if (client.spectator || client.library.table != null || lastDecisionSoundTick == tick) return;
        if (options.stream().anyMatch(action -> !Set.of("cut", "pass", "force_pass", "ready").contains(action))) {
            lastDecisionSoundTick = tick;
            TableCalls.play("ui.decision", .7f);
        }
    }

    private TableScene recordCues = new TableScene();
    private long recordCueVersion;

    void clearRecordCues() {
        recordCues = new TableScene();
        recordCueVersion = 0;
    }

    TableScene soundScene() { return client.library.table == null ? scene : recordCues; }

    List<TableAnnouncements.Call> visibleCalls(long now) { return soundScene().announcements(now); }

    void playRecordCues(List<RecordedTable.ActionCue> moves) {
        if (moves.isEmpty()) return;
        JsonArray events = new JsonArray();
        for (var move : moves) {
            var playback = cue(events, "voice", move.seat(), -1);
            markCall(playback, actionVisual(move.action()));
            if (!move.sound().isEmpty()) playback.addProperty("voice", move.sound());
        }
        long now = recordCues.now();
        recordCues.sample(now);
        recordCues.updateProjected(UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)),
                ++recordCueVersion, List.of(), null, null, null, events, now, false);
    }

    int currentTurn() { return turn; }

    private TableActionCatalog actionVisual(String action) {
        return TableActionCatalog.resolve(action, channel);
    }

    private void markCall(JsonObject event, TableActionCatalog action) {
        if (TableCallStyle.forAction(action) == null) return;
        event.addProperty("announcement", action.name());
        String voice = TableCallSound.voice(action, channel);
        if (!voice.isEmpty()) event.addProperty("voice", voice);
    }

    private void cueCall(JsonArray events, int actor, TableActionCatalog action) {
        if (TableCallStyle.forAction(action) != null) markCall(cue(events, "voice", actor, -1), action);
    }

    private void revealSettlementHands(JsonObject hands, JsonArray cues) {
        if (hands == null) return;
        boolean changed = false;
        for (int seat = 0; seat < playerCount; seat++) {
            var hand = ints(hands, Integer.toString(seat));
            if (hand.isEmpty()) continue;
            changed |= !seats[seat].revealed;
            seats[seat].hand = hand;
            seats[seat].draw = false;
            seats[seat].revealed = true;
            seats[seat].bloodWinTile = -1;
        }
        if (changed) cue(cues, "settlement_reveal", -1, -1);
    }

    private void advanceSichuanResults() {
        if (sichuanLedger != null && !sichuanLedger.complete()) return;
        if (scene.now() < sichuanRevealUntil || roundResult != null && !roundResult.stepComplete()) return;
        if (!sichuanResults.isEmpty()) {
            var events = new JsonArray();
            sichuanResult(cn.satori.mahjong.Java17Compat.removeFirst(sichuanResults), events);
            updateScene(projectedCenter(), events, scene.now(), false);
            client.update();
        } else if (!resultsBeforeStandings.isEmpty()) {
            finalRanks = resultsBeforeStandings;
            resultsBeforeStandings = List.of();
            roundResult = null;
            sichuanLedger = null;
            client.update();
        }
    }

    private void sichuanResult(JsonObject packet, JsonArray events) {
        String next = text(packet, "next_status");
        var totals = HongqueWire.object(packet, "player_to_score");
        if (teamBySeat.size() == 4 && totals != null && totals.size() == 4
                && !bool(packet, "round_continues") && !bool(packet, "defer_score_settlement")
                && (bool(packet, "liuju_status_final") || next.equals("round_end_by_ready") || next.equals("match_end"))) {
            long blue = 0, red = 0;
            for (int seat = 0; seat < 4; seat++) {
                if (teamBySeat.get(seat) == 0) blue += number(totals, "" + seat, 0);
                else red += number(totals, "" + seat, 0);
            }
            teamScore = tr("salasasa.sichuan.teams", blue, red);
        }
        String kind = text(packet, "hu_class"), step = text(packet, "liuju_step");
        int resultTick = number(packet, "action_tick", tick);
        if (packet.has("local_robbed_hand_count") && resultTick <= tick) return;
        tick = Math.max(tick, resultTick);
        if (kind.equals("dingque_done")) {
            var suits = packet.getAsJsonObject("player_to_dingque");
            if (suits != null)
                for (int i = 0; i < 4; i++) seats[i].missingSuit = Math.clamp(number(suits, "" + i, 0), 0, 3);
            options = List.of();
            sichuan.phase = sichuan.message = "";
            status = tr("salasasa.ui.void_suits_chosen");
            return;
        }
        var scores = HongqueWire.object(packet, "player_to_score");
        if (scores != null)
            for (int i = 0; i < 4; i++) seats[i].score = number(scores, "" + i, seats[i].score);
        var summary = HongqueWire.object(packet, "sichuan_settlement");
        if (summary != null) {
            revealSettlementHands(HongqueWire.object(packet, "liuju_hu_hands"), events);
            sichuanLedger = new SichuanSettlementLedger(summary, true);
            roundResult = null;
            options = waitingForReady && !readySeats.get(viewer) ? List.of("ready") : List.of();
            return;
        }
        int actor = number(packet, "hepai_player_index", -1);
        if (actor < 0) actor = number(packet, "win_player_index", -1);
        Seat winner = actor >= 0 && actor < 4 ? seats[actor] : null;
        revealSettlementHands(HongqueWire.object(packet, "liuju_hu_hands"), events);
        revealSettlementHands(HongqueWire.object(packet, "liuju_hands"), events);
        if (step.equals("reveal_hu")) {
            roundResult = null;
            sichuanRevealUntil = scene.now() + 1_500_000_000L;
        }
        if (kind.startsWith("hu_") && winner != null) {
            boolean deferredWin = bool(packet, "defer_score_settlement") && step.isEmpty();
            boolean newWin = step.isEmpty() && (deferredWin ? winner.bloodWinTile < 0 : !winner.won);
            boolean self = bool(packet, "is_zimo") || kind.equals("hu_self");
            int from = number(packet, "ron_discarder_index", -1);
            int winningTile = number(packet, "hepai_tile", 0);
            boolean robbed = bool(packet, "is_qianggang");
            if (deferredWin || !bool(packet, "round_continues")) winner.won = true;
            if (packet.has("hepai_player_hand") && !bool(packet, "suppress_hand_reveal")) {
                winner.hand = ints(packet, "hepai_player_hand");
                winner.revealed = true;
            }
            if (newWin) {
                if (deferredWin || bool(packet, "round_continues") && bool(packet, "suppress_hand_reveal")) {
                    var movement = cue(events, deferredWin ? "sichuan_hu" : "sichuan_flow_hu", actor, self ? actor : from);
                    if (bool(packet, "silent")) movement.addProperty("silent", true);
                    movement.addProperty("robbed", robbed);
                    if (self && winner.hand.size() % 3 == 2) {
                        movement.addProperty("hand_key", handKey(actor, winner.hand.size() - 1));
                        winner.removeHandTile(winner.hand.size() - 1);
                    }
                    winner.draw = false;
                    if (deferredWin) {
                        winner.bloodWinTile = winningTile;
                        winner.bloodWinSelfDraw = self;
                    } else if (winningTile > 0) winner.flowers.add(winningTile);
                } else {
                    var movement = cue(events, "hora", actor, self ? actor : from);
                    if (bool(packet, "silent")) movement.addProperty("silent", true);
                }
                if (!deferredWin && !bool(packet, "round_continues") && !self
                        && !winner.revealed && winner.hand.size() % 3 == 1) {
                    winner.hand.add(winner.hand.stream().anyMatch(t -> t != 0) ? winningTile : 0);
                    winner.draw = false;
                }
                if (robbed && from >= 0 && from < 4) {
                    var declarer = seats[from];
                    int slot = SichuanRobbedKong.reconcile(declarer.melds, declarer.hand, winningTile,
                            number(packet, "local_robbed_hand_count", -1));
                    if (slot >= 0) declarer.removeHandTile(slot);
                    declarer.draw = false;
                }
                if (bool(packet, "recycle_discard") && !robbed && from >= 0 && from < 4
                        && !seats[from].river.isEmpty()) {
                    cn.satori.mahjong.Java17Compat.removeLast(seats[from].river);
                    cn.satori.mahjong.Java17Compat.removeLast(seats[from].sideways);
                }
            }
            result = winner.displayName() + (self ? tr("salasasa.ui.self_draw") : tr("salasasa.ui.ron"));
            var fans = strings(packet, "hu_fan").stream().map(this::handPattern).toList();
            if (!fans.isEmpty()) result += "　" + String.join(" · ", fans);
            if (packet.has("hu_score")) result += tr("salasasa.ui.base_points") + number(packet, "hu_score", 0);
            if (bool(packet, "round_continues")) result += tr("salasasa.ui.blood_battle_continues");
        } else {
            result = switch (step) {
                case "reveal_hu" -> tr("salasasa.ui.final_hand_reveal");
                case "settle_gang" -> tr("salasasa.ui.kong_payments");
                case "chajiao" -> tr("salasasa.ui.ready_hand_check") + (winner != null ? "　" + winner.displayName() : "");
                default -> tr("salasasa.ui.round_result");
            };
            var findings = HongqueWire.object(packet, "liuju_status");
            if (findings != null && actor >= 0) {
                result += switch (text(findings, "" + actor)) {
                    case "ting" -> tr("salasasa.ui.ready");
                    case "no_ting" -> tr("salasasa.ui.not_ready");
                    case "hua_zhu_active" -> tr("salasasa.ui.active_flower_pig");
                    case "hua_zhu_passive" -> tr("salasasa.ui.passive_flower_pig");
                    default -> "";
                };
            }
            if (bool(packet, "liuju_refund")) result += tr("salasasa.ui.kong_refund");
        }
        var changes = HongqueWire.object(packet, "score_changes");
        if (changes != null) {
            if (!bool(packet, "round_continues") && !bool(packet, "defer_score_settlement")
                    && !bool(packet, "sichuan_grouped_endgame")
                    && !step.equals("reveal_hu")) {
                if (kind.equals("liuju") && (step.isEmpty() || step.equals("final")) && roundResult != null)
                    roundResult.markLastStep();
                else roundResult = RoundResultPanel.fromPacket(this, packet, true, null);
            }
            int diff = number(changes, "" + viewer, 0);
            if (diff != 0) result += tr("salasasa.ui.my_score_change") + (diff > 0 ? "+" : "") + diff;
        }
        if (!options.contains("ready")) options = List.of();
    }

    private void snapshot(JsonObject j, boolean continuing, int view, boolean openingHands) {
        if (!active || !id.equals(text(j, "gamestate_id")) || round != number(j, "current_round", 0)) {
            autoSort = !j.has("washizu_layouts") || j.get("washizu_layouts").isJsonNull();
            autoFlower = true;
            autoWin = autoPass = autoCut = timeoutHosted = false;
        }
        String roomRule = text(j, "room_rule");
        hasFlowers = roomRule.equals("shanghai") || (roomRule.isEmpty() || roomRule.equals("guobiao"))
                && (!j.has("use_flowers") || bool(j, "use_flowers"));
        presentation.snapshot(j);
        fanTips = bool(j, "tips");
        countTips = bool(j, "count_tips");
        minimumFan = number(j, "hepai_limit", 8);
        hintRules =
                j.has("detailed_config") && j.get("detailed_config").isJsonObject()
                        ? j.getAsJsonObject("detailed_config").deepCopy()
                        : new JsonObject();
        if (j.has("red_dora")) hintRules.add("red_dora", j.get("red_dora"));
        if (j.has("jinluo_mode")) hintRules.add("jinluo_mode", j.get("jinluo_mode"));
        if (j.has("jinluo_weather")) hintRules.add("jinluo_weather", j.get("jinluo_weather"));
        if (!continuing) {
            scene = new TableScene();
            version = 0;
        }
        declareTenpai = true;
        stepTime = number(j, "step_time", 0);
        honba = number(j, "honba", 0);
        sticks = number(j, "riichi_sticks", 0);

        if (!id.equals(text(j, "gamestate_id"))) stickers.clear();
        clearRound();
        active = true;
        String incomingId = text(j, "gamestate_id");
        if (!incomingId.equals(id)) unlimitedRevision = -1;
        id = incomingId;
        qingque = roomRule.equals("qingque");
        playerCount = text(j, "sub_rule").equals("riichi/sanma") ? 3 : 4;
        var chairs = ints(j, "physical_chairs");
        physicalChairs = playerCount == 3 && chairs.size() == playerCount
                && chairs.stream().allMatch(chair -> chair >= 0 && chair < 4)
                && new java.util.HashSet<>(chairs).size() == playerCount ? List.copyOf(chairs) : List.of();
        unlimited = bool(j, "unlimited_rounds") || text(j, "match_queue_type").equals("qingque_elo_unlimited");
        withdrew = false;
        endingUnlimited = false;
        channel = switch (roomRule) {
            case "riichi", "sichuan", "hongque", "classical", "zhongyong",
                    "hongzhong", "nanchang", "beijing", "shanghai", "wuhan" -> roomRule;
            default -> "GB";
        };
        regionalInfo = new JsonObject();
        updateRegionalInfo(j, null);
        dealer = Math.clamp(number(j, "dealer_index", 0), 0, playerCount - 1);
        sichuan.reset(text(j, "sub_rule"));
        var teams = HongqueWire.object(j, "sichuan_teams");
        if (teams != null) {
            teamBySeat = ints(teams, "team_by_player_index");
            var scores = HongqueWire.object(teams, "settled_scores");
            if (scores != null && scores.has("0") && scores.has("1"))
                teamScore = tr("salasasa.sichuan.teams", number(scores, "0", 0), number(scores, "1", 0));
        }
        turn = number(j, "current_player_index", 0);
        tick = number(j, "action_tick", 0);
        remaining = number(j, "tile_count", 0);
        if (channel.equals("wuhan")) {
            wuhanReserve = number(regionalInfo, "wall_reserve", 10);
            wuhanPhysicalRemaining = remaining + wuhanReserve;
        }
        round = number(j, "current_round", 0);
        maxRound = number(j, "max_round", 0);
        dora = ints(j, "dora_indicators");
        dora.addAll(ints(j, "kan_dora_indicators"));
        presentation.indicators(dora, playerCount == 3);
        viewer = view;
        for (int i = 0; i < 4; i++) seats[i] = new Seat();
        for (JsonElement row : j.getAsJsonArray("players_info")) {
            JsonObject p = row.getAsJsonObject();
            int i = number(p, "player_index", -1);
            if (i < 0 || i > 3) continue;
            Seat s = seats[i];
            s.name = text(p, "username");
            s.emptySeat = s.name.isEmpty();
            s.uid = number(p, "user_id", -1);
            if (p.has("local_bot_kind")) s.localBotKind = number(p, "local_bot_kind", -1);
            s.original = number(p, "original_player_index", i);
            s.score = number(p, "score", 0);
            s.hand = ints(p, "hand_tiles");
            if (s.hand.isEmpty())
                s.hand.addAll(
                        Collections.nCopies(Math.max(0, number(p, "hand_tiles_count", 0)), 0));
            // The dealer can receive 14 standing tiles in the opening deal.
            s.draw = p.has("has_draw_slot") ? bool(p, "has_draw_slot") : !openingHands && s.hand.size() == 14;
            applyHandLayout(i, p);
            s.river = ints(p, "discard_tiles");
            s.flowers = ints(p, "huapai_list");
            s.stick = bool(p, "riichi_accepted") || strings(p, "tag_list").contains("declared_ready");
            s.peida = strings(p, "tag_list").contains("peida");
            s.missingSuit = Math.clamp(number(p, "dingque_suit", 0), 0, 3);
            s.won = bool(p, "is_hu");
            if (channel.equals("sichuan") && p.has("blood_hu_tile")) {
                s.bloodWinTile = number(p, "blood_hu_tile", -1);
                s.bloodWinSelfDraw = bool(p, "blood_hu_zimo");
            }
            if (p.has("sbr_received_tiles"))
                sichuan.message = tr("salasasa.ui.received_prefix") + String.join(" ", ints(p, "sbr_received_tiles").stream().map(PlayBoard::label).toList());
            if (p.has("discard_riichi_flags"))
                for (JsonElement e : p.getAsJsonArray("discard_riichi_flags"))
                    s.sideways.add(e.getAsBoolean());
            while (s.sideways.size() < s.river.size()) s.sideways.add(false);
            if (p.has("combination_mask"))
                for (JsonElement m : p.getAsJsonArray("combination_mask")) {
                    List<Integer> mask = new ArrayList<>();
                    for (JsonElement e : m.getAsJsonArray()) mask.add(e.getAsInt());
                    s.melds.add(mask);
                }
        }
        if (j.has("unlimited_info")) updateUnlimited(j.getAsJsonObject("unlimited_info"));
        restoreWall(number(j, "replacement_draws", completedReplacements()));
        firstActionAfterSnapshot = !j.has("replacement_draws");
        if (turn == viewer && separateDraw(seats[viewer]) && !client.spectator && client.library.table == null)
            waitingForAskSince = System.nanoTime();
    }

    private int completedReplacements() {
        int total = 0;
        for (Seat seat : seats) {
            total += seat.flowers.size();
            for (List<Integer> meld : seat.melds) if (meld.size() == 8) total++;
        }
        return total;
    }

    private void restoreWall(int replacements) {
        wall.restore(ProjectedWall.Replacement.forRule(channel, playerCount), wallSize(), replacements);
    }

    private static void remove(Seat s, int tile, boolean fromDraw) {
        if (s.hand.isEmpty()) return;
        if (fromDraw || s.hand.get(0) == 0) {
            s.removeHandTile(s.hand.size() - 1);
            return;
        }
        int exact = s.hand.indexOf(tile);
        if (exact >= 0) s.removeHandTile(exact);
        else
            for (int i = 0; i < s.hand.size(); i++)
                if (normal(s.hand.get(i)) == normal(tile)) {
                    s.removeHandTile(i);
                    break;
                }
    }

    private int discardSource(JsonObject action) {
        int who = number(action, "action_player", -1);
        int slot = number(action, "cut_tile_index", -1);
        if (who < 0 || who >= seats.length || bool(action, "cut_class")) return -1;
        Seat seat = seats[who];
        if (action.has("local_hand_index")) {
            int index = number(action, "local_hand_index", -1);
            if (index >= 0 && index < seat.hand.size() - (seat.draw ? 1 : 0)
                    && seat.hand.get(index) == number(action, "cut_tile", -1)) return index;
        }
        if (slot < 0 || slot >= seat.hand.size()) return -1;
        int index = displayOrder(seat).get(slot);
        if (seat.draw && index == seat.hand.size() - 1) return -1;
        // Other clients may manually sort their hands. Only use their slot if its visible face agrees.
        return seat.hand.get(index) <= 0 || seat.hand.get(index) == number(action, "cut_tile", -1) ? index : -1;
    }

    private void delta(JsonObject j, int cutSource) {
        int who = number(j, "action_player", -1);
        if (who < 0 || who >= playerCount) return;
        Seat s = seats[who];
        List<String> actions = strings(j, "action_list");
        status = s.displayName() + " " + String.join(" · ", actions.stream().map(PlayBoard::title).toList());
        if (bool(j, "is_claim")) return;
        drawWindow.reset();
        waitingForAskSince = 0;
        if (firstActionAfterSnapshot && !s.draw && (actions.equals(List.of("deal_nuki_tile"))
                || actions.equals(List.of("deal_buhua_tile")) && !s.flowers.isEmpty()
                || actions.equals(List.of("deal_gang_tile")) && !channel.equals("sichuan")
                   && s.melds.stream().anyMatch(mask -> mask.size() == 8))) {
            // The first committed replacement resolves whether a declaration in a cold snapshot
            // was still awaiting its draw.
            restoreWall(completedReplacements() - 1);
            long now = scene.now();
            TableCenter center = scene.center(now);
            if (center != null) updateScene(center, new JsonArray(), now, true);
        }
        firstActionAfterSnapshot = false;
        if ((channel.equals("sichuan") || channel.equals("hongzhong") || channel.equals("beijing")
                || channel.equals("nanchang") || channel.equals("wuhan")) && j.has("gang_score_changes")
                && j.get("gang_score_changes").isJsonObject()) {
            var changes = j.getAsJsonObject("gang_score_changes");
            for (int i = 0; i < 4; i++) seats[i].score += number(changes, "" + i, 0);
        }
        if (channel.equals("sichuan") && !result.isEmpty()) result = "";
        tick = number(j, "action_tick", tick);
        options = List.of();
        choosingRiichi = false;
        choosingChi = false;
        tenhouSelected.clear();
        lastCountdownSecond = -1;
        syncTenhouHighlights();
        for (String act : actions) {
            switch (act) {
                case "cut", "riichi_cut" -> {
                    if (who == viewer) ask.remove("forbidden_cut_tiles");
                    int tile = number(j, "cut_tile", 0);
                    if (cutSource >= 0) s.removeHandTile(cutSource);
                    else remove(s, tile, bool(j, "cut_class"));
                    s.draw = false;
                    presentation.discard(who, s.river.size(), bool(j, "cut_class"));
                    s.river.add(tile);
                    boolean turned = bool(j, "is_riichi_horizontal") || s.pendingRiichiHorizontal;
                    s.pendingRiichiHorizontal = false;
                    s.sideways.add(turned);
                    target = tile;
                }
                case "deal_tile", "deal_buhua_tile", "deal_gang_tile", "deal_nuki_tile" -> {
                    var tiles = HongqueWire.array(j, "deal_tiles");
                    int tile = tiles.size() == 1 && tiles.get(0).isJsonPrimitive()
                            ? tiles.get(0).getAsInt() : number(j, "deal_tile", 0);
                    if (actions.size() == 1 && tiles.size() <= 1 && !bool(j, "opening_buhua"))
                        drawWindow.action(who == viewer && !client.spectator && client.library.table == null, act, tile);
                    if (tile <= 0 && who == viewer && !client.spectator && client.library.table == null) {
                        pendingHandSync = true;
                        requestHandSync();
                        break;
                    }
                    wall.draw(!act.equals("deal_tile"));
                    s.appendHandTile(tile);
                    s.draw = !bool(j, "opening_buhua");
                    if (channel.equals("wuhan")) {
                        wuhanPhysicalRemaining = Math.max(0, wuhanPhysicalRemaining - 1);
                        if (j.has("tile_count")) remaining = number(j, "tile_count", remaining);
                        else {
                            if (!act.equals("deal_tile") && !bool(regionalInfo, "sea")) wuhanReserve = wuhanReserve == 10 ? 9 : 10;
                            remaining = Math.max(0, wuhanPhysicalRemaining - wuhanReserve);
                        }
                    } else remaining = Math.max(0, remaining - 1);
                    turn = who;
                    if (who == viewer && separateDraw(s) && !bool(j, "opening_buhua")
                            && !client.spectator && client.library.table == null)
                        waitingForAskSince = System.nanoTime();
                }
                case "buhua", "nuki" -> {
                    int tile = number(j, "buhua_tile", 0);
                    remove(s, tile, bool(j, "is_mo_buhua"));
                    s.flowers.add(tile);
                    s.draw = false;
                }
                case "rob_kan" -> {
                    remove(s, number(j, "cut_tile", 0), bool(j, "is_mo_gang"));
                    s.draw = false;
                }
                case "chi_left",
                        "chi_mid",
                        "chi_right",
                        "peng",
                        "gang",
                        "zhigang",
                        "minggang",
                        "angang",
                        "jiagang" ->
                        meld(j, s, act);
            }
        }
    }

    private void meld(JsonObject j, Seat s, String action) {
        List<Integer> mask = ints(j, "combination_mask");
        if (mask.size() < 2) return;
        int actor = number(j, "action_player", -1);
        int source = number(j, "cut_from_player", -1);
        if (action.startsWith("chi_")) mask = SalasasaTableLayout.orientChiMask(mask, actor, source);
        boolean added = action.equals("jiagang");
        if (added) {
            int val = 0;
            for (int i = 0; i + 1 < mask.size(); i += 2)
                if (mask.get(i) == 3) val = mask.get(i + 1);
            if (val == 0) val = mask.get(1);
            remove(s, val, false);
            for (int m = 0; m < s.melds.size(); m++) {
                List<Integer> old = s.melds.get(m);
                if (old.size() == 6 && normal(old.get(1)) == normal(val)) {
                    s.melds.set(m, mask);
                    s.draw = false;
                    return;
                }
            }
        } else {
            boolean concealed = action.equals("angang");
            for (int i = 0; i + 1 < mask.size(); i += 2) {
                if (concealed || mask.get(i) != 1) remove(s, mask.get(i + 1), false);
            }
            if (!concealed && source >= 0 && source < 4 && !seats[source].river.isEmpty()) {
                presentation.claim(source, seats[source].river.size() - 1, actor, s.melds.size(), mask);
                cn.satori.mahjong.Java17Compat.removeLast(seats[source].river);
                boolean removedSideways = !seats[source].sideways.isEmpty()
                        && cn.satori.mahjong.Java17Compat.removeLast(seats[source].sideways);
                if (channel.equals("riichi") && removedSideways) seats[source].pendingRiichiHorizontal = true;
            }
        }
        s.melds.add(mask);
        s.draw = false;
    }

    String channel() {
        return channel;
    }

    String resultChannel() { return qingque ? "qingque" : channel; }

    int playerCount() { return playerCount; }

    int displaySeat(int seat) {
        if (!physicalChairs.isEmpty())
            return Math.floorMod(viewer + physicalChairs.get(viewer) - physicalChairs.get(seat), 4);
        return cn.satori.mahjong.protocol.TableOrientation.displayedSeat(viewer, seat, playerCount);
    }

    boolean unlimited() { return unlimited; }

    boolean withdrew() { return withdrew; }

    boolean endingUnlimited() { return endingUnlimited; }

    String teamScore() { return teamScore; }

    void setUnlimitedEnd() {
        client.action(SalasasaProtocol.unlimitedEnd(id, !withdrew));
    }

    private void updateUnlimited(JsonObject state) {
        int revision = number(state, "revision", -1);
        if (revision < unlimitedRevision) return;
        unlimitedRevision = revision;
        unlimited = bool(state, "enabled");
        endingUnlimited = bool(state, "finishing");
        withdrew = false;
        var players = state.getAsJsonArray("withdrawn_players");
        int ownUserId = client.online ? client.userId : seats[viewer].uid;
        if (players != null) for (var player : players) {
            if (number(player.getAsJsonObject(), "user_id", -1) == ownUserId) withdrew = true;
        }
    }

    void refreshHandView() {
        if (active) {
            long now = scene.now();
            updateScene(scene.center(now), new JsonArray(), now, true);
        }
    }

    List<Tile> tiles() {
        return scene.sample(scene.now());
    }

    private boolean separateDraw(Seat seat) {
        // A nondealer replaces a flower in the initial thirteen. It never creates a discardable fourteenth tile.
        return seat.draw && (!channel.equals("GB") || seat.hand.size() % 3 == 2);
    }

    private List<Integer> displayOrder(Seat seat) {
        if (seat.handOrder.size() == seat.hand.size() && !seat.handOrder.isEmpty()) return seat.handOrder;
        List<Integer> order = new ArrayList<>();
        int drawn = separateDraw(seat) ? seat.hand.size() - 1 : -1;
        for (int i = 0; i < seat.hand.size(); i++) if (i != drawn) order.add(i);
        // Freezing the current layout must preserve the physical indexes used by the rules engine.
        int sorted;
        if (seat == seats[viewer]) {
            sorted = autoSort ? order.size() : Math.min(seat.sortedPrefix, order.size());
        } else sorted = order.size();
        order.subList(0, sorted).sort(Comparator.comparingInt(i -> normal(seat.hand.get(i))));
        if (drawn >= 0) order.add(drawn);
        return order;
    }

    private int wallSize() {
        return Math.clamp(channel.equals("wuhan") ? wuhanPhysicalRemaining
                : remaining + ProjectedWall.reservedTiles(channel), 0, 136);
    }

    private List<Tile> layout(TableWall wallFrame) {
        List<Tile> list = new ArrayList<>();
        if (!active) return list;
        for (int seat = 0; seat < playerCount; seat++) {
            int firstTile = list.size();
            Seat s = seats[seat];
            int position = 0;
            for (int index : displayOrder(s)) {
                boolean drawn = separateDraw(s) && index == s.hand.size() - 1 && position == s.hand.size() - 1;
                boolean revealed = s.revealed || client.library.table != null && client.library.openHands;
                Tile handTile = TableLayout.handTile(
                                handKey(seat, index),
                                seat,
                                face(s.hand.get(index)),
                                position++,
                                1,
                                drawn,
                                revealed);
                if (seat == viewer && !revealed && !client.spectator && client.library.table == null) {
                    handTile = HandViewMode.current().apply(handTile);
                    if ((choosingRiichi && canCut(index))
                            || (isTenhouClaimActive() && tenhouSelected.contains(index))) {
                        handTile = handTile.pose(handTile.x(), handTile.y() + 0.028f, handTile.z(),
                                handTile.yaw(), handTile.pitch(), handTile.face());
                    }
                }
                if (seat == viewer && channel.equals("sichuan") && handTile.face() == 37)
                    handTile = handTile.pose(handTile.x(), handTile.y(), handTile.z(),
                            handTile.yaw() + 180, handTile.pitch(), handTile.face());
                if (channel.equals("nanchang") && !revealed && regionalFlag("declared_jingdiao", seat)) {
                    int reserved = seat == viewer ? number(regionalInfo, "self_reserved_jing", 0) : 0;
                    int covered = seat == viewer && reserved > 0 ? s.hand.indexOf(reserved) : 0;
                    if (index == covered) handTile = handTile.pose(handTile.x(), handTile.y(), handTile.z(),
                            handTile.yaw(), 90, 37);
                }
                list.add(handTile);
            }
            for (int i = 0; i < s.river.size(); i++) {
                list.add(
                        TableLayout.tile(
                                "river-" + seat + "-" + i,
                                seat,
                                face(s.river.get(i)),
                                SalasasaTableLayout.riverAlong(s.sideways, i),
                                TileGeometry.CENTER_HALF + .11f + Math.min(i / 6, 4) * .13f,
                                false,
                                s.sideways.get(i)));
            }
            SalasasaTableLayout.melds(list, seat, s.melds, PlayBoard::face, canPeekMeld(seat), channel.equals("hongque"));
            for (int i = 0; i < s.flowers.size(); i++)
                list.add(SalasasaTableLayout.flower(seat, i, face(s.flowers.get(i))));
            if (s.bloodWinTile >= 0)
                list.add(SalasasaTableLayout.sichuanWinTile(seat, s.flowers.size(), face(s.bloodWinTile), s.bloodWinSelfDraw));
            if (s.stick && channel.equals("riichi"))
                list.add(TableLayout.riichiStick("stick-" + seat, seat));
            if (playerCount == 3) {
                int displayed = displaySeat(seat);
                for (int i = firstTile; i < list.size(); i++) list.set(i, TableLayout.rotateSeat(list.get(i), displayed));
            }
        }
        for (int i : wallFrame.remaining) {
            Tile tile = wallFrame.tile(i);
            int indicator = (i - 4) / 2;
            if (channel.equals("riichi") && i >= 4 && i % 2 == 0 && indicator < dora.size())
                tile =
                        tile.pose(
                                tile.x(),
                                tile.y(),
                                tile.z(),
                                tile.yaw(),
                                -90,
                                face(dora.get(indicator)));
            list.add(tile);
        }
        return list;
    }

    private static String title(String a) {
        if (a.startsWith("hu_")) return (a.equals("hu_self") || a.contains("zimo")) ? tr("salasasa.fan.self_drawn") : tr("salasasa.ui.winning_tile");
        return switch (a) {
            case "cut" -> tr("salasasa.ui.discard");
            case "hu" -> tr("salasasa.ui.winning_tile");
            case "tianting" -> tr("salasasa.regional.beijing_ready");
            case "nc_jingdiao" -> tr("salasasa.regional.nanchang_ready");
            case "nc_draw" -> tr("salasasa.regional.nanchang_draw");
            case "riichi_cut" -> tr("salasasa.ui.riichi");
            case "peng" -> tr("salasasa.ui.pung");
            case "chi_left" -> tr("salasasa.ui.chow_low");
            case "chi_mid" -> tr("salasasa.ui.chow_middle");
            case "chi_right" -> tr("salasasa.ui.chow_high");
            case "gang", "zhigang", "minggang" -> tr("salasasa.fan.melded_kong");
            case "angang" -> tr("salasasa.fan.concealed_kong");
            case "jiagang" -> tr("salasasa.ui.added_kong");
            case "buhua" -> tr("salasasa.ui.replace_flower");
            case "nuki" -> tr("salasasa.sanma.nuki");
            case "ready" -> tr("salasasa.ui.confirm");
            case "dealer_end" -> tr("salasasa.ui.end");
            case "dealer_continue" -> tr("salasasa.ui.dealer_repeat");
            case "pass" -> tr("salasasa.ui.pass");
            case "force_pass" -> tr("salasasa.ui.forced_pass");
            case "jiuzhongjiupai" -> tr("salasasa.riichi.option.kyuushu_abort");
            case "ryuukyoku", "liuju" -> tr("salasasa.ui.exhaustive_draw");
            case "cuohe" -> tr("salasasa.fan.wrong_win");
            case "gang_refund" -> tr("salasasa.ui.kong_refund").strip();
            case "four_wind_abort" -> tr("salasasa.riichi.option.four_winds_abort");
            case "four_kan_abort" -> tr("salasasa.riichi.option.four_kan_abort");
            case "four_riichi_abort" -> tr("salasasa.riichi.option.four_riichi_abort");
            case "three_ron_abort" -> tr("salasasa.ui.triple_ron");
            case "deal_tile" -> tr("salasasa.ui.draw_tile");
            case "deal_gang_tile", "deal_buhua_tile", "deal_nuki_tile" -> tr("salasasa.ui.replace_tiles");
            default -> a;
        };
    }

    private long actionClockNow() {
        return pausedAt == 0 ? System.nanoTime() : pausedAt;
    }

    private void submit(JsonObject j) {
        if (pausedAt != 0) return;
        drawWindow.reset();
        clearDiscardSelection();
        waitingForAskSince = 0;
        options = List.of();
        choosingRiichi = false;
        choosingChi = false;
        tenhouSelected.clear();
        lastCountdownSecond = -1;
        syncTenhouHighlights();
        ask.remove("forbidden_cut_tiles");
        client.action(j);
        client.update();
    }

    private void requestHandSync() {
        long now = System.nanoTime();
        if (now - handSyncAfter < 0 || client.pos == null) return;
        handSyncAfter = now + 2_000_000_000L;
        if (client.online) client.send(SalasasaProtocol.reconnect(true));
        else {
            var request = new JsonObject();
            request.addProperty("type", "salasasa/resync_hand");
            request.addProperty("gamestate_id", id);
            client.action(request);
        }
    }

    void tickQuickActions() {
        if (!active || ended || client.spectator || client.library.table != null || !result.isEmpty()) return;
        boolean hidden = openingDealPending();
        if (openingControlsHidden != hidden) {
            openingControlsHidden = hidden;
            if (!hidden && !options.isEmpty()) playDecisionSound();
            client.update();
        }
        if (hidden) return;
        if (pausedAt != 0) return;
        if (pendingHandSync || waitingForAskSince != 0 && options.isEmpty() &&
                System.nanoTime() - waitingForAskSince >= 2_000_000_000L) {
            requestHandSync();
            return;
        }
        if (options.isEmpty() || choosingRiichi) return;
        Seat own = seats[viewer];
        int draw = own.hand.size() - 1;
        String action = QuickActionPolicy.choose(options, handAsk, drawWindow.current(), autoWin,
                hasFlowers && autoFlower, autoPass,
                autoCut || timeoutHosted || own.stick,
                own.draw && draw >= 0 && canCut(draw));
        if (action.isEmpty() || System.nanoTime() - autoAfter < (action.equals("cut") ? 500_000_000L : 300_000_000L))
            return;
        if (action.equals("cut")) chooseHand(draw);
        else if (action.equals("buhua")) {
            for (int tile : own.hand)
                if (flowerTile(tile)) { respond(action, tile, 0, null); break; }
        } else respond(action, target, 0, null);
    }

    private void quickWidgets(SalasasaScreen screen) {
        int row = toolsY(screen.width, screen.height);
        int h = 15;
        int step = h + 2;
        boolean expanded = !quickControlsCollapsed;
        int barWidth = expanded ? quickExpandedWidth(screen.width) : h;
        var fold = screen.button(expanded ? "‹" : "›", 4, row, barWidth, () -> {
            quickControlsCollapsed = !quickControlsCollapsed;
            client.update();
        });
        GuiCompat.setHeight(fold, h);
        fold.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                LobbyLibrary.label(expanded ? "collapse_tools" : "expand_tools")));
        int y = row + step;
        // Order matches Unity AutoAction.Sidebar: 理 - 补 (GB with flowers only) - 和 - 鸣 - 切, directly below fold button
        quickButton(screen, "sort", y, barWidth, h, expanded, autoSort, () -> {
            Seat own = seats[viewer];
            sendHandOrder(autoSort ? displayOrder(own) : List.of(), !autoSort);
        });
        y += step;
        if (hasFlowers) {
            quickButton(screen, "flower", y, barWidth, h, expanded, autoFlower, () -> autoFlower = !autoFlower);
            y += step;
        }
        quickButton(screen, "win", y, barWidth, h, expanded, autoWin, () -> autoWin = !autoWin);
        y += step;
        quickButton(screen, "pass", y, barWidth, h, expanded, autoPass, () -> autoPass = !autoPass);
        y += step;
        var cut = quickButton(screen, "cut", y, barWidth, h, expanded, autoCut || timeoutHosted || seats[viewer].stick, () -> {
            if (timeoutHosted) {
                timeoutHosted = false;
                autoCut = false;
                var cancel = new JsonObject();
                cancel.addProperty("type", "cancel_timeout_auto_moqie");
                cancel.addProperty("gamestate_id", id);
                client.action(cancel);
            } else autoCut = !autoCut;
        });
        if (seats[viewer].stick) {
            cut.active = false;
            cut.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                    net.minecraft.network.chat.Component.translatable("salasasa.auto.lock")));
        }
    }

    private int quickExpandedWidth(int screenWidth) {
        var font = net.minecraft.client.Minecraft.getInstance().font;
        int longest = Math.max(font.width(tr("salasasa.auto.sort")), font.width(tr("salasasa.auto.cut")));
        longest = Math.max(longest, Math.max(font.width(tr("salasasa.auto.win")), font.width(tr("salasasa.auto.pass"))));
        if (hasFlowers) longest = Math.max(longest, font.width(tr("salasasa.auto.flower")));
        return Math.min(screenWidth / 3 - 8, Math.max(64, longest + font.width("● ") + 12));
    }

    private net.minecraft.client.gui.components.Button quickButton(SalasasaScreen screen, String key, int y,
                                                                   int width, int height, boolean expanded,
                                                                   boolean on, Runnable toggle) {
        String full = tr("salasasa.auto." + key);
        String single = tr("salasasa.auto.single." + key);
        String display = expanded ? (on ? "● " : "· ") + full : single;
        var button = screen.button(display, 4, y, width, () -> {
            toggle.run();
            autoAfter = System.nanoTime();
            client.update();
        });
        GuiCompat.setHeight(button, height);
        if (!expanded) {
            button.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                    net.minecraft.network.chat.Component.literal(full + (on ? " · " + tr("salasasa.rule.enabled") : ""))));
        }
        if (on) button.setMessage(button.getMessage().copy().withStyle(st -> st.withColor(0xffffa63a)));
        return button;
    }

    private void respond(String opt, int tile, int combo, List<Integer> physical) {
        if (openingDealPending()) return;
        if (channel.equals("hongque")) {
            String action = opt;
            String candidate = null;
            if (opt.equals("hu_self") || opt.equals("hu_first")) {
                action = opt.equals("hu_self") ? "win" : "claim";
                candidate = HongqueWire.uniqueWinId(hongqueCandidates);
                if (candidate == null) return;
            }
            submit(HongqueWire.action(id, tick, action, null, candidate, opt.equals("ready") ? resultId : null));
            return;
        }
        submit(
                SalasasaProtocol.action(
                        channel,
                        id,
                        opt,
                        tile,
                        combo,
                        physical,
                        null,
                        tick,
                        resultId.isEmpty() ? null : resultId));
    }

    private record Choice(String title, Runnable press, List<Integer> tiles, TableActionCatalog visual) {
        Choice(String title, Runnable press) {
            this(title, press, List.of(), null);
        }

        Choice(String title, Runnable press, TableActionCatalog visual) {
            this(title, press, List.of(), visual);
        }
    }

    private Choice actionChoice(String word, Runnable press) {
        var visual = actionVisual(word);
        var style = TableActionButtonStyle.forAction(visual);
        return new Choice(style == null ? title(word) : style.caption(), press, visual);
    }

    private record ChiOption(String opt, int combo, List<Integer> pair, List<Integer> displayTiles) {}

    private List<ChiOption> collectChiOptions() {
        List<ChiOption> list = new ArrayList<>();
        JsonObject chiAll = ask.getAsJsonObject("chi_candidates");
        for (String opt : new LinkedHashSet<>(options)) {
            boolean isChi = opt.equals("chi") || opt.equals("chi_left") || opt.equals("chi_mid") || opt.equals("chi_right");
            if (!isChi) continue;
            if (chiAll != null && chiAll.has(opt)) {
                int ci = 0;
                for (JsonElement raw : chiAll.getAsJsonArray(opt)) {
                    List<Integer> pair = new ArrayList<>();
                    for (JsonElement v : raw.getAsJsonArray()) pair.add(v.getAsInt());
                    List<Integer> disp = new ArrayList<>(pair);
                    if (target > 0) disp.add(target);
                    disp.sort(Comparator.comparingInt(PlayBoard::normal));
                    list.add(new ChiOption(opt, ci++, List.copyOf(pair), List.copyOf(disp)));
                }
            } else {
                List<Integer> pair = inferChiPair(opt, target);
                List<Integer> disp = new ArrayList<>(pair);
                if (target > 0) disp.add(target);
                disp.sort(Comparator.comparingInt(PlayBoard::normal));
                list.add(new ChiOption(opt, 0, pair, List.copyOf(disp)));
            }
        }
        return list;
    }

    private static List<Integer> inferChiPair(String opt, int tgt) {
        int n = normal(tgt);
        if (n < 11 || n > 39) return List.of();
        return switch (opt) {
            case "chi_left" -> List.of(n - 2, n - 1);
            case "chi_mid" -> List.of(n - 1, n + 1);
            case "chi_right" -> List.of(n + 1, n + 2);
            default -> List.of();
        };
    }

    private boolean isTenhouClaimActive() {
        if (PlayPreferences.claimStyle() != PlayPreferences.ClaimStyle.TENHOU) return false;
        if (handAsk || options.isEmpty() || pausedAt != 0 || client.spectator || ended) return false;
        for (String opt : options) {
            if (opt.equals("peng") || opt.equals("chi") || opt.equals("chi_left")
                    || opt.equals("chi_mid") || opt.equals("chi_right")
                    || opt.equals("gang") || opt.equals("zhigang") || opt.equals("minggang")) return true;
        }
        return false;
    }

    private String daiminkanOption() {
        for (String opt : options) {
            if (opt.equals("gang") || opt.equals("zhigang") || opt.equals("minggang")) return opt;
        }
        return "";
    }

    void syncTenhouHighlights() {
        if (!active || !isTenhouClaimActive()) {
            presentation.tenhouState(false, -1, List.of(), List.of());
            return;
        }
        Seat seat = seats[viewer];
        List<String> bright = new ArrayList<>();
        List<String> red = new ArrayList<>();
        for (int i = 0; i < seat.hand.size(); i++) {
            String key = handKey(viewer, i);
            if (tenhouSelected.contains(i)) {
                red.add(key);
                bright.add(key);
            } else if (isTenhouCandidateHandTile(i)) {
                bright.add(key);
            }
        }
        presentation.tenhouState(true, viewer, bright, red);
    }

    private boolean isTenhouCandidateHandTile(int index) {
        if (!isTenhouClaimActive()) return false;
        Seat seat = seats[viewer];
        if (index < 0 || index >= seat.hand.size()) return false;
        if (tenhouSelected.contains(index)) return true;
        int tile = seat.hand.get(index);
        int norm = normal(tile);
        boolean canPeng = options.contains("peng");
        boolean canKan = !daiminkanOption().isEmpty();
        if (tenhouSelected.isEmpty()) {
            if ((canPeng || canKan) && norm == normal(target)) return true;
            for (ChiOption co : collectChiOptions()) {
                for (int p : co.pair()) {
                    if (p == tile || normal(p) == norm) return true;
                }
            }
            return false;
        }
        if (tenhouSelected.size() == 1) {
            int first = seat.hand.get(tenhouSelected.iterator().next());
            for (ChiOption co : collectChiOptions()) {
                if (matchesPair(co.pair(), first, tile)) return true;
            }
            if ((canPeng || canKan) && normal(first) == normal(target) && norm == normal(target)) return true;
            return false;
        }
        // Only possible if Kan-only (no Pon) and 2 matching tiles already selected -> 3rd matching tile completes Kan
        if (!canPeng && canKan && tenhouSelected.size() == 2) {
            return norm == normal(target)
                    && tenhouSelected.stream().allMatch(idx -> normal(seat.hand.get(idx)) == normal(target));
        }
        return false;
    }

    private static boolean matchesPair(List<Integer> pair, int a, int b) {
        if (pair.size() != 2) return false;
        int p0 = pair.get(0), p1 = pair.get(1);
        return (p0 == a && p1 == b) || (p0 == b && p1 == a)
                || (normal(p0) == normal(a) && normal(p1) == normal(b))
                || (normal(p0) == normal(b) && normal(p1) == normal(a));
    }

    private void chooseTenhouHandTile(int index) {
        Seat seat = seats[viewer];
        if (tenhouSelected.contains(index)) {
            tenhouSelected.remove(index);
            syncTenhouHighlights();
            refreshHandView();
            client.update();
            return;
        }
        tenhouSelected.add(index);
        List<Integer> pickedIdx = new ArrayList<>(tenhouSelected);
        boolean canPeng = options.contains("peng");
        String kanOpt = daiminkanOption();
        // Authentic Tenhou: clicking 2 tiles that form a valid Chi or Pon executes immediately!
        // When BOTH Pon and Daiminkan are available (3 matching tiles in hand), clicking 2 matching tiles executes Pon,
        // while the "杠" button declares Daiminkan. If ONLY Daiminkan is available, clicking 3 matching tiles executes Kan.
        if (pickedIdx.size() == 2) {
            int a = seat.hand.get(pickedIdx.get(0));
            int b = seat.hand.get(pickedIdx.get(1));
            for (ChiOption co : collectChiOptions()) {
                if (matchesPair(co.pair(), a, b)) {
                    tenhouSelected.clear();
                    syncTenhouHighlights();
                    respond(co.opt(), target, co.combo(), co.pair().isEmpty() ? null : co.pair());
                    return;
                }
            }
            if (canPeng && normal(a) == normal(target) && normal(b) == normal(target)) {
                tenhouSelected.clear();
                syncTenhouHighlights();
                respond("peng", target, 0, List.of(a, b));
                return;
            }
        } else if (pickedIdx.size() == 3 && !canPeng && !kanOpt.isEmpty()) {
            boolean allMatch = pickedIdx.stream().allMatch(idx -> normal(seat.hand.get(idx)) == normal(target));
            if (allMatch) {
                tenhouSelected.clear();
                syncTenhouHighlights();
                respond(kanOpt, target, 0, null);
                return;
            }
        }
        syncTenhouHighlights();
        refreshHandView();
        client.update();
    }

    boolean handleMouseShortcut(boolean rightClick) {
        if (!active || ended || client.spectator || pausedAt != 0 || options.isEmpty()) return false;
        PlayPreferences.MouseShortcut trigger = rightClick
                ? PlayPreferences.MouseShortcut.RIGHT_CLICK
                : PlayPreferences.MouseShortcut.DOUBLE_CLICK;
        if (options.contains("pass") && PlayPreferences.passShortcut() == trigger) {
            respond("pass", target, 0, null);
            return true;
        }
        if (options.contains("cut") && !choosingRiichi && PlayPreferences.moqieShortcut() == trigger) {
            Seat own = seats[viewer];
            int last = own.hand.size() - 1;
            if (own.draw && last >= 0 && canCut(last)) {
                chooseHand(last);
                return true;
            }
        }
        return false;
    }

    private List<Choice> choices() {
        if (channel.equals("hongque")) return hongqueChoices();
        List<Choice> out = new ArrayList<>();
        Seat s = seats[viewer];
        List<ChiOption> chiOptions = collectChiOptions();
        List<Choice> chiChoices = new ArrayList<>();
        for (ChiOption co : chiOptions) {
            String pairStr = co.pair().isEmpty()
                    ? title(co.opt())
                    : tr("salasasa.library.cl") + " " + String.join("", co.pair().stream().map(PlayBoard::label).toList());
            List<Integer> visualTiles = PlayPreferences.claimStyle() == PlayPreferences.ClaimStyle.MAJSOUL
                    ? co.displayTiles() : List.of();
            chiChoices.add(new Choice(pairStr, () -> {
                choosingChi = false;
                respond(co.opt(), target, co.combo(), co.pair().isEmpty() ? null : co.pair());
            }, visualTiles, TableActionCatalog.CHI));
        }
        if (choosingChi && chiChoices.size() > 1) {
            out.addAll(chiChoices);
            out.add(new Choice(tr("salasasa.ui.cancel"), () -> {
                choosingChi = false;
                client.update();
            }, TableActionCatalog.CANCEL));
            return out;
        }
        boolean chiEmitted = false;
        for (String opt : new LinkedHashSet<>(options)) {
            boolean isChi = opt.equals("chi") || opt.equals("chi_left") || opt.equals("chi_mid") || opt.equals("chi_right");
            if (isChi) {
                if (!chiEmitted && !chiChoices.isEmpty()) {
                    chiEmitted = true;
                    if (chiChoices.size() == 1) {
                        out.add(actionChoice(opt, cn.satori.mahjong.Java17Compat.first(chiChoices).press()));
                    } else {
                        out.add(actionChoice(opt, () -> {
                            choosingChi = true;
                            client.update();
                        }));
                    }
                }
                continue;
            }
            switch (opt) {
                case "cut" -> {}
                case "force_pass" -> {
                    if (PlayPreferences.showGiveUpButton())
                        out.add(actionChoice(opt, () -> respond(opt, target, 0, null)));
                }
                case "dingque" -> {
                    for (int i = 1; i <= 3; i++) {
                        int suit = i;
                        out.add(new Choice(tr("salasasa.seat.void_suit", SichuanBoard.suit(i - 1)),
                                () -> respond(opt, suit, 0, null)));
                    }
                }
                case SichuanBoard.EXCHANGE -> {
                    List<Integer> selected = sichuan.submission(s.hand);
                    if (selected.size() == 3)
                        out.add(new Choice(tr("salasasa.ui.confirm_exchange"), () -> respond(opt, 0, 0, selected)));
                }
                case "riichi_cut" ->
                        out.add(
                                new Choice(
                                        channel.equals("shanghai") ? tr(choosingRiichi
                                                ? "salasasa.regional.shanghai_cancel_ready" : "salasasa.regional.shanghai_ready")
                                                : choosingRiichi ? tr("salasasa.ui.cancel_riichi") : tr("salasasa.ui.riichi"),
                                        () -> {
                                            choosingRiichi = !choosingRiichi;
                                            long now = scene.now();
                                            TableCenter center = scene.center(now);
                                            if (center != null) updateScene(center, new JsonArray(), now, false);
                                            client.update();
                                        }, choosingRiichi ? TableActionCatalog.CANCEL : actionVisual(opt)));
                case "angang", "jiagang" -> {
                    Set<Integer> candidates = new LinkedHashSet<>();
                    JsonObject declared = ask.getAsJsonObject("kong_candidates");
                    if (declared != null && declared.has(opt))
                        candidates.addAll(ints(declared, opt));
                    else
                        for (int t : s.hand) {
                            int val = normal(t);
                            if (opt.equals("angang")
                                    && s.hand.stream().filter(v -> normal(v) == val).count() == 4)
                                candidates.add(val);
                            if (opt.equals("jiagang")
                                    && s.melds.stream()
                                            .anyMatch(
                                                    m ->
                                                            m.size() == 6
                                                                    && normal(m.get(1)) == val
                                                                    && normal(m.get(3)) == val))
                                candidates.add(val);
                        }
                    for (int t : candidates)
                        out.add(new Choice(title(opt) + " " + label(t), () -> respond(opt, t, 0, null), actionVisual(opt)));
                }
                case "buhua" -> {
                    for (int t : new LinkedHashSet<>(s.hand))
                        if (flowerTile(t))
                            out.add(new Choice(tr("salasasa.action.replace_flower") + " · " + label(t),
                                    () -> respond(opt, t, 0, null), actionVisual(opt)));
                }
                default -> out.add(actionChoice(opt, () -> respond(opt, target, 0, null)));
            }
        }
        if (channel.equals("riichi")
                && remaining <= 15
                && !seats[viewer].stick
                && !ended
                && result.isEmpty())
            out.add(
                    new Choice(
                            declareTenpai ? tr("salasasa.ui.declare_tenpai") : tr("salasasa.ui.declare_noten"),
                            () -> {
                                declareTenpai = !declareTenpai;
                                client.action(SalasasaProtocol.revealTenpai(id, declareTenpai));
                                client.update();
                            }));
        return out;
    }

    private boolean canCut(int index) {
        Seat seat = seats[viewer];
        int tile = seat.hand.get(index);
        if (tile <= 0 || pendingHandSync || client.spectator || openingDealPending()
                || ended
                || seat.stick && (!seat.draw || index != seat.hand.size() - 1)) return false;
        if (choosingRiichi) {
            JsonObject candidates = ask.getAsJsonObject("riichi_candidate_cuts");
            return candidates != null && (candidates.has("" + tile) || candidates.has("" + normal(tile)));
        }
        if (channel.equals("sichuan") && seat.missingSuit > 0 && tile / 10 != seat.missingSuit
                && seat.hand.stream().anyMatch(t -> t / 10 == seat.missingSuit)) return false;
        if (bool(ask, "local_draw_only") && (!seat.draw || index != seat.hand.size() - 1)) return false;
        var forced = ints(ask, "forced_cut_tiles");
        return options.contains("cut")
                && (forced.isEmpty() || forced.contains(tile))
                && !ints(ask, "forbidden_cut_tiles").contains(normal(tile));
    }

    private void clickHandTile(int index) {
        if (canArmDiscard(seats[viewer].hand.get(index))) {
            if (discardSelection != index) {
                discardSelection = index;
                client.update();
                return;
            }
            clearDiscardSelection();
            if (!canCut(index)) {
                client.update();
                return;
            }
        }
        chooseHand(index);
    }

    private boolean canArmDiscard(int tile) {
        return PlayPreferences.confirmDiscard() && tile > 0 && active && !ended && !client.spectator
                && pausedAt == 0 && result.isEmpty() && !openingDealPending()
                && !options.contains(SichuanBoard.EXCHANGE) && !isTenhouClaimActive();
    }

    boolean clearDiscardSelection() {
        if (discardSelection < 0) return false;
        discardSelection = -1;
        return true;
    }

    Tile liftDiscardSelection(Tile tile) {
        if (discardSelection < 0 || discardSelection >= seats[viewer].hand.size()
                || tile.seat() != viewer || !tile.key().equals(handKey(viewer, discardSelection))
                || tile.face() != face(seats[viewer].hand.get(discardSelection))) return tile;
        return tile.pose(tile.x(), tile.y() + .085f, tile.z(), tile.yaw(), tile.pitch(), tile.face());
    }

    private void chooseHand(int index) {
        if (pausedAt != 0) return;
        Seat seat = seats[viewer];
        if (options.contains(SichuanBoard.EXCHANGE)) {
            if (!client.spectator && !ended) {
                sichuan.toggle(seat.hand, index);
                client.update();
            }
            return;
        }
        if (isTenhouClaimActive() && isTenhouCandidateHandTile(index)) {
            chooseTenhouHandTile(index);
            return;
        }
        int tile = seat.hand.get(index);
        boolean draw = seat.draw && index == seat.hand.size() - 1;
        if (canCut(index)) {
            if (channel.equals("hongque")) {
                var packet = HongqueWire.action(id, tick, "discard", HongqueTiles.code(tile), null, null);
                if (!client.online) packet.addProperty("local_hand_index", index);
                submit(packet);
                return;
            }
            int slot = displayOrder(seat).indexOf(index);
            JsonObject packet = choosingRiichi
                            ? SalasasaProtocol.declareRiichi(id, tile, slot, draw, tick)
                            : SalasasaProtocol.cut(channel, id, tile, slot, draw, tick);
            if (!client.online) packet.addProperty("local_hand_index", index);
            submit(packet);
        }
    }

    boolean selectedHandTile(int index) {
        return discardSelection == index
                || (options.contains(SichuanBoard.EXCHANGE) && sichuan.selected.contains(index))
                || (isTenhouClaimActive() && tenhouSelected.contains(index));
    }

    boolean canChooseHand(int index) {
        if (index < 0 || index >= seats[viewer].hand.size() || client.spectator || ended || pausedAt != 0) return false;
        if (options.contains(SichuanBoard.EXCHANGE)) return sichuan.selectable(seats[viewer].hand, index);
        if (isTenhouClaimActive() && isTenhouCandidateHandTile(index)) return true;
        return canCut(index);
    }

    String sichuanStatus() {
        if (!channel.equals("sichuan")) return "";
        if (options.contains(SichuanBoard.EXCHANGE)) return tr("salasasa.status.missing_tiles", sichuan.selected.size());
        return sichuan.message;
    }

    java.util.List<cn.satori.mahjong.protocol.TableDice.Die> dice(long now) {
        return sichuan.dice(dealer, now);
    }

    private String handKey(int seat, int index) {
        boolean drawn = separateDraw(seats[seat]) && index == seats[seat].hand.size() - 1;
        return "hand-" + seat + "-" + (drawn ? "drawn" : index);
    }

    private Tile pointedTile(double x, double y, int width, int height, int owner) {
        float rotation = TableOrientation.sceneDegrees(viewer, SeatedCamera.direction());
        var selection = tiles();
        if (discardSelection >= 0) {
            var lifted = HandTilePicker.project(client.pos, rotation,
                    selection.stream().map(this::liftDiscardSelection).toList(), owner, width, height);
            for (var region : lifted)
                if (region.contains(x, y)) return region.tile();
        }
        for (var region : HandTilePicker.project(client.pos, rotation, selection, owner, width, height))
            if (region.contains(x, y)) return region.tile();
        return null;
    }

    boolean canPeekMeld(int seat) {
        if (seat != viewer) return false;
        if (client.library.table == null) return !client.spectator;
        return client.library.mode == LobbyLibrary.Mode.RECORD && client.userId > 0
                && seats[seat].uid == client.userId;
    }

    void hover(int x, int y, int width, int height) {
        presentation.hovering(null, -1);
        hoveredHandIndex = -1;
        if (!active || client.pos == null) return;
        var hand = seats[viewer];
        if (draggingHand && dragStartIndex >= 0 && dragStartIndex < hand.hand.size()) {
            hoveredHandIndex = dragStartIndex;
            presentation.hovering(handKey(viewer, dragStartIndex), face(hand.hand.get(dragStartIndex)));
            var drag = handDrag;
            long now = System.nanoTime();
            if (drag.index >= 0 && now - lastDragPacket >= 200_000_000L) {
                lastDragPacket = now;
                sendHandDrag(drag.index, drag.slot, drag.offset, drag.depth);
            }
            syncLocalHover();
            return;
        }
        int w = Math.min(35, (width - 12) / Math.max(1, hand.hand.size()));
        int left = (width - w * hand.hand.size()) / 2;
        if (!client.spectator && client.library.table == null
                && y >= height - 24
                && y < height - 5
                && x >= left
                && x < left + w * hand.hand.size()) {
            int index = displayOrder(hand).get((x - left) / w);
            if ((x - left) % w < w - 1) {
                hoveredHandIndex = index;
                presentation.hovering(handKey(viewer, index), face(hand.hand.get(index)));
            }
            syncLocalHover();
            return;
        }
        Tile hit = pointedTile(x, y, width, height, -1);
        if (hit != null && hit.canPeek() && canPeekMeld(hit.seat()))
            presentation.hovering(hit.key(), hit.concealedMeldFace());
        else if (hit != null && !hit.faceDownMeld() && (presentation.pointer() || !client.spectator && hit.seat() == viewer && hit.key().startsWith("hand-"))) {
            presentation.hovering(hit.key(), hit.face());
            if (hit.seat() == viewer && hit.key().startsWith("hand-")) {
                String key = hit.key();
                hoveredHandIndex = key.endsWith("-drawn")
                        ? hand.hand.size() - 1
                        : Integer.parseInt(key.substring(key.lastIndexOf('-') + 1));
            }
        }
        syncLocalHover();
    }

    private void syncLocalHover() {
        if (client.online || client.spectator || client.library.table != null || !active || ended) return;
        if (hoveredHandIndex == lastSentHoverIndex) return;
        lastSentHoverIndex = hoveredHandIndex;
        var msg = new JsonObject();
        msg.addProperty("type", "gamestate/local_hover_tile");
        msg.addProperty("gamestate_id", id);
        msg.addProperty("hand_index", hoveredHandIndex);
        if (seats[viewer].handRevision >= 0) msg.addProperty("revision", seats[viewer].handRevision);
        client.action(msg);
    }

    void clearHover() {
        presentation.hovering(null, -1);
        hoveredHandIndex = -1;
        syncLocalHover();
    }

    boolean scrollResult(double motion) {
        if (sichuanLedger != null && sichuanLedger.scroll(motion, RenderCompat.getScreen(client.mc).height)) {
            client.update();
            return true;
        }
        return roundResult != null && roundResult.scroll(motion);
    }

    private void sendHandOrder(List<Integer> order, boolean automatic) {
        var own = seats[viewer];
        if (client.online) {
            own.handOrder = automatic ? List.of() : List.copyOf(order);
            autoSort = automatic;
            JsonArray events = new JsonArray();
            cue(events, "settle", viewer, -1);
            updateScene(projectedCenter(), events, scene.now(), false);
            client.update();
            return;
        }
        if (own.handRevision < 0) return;
        var arr = new JsonArray();
        for (int index : order) arr.add(index);
        var msg = new JsonObject();
        msg.addProperty("type", "gamestate/local_reorder_hand");
        msg.addProperty("gamestate_id", id);
        msg.addProperty("revision", own.handRevision);
        msg.addProperty("automatic", automatic);
        msg.add("slots", arr);
        client.action(msg);
    }

    private boolean applyHandLayout(int actor, JsonObject packet) {
        var layout = HongqueWire.object(packet, "local_hand_layout");
        if (layout == null) return false;
        var seat = seats[actor];
        int revision = number(layout, "revision", -1);
        if (revision < 0 || revision <= seat.handRevision) return false;
        var order = ints(layout, "order");
        if (!order.isEmpty() && (order.size() != seat.hand.size() || new HashSet<>(order).size() != order.size()
                || order.stream().anyMatch(i -> i < 0 || i >= seat.hand.size()))) {
            if (actor == viewer && !client.spectator) requestHandSync();
            return false;
        }
        seat.handRevision = revision;
        seat.handOrder = List.copyOf(order);
        if (actor == viewer && !client.spectator) {
            handDrag.clear();
            autoSort = order.isEmpty();
            lastSentHoverIndex = -1;
        }
        return true;
    }

    private void applyHandProjection(int actor, JsonObject packet) {
        if (packet.has("local_hand_tiles")) seats[actor].hand = ints(packet, "local_hand_tiles");
        applyHandLayout(actor, packet);
    }

    List<Tile> renderHandDrags(List<Tile> tiles) {
        if (handDrag.index < 0 || handDrag.index >= seats[viewer].hand.size()) return tiles;
        return handDrag.apply(tiles, viewer, handKey(viewer, handDrag.index), false, System.nanoTime());
    }

    private void sendHandDrag(int index, int slot, float offset, float depth) {
        if (client.online || seats[viewer].handRevision < 0) return;
        var packet = new JsonObject();
        packet.addProperty("type", "gamestate/local_drag_tile");
        packet.addProperty("gamestate_id", id);
        packet.addProperty("revision", seats[viewer].handRevision);
        packet.addProperty("hand_index", index);
        packet.addProperty("slot", slot);
        packet.addProperty("offset", Math.round(offset * 100));
        packet.addProperty("depth", Math.round(depth * 100));
        client.action(packet);
    }

    void cancelHandDrag(boolean announce) {
        if (draggingHand && announce) sendHandDrag(-1, 0, 0, 0);
        draggingHand = false;
        dragStartIndex = -1;
        handDrag.clear();
    }

    boolean beginHandPress(double x, double y, int width, int height) {
        if (!active || client.spectator || client.pos == null || ended) return false;
        Tile hit = pointedTile(x, y, width, height, -1);
        if (hit != null && hit.seat() == viewer && hit.key().startsWith("hand-")) {
            String key = hit.key();
            int index =
                    key.endsWith("-drawn")
                            ? seats[viewer].hand.size() - 1
                            : Integer.parseInt(key.substring(key.lastIndexOf('-') + 1));
            if (index < 0 || index >= seats[viewer].hand.size()) return false;
            if (hit.face() != face(seats[viewer].hand.get(index)) || !key.equals(handKey(viewer, index))) return true;
            dragStartIndex = index;
            dragStartX = x;
            dragStartY = y;
            draggingHand = false;
            return true;
        }
        return false;
    }

    boolean dragHand(double x, double y, int width, int height) {
        if (dragStartIndex < 0 || !active || client.spectator || ended || pausedAt != 0
                || options.contains(SichuanBoard.EXCHANGE) || isTenhouClaimActive()) return false;
        Seat own = seats[viewer];
        if (dragStartIndex >= own.hand.size()) {
            cancelHandDrag(true);
            return false;
        }
        if (!draggingHand) {
            if (Math.hypot(x - dragStartX, y - dragStartY) < 6.0) return true;
            clearDiscardSelection();
            draggingHand = true;
            lastDragPacket = 0;
        }
        var order = displayOrder(own);
        int source = order.indexOf(dragStartIndex);
        float rotation = TableOrientation.sceneDegrees(viewer, SeatedCamera.direction());
        String heldKey = handKey(viewer, dragStartIndex);
        var held = tiles().stream().filter(tile -> tile.key().equals(heldKey))
                .findFirst().orElse(null);
        if (held == null || source < 0) return true;
        var movement = HandTilePicker.dragDisplacement(client.pos, rotation, held, width, height,
                x - dragStartX, y - dragStartY, order.size());
        float offset = (float) movement.x(), depth = (float) movement.y();
        int slot = Math.clamp(Math.round(source + offset), 0, order.size() - 1);
        long now = System.nanoTime();
        handDrag.update(dragStartIndex, slot, own.handRevision, offset, depth, false, now);
        if (now - lastDragPacket >= 40_000_000L) {
            lastDragPacket = now;
            sendHandDrag(dragStartIndex, slot, offset, depth);
        }
        return true;
    }

    boolean releaseHand(double x, double y, int width, int height) {
        if (dragStartIndex < 0) return false;
        int idx = dragStartIndex;
        boolean wasDrag = draggingHand;
        if (wasDrag) dragHand(x, y, width, height);
        int slot = handDrag.index == idx ? handDrag.slot : -1;
        if (wasDrag) {
            var order = new ArrayList<>(displayOrder(seats[viewer]));
            int source = order.indexOf(idx);
            if (source >= 0 && slot >= 0 && slot != source) {
                order.remove(source);
                order.add(slot, idx);
                sendHandOrder(order, false);
            }
        }
        // Commit before releasing, so nearby observers can settle from the held pose.
        cancelHandDrag(true);
        if (!wasDrag && idx >= 0 && idx < seats[viewer].hand.size()) {
            var hit = pointedTile(x, y, width, height, viewer);
            if (hit != null && hit.key().equals(handKey(viewer, idx))
                    && hit.face() == face(seats[viewer].hand.get(idx))) clickHandTile(idx);
        }
        return true;
    }

    boolean clickNameplate(double mx, double my, int width, int height) {
        if (!active || ended || roundResult != null || !finalRanks.isEmpty()) return false;
        for (int seat = 0; seat < playerCount; seat++) {
            var slot = scoreSlot(seat, width, height);
            if (mx >= slot.x() && mx <= slot.x() + slot.width() && my >= slot.y() && my <= slot.y() + 24) {
                openSeatMenu(seat);
                client.update();
                return true;
            }
        }
        return false;
    }

    boolean clickHand(double x, double y, int width, int height) {
        return beginHandPress(x, y, width, height);
    }

    void widgets(SalasasaScreen screen) {
        actionRows = 0;
        if (!active || client.spectator) return;
        openingControlsHidden = openingDealPending();
        if (openingControlsHidden) {
            quickWidgets(screen);
            return;
        }
        if (sichuanLedger != null && finalRanks.isEmpty()) {
            boolean hasReady = !ended && (waitingForReady || options.contains("ready"));
            sichuanLedger.populate(screen, hasReady ? () -> respond("ready", 0, 0, null) : null,
                    readySeats.get(viewer));
            return;
        }
        if (ended && roundResult == null) {
            screen.button(
                    tr("salasasa.ui.table"),
                    screen.width / 2 - 40,
                    screen.height - 28,
                    80,
                    () -> {
                        clear();
                        client.show(
                                client.online
                                        ? SalasasaClient.Page.ROOMS
                                        : SalasasaClient.Page.SEAT);
                    });
            return;
        }
        if (roundResult != null && finalRanks.isEmpty()) {
            boolean hasReady = !ended && (waitingForReady || options.contains("ready"));
            boolean selfReady = hasReady && readySeats.get(viewer);
            Runnable confirm = hasReady && roundResult.allowsAcknowledgement() && sichuanResults.isEmpty() ? () -> {
                respond("ready", 0, 0, null);
            } : !roundResult.isDraw() && !roundResult.isStaged() && !ended && !hasReady ? () -> {
                roundResult = null;
                client.update();
            } : null;
            roundResult.populate(screen, hongqueResults.isEmpty() ? confirm : null, hasReady, selfReady);
            // When the round result panel is open and visible, suppress background hand/quick widgets so nothing overlaps it!
            if (roundResult.isReadyToShow() && !roundResult.hidden) return;
        }
        if (ended) return;
        Seat s = seats[viewer];
        int w = Math.min(35, (screen.width - 12) / Math.max(1, s.hand.size()));
        quickWidgets(screen);
        int x = (screen.width - w * s.hand.size()) / 2;
        for (int index : displayOrder(s)) {
            int tile = s.hand.get(index);
            String tileName = label(tile);
            var button = screen.button(tileName, x, screen.height - 24, w - 1, () -> clickHandTile(index));
            boolean selectable = canChooseHand(index) || canArmDiscard(tile);
            button.active = selectable;
            if (isTenhouClaimActive() && tenhouSelected.contains(index)) {
                button.setMessage(net.minecraft.network.chat.Component.literal(tileName).withStyle(st -> st.withColor(0xffff5555)));
            } else if (selectedHandTile(index) || (choosingRiichi && selectable)) {
                button.setMessage(net.minecraft.network.chat.Component.literal(tileName).withStyle(st -> st.withColor(0xffffd45a)));
            }
            x += w;
        }
        var choices = choices();
        if (roundResult != null && finalRanks.isEmpty()) {
            choices = choices.stream()
                    .filter(c -> !c.title().equals(tr("salasasa.ui.ready_label"))
                            && !c.title().equals(tr("salasasa.ui.confirm")))
                    .toList();
        }
        boolean visualCards = choices.stream().anyMatch(c -> !c.tiles().isEmpty());
        if (visualCards) {
            int cardW = 68;
            int cardH = 30;
            int gap = 6;
            int totalW = choices.size() * cardW + Math.max(0, choices.size() - 1) * gap;
            int startX = (screen.width - totalW) / 2;
            int cy = screen.height - 58;
            actionRows = 2;
            for (int i = 0; i < choices.size(); i++) {
                Choice item = choices.get(i);
                int bx = startX + i * (cardW + gap);
                if (!item.tiles().isEmpty()) {
                    var cardBtn = new CompatButton(
                            bx, cy, cardW, cardH,
                            net.minecraft.network.chat.Component.literal(item.title()),
                            b -> item.press().run(), n -> n.get()) {
                        @Override
                        protected void drawButton(GuiGraphics g, int mx, int my, float dt) {
                            boolean hov = isHovered() || isFocused();
                            var style = TableActionButtonStyle.forAction(item.visual());
                            int accent = style == null ? 0xffc468 : style.accent();
                            g.fill(getX() - 1, getY() - 1, getX() + getWidth() + 1, getY() + getHeight() + 1,
                                    (hov ? 0xff000000 : 0x99000000) | accent);
                            g.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(),
                                    hov ? 0xf0253a4a : 0xee16242e);
                            int tw = 16;
                            int th = 22;
                            int tilesW = item.tiles().size() * (tw + 2) - 2;
                            int tx = getX() + (getWidth() - tilesW) / 2;
                            int ty = getY() + (getHeight() - th) / 2;
                            for (int code : item.tiles()) {
                                boolean isTarget = normal(code) == normal(target) && code == target;
                                if (isTarget) {
                                    g.fill(tx - 1, ty - 1, tx + tw + 1, ty + th + 1, 0xffffa63a);
                                }
                                GuiTile.draw(g, face(code), tx, ty, tw, th);
                                tx += tw + 2;
                            }
                        }
                    };
                    cardBtn.active = pausedAt == 0;
                    cardBtn.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                            net.minecraft.network.chat.Component.literal(item.title())));
                    screen.widget(cardBtn);
                } else {
                    var cancelBtn = actionButton(screen, item, bx, cy + 5, 52);
                    cancelBtn.active = pausedAt == 0;
                }
            }
        } else {
            int left = scoreSlot(viewer, screen.width, screen.height).width() + 10;
            int available = screen.width - left;
            int cols = Math.max(1, available / 65);
            actionRows = Math.ceilDiv(choices.size(), cols);
            for (int i = 0; i < choices.size(); i++) {
                Choice item = choices.get(i);
                int n = Math.min(cols, choices.size() - (i / cols) * cols);
                actionButton(screen, item, left + (available - n * 65) / 2 + (i % cols) * 65,
                        screen.height - 47 - (i / cols) * 21, 64).active = pausedAt == 0;
            }
        }
    }

    private boolean openingDealPending() {
        return "GB".equals(channel) && scene.openingDealPending(scene.now());
    }

    private static net.minecraft.client.gui.components.Button actionButton(SalasasaScreen screen, Choice item,
                                                                           int x, int y, int width) {
        var style = TableActionButtonStyle.forAction(item.visual());
        if (style == null) return screen.button(item.title(), x, y, width, item.press());
        var button = style.createButton(item.title(), x, y, width, item.press());
        screen.widget(button);
        return button;
    }

    private boolean maySeeWaits() {
        return active && !ended && !client.spectator && (fanTips || countTips)
                && result.isEmpty() && !seats[viewer].won;
    }

    private int currentWaitKey() {
        var own = seats[viewer];
        if (channel.equals("hongque")) {
            if (!handAsk || !options.contains("cut")) return 0;
            return own.draw && !own.hand.isEmpty() ? cn.satori.mahjong.Java17Compat.last(own.hand) : -1;
        }
        int equivalent = own.hand.size() + 3 * own.melds.size();
        if (equivalent == 13) return 0;
        if (equivalent == 14 && own.draw && !own.hand.isEmpty() && cn.satori.mahjong.Java17Compat.last(own.hand) > 0)
            return cn.satori.mahjong.Java17Compat.last(own.hand);
        return -1;
    }

    boolean currentWaitVisible() {
        if (!maySeeWaits() || hintsDirty) return false;
        int key = currentWaitKey();
        return key >= 0 && hints.hasCurrentWait(key, key != 0 && !channel.equals("hongque"));
    }

    boolean pointAtCurrentWait(double x, double y, int width, int height) {
        return currentWaitVisible() && CurrentWaitIndicator.contains(width, height, x, y);
    }

    void renderHints(
            GuiGraphics graphics, Font font, int width, int height, int mouseX, int mouseY) {
        if (!maySeeWaits()) {
            hints.clearWhenUnused();
            hintsDirty = true;
            return;
        }
        var own = seats[viewer];
        if (hintsDirty) {
            var request = new JsonObject();
            var gson = new Gson();
            request.add("hand", gson.toJsonTree(own.hand));
            request.add("melds", gson.toJsonTree(own.melds));
            request.add("dora", gson.toJsonTree(dora));
            request.add("config", hintRules);
            request.addProperty("rule", qingque ? "qingque" : channel);
            request.addProperty("dingque", own.missingSuit);
            request.addProperty("sub_rule", playerCount == 3 ? "riichi/sanma" : sichuan.subRule);
            request.addProperty("minimum", minimumFan);
            request.addProperty("flowers", own.flowers.size());
            request.addProperty("fan", fanTips);
            request.addProperty("seatWind", viewer);
            request.addProperty("roundWind", Math.floorMod(Math.max(round - 1, 0) / playerCount, 4));
            request.addProperty("riichi", own.stick);
            if (regionalInfo.has("indicator") && regionalInfo.get("indicator").isJsonPrimitive())
                request.add("indicator", regionalInfo.get("indicator").deepCopy());
            if (channel.equals("beijing"))
                request.addProperty("discarded_hun", regionalFlag("discarded_hun", viewer));
            if (channel.equals("nanchang"))
                request.addProperty("jingdiao", regionalFlag("declared_jingdiao", viewer));
            if (channel.equals("wuhan")) {
                request.addProperty("sea", bool(regionalInfo, "sea"));
                request.add("public_table_fans", HongqueWire.array(regionalInfo, "fan_by_player").deepCopy());
            }
            if (channel.equals("hongque")) request.addProperty("discard_pending", handAsk && options.contains("cut"));
            hints.query(request);
            hintsDirty = false;
        }
        boolean visibleBadge = currentWaitVisible();
        boolean overBadge = visibleBadge && CurrentWaitIndicator.contains(width, height, mouseX, mouseY);
        if (visibleBadge) CurrentWaitIndicator.draw(graphics, font, width, height, overBadge);
        int discard = overBadge ? currentWaitKey() : -1;
        if (!overBadge && !own.hand.isEmpty() && (channel.equals("hongque")
                ? handAsk && options.contains("cut") : own.hand.size() % 3 == 2)) {
            int w = Math.min(35, (width - 12) / own.hand.size());
            int left = (width - w * own.hand.size()) / 2;
            if (mouseY >= height - 24 && mouseY < height - 5 && mouseX >= left
                    && mouseX < left + w * own.hand.size())
                discard = own.hand.get(displayOrder(own).get((mouseX-left)/w));
        }
        var rows = hints.rows(discard);
        if (rows == null || rows.isEmpty()) return;
        int[] visible = new int[59];
        for (int t : own.hand) countVisible(visible, t);
        for (var seat : seats) {
            for (int t : seat.river) countVisible(visible, t);
            if (playerCount == 3) for (int t : seat.flowers) countVisible(visible, t);
            for (var meld : seat.melds)
                for (int i = 1; i < meld.size(); i += 2) countVisible(visible, meld.get(i));
        }
        for (int tile : dora) countVisible(visible, tile);
        CurrentWaitIndicator.popup(graphics, font, width, height, rows, hints.describe(discard, visible, fanTips, countTips));
    }

    private static void countVisible(int[] visible, int tile) {
        int face = normal(tile);
        if (face > 0 && face < visible.length) visible[face]++;
    }

    void render(GuiGraphics g, Font font, int width, int height, int mouseX, int mouseY) {
        if (!active) return;
        syncTenhouHighlights();
        if (sichuanLedger != null && sichuanLedger.tick()) client.update();
        if (!sichuanResults.isEmpty() || !resultsBeforeStandings.isEmpty()) advanceSichuanResults();
        if (!hongqueResults.isEmpty() && roundResult != null && roundResult.finishedReveal()) {
            presentNextHongqueResult();
            client.update();
        }
        if (roundResult != null && roundResult.needsWidgetRefresh()) client.update();
        calls.tick(soundScene(), true);
        if (client.online && actionDeadline > 0 && !options.isEmpty()) {
            long sec = Math.max(0, (actionDeadline - actionClockNow() + 999999999L) / 1000000000L);
            // Casual mode uses 0 or a 24h sentinel timer (no time limit), so don't display countdown.
            if (sec > 0 && sec <= 1800) {
                if (sec <= 3 && sec != lastCountdownSecond) {
                    lastCountdownSecond = sec;
                    GuiCompat.playUiSound(
                            cn.satori.mahjong.SatoriMahjong.id("ui.countdown"),
                            1.0f, 0.85f);
                }
                String time = tr("salasasa.ui.time_left") + sec + tr("salasasa.ui.s_suffix");
                // Match Unity DecisionHudLayout: lower-right above hand, beside decision buttons
                int tw = font.width(time) + 12;
                int tx = Math.min(width - tw - 8, Math.round(width * 0.85f) - tw / 2);
                int ty = height - 46 - Math.max(0, actionRows - 1) * 21;
                int bg = sec <= 5 ? 0xd84a1c1c : 0xd01b2421;
                int border = sec <= 5 ? 0xffff6b6b : 0xffc89b54;
                g.fill(tx - 1, ty - 1, tx + tw + 1, ty + 16, border);
                g.fill(tx, ty, tx + tw, ty + 15, bg);
                g.drawCenteredString(font, time, tx + tw / 2, ty + 4, sec <= 5 ? 0xffff9090 : 0xffffe29c);
            }
        }
        var visibleCenter = scene.center(scene.now());
        TableCallHud.renderBoard(g, font, width, height, this, client.pos);
        g.drawString(font, roundCaption(visibleCenter), 8, 7, -1);
        renderSeats(g, font, width, height, mouseX, mouseY);
        if (!teamScore.isEmpty()) {
            int opposite = Math.floorMod(viewer + 2, playerCount);
            int y = scoreSlot(opposite, width, height).y() + 26;
            g.drawCenteredString(font, teamScore, width / 2, y, 0xffdacbe2);
        }
        if (!dora.isEmpty()) {
            int dx = 6 + font.width(client.tools.menuLabel()) + 18;
            String doraLbl = tr("salasasa.ui.dora_indicators");
            g.drawString(font, doraLbl, dx, 27, -1);
            dx += font.width(doraLbl) + 4;
            int tw = 14;
            int th = 19;
            for (int t : dora) {
                GuiTile.draw(g, face(t), dx, 21, tw, th);
                dx += tw + 2;
            }
        }
        renderRegionalMarkers(g, font);
        String sichuanInfo = sichuanStatus();
        if (!finalRanks.isEmpty() || roundResult != null) return;
        // Show active prompt for Sichuan phase, Riichi discard selection, or Tenhou claim guidance
        String prompt = choosingRiichi
                ? tr(channel.equals("shanghai") ? "salasasa.regional.shanghai_pick_ready" : "salasasa.prompt.riichi_discard")
                : isTenhouClaimActive()
                        ? tr("salasasa.prompt.tenhou_claim")
                        : sichuanInfo;
        if (!prompt.isEmpty()) {
            int statusY = height - 37 - actionRows * 21;
            var own = scoreSlot(viewer, width, height);
            int left = 0, right = width;
            if (statusY < own.y() + 23 && statusY + font.lineHeight > own.y()) {
                if (own.x() > width - own.x() - own.width()) right = own.x();
                else left = own.x() + own.width();
            }
            g.drawCenteredString(font, font.plainSubstrByWidth(prompt, right-left-12), (left+right)/2, statusY, 0xffffe29c);
        }
    }

    private String roundCaption(TableCenter visibleCenter) {
        String rule = switch (channel) {
            case "hongque" -> "salasasa.ranked.hongque";
            case "GB" -> qingque ? "salasasa.ranked.qingque" : "salasasa.ui.mcr";
            case "riichi" -> playerCount == 3 ? "salasasa.ranked.sanma" : "salasasa.ui.riichi";
            case "sichuan" -> "salasasa.ui.sichuan";
            default -> "salasasa.rule." + channel;
        };
        int displayRound = visibleCenter == null ? round : visibleCenter.matchRound();
        int displayRemaining = visibleCenter == null ? remaining : visibleCenter.remaining();
        boolean standardNanchang = standardNanchang();
        if (channel.equals("wuhan") || channel.equals("nanchang") && !standardNanchang) {
            String heading = tr("salasasa.hud.regional_round", tr(rule), displayRound, maxRound * playerCount, displayRemaining);
            return channel.equals("wuhan") && bool(regionalInfo, "sea")
                    ? heading + " · " + tr("salasasa.regional.sea") : heading;
        }
        if ((channel.equals("riichi") || standardNanchang) && displayRound > 0) {
            int windIndex = visibleCenter == null ? (displayRound - 1) / playerCount % 4 : visibleCenter.roundWind();
            int handNumber = visibleCenter == null ? (displayRound - 1) % playerCount + 1 : visibleCenter.round();
            String wind = tr("salasasa.hud.riichi_wind." + windIndex);
            String number = tr("salasasa.hud.riichi_hand." + handNumber);
            return tr("salasasa.hud.riichi_round",
                    tr(standardNanchang ? "salasasa.rule.nanchang.standard" : rule), wind, number, displayRemaining);
        }
        int total = maxRound * (channel.equals("hongque") ? 1 : playerCount);
        return tr("salasasa.hud.round", tr(rule),
                unlimited ? Integer.toString(displayRound) : displayRound + "/" + total, displayRemaining);
    }

    private boolean standardNanchang() {
        return channel.equals("nanchang") && text(regionalInfo, "rule_version").equals("nanchang-standard");
    }

    private void updateRegionalInfo(JsonObject frame, JsonArray events) {
        var info = cn.salasasa.platform.RegionalGamePackets.info(frame, channel);
        if (info != null) {
            int previous = number(regionalInfo, "indicator", 0);
            if (channel.equals("wuhan") && events != null && bool(info, "sea") && !bool(regionalInfo, "sea"))
                wuhanReserve = Math.max(0, wuhanPhysicalRemaining - 4);
            for (var property : info.entrySet()) regionalInfo.add(property.getKey(), property.getValue().deepCopy());
            if (channel.equals("wuhan") && info.has("wall_reserve")) wuhanReserve = number(info, "wall_reserve", wuhanReserve);
            if (events != null && previous == 0 && number(regionalInfo, "indicator", 0) > 0) {
                if (channel.equals("wuhan")) {
                    wall.draw(false);
                    wuhanPhysicalRemaining = Math.max(0, wuhanPhysicalRemaining - 1);
                    remaining = Math.max(0, wuhanPhysicalRemaining - wuhanReserve);
                }
                cue(events, "dora", -1, -1);
            }
        }
        presentation.regionalFaces(cn.salasasa.platform.RegionalGamePackets.jokerFaces(channel, regionalInfo));
    }

    private boolean regionalFlag(String key, int seat) {
        var list = HongqueWire.array(regionalInfo, key);
        return seat >= 0 && seat < list.size() && list.get(seat).isJsonPrimitive() && list.get(seat).getAsBoolean();
    }

    private void renderRegionalMarkers(GuiGraphics g, Font font) {
        var markers = switch (channel) {
            case "beijing" -> List.of("indicator", "hun");
            case "nanchang" -> List.of("indicator", "secondary");
            case "wuhan" -> List.of("indicator", "skin", "joker");
            default -> List.<String>of();
        };
        if (markers.isEmpty()) return;
        int x = 6 + font.width(client.tools.menuLabel()) + 18;
        for (String key : markers) {
            int marker = number(regionalInfo, "indicator", 0);
            List<Integer> tiles = key.equals("skin")
                    ? (regionalInfo.has("skins") ? ints(regionalInfo, "skins") : List.of(45)).stream()
                            .filter(tile -> tile > 0 && tile != marker).distinct().toList()
                    : List.of(number(regionalInfo, key, 0));
            if (tiles.isEmpty() || cn.satori.mahjong.Java17Compat.first(tiles) <= 0) continue;
            String caption = tr("salasasa.regional." + (channel.equals("nanchang")
                    ? key.equals("indicator") ? "primary_jing" : "secondary_jing" : key));
            g.drawString(font, caption, x, 27, 0xffeed5a1);
            x += font.width(caption) + 3;
            for (int tile : tiles) {
                GuiTile.draw(g, face(tile), x, 21, 14, 19);
                x += 16;
            }
            x += 5;
        }
        if (channel.equals("wuhan") && bool(regionalInfo, "sea"))
            g.drawString(font, tr("salasasa.regional.sea"), x, 27, 0xffeed5a1);
    }

    void receiveSticker(JsonObject packet) {
        if (!active || ended || !packet.has("sticker_info") || !packet.get("sticker_info").isJsonObject()
                || packet.has("gamestate_id") && !id.equals(text(packet, "gamestate_id"))) return;
        var info = packet.getAsJsonObject("sticker_info");
        int current = number(info, "player_index", -1);
        int original = number(info, "original_player_index", -1);
        for (int i = 0; i < seats.length; i++)
            if (original >= 0 && seats[i].original == original) { current = i; break; }
        if (current >= 0 && current < 4 && mutedStickers[current]) return;
        stickers.show(current, cn.salasasa.platform.TurtleSticker.number(text(info, "sticker")));
    }

    void renderTopOverlay(GuiGraphics g, Font font, int width, int height) {
        if (!active) return;
        if (!finalRanks.isEmpty()) {
            FinalStandingsHud.layout(font, finalRanks, width, height).render(g, font);
            return;
        }
        if (sichuanLedger != null) {
            sichuanLedger.render(g, font, width, height, readySeats);
        } else if (roundResult != null) {
            roundResult.render(g, font, width, height, readySeats);
        }
    }

    boolean hasBlockingResultOverlay() {
        return active && (!finalRanks.isEmpty() || sichuanLedger != null && !sichuanLedger.hidden
                || roundResult != null && roundResult.isReadyToShow() && !roundResult.hidden);
    }

    void renderSeats(GuiGraphics g, Font font, int width, int height) {
        renderSeats(g, font, width, height, -1, -1);
    }

    void renderSeats(GuiGraphics g, Font font, int width, int height, int mouseX, int mouseY) {
        boolean allowHover = !client.spectator && roundResult == null && finalRanks.isEmpty();
        for (int i = 0; i < playerCount; i++) {
            var seat = seats[i];
            String disp = seat.emptySeat ? tr("salasasa.ui.empty_seat") : seat.displayName();
            String name = tr("salasasa.ui.eswn").charAt(i) + " " + disp;
            String value = seat.emptySeat ? tr("salasasa.ui.click_add_bot") : Integer.toString(seat.score);
            if (!seat.emptySeat && !seat.flowers.isEmpty()) {
                String count = channel.equals("sichuan") ? "salasasa.hud.wins"
                        : playerCount == 3 ? "salasasa.sanma.nuki_count" : "salasasa.ui.flowers";
                value += tr(count) + seat.flowers.size();
            }
            if (!seat.emptySeat && seat.peida) {
                value += tr("salasasa.ui.peida_tag");
            }
            if (regionalFlag("declared_jingdiao", i)) value += "  " + tr("salasasa.regional.nanchang_ready");
            if (regionalFlag("tian_ting", i)) value += "  " + tr("salasasa.regional.beijing_ready");
            if (channel.equals("shanghai") && seat.stick) value += "  " + tr("salasasa.regional.shanghai_ready");
            if (!seat.emptySeat && channel.equals("sichuan") && seat.missingSuit > 0) {
                value += tr("salasasa.ui.void_tag", SichuanBoard.suit(seat.missingSuit - 1));
            }
            var slot = scoreSlot(i, width, height);
            SeatCompass.score(g, font, slot, name, value, i == turn, i == viewer);
            boolean hovered = allowHover
                    && mouseX >= slot.x() && mouseX <= slot.x() + slot.width()
                    && mouseY >= slot.y() && mouseY <= slot.y() + 24;
            if (hovered || seatMenuOpen == i) {
                int border = seatMenuOpen == i ? 0xffffa63a : 0xffffd875;
                g.fill(slot.x(), slot.y(), slot.x() + slot.width(), slot.y() + 1, border);
                g.fill(slot.x(), slot.y() + 22, slot.x() + slot.width(), slot.y() + 23, border);
                g.fill(slot.x(), slot.y(), slot.x() + 1, slot.y() + 23, border);
                g.fill(slot.x() + slot.width() - 1, slot.y(), slot.x() + slot.width(), slot.y() + 23, border);
                g.fill(slot.x() + 1, slot.y() + 1, slot.x() + slot.width() - 1, slot.y() + 22, 0x22ffd875);
            }
            stickers.draw(g, i, viewer, slot, width, height);
        }
    }

    static boolean compactHud(int width) { return width < 400; }

    static boolean sideFooter(int height) {
        return height <= 300 || !SeatedCamera.settings().equals(cn.satori.mahjong.protocol.TableCameraFraming.DEFAULT);
    }

    private int quickItemCount() {
        // Standard quick buttons: 理, [补 (GB with flowers)], 和, 鸣, 切
        return hasFlowers ? 5 : 4;
    }

    private boolean flowerTile(int tile) {
        return tile >= 51 && tile <= 58 || channel.equals("shanghai") && tile >= 45 && tile <= 47;
    }

    void skipRoundResultAnimation() {
        if (roundResult != null) roundResult.skipAnimation();
    }

    int toolsY(int width, int height) {
        int effectiveItems = Math.max(5, quickItemCount());
        int totalRows = 1 + effectiveItems; // fold button + quick items
        int step = 17; // 15px square button + 2px gap
        int totalH = totalRows * step;
        int preferred = Math.max(54, height / 2 - totalH / 2);
        int maxTop = Math.max(46, height - totalH - 64);
        return Math.min(preferred, maxTop);
    }

    SeatCompass.Slot scoreSlot(int seat, int width, int height) {
        int cardWidth = Math.min(100, Math.max(58, width / 6));
        int relative = Math.floorMod(displaySeat(seat) - viewer, 4);
        boolean replay = client.library.table != null;
        int barW = quickControlsCollapsed ? 15 : quickExpandedWidth(width);
        return switch (relative) {
            // Self: tucked directly under quick-action sidebar (min 5-item floor, expands downward if >5 items)
            case 0 -> {
                if (replay) yield new SeatCompass.Slot(width - cardWidth - 4, height - 50, cardWidth);
                int effectiveItems = Math.max(5, quickItemCount());
                int quickBottom = toolsY(width, height) + (1 + effectiveItems) * 17;
                int selfY = Math.min(height - 62, quickBottom + 4);
                yield new SeatCompass.Slot(4, selfY, cardWidth);
            }
            // Downstream (right): mid-right, well above the slim vertical Sticker button
            case 1 -> new SeatCompass.Slot(width - 4 - cardWidth, Math.max(46, height / 2 - 22), cardWidth);
            // Opposite (top): top-center cleanly above the table wall
            case 2 -> new SeatCompass.Slot((width - cardWidth) / 2, 4, cardWidth);
            // Upstream (left): placed cleanly to the RIGHT of the quick sidebar so it never overlaps at any GUI scale
            default -> new SeatCompass.Slot(4 + barW + 4, toolsY(width, height), cardWidth);
        };
    }
}
