package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import com.google.gson.*;

import java.util.*;

final class TablePlayer {
    UUID id;
    final int uid;
    int bot;
    int hoveredIndex = -1;
    long lastDragUpdate = Long.MIN_VALUE;
    boolean dragging;
    int supplements;
    String name;
    int original, score, missing, baseScore, bank, consecutiveTimeouts;
    boolean disconnected,
            hosted,
            drawn,
            won,
            riichi,
            ippatsu,
            temporaryFuriten,
            permanentFuriten,
            wrongWin,
            pendingRiichiHorizontal,
            declareTenpai = true;
    final LocalHand hand = new LocalHand();
    final List<Integer> river = new ArrayList<>(),
            oldRiver = new ArrayList<>(),
            flowers = new ArrayList<>(),
            history = new ArrayList<>(),
            rounds = new ArrayList<>();
    final List<Boolean> sideways = new ArrayList<>();
    final List<List<Integer>> melds = new ArrayList<>();
    final Set<Integer> forbidden = new HashSet<>(), passedPungs = new HashSet<>();
    int passedRonFan = -1;

    TablePlayer(UUID id, String name, int uid, int bot, int score) {
        this.id = id;
        this.name = name;
        this.uid = uid;
        this.bot = bot;
        this.score = score;
    }

    void reset(int time) {
        hand.clear();
        river.clear();
        oldRiver.clear();
        flowers.clear();
        melds.clear();
        sideways.clear();
        forbidden.clear();
        passedPungs.clear();
        passedRonFan = -1;
        drawn = won = riichi = ippatsu = temporaryFuriten = permanentFuriten = wrongWin = pendingRiichiHorizontal = false;
        missing = 0;
        supplements = 0;
        hoveredIndex = -1;
        dragging = false;
        lastDragUpdate = Long.MIN_VALUE;
        baseScore = score;
        bank = time;
        declareTenpai = true;
    }

    int count(int face) {
        return (int) hand.stream().filter(t -> normal(t) == face).count();
    }

    int take(int face) {
        for (int i = 0; i < hand.size(); i++)
            if (normal(hand.get(i)) == face) return hand.remove(i);
        throw new IllegalStateException("Missing meld tile " + face);
    }

    List<String> tagList() {
        List<String> tags = new ArrayList<>();
        if (riichi) tags.add("riichi");
        if (wrongWin) tags.add("peida");
        if (disconnected) tags.add("offline");
        return tags;
    }

    JsonObject view(int index, boolean own) {
        var row =
                obj(
                        "user_id",
                        uid,
                        "local_bot_kind",
                        bot,
                        "username",
                        name,
                        "player_index",
                        index,
                        "original_player_index",
                        original,
                        "score",
                        score,
                        "remaining_time",
                        bank,
                        "hand_tiles_count",
                        hand.size(),
                        "discard_tiles",
                        river,
                        "discard_origin_tiles",
                        oldRiver,
                        "discard_riichi_flags",
                        sideways,
                        "combination_mask",
                        melds,
                        "huapai_list",
                        flowers,
                        "has_draw_slot",
                        drawn,
                        "riichi_accepted",
                        riichi,
                        "dingque_suit",
                        missing,
                        "score_history",
                        history,
                        "round_number_history",
                        rounds,
                        "is_hu",
                        won,
                        "tag_list",
                        tagList());
        if (own) row.add("hand_tiles", obj("v", hand).get("v"));
        if (own) row.add("local_hand_layout", handLayout());
        return row;
    }

    JsonObject handLayout() {
        return obj("revision", hand.revision(), "order", hand.order());
    }
}
