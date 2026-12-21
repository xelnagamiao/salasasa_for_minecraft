package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;
import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.RuleCatalog;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** The rule family and variant identify the game. Presets configure that game. */
final class RoomRulePicker {
    private static final List<String> BUILTIN_FAMILIES = List.of("guobiao", "riichi", "sichuan", "qingque", "hongque");
    private static final List<String> GB = List.of("beginner", "intermediate", "advanced", "mcrpl");
    private static final List<String> YONMA = List.of("majsoul", "tenhou", "mleague");
    private static final List<String> SANMA = List.of("riichi_sanma", "sanma_tenhou");
    private static final List<String> SICHUAN = List.of("sichuan", "sichuan_exchange", "sichuan_doubles", "sichuan_xueliu_exchange");
    private static final List<String> LENGTHS = List.of("dongfeng", "banzhuang", "sanfeng", "quanzhuang");
    private static final List<String> TIER_OPTIONS = List.of("use_flowers", "tian_di_ren_he", "jinluo_mode",
            "hepai_limit", "tips", "count_tips", "pointer_tips", "open_cuohe", "tactical_call", "roundTimerValue", "stepTimerValue");
    private static final List<JsonObject> TIER_DEFAULTS = GB.stream().map(t -> LobbyRules.createGuobiao("", t, "dongfeng")).toList();
    private final List<Button> tierButtons = new ArrayList<>();
    private int x, subLabelX, top, contentX, contentWidth;
    private boolean sidebar, fixedLength;

    void populate(SalasasaScreen screen, Font font, int x, int y, int width) {
        this.x = x;
        top = y;
        var groups = new ArrayList<>(List.of(GB, YONMA, SICHUAN, List.of("qingque"), List.of("hongque")));
        var familyIds = new ArrayList<>(BUILTIN_FAMILIES);
        for (var spec : RuleCatalog.all()) {
            if (BUILTIN_FAMILIES.contains(spec.roomRule())) continue;
            if (!(screen.c.online ? RuleCatalog.supportsOnlinePreset(spec) : spec.hasLocalEngine())) continue;
            int existing = familyIds.indexOf(spec.roomRule());
            if (existing < 0) {
                familyIds.add(spec.roomRule());
                groups.add(new ArrayList<>(List.of(spec.preset())));
            } else groups.get(existing).add(spec.preset());
        }
        var spec = RuleCatalog.requirePreset(screen.c.preset);
        fixedLength = RuleCatalog.NANCHANG_STANDARD.equals(spec.subRule());
        int family = familyIds.indexOf(spec.roomRule());
        if (family < 0) family = 0;
        boolean sanma = RuleCatalog.seatCountForPreset(screen.c.preset) == 3;
        var group = groups.get(family);
        var families = new ArrayList<RoomChoiceMenu.Choice>();
        for (int i = 0; i < groups.size(); i++) {
            String next = cn.satori.mahjong.Java17Compat.first(groups.get(i));
            families.add(new RoomChoiceMenu.Choice(familyLabel(familyIds.get(i)), () -> {
                if (!group.contains(next)) screen.applyRulePreset(next, false);
            }));
        }

        // Single horizontal plane: 主规则 [dropdown]  子规则 [dropdown]  [我想添加自己的麻将规则]
        String famLabel = tr("salasasa.form.family");
        String subLabel = tr("salasasa.form.variant");
        String guide = tr("salasasa.form.contribute");
        int famLabelW = font.width(famLabel) + 4;
        int subLabelW = font.width(subLabel) + 4;
        int guideW = Math.min(Math.max(96, font.width(guide) + 12), width / 3);
        int gap = 5;
        int dropTotal = Math.max(80, width - famLabelW - subLabelW - guideW - gap * 3);
        int famDropW = dropTotal / 2;
        int subDropW = dropTotal - famDropW;

        int famDropX = x + famLabelW;
        screen.choices.button(screen, families.get(family).label(), family >= 3 ? families.get(family).label()
                        : tr("salasasa.form.short_" + familyIds.get(family)),
                famDropX, y, famDropW, families, family);

        subLabelX = famDropX + famDropW + gap;
        int subDropX = subLabelX + subLabelW;
        if (group.size() > 1 && family >= 2) {
            var variants = group.stream().map(p -> new RoomChoiceMenu.Choice(SalasasaScreen.presetName(p),
                    () -> { if (!p.equals(screen.c.preset)) screen.applyRulePreset(p, true); })).toList();
            int active = Math.max(0, group.indexOf(screen.c.preset));
            screen.choices.button(screen, variants.get(active).label(), subDropX, y, subDropW, variants, active);
        } else if (family == 1) {
            var variants = List.of(new RoomChoiceMenu.Choice(tr("salasasa.form.sub_riichi"),
                    () -> { if (sanma) screen.applyRulePreset("majsoul", true); }),
                    new RoomChoiceMenu.Choice(tr("salasasa.ranked.sanma"),
                    () -> { if (!sanma) screen.applyRulePreset("riichi_sanma", true); }));
            int active = sanma ? 1 : 0;
            screen.choices.button(screen, variants.get(active).label(), subDropX, y, subDropW, variants, active);
        } else if (family == 0) {
            String stdName = tr("salasasa.form.sub_guobiao");
            var single = List.of(new RoomChoiceMenu.Choice(stdName, () -> {}));
            screen.choices.button(screen, stdName, subDropX, y, subDropW, single, 0);
        }

        int guideX = subDropX + subDropW + gap;
        screen.button(guide, guideX, y, x + width - guideX, screen::openRuleGuide)
                .setTooltip(Tooltip.create(Component.literal(guide)));

        // Second row: sidebar presets (GB/Riichi) + full 4-option round lengths (1, 2, 3, 4)
        sidebar = family < 2;
        tierButtons.clear();
        var presets = family == 1 && sanma ? SANMA : group;
        int presetWidth = java.util.stream.Stream.concat(GB.stream(), YONMA.stream())
                .mapToInt(preset -> font.width(presetLabel(preset, false, 0)) + 10).max().orElse(55);
        int sidebarWidth = Math.clamp(Math.max(width / 7, presetWidth), 55, 90);
        contentX = x + sidebarWidth + 7;
        contentWidth = x + width - contentX;
        if (sidebar) {
            for (int i = 0; i < presets.size(); i++) {
                String preset = presets.get(i);
                String name = presetLabel(preset, sanma, i);
                var b = screen.button(name, x, y + 36 + i * 21, sidebarWidth,
                        () -> screen.applyRulePreset(preset, true));
                if (family == 0) tierButtons.add(b);
                else if (preset.equals(screen.c.preset)) b.setMessage(Component.literal(name).withStyle(st -> st.withColor(0xffb65c)));
            }
            updateTierColors(screen.c.settings);
        }
        if (fixedLength) return;
        int lengthRowY = y + 24;
        int lengthX = contentX + font.width(tr("salasasa.form.length")) + 6;
        int available = x + width - lengthX;
        int currentRounds = screen.c.settings.get("gameround").getAsInt();
        int lengths = sanma ? 2 : LENGTHS.size();
        for (int i = 0; i < lengths; i++) {
            String length = LENGTHS.get(i);
            int rounds = i + 1;
            String name = family == 2
                    || family == 4 ? tr("salasasa.form.sichuan_hands", rounds * 4)
                    : tr("salasasa.form." + length);
            int left = lengthX + i * available / lengths;
            int btnW = lengthX + (i + 1) * available / lengths - left - 2;
            var b = screen.button(name, left, lengthRowY, btnW, () -> {
                screen.c.length = length;
                screen.c.settings.addProperty("gameround", rounds);
                screen.refresh();
            });
            if (rounds == currentRounds)
                b.setMessage(Component.literal(name).withStyle(st -> st.withColor(0xffb65c)));
        }
    }

    private static String presetLabel(String preset, boolean sanma, int index) {
        if (preset.equals("mleague")) return "M.League";
        return tr("salasasa.form." + (sanma ? (index == 0 ? "majsoul" : "tenhou") : preset));
    }

    private static String familyLabel(String name) {
        return tr((name.equals("qingque") || name.equals("hongque") ? "salasasa.ranked." : "salasasa.rule.") + name);
    }

    void updateTierColors(JsonObject settings) {
        for (int i = 0; i < tierButtons.size(); i++) {
            var expected = TIER_DEFAULTS.get(i);
            boolean matches = TIER_OPTIONS.stream().allMatch(key -> expected.get(key).equals(settings.get(key)))
                    && (i == 0 || expected.get("cuohe_type").equals(settings.get("cuohe_type")));
            var b = tierButtons.get(i);
            var label = Component.literal(b.getMessage().getString());
            b.setMessage(matches ? label.withStyle(st -> st.withColor(0xffb65c)) : label);
        }
    }

    int roomNameX() { return contentX; }
    int roomNameY() { return top + (fixedLength ? 24 : 46); }
    int roomNameWidth() { return contentWidth; }

    int optionsX() { return contentX; }
    int optionsWidth() { return contentWidth; }
    int optionsY() { return roomNameY() + 24; }

    void render(GuiGraphics g, Font font) {
        int ink = 0xffdce8e4;
        g.drawString(font, tr("salasasa.form.family"), x + 1, top + 5, ink, false);
        g.drawString(font, tr("salasasa.form.variant"), subLabelX + 1, top + 5, ink, false);
        if (sidebar) g.drawString(font, tr("salasasa.form.presets"), x + 1, top + 25, ink, false);
        if (!fixedLength) g.drawString(font, tr("salasasa.form.length"), contentX, top + 29, ink, false);
        g.drawString(font, tr("salasasa.ui.room_name"), contentX, roomNameY() + 5, ink, false);
    }
}
