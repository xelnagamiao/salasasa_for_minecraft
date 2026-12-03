package cn.satori.mahjong.client;

import net.minecraft.client.gui.GuiGraphics;

/** Type and colour choices for the four physical seats, before a room is created. */
enum SeatLobbyStyle {
    CURRENT("资料", "进行远程网络游戏",
            new Surface(0xeb17272e, 0xff17272e, 0xff2a404d, 0xff354b57, 0xff405864, 0xff52646c, 0xffe2bd73),
            new Lettering(0xffedf2f4, 0xffd7e1e8, 0xffffa500, 0xffff6767, 0xff76d6a4, 0xff282118)),
    FELT("查看资料", "进行远程网络游戏",
            new Surface(0xfa122d25, 0xff152b24, 0xff24493a, 0xff2c493b, 0xff3a5e4d, 0xff5e7b65, 0xffe8c68b),
            new Lettering(0xfffff4db, 0xffc6d7c9, 0xffffb568, 0xffff998d, 0xff8be1b4, 0xff302719)),
    PAPER("个人资料", "进行远程网络游戏",
            new Surface(0xfcf1ead7, 0xff28392f, 0xfffffae9, 0xffe6dec9, 0xfff9eed2, 0xff8b836e, 0xff344c3e),
            new Lettering(0xff332f29, 0xff58594c, 0xff994000, 0xffa52c33, 0xff2c674e, 0xfffff4dd)),
    INK("资料", "进行远程网络游戏",
            new Surface(0xfb101c30, 0xff162439, 0xff21334d, 0xff263a53, 0xff354d6a, 0xff566e88, 0xffaac8e6),
            new Lettering(0xffeff5ff, 0xffc3d3e4, 0xffffad62, 0xffff8790, 0xff93dec4, 0xff182a3e));

    record Surface(int panel, int header, int card, int button, int hover, int border, int primary) {}
    record Lettering(int text, int secondary, int signedName, int east, int online, int onPrimary) {}

    final String profileLabel;
    final String connectionLabel;
    final Surface surface;
    final Lettering lettering;

    SeatLobbyStyle(String profileLabel, String connectionLabel, Surface surface, Lettering lettering) {
        this.profileLabel = profileLabel;
        this.connectionLabel = connectionLabel;
        this.surface = surface;
        this.lettering = lettering;
    }

    SeatLobbyStyle next() {
        return switch (this) { case CURRENT -> FELT; case FELT -> PAPER; case PAPER -> INK; case INK -> CURRENT; };
    }

    void drawPanel(GuiGraphics g, int left, int top, int right, int bottom, int bodyTop) {
        g.fill(left, top, right, bottom, surface.panel());
        g.renderOutline(left, top, right - left, bottom - top, surface.border());
        g.fill(left + 1, top + 1, right - 1, bodyTop - 1, surface.header());
        g.fill(left + 1, bodyTop - 1, right - 1, bodyTop, surface.border());
    }
}
