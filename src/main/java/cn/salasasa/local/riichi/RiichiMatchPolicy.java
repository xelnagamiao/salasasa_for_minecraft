package cn.salasasa.local.riichi;

import static cn.salasasa.local.riichi.RiichiHand.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.Arrays;

/** Per-hand riichi events that cannot be reconstructed from a winning hand's tile list. */
public final class RiichiMatchPolicy {
    private final JsonObject config;
    private final JsonObject[] pao;
    private final boolean[] doubleRiichi;
    private int replacementSeat = -1,
            replacementSource = -1,
            lastDiscard = -1,
            pendingIndicators = 0;
    private boolean declarationDiscard, postKanDiscard;

    public RiichiMatchPolicy(JsonObject config) {
        this.config = config.deepCopy();
        int players = string(config, "sub_rule", "").equals("riichi/sanma") ? 3 : 4;
        pao = new JsonObject[players];
        doubleRiichi = new boolean[players];
        reset();
    }

    public void reset() {
        Arrays.setAll(pao, i -> new JsonObject());
        Arrays.fill(doubleRiichi, false);
        replacementSeat = replacementSource = lastDiscard = -1;
        declarationDiscard = postKanDiscard = false;
        pendingIndicators = 0;
    }

    public boolean doubleRiichi(int seat) {
        return doubleRiichi[seat];
    }

    public void beforeNuki() {
        replacementSeat = replacementSource = -1;
    }

    /** Flip the previous kan's parked indicators before another kan is announced. */
    public int beforeKan() {
        int count = takeIndicators();
        replacementSeat = replacementSource = -1;
        return count;
    }

    /**
     * Record a committed call after adding its OMU mask. Only the kan itself, never a robbed kan,
     * counts.
     */
    public int called(int seat, int source, String action, int tile, JsonArray resultingMasks) {
        boolean daiminkan = "gang".equals(action);
        if (daiminkan || "peng".equals(action))
            pao[seat] =
                    RiichiRound.recordPao(
                            pao[seat], resultingMasks, tile, source, daiminkan, config);
        boolean ankan = "angang".equals(action);
        if (!(ankan || daiminkan || "jiagang".equals(action))) return 0;
        replacementSeat = seat;
        replacementSource =
                daiminkan
                                && flag(
                                        detail(config, "pao_daiminkan_rinshan"),
                                        "pao_daiminkan_rinshan",
                                        false)
                        ? source
                        : -1;
        if (!flag(detail(config, "kan_dora"), "kan_dora", true)) return 0;
        if (ankan
                || string(detail(config, "kan_dora_timing"), "kan_dora_timing", "after_discard")
                        .equals("immediate")) return 1;
        pendingIndicators++;
        return 0;
    }

    /**
     * Call before evaluating responses to the discard. Returned indicators are now visible for ron
     * and scoring.
     */
    public int discarded(int seat, boolean declaration, boolean uninterruptedFirstTurn) {
        lastDiscard = seat;
        declarationDiscard = declaration;
        if (declaration && uninterruptedFirstTurn) doubleRiichi[seat] = true;
        postKanDiscard = replacementSeat == seat;
        replacementSeat = replacementSource = -1;
        return takeIndicators();
    }

    private int takeIndicators() {
        int value = pendingIndicators;
        pendingIndicators = 0;
        return value;
    }

    /**
     * Decorate the normal scorer input immediately before score(). Source is the
     * active/discarding/declaring seat.
     */
    public void decorate(JsonObject context, int candidate, int source) {
        boolean self = flag(context, "self", false);
        boolean concealed = flag(context, "robConcealedKong", false);
        boolean rob = flag(context, "robKong", false) || concealed;
        boolean robbingNuki = flag(context, "robNuki", false);
        boolean rinshan =
                self && (replacementSeat == candidate || flag(context, "afterKong", false));
        context.addProperty("afterKong", rinshan);
        // Robbing a concealed kan is a kokushi exception and does not confer the ordinary chankan
        // yaku.
        context.addProperty("robKong", rob && !concealed);
        if (rob || robbingNuki || rinshan) context.addProperty("lastTile", false);
        context.addProperty("doubleRiichi", doubleRiichi[candidate]);
        context.addProperty(
                "riichiDeclarationRon",
                !self && !rob && !robbingNuki && source == lastDiscard && declarationDiscard);
        context.addProperty(
                "postKanDiscardRon", !self && !rob && !robbingNuki && source == lastDiscard && postKanDiscard);
        context.add("pao_liability", pao[candidate].deepCopy());
        if (rinshan && replacementSource >= 0)
            context.addProperty("daiminkan_pao_liable", replacementSource);
        // Room-level options (red, tobi, multiron) and detailed options must remain available to
        // the scorer.
        context.add("config", config);
    }
}
