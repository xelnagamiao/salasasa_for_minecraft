package cn.satori.mahjong.client;

import com.google.gson.*;

import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.*;

/** Client-side gameplay preferences aligned with Open Mahjong Unity ConfigManager. */
final class PlayPreferences {
    enum ClaimStyle {
        MAJSOUL("雀魂式（选择具体的吃碰选项）"),
        TENHOU("天凤式（点选卡牌进行吃碰）");

        final String label;

        ClaimStyle(String label) {
            this.label = label;
        }

        ClaimStyle next() {
            return this == MAJSOUL ? TENHOU : MAJSOUL;
        }
    }

    enum AuraStyle {
        CHAMPAGNE_GOLD("香槟金（标准）", 0),
        ICE_BLUE("冰蓝光点", 1),
        AMBER_WISPS("琥珀细光", 2),
        MINIMALIST_GLOW("暖白微光（极简）", 3);

        final String label;
        final int variantId;

        AuraStyle(String label, int variantId) {
            this.label = label;
            this.variantId = variantId;
        }

        AuraStyle next() {
            return values()[(ordinal() + 1) % values().length];
        }
    }

    enum MouseShortcut {
        DOUBLE_CLICK("双击"),
        RIGHT_CLICK("右键"),
        NONE("无");

        final String label;

        MouseShortcut(String label) {
            this.label = label;
        }

        /** Unity MoqieShortcutMode order: 0 双击, 1 右键, 2 无. */
        MouseShortcut nextMoqie() {
            return switch (this) {
                case DOUBLE_CLICK -> RIGHT_CLICK;
                case RIGHT_CLICK -> NONE;
                case NONE -> DOUBLE_CLICK;
            };
        }

        /** Unity AskOtherPassShortcutMode order: 0 右键, 1 双击, 2 无. */
        MouseShortcut nextPass() {
            return switch (this) {
                case RIGHT_CLICK -> DOUBLE_CLICK;
                case DOUBLE_CLICK -> NONE;
                case NONE -> RIGHT_CLICK;
            };
        }

        static MouseShortcut parse(String raw, MouseShortcut fallback) {
            if (raw == null) return fallback;
            for (var v : values()) if (v.name().equalsIgnoreCase(raw)) return v;
            return fallback;
        }
    }

    private static final Path FILE =
            FabricLoader.getInstance().getConfigDir().resolve("salasasa-play-prefs.json");
    private static ClaimStyle claimStyle = ClaimStyle.MAJSOUL;
    private static AuraStyle auraStyle = AuraStyle.CHAMPAGNE_GOLD;
    private static MouseShortcut moqieShortcut = MouseShortcut.DOUBLE_CLICK;
    private static MouseShortcut passShortcut = MouseShortcut.RIGHT_CLICK;
    private static boolean showGiveUpButton = false;
    private static boolean loaded;

    private PlayPreferences() {}

    private static void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        if (Files.exists(FILE)) {
            try {
                JsonObject o = JsonParser.parseString(Files.readString(FILE)).getAsJsonObject();
                if (o.has("claim_style")) {
                    String s = o.get("claim_style").getAsString();
                    claimStyle = "TENHOU".equalsIgnoreCase(s) ? ClaimStyle.TENHOU : ClaimStyle.MAJSOUL;
                }
                if (o.has("aura_style")) {
                    String s = o.get("aura_style").getAsString();
                    for (var style : AuraStyle.values()) if (style.name().equalsIgnoreCase(s)) auraStyle = style;
                }
                if (o.has("moqie_shortcut")) {
                    moqieShortcut = MouseShortcut.parse(o.get("moqie_shortcut").getAsString(), MouseShortcut.DOUBLE_CLICK);
                }
                if (o.has("pass_shortcut")) {
                    passShortcut = MouseShortcut.parse(o.get("pass_shortcut").getAsString(), MouseShortcut.RIGHT_CLICK);
                }
                if (o.has("show_give_up_button")) {
                    showGiveUpButton = o.get("show_give_up_button").getAsBoolean();
                }
            } catch (Exception ignored) {}
        }
        ReactionTileAura.activeVariant = auraStyle.variantId;
    }

    private static void save() {
        try {
            Files.createDirectories(FILE.getParent());
            JsonObject o = new JsonObject();
            o.addProperty("claim_style", claimStyle.name());
            o.addProperty("aura_style", auraStyle.name());
            o.addProperty("moqie_shortcut", moqieShortcut.name());
            o.addProperty("pass_shortcut", passShortcut.name());
            o.addProperty("show_give_up_button", showGiveUpButton);
            Files.writeString(FILE, new GsonBuilder().setPrettyPrinting().create().toJson(o) + "\n");
        } catch (Exception ignored) {}
    }

    static ClaimStyle claimStyle() {
        ensureLoaded();
        return claimStyle;
    }

    static void toggleClaimStyle() {
        ensureLoaded();
        claimStyle = claimStyle.next();
        save();
    }

    static void setClaimStyle(ClaimStyle style) {
        ensureLoaded();
        if (style == null) return;
        claimStyle = style;
        save();
    }

    static AuraStyle auraStyle() {
        ensureLoaded();
        return auraStyle;
    }

    static void toggleAuraStyle() {
        ensureLoaded();
        auraStyle = auraStyle.next();
        ReactionTileAura.activeVariant = auraStyle.variantId;
        save();
    }

    static MouseShortcut moqieShortcut() {
        ensureLoaded();
        return moqieShortcut;
    }

    static void cycleMoqieShortcut() {
        ensureLoaded();
        moqieShortcut = moqieShortcut.nextMoqie();
        save();
    }

    static MouseShortcut passShortcut() {
        ensureLoaded();
        return passShortcut;
    }

    static void cyclePassShortcut() {
        ensureLoaded();
        passShortcut = passShortcut.nextPass();
        save();
    }

    static boolean showGiveUpButton() {
        ensureLoaded();
        return showGiveUpButton;
    }

    static void toggleShowGiveUpButton() {
        ensureLoaded();
        showGiveUpButton = !showGiveUpButton;
        save();
    }
}
