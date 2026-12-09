package cn.salasasa.platform;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Stable action identities. Each presentation chooses its own labels and styling. */
public enum TableActionCatalog {
    CHI("chi", "chi_left", "chi_mid", "chi_right",
            "chi_first", "chi_second", "chi_third", "cl", "cm", "cr", "sequence"),
    PENG("peng", "peng_first", "peng_second", "peng_third", "p", "triplet"),
    GANG("gang", "zhigang", "minggang", "g"),
    ANGANG("angang", "ag"),
    JIAGANG("jiagang", "kong", "jg"),
    HU("hu", "win", "hu_first", "hu_second", "hu_third"),
    TSUMO("hu_self"),
    FLOWER("buhua", "bh"),
    NUKI("nuki"),
    SUPPLEMENT("supplement"),
    RAINBOW("rainbow", "hong_first", "hong_second", "hong_third"),
    DOUBLE("double"),
    RIICHI("riichi", "riichi_cut"),
    SHANGHAI_READY,
    TIANTING("tianting"),
    JINGDIAO("nc_jingdiao"),
    PASS("pass"),
    FORCE_PASS("force_pass"),
    CANCEL;

    private static final Map<String, TableActionCatalog> WORDS = new HashMap<>();

    static {
        for (var action : values()) {
            WORDS.put(action.name(), action);
            for (String word : action.words) {
                if (WORDS.putIfAbsent(word, action) != null)
                    throw new IllegalStateException("Duplicate table action alias: " + word);
            }
        }
    }

    private final List<String> words;

    TableActionCatalog(String... words) {
        this.words = List.of(words);
    }

    public static TableActionCatalog resolve(String word) { return WORDS.get(word); }

    public static TableActionCatalog resolve(String word, String rule) {
        if (word.equals("bd")) return rule.equals("hongque") ? SUPPLEMENT : null;
        if (word.equals("riichi_cut") && rule.equals("shanghai")) return SHANGHAI_READY;
        if (word.equals("nuki") && rule.equals("hongque")) return SUPPLEMENT;
        return resolve(word);
    }

}
