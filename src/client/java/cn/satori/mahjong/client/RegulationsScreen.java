package cn.satori.mahjong.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** Scrollable modal showing the Salasasa platform account regulations (matching Unity LoginPanel). */
final class RegulationsScreen extends Screen {
    private static final String[] PARAGRAPHS = {
        "总则",
        "1. Salasasa（中文名称萨拉飒飒）麻将平台是 open_mahjong_unity（以下简称 OMU）开源项目的示例服务器，本平台是区别于开源项目的独立项目，目前由 OMU 仓库作者进行维护，但两者并无从属关系。",
        "2. 玩家在阅读本规约时应当确认目前的域名是否是 salasasa.cn、是否使用的是正确的官方客户端与正版渠道。",
        "3. 用户在使用 Salasasa 麻将平台注册账户、进行对局时，需遵守本规约的所有规定。",
        "4. 平台可能会对本规约进行解释或修订，在更新用户协议以后，如果您继续使用 Salasasa 平台，即视为您已接受变更后的协议。",
        "",
        "账户与账户信息管理规定",
        "1. 您在平台上注册的账户属于您个人，不得转借、出租、转让他人使用；平台能够豁免部分初、中级场合理情况下的账户共享行为，但若造成不良影响平台仍会处理。",
        "2. 平台有权对敏感昵称、违法行为、破坏公共秩序、侮辱发言、通牌作弊等账户进行警告、封禁、删除数据等处罚，并说明原因；长期（超过半年）无登录记录的账户可能会被回收。",
        "3. 为促进国内麻将竞技水平的持续发展，您的所有对局数据都会在数据站上可查并且公开，并允许用于数据统计、AI 训练、制作视频等公共领域用途（段位、头像、签名等非对局数据不在此列）。",
        "",
        "对平台与玩家行为的义务与规范",
        "1. Salasasa 平台保证不会对特定用户或 IP 针对性使用控牌、优待等非公平行为，核心牌山构建与行牌逻辑与开源项目 open_mahjong_unity 保持一致。",
        "2. 若对发牌公平性提出指控，请提供实际证据；平台保留对公共领域恶意造谣控牌行为维权的权利。",
        "3. 本平台基于 open_mahjong_unity 构建，作为示例平台拥有独立运营说明与条款。"
    };

    private final Screen parent;
    private final Runnable onAgree;
    private final List<FormattedCharSequence> wrapped = new ArrayList<>();
    private int left, top, panelW, panelH, bodyTop, bodyBottom, scrollOffset, visibleLines;

    RegulationsScreen(Screen parent, Runnable onAgree) {
        super(Component.literal("萨拉飒飒平台账户规约"));
        this.parent = parent;
        this.onAgree = onAgree;
    }

    @Override
    protected void init() {
        panelW = Math.min(440, width - 28);
        panelH = Math.min(280, height - 24);
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        bodyTop = top + 24;
        bodyBottom = top + panelH - 30;
        wrapped.clear();
        for (String p : PARAGRAPHS) {
            if (p.isEmpty()) wrapped.add(FormattedCharSequence.EMPTY);
            else wrapped.addAll(font.split(Component.literal(p), panelW - 24));
        }
        visibleLines = Math.max(1, (bodyBottom - bodyTop) / 12);
        scrollOffset = Math.clamp(scrollOffset, 0, Math.max(0, wrapped.size() - visibleLines));
        int btnW = 100;
        addRenderableWidget(Button.builder(Component.literal("同意并返回"), b -> {
            if (onAgree != null) onAgree.run();
            minecraft.setScreen(parent);
        }).bounds(left + panelW / 2 - btnW - 4, bodyBottom + 6, btnW, 19).build());
        addRenderableWidget(Button.builder(Component.literal("关闭"), b -> onClose())
                .bounds(left + panelW / 2 + 4, bodyBottom + 6, btnW, 19).build());
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        if (v != 0) {
            scrollOffset = Math.clamp(scrollOffset + (v > 0 ? -2 : 2), 0, Math.max(0, wrapped.size() - visibleLines));
            return true;
        }
        return super.mouseScrolled(mx, my, h, v);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        g.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xff4c5956);
        g.fill(left, top, left + panelW, top + panelH, 0xf51c2422);
        g.fill(left, top, left + panelW, top + 2, 0xffffa63a);
        g.drawString(font, title, left + 10, top + 8, 0xffffd479, false);
        for (int i = 0; i < visibleLines && scrollOffset + i < wrapped.size(); i++) {
            g.drawString(font, wrapped.get(scrollOffset + i), left + 10, bodyTop + i * 12, 0xffe4e9e6, false);
        }
        if (wrapped.size() > visibleLines) {
            int barH = bodyBottom - bodyTop;
            int thumbH = Math.max(10, barH * visibleLines / wrapped.size());
            int thumbY = bodyTop + (barH - thumbH) * scrollOffset / Math.max(1, wrapped.size() - visibleLines);
            g.fill(left + panelW - 6, bodyTop, left + panelW - 3, bodyBottom, 0xff2b3532);
            g.fill(left + panelW - 6, thumbY, left + panelW - 3, thumbY + thumbH, 0xff9eb3aa);
        }
        super.render(g, mx, my, dt);
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float dt) {}
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.setScreen(parent); }
}
