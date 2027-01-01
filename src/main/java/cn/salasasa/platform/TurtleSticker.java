package cn.salasasa.platform;

import com.google.gson.JsonObject;

/** Sticker identifiers shared by the Minecraft table and the Salasasa platform. */
public final class TurtleSticker {
    public static final int COUNT = 9;
    public static final long COOLDOWN_NANOS = 5_000_000_000L;

    private TurtleSticker() {}

    public static int number(String path) {
        if (!path.startsWith("turtle/") && !path.startsWith("guigui/")) return 0;
        if (path.length() != 8) return 0;
        char digit = path.charAt(7);
        return digit >= '1' && digit <= '9' ? digit - '0' : 0;
    }

    /** Chinese aliases and the English default match gradle/language-assets.gradle. */
    public static String texturePath(int number, String language) {
        if (number < 1 || number > COUNT) throw new IllegalArgumentException("Unknown turtle sticker");
        String folder = switch (language) {
            case "zh_cn", "zh_hk", "zh_tw" -> "zh_cn/";
            case "ja_jp" -> "ja_jp/";
            default -> "en_us/";
        };
        return "textures/sticker/turtle/" + folder + number + ".png";
    }

    public static JsonObject request(String gameId, int number) {
        if (number < 1 || number > COUNT) throw new IllegalArgumentException("Unknown turtle sticker");
        var packet = new JsonObject();
        packet.addProperty("type", "gamestate/send_sticker");
        packet.addProperty("gamestate_id", gameId);
        packet.addProperty("sticker", "turtle/" + number);
        return packet;
    }
}
