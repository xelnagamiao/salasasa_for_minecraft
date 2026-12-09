package cn.salasasa.platform;

/** Shared audio keys for live and recorded announcements. */
public final class TableCallSound {
    private TableCallSound() {}

    public static String voice(TableActionCatalog action, String rule) {
        return switch (action) {
            case CHI -> "call.chi";
            case PENG -> "call.pon";
            case GANG, ANGANG, JIAGANG -> "call.kan";
            case HU -> rule.equals("riichi") ? "call.ron" : "call.hu";
            case TSUMO -> rule.equals("riichi") ? "call.tsumo" : "call.hu";
            case FLOWER -> rule.equals("wuhan") ? "call.kan" : "call.buhua";
            case NUKI -> "call.nuki";
            case SUPPLEMENT -> "call.bupai";
            case RIICHI -> "call.reach";
            case SHANGHAI_READY, JINGDIAO -> "call.ting";
            case TIANTING -> "call.tianting";
            default -> "";
        };
    }
}
