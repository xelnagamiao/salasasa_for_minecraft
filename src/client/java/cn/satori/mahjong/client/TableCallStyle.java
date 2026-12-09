package cn.satori.mahjong.client;

import cn.salasasa.platform.TableActionCatalog;
import java.util.Map;

/** Labels and motion for public announcements. Private decision buttons have their own presentation. */
record TableCallStyle(String label, boolean slides) {
    private static final Map<TableActionCatalog, TableCallStyle> STYLES = Map.ofEntries(
            entry(TableActionCatalog.CHI, "chow"),
            entry(TableActionCatalog.PENG, "pung"),
            entry(TableActionCatalog.GANG, "kong"),
            entry(TableActionCatalog.ANGANG, "concealed_kong"),
            entry(TableActionCatalog.JIAGANG, "added_kong"),
            entry(TableActionCatalog.HU, "win", false),
            entry(TableActionCatalog.TSUMO, "self_drawn", false),
            entry(TableActionCatalog.FLOWER, "replace_flower"),
            entry(TableActionCatalog.NUKI, "nuki"),
            entry(TableActionCatalog.SUPPLEMENT, "supplement"),
            entry(TableActionCatalog.RAINBOW, "rainbow"),
            entry(TableActionCatalog.DOUBLE, "double"),
            entry(TableActionCatalog.RIICHI, "riichi"),
            entry(TableActionCatalog.SHANGHAI_READY, "shanghai_ready"),
            entry(TableActionCatalog.TIANTING, "beijing_ready"),
            entry(TableActionCatalog.JINGDIAO, "nanchang_ready"));

    private static Map.Entry<TableActionCatalog, TableCallStyle> entry(TableActionCatalog action, String label) {
        return entry(action, label, true);
    }

    private static Map.Entry<TableActionCatalog, TableCallStyle> entry(TableActionCatalog action, String label,
                                                                      boolean slides) {
        return Map.entry(action, new TableCallStyle("salasasa.action." + label, slides));
    }

    static TableCallStyle forAction(TableActionCatalog action) {
        return action == null ? null : STYLES.get(action);
    }
}
