package cn.satori.mahjong.client;

import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class RankedLobbyScreen extends CompatScreen {
  private final RankedLobby model;
  private int page, left, span;

  static Component label(String key, Object... args) {
    return Component.translatable("salasasa.ranked." + key, args);
  }

  RankedLobbyScreen(RankedLobby model) {
    super(label("title"));
    this.model = model;
  }

  void refresh() {
    rebuildWidgets();
  }

  Button button(Component text, int x, int y, int w, Runnable click) {
    return addRenderableWidget(Button.builder(text, b -> click.run()).bounds(x, y, w, 20).build());
  }

  @Override
  protected void init() {
    span = Math.min(width - 12, 372);
    left = (width - span) / 2;
    var help = addRenderableWidget(
        Button.builder(
                Component.translatable("salasasa.ranked.help_btn").withStyle(st -> st.withColor(0xffffd479)),
                b -> RenderCompat.setScreen(minecraft, new MatchDescribeScreen(this, model.group)))
            .bounds(left + span - 42, 4, 42, 16)
            .build());
    help.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
        Component.translatable("salasasa.ranked.help_tip")));
    var tabs = cn.salasasa.platform.RankedQueues.GROUPS;
    int tab = (span - (tabs.size() - 1) * 3) / tabs.size();
    for (int i = 0; i < tabs.size(); i++) {
      String group = tabs.get(i);
      button(
                  label(group),
                  left + i * (tab + 3),
                  22,
                  tab,
                  () -> {
                    model.group = group;
                    page = 0;
                    refresh();
                  })
              .active =
          !model.group.equals(group);
    }
    var available =
        model.queues.keySet().stream()
            .filter(q -> RankedLobby.groupOf(q).equals(model.group))
            .toList();
    int per = Math.max(1, (height - 111) / 22), last = Math.max(0, (available.size() - 1) / per);
    page = Math.clamp(page, 0, last);
    for (int i = page * per; i < Math.min(available.size(), (page + 1) * per); i++) {
      String key = available.get(i);
      var stat = model.queues.getAsJsonObject(key);
      boolean enrolled = model.joined.contains(key);
      String lockReason = model.lockReason(key, stat);
      boolean canJoin = lockReason.isEmpty();
      Component name =
          label(
              "row",
              name(key),
              TableTools.integer(stat, "waiting", 0),
              TableTools.integer(stat, "playing", 0),
              enrolled
                  ? label("withdraw")
                  : canJoin
                      ? label("join")
                      : RankedLobby.playable(key)
                          ? Component.literal(lockReason)
                          : label("unsupported"));
      button(name, left, 46 + (i - page * per) * 22, span, () -> model.change(key, !enrolled))
              .active =
          !model.committed
              && model.pending.isEmpty()
              && (enrolled || (canJoin && model.joined.size() < 4));
    }
    int half = (span - 3) / 2;
    button(
                LobbyLibrary.label("previous"),
                left,
                height - 48,
                half,
                () -> {
                  page--;
                  refresh();
                })
            .active =
        page > 0;
    button(
                LobbyLibrary.label("next"),
                left + half + 3,
                height - 48,
                span - half - 3,
                () -> {
                  page++;
                  refresh();
                })
            .active =
        page < last;
    button(LobbyLibrary.label("back"), left, height - 25, half, model::back).active =
        !model.committed;
    button(
                label("cancel_all"),
                left + half + 3,
                height - 25,
                span - half - 3,
                () -> model.change("", false))
            .active =
        !model.joined.isEmpty() && !model.committed && model.pending.isEmpty();
  }

  static Component name(String key) {
    if (key.equals("sichuan_elo_xuezhan")) return label("sichuan_elo");
    var queue = cn.salasasa.platform.RankedQueues.ALL.get(key);
    if (queue != null && queue.tier().equals("elo")) {
      return switch (queue.mode()) {
        case "exchange" -> label("sichuan_exchange");
        case "doubles" -> label("sichuan_doubles");
        default -> label("other_queue", label(queue.group()), label("elo"), label(queue.mode()));
      };
    }
    String[] words = key.split("_");
    if (!RankedLobby.playable(key)) {
      if (key.startsWith("riichi_sanma_"))
        return label(
            "other_queue",
            label("sanma"),
            label(words[words.length - 2]),
            label(words[words.length - 1]));
      String rule =
          key.startsWith("qingque_")
              ? "qingque"
              : key.startsWith("hongque_")
                  ? "hongque"
                  : key.startsWith("sichuan_doubles_")
                      ? "sichuan_doubles"
                      : key.startsWith("sichuan_xueliu_exchange_") ? "sichuan_exchange" : "unknown";
      String length = words[words.length - 1];
      if (!List.of("dongfeng", "banzhuang", "quanzhuang", "unlimited").contains(length))
        length = "unknown";
      return label("other_queue", label(rule), label("elo"), label(length));
    }
    return label("tier_mode", label(words[words.length - 2]), label(words[words.length - 1]));
  }

  @Override
  public void tick() {
    model.tick();
  }

  @Override
  public boolean isPauseScreen() {
    return false;
  }

  @Override
  public void onClose() {
    model.back();
  }

  //? if >=1.20.2 {
    @Override public void renderBackground(GuiGraphics g, int mx, int my, float dt) {}
    //?} else {
    /*@Override public void renderBackground(GuiGraphics g) {}
    *///?}

  @Override
  public void render(GuiGraphics g, int mx, int my, float dt) {
    g.fill(left - 4, 4, left + span + 4, height - 2, 0xe91a2b33);
    Component heading =
        model.committed ? label("found", name(model.winner)) : label("queues", model.joined.size());
    g.drawCenteredString(font, heading, width / 2, 9, 0xfff3f0e8);
    if (!model.status.getString().isEmpty())
      g.drawString(
          font,
          font.plainSubstrByWidth(model.status.getString(), span - 4),
          left + 2,
          height - 61,
          0xffdfcc9c);
    if (!model.serverDetail.isEmpty()
        && mx >= left
        && mx < left + span
        && my >= height - 64
        && my < height - 49)
      GuiCompat.tooltip(
          g,
          font,
          cn.salasasa.platform.PlatformText.notice(model.serverDetail), mx, my);
    super.render(g, mx, my, dt);
  }
}
