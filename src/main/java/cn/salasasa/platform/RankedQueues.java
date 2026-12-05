package cn.salasasa.platform;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Queue IDs and independent rating pools from the platform ranked catalogue. */
public final class RankedQueues {
    public static final String DOUBLES = "sichuan_doubles_elo_banzhuang";
    public static final String XUELIU = "sichuan_xueliu_exchange_elo_banzhuang";
    public static final List<String> GROUPS = List.of("guobiao", "riichi", "sanma", "qingque", "sichuan", "hongque", "other");

    public record Queue(String group, String tier, String mode, int hands, int players, int partySize) {
        public String ratingRule() {
            return switch (group) {
                case "sanma" -> "riichi_sanma";
                case "sichuan" -> switch (mode) {
                    case "exchange" -> "sichuan_xueliu_exchange";
                    case "doubles" -> "sichuan_doubles";
                    default -> group;
                };
                default -> group;
            };
        }
    }

    public static final Map<String, Queue> ALL = create();

    private RankedQueues() {}

    private static Map<String, Queue> create() {
        var queues = new LinkedHashMap<String, Queue>();
        grades(queues, "guobiao", "", 4, List.of("beginner", "intermediate", "advanced", "mcrpl"), true);
        grades(queues, "riichi", "riichi_", 4, List.of("beginner", "intermediate", "advanced"), false);
        grades(queues, "sanma", "riichi_sanma_", 3, List.of("beginner", "intermediate", "advanced"), false);
        queues.put("qingque_elo_quanzhuang", new Queue("qingque", "elo", "quanzhuang", 16, 4, 1));
        queues.put("qingque_elo_unlimited", new Queue("qingque", "elo", "unlimited", 0, 4, 1));
        queues.put("sichuan_elo_xuezhan", new Queue("sichuan", "elo", "xuezhan", 8, 4, 1));
        queues.put(XUELIU, new Queue("sichuan", "elo", "exchange", 8, 4, 1));
        queues.put(DOUBLES, new Queue("sichuan", "elo", "doubles", 8, 4, 2));
        queues.put("hongque_elo_banzhuang", new Queue("hongque", "elo", "banzhuang", 8, 4, 1));
        queues.put("hongque_elo_quanzhuang", new Queue("hongque", "elo", "quanzhuang", 16, 4, 1));
        return Collections.unmodifiableMap(queues);
    }

    private static void grades(Map<String, Queue> queues, String group, String prefix, int players,
                               List<String> tiers, boolean fullLength) {
        for (String tier : tiers) {
            queues.put(prefix + tier + "_dongfeng", new Queue(group, tier, "dongfeng", players, players, 1));
            queues.put(prefix + tier + "_banzhuang", new Queue(group, tier, "banzhuang", players * 2, players, 1));
            if (fullLength) queues.put(tier + "_quanzhuang", new Queue(group, tier, "quanzhuang", 16, 4, 1));
        }
    }

    public static String group(String key) {
        var queue = ALL.get(key);
        return queue == null ? "other" : queue.group();
    }
}
