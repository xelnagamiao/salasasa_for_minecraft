package cn.satori.mahjong.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** Unity-style MatchDescribePanel modal showing tier rules, pt settlement, timers, and rank admission. */
final class MatchDescribeScreen extends Screen {
    private final Screen parent;
    private final String group;
    private final List<FormattedCharSequence> lines = new ArrayList<>();
    private int left, top, panelW, panelH, bodyTop, bodyBottom, scroll, maxScroll;

    MatchDescribeScreen(Screen parent, String group) {
        super(Component.literal(titleFor(group)));
        this.parent = parent;
        this.group = group;
    }

    private static String titleFor(String group) {
        return switch (group) {
            case "guobiao" -> "国标麻将 · 排位场次说明与准入条件";
            case "riichi" -> "四人立直 · 排位场次说明与准入条件";
            case "sanma" -> "三人立直 · 排位场次说明与准入条件";
            case "qingque" -> "青雀 · 素点 Elo";
            case "hongque" -> "虹雀 · Elo 匹配";
            case "sichuan" -> "川麻血战 · 排位场次说明与准入条件";
            default -> "排位匹配 · 场次说明";
        };
    }

    private static List<String> bodyFor(String group) {
        return switch (group) {
            case "guobiao" -> List.of(
                    "【初级场 · 东风 / 半庄 / 全庄】",
                    "· 入场门槛：无限制（注册账号即可参与）",
                    "· 场得 pt：30 × (东风 0.49 / 半庄 0.7 / 全庄 1.0)",
                    "· 分配比例：+0.8 / +0.2 / -0.3 / -0.7",
                    "· 对局设置：番数提示、无错和、战术鸣牌，时间限制 20+5 秒",
                    "",
                    "【中级场 · 东风 / 半庄 / 全庄】",
                    "· 入场门槛：1 级至六段，可获最低段位特许",
                    "· 场得 pt：65 × (东风 0.49 / 半庄 0.7 / 全庄 1.0)",
                    "· 对局设置：无提示、开启错和、战术鸣牌，时间限制 20+8 秒",
                    "",
                    "【高级场 · 东风 / 半庄 / 全庄】",
                    "· 入场门槛：段位四段及以上",
                    "· 场得 pt：105 × (东风 0.49 / 半庄 0.7 / 全庄 1.0)",
                    "· 对局设置：无提示、开启错和、战术鸣牌，时间限制 20+5 秒",
                    "",
                    "【MCRPL 场 · 东风 / 半庄 / 全庄】",
                    "· 入场门槛：Salasasa 七段及以上",
                    "· 场得 pt：135 × (东风 0.49 / 半庄 0.7 / 全庄 1.0)",
                    "· 对局设置：无提示、无指针提示、开启错和、战术鸣牌，时间限制 20+5 秒");
            case "riichi" -> List.of(
                    "【四人立直 M 规 · 初级场（东风 / 半庄）】",
                    "· 入场门槛：无限制（注册账号即可参与）",
                    "· 规则：25000 点起始，30000 返点，赤宝牌 3 张，食断有、后付有",
                    "· 时间限制：20+5 秒",
                    "",
                    "【四人立直 M 规 · 中级场（东风 / 半庄）】",
                    "· 入场门槛：立直段位 1 级至六段，可获最低段位特许",
                    "· 规则：标准 M 规段位计分，时间限制 20+8 秒",
                    "",
                    "【四人立直 M 规 · 高级场（东风 / 半庄）】",
                    "· 入场门槛：立直段位四段及以上",
                    "· 规则：高段位场次，顺位马点权重更高，时间限制 20+5 秒");
            case "sanma" -> List.of(
                    "【三人立直 M 规 · 东风 / 半庄】",
                    "· 3 人开局，35000 起始，40000 返点，无 2 至 8 万，可拔北。",
                    "· 独立三麻段位。初级注册即可参加，中级 1 级至六段，高级四段起。",
                    "· 初级与高级时间限制 20+5 秒，中级 20+8 秒。");
            case "qingque" -> List.of(
                    "【全庄 16 局 / 无固定时限】",
                    "· 4 人开局，共用青雀素点 Elo。按实际局数、净素点与对手实力结算。",
                    "· 无固定时限可在本局后结束，撤回申请可继续。",
                    "· 时间限制 20+5 秒。");
            case "hongque" -> List.of(
                    "【半庄 8 局 / 全庄 16 局】",
                    "· 4 人开局，初始 Elo 1500，半庄 K=16，全庄 K=32。",
                    "· 按最终名次比较，并列算平局。两种局制分别匹配。",
                    "· 时间限制 20+5 秒。");
            case "sichuan" -> List.of(
                    "【川麻血战到底 · Elo 半庄战】",
                    "· 入场门槛：无限制（注册账号即可参与）",
                    "· 匹配方式：按入队顺序，满四人开局",
                    "· Elo 积分：初始 1500，K = 32",
                    "· 积分结算：按最终名次逐人比较，并列算平局",
                    "· 对局设置：血战到底、8 副、战术鸣牌，时间限制 20+5 秒",
                    "",
                    "【血流换三张 · Elo 半庄战】",
                    "· 4 人开局，8 副。换三张后定缺，可多次和牌，时间限制 20+5 秒。",
                    "",
                    "【血战 2V2 · Elo 半庄战】",
                    "· 邀请好友组队，队友对坐，8 副。任意队员可开始或取消匹配。",
                    "· 队伍均分用于预测胜负，队友获得相同 Elo 涨跌，时间限制 30+10 秒。");
            default -> List.of(
                    "当前分类下的场次暂未在 Minecraft 模组中开放排位匹配。",
                    "你可以在「国标」「四人立直」「川麻」分类中查看并加入已开放的排位队列，最多可同时加入 4 个队列。");
        };
    }

    @Override
    protected void init() {
        panelW = Math.min(440, width - 28);
        panelH = Math.min(260, height - 28);
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        bodyTop = top + 24;
        bodyBottom = top + panelH - 30;

        lines.clear();
        int wrapW = panelW - 22;
        for (String paragraph : bodyFor(group)) {
            if (paragraph.isEmpty()) {
                lines.add(FormattedCharSequence.EMPTY);
            } else {
                lines.addAll(font.split(Component.literal(paragraph), wrapW));
            }
        }
        int lineH = font.lineHeight + 3;
        int visible = Math.max(1, (bodyBottom - bodyTop) / lineH);
        maxScroll = Math.max(0, lines.size() - visible);
        scroll = Math.clamp(scroll, 0, maxScroll);

        addRenderableWidget(
                Button.builder(Component.literal("我知道了"), b -> onClose())
                        .bounds(left + (panelW - 96) / 2, top + panelH - 24, 96, 18)
                        .build());
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        if (maxScroll > 0 && vy != 0) {
            scroll = Math.clamp(scroll + (vy < 0 ? 1 : -1), 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, hx, vy);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float delta) {
        g.fill(0, 0, width, height, 0x88000000);
        g.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xff456270);
        g.fill(left, top, left + panelW, top + panelH, 0xf517272e);
        g.fill(left, top, left + panelW, top + 2, 0xffffa63a);
        g.drawString(font, title, left + 10, top + 9, 0xffffd479, false);

        g.fill(left + 8, bodyTop - 2, left + panelW - 8, bodyBottom + 2, 0x55101b24);
        int lineH = font.lineHeight + 3;
        int visible = Math.max(1, (bodyBottom - bodyTop) / lineH);
        for (int i = 0; i < visible && scroll + i < lines.size(); i++) {
            g.drawString(font, lines.get(scroll + i), left + 12, bodyTop + i * lineH + 2, 0xffe4ede9, false);
        }
        if (maxScroll > 0) {
            int trackH = bodyBottom - bodyTop;
            int thumbH = Math.max(12, trackH * visible / Math.max(1, lines.size()));
            int thumbY = bodyTop + (trackH - thumbH) * scroll / maxScroll;
            g.fill(left + panelW - 11, bodyTop, left + panelW - 8, bodyBottom, 0xff263b47);
            g.fill(left + panelW - 11, thumbY, left + panelW - 8, thumbY + thumbH, 0xff8bd5dd);
        }
        super.render(g, mx, my, delta);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float delta) {}

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
