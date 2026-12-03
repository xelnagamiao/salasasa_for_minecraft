package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;
import cn.salasasa.platform.LobbyRules;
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
    private static final List<String> FAMILIES = List.of("guobiao", "riichi", "sichuan");
    private static final List<String> GB = List.of("beginner", "intermediate", "advanced", "mcrpl");
    private static final List<String> RIICHI = List.of("majsoul", "tenhou");
    private static final List<String> SICHUAN = List.of("sichuan", "sichuan_exchange");
    private static final List<String> LENGTHS = List.of("dongfeng", "banzhuang", "sanfeng", "quanzhuang");
    private static final List<String> TIER_OPTIONS = List.of("use_flowers", "tian_di_ren_he", "jinluo_mode",
            "hepai_limit", "tips", "count_tips", "pointer_tips", "open_cuohe", "tactical_call", "roundTimerValue", "stepTimerValue");
    private static final List<JsonObject> TIER_DEFAULTS = GB.stream().map(t -> LobbyRules.createGuobiao("", t, "dongfeng")).toList();
    private final List<Button> tierButtons = new ArrayList<>();
    private int x, subLabelX, top, contentX, contentWidth;
    private boolean sidebar;

    void populate(SalasasaScreen screen, Font font, int x, int y, int width) {
        this.x = x;
        top = y;
        int family = RIICHI.contains(screen.c.preset) ? 1 : SICHUAN.contains(screen.c.preset) ? 2 : 0;
        var groups = List.of(GB, RIICHI, SICHUAN);
        var group = groups.get(family);
        var families = new ArrayList<RoomChoiceMenu.Choice>();
        for (int i = 0; i < groups.size(); i++) {
            String next = groups.get(i).getFirst();
            families.add(new RoomChoiceMenu.Choice(tr("salasasa.rule." + FAMILIES.get(i)), () -> {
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
        screen.choices.button(screen, families.get(family).label(), tr("salasasa.form.short_" + FAMILIES.get(family)),
                famDropX, y, famDropW, families, family);

        subLabelX = famDropX + famDropW + gap;
        int subDropX = subLabelX + subLabelW;
        if (family == 2) {
            var variants = group.stream().map(p -> new RoomChoiceMenu.Choice(tr("salasasa.form." + p),
                    () -> { if (!p.equals(screen.c.preset)) screen.applyRulePreset(p, true); })).toList();
            int active = Math.max(0, group.indexOf(screen.c.preset));
            screen.choices.button(screen, variants.get(active).label(), subDropX, y, subDropW, variants, active);
        } else {
            String stdName = tr(family == 0 ? "salasasa.form.sub_guobiao" : "salasasa.form.sub_riichi");
            var single = List.of(new RoomChoiceMenu.Choice(stdName, () -> {}));
            screen.choices.button(screen, stdName, subDropX, y, subDropW, single, 0);
        }

        int guideX = subDropX + subDropW + gap;
        screen.button(guide, guideX, y, x + width - guideX, screen::openRuleGuide)
                .setTooltip(Tooltip.create(Component.literal(guide)));

        // Second row: sidebar presets (GB/Riichi) + full 4-option round lengths (1, 2, 3, 4)
        sidebar = family != 2;
        tierButtons.clear();
        int presetWidth = group.stream().mapToInt(p -> font.width(tr("salasasa.form." + p)) + 10).max().orElse(55);
        int sidebarWidth = sidebar ? Math.clamp(Math.max(width / 7, presetWidth), 55, 90) : 0;
        contentX = sidebar ? x + sidebarWidth + 7 : x;
        contentWidth = x + width - contentX;
        if (sidebar) {
            for (int i = 0; i < group.size(); i++) {
                String preset = group.get(i);
                String name = tr("salasasa.form." + preset);
                var b = screen.button(name, x, y + 36 + i * 21, sidebarWidth,
                        () -> screen.applyRulePreset(preset, true));
                if (family == 0) tierButtons.add(b);
                else if (preset.equals(screen.c.preset)) b.setMessage(Component.literal(name).withColor(0xffb65c));
            }
            updateTierColors(screen.c.settings);
        }
        // Local table: show 2 prominent mode buttons (竞技模式 / 休闲模式) above round lengths
        boolean local = !screen.c.online;
        localModeRow = local;
        if (local) {
            boolean casual = screen.c.settings.has("local_mode")
                    && "casual".equals(screen.c.settings.get("local_mode").getAsString());
            int modeGap = 4;
            int halfW = (contentWidth - modeGap) / 2;
            var compBtn = screen.button("竞技模式（牌桌无敌·防窥牌）", contentX, y + 24, halfW, () -> {
                screen.c.settings.addProperty("local_mode", "competitive");
                if (screen.c.settings.has("roundTimerValue") && screen.c.settings.get("roundTimerValue").getAsInt() == 0) {
                    screen.c.settings.addProperty("roundTimerValue", 20);
                    screen.c.settings.addProperty("stepTimerValue", 5);
                }
                screen.refresh();
            });
            var casBtn = screen.button("休闲模式（不限时·自由离桌·围观明牌）", contentX + halfW + modeGap, y + 24,
                    contentWidth - halfW - modeGap, () -> {
                screen.c.settings.addProperty("local_mode", "casual");
                screen.c.settings.addProperty("roundTimerValue", 0);
                screen.c.settings.addProperty("stepTimerValue", 0);
                screen.refresh();
            });
            if (!casual) compBtn.setMessage(Component.literal("竞技模式（牌桌无敌·防窥牌）").withColor(0xffffb65c));
            else casBtn.setMessage(Component.literal("休闲模式（不限时·自由离桌·围观明牌）").withColor(0xffffb65c));
        }
        int lengthRowY = local ? y + 46 : y + 24;
        int lengthX = contentX + font.width(tr("salasasa.form.length")) + 6;
        int available = x + width - lengthX;
        int currentRounds = screen.c.settings.get("gameround").getAsInt();
        for (int i = 0; i < LENGTHS.size(); i++) {
            String length = LENGTHS.get(i);
            int rounds = i + 1;
            String name = family == 2
                    ? tr("salasasa.form.sichuan_hands", rounds * 4)
                    : tr("salasasa.form." + length);
            int left = lengthX + i * available / LENGTHS.size();
            int btnW = lengthX + (i + 1) * available / LENGTHS.size() - left - 2;
            var b = screen.button(name, left, lengthRowY, btnW, () -> {
                screen.c.length = length;
                screen.c.settings.addProperty("gameround", rounds);
                screen.refresh();
            });
            if (rounds == currentRounds)
                b.setMessage(Component.literal(name).withColor(0xffb65c));
        }
    }

    void updateTierColors(JsonObject settings) {
        for (int i = 0; i < tierButtons.size(); i++) {
            var expected = TIER_DEFAULTS.get(i);
            boolean matches = TIER_OPTIONS.stream().allMatch(key -> expected.get(key).equals(settings.get(key)))
                    && (i == 0 || expected.get("cuohe_type").equals(settings.get("cuohe_type")));
            var b = tierButtons.get(i);
            var label = Component.literal(b.getMessage().getString());
            b.setMessage(matches ? label.withColor(0xffb65c) : label);
        }
    }

    private boolean localModeRow;

    int optionsX() { return contentX; }
    int optionsWidth() { return contentWidth; }
    int optionsY() { return top + (localModeRow ? 70 : 49); }

    void render(GuiGraphics g, Font font) {
        int ink = 0xffdce8e4;
        g.drawString(font, tr("salasasa.form.family"), x + 1, top + 5, ink, false);
        g.drawString(font, tr("salasasa.form.variant"), subLabelX + 1, top + 5, ink, false);
        if (sidebar) g.drawString(font, tr("salasasa.form.presets"), x + 1, top + 25, ink, false);
        g.drawString(font, tr("salasasa.form.length"), contentX, top + (localModeRow ? 51 : 29), ink, false);
    }
}
