package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.LobbyLibrary.label;

import com.google.gson.*;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

final class LobbyLibraryScreen extends CompatScreen {
  private final LobbyLibrary library;
  private String lookup = "";
  private int left, top, span, foot, rowsX, rowsWidth;
  private boolean viewpointsOpen;
  private int hoverX, hoverY;
  private boolean hoverDirty;

  LobbyLibraryScreen(LobbyLibrary library) {
    super(label(library.mode == LobbyLibrary.Mode.WATCH ? "watch" : "records"));
    this.library = library;
  }

  void refresh() {
    rebuildWidgets();
  }

  private Button button(Component name, int x, int y, int w, Runnable action) {
    return addRenderableWidget(Button.builder(name, b -> action.run()).bounds(x, y, w, 20).build());
  }

  @Override
  protected void init() {
    span = Math.min(width - 12, 448);
    left = (width - span) / 2;
    top = 6;
    foot = height - 26;
    if (library.table != null) {
      hoverDirty = true;
      playback();
      return;
    }
    int filters = Math.min(span / 3, Math.max(font.width(label("supported")), font.width(label("other"))) + 14);
    rowsX = left + filters + 5;
    rowsWidth = span - filters - 5;
    button(label("supported"), left, top + 18, filters, () -> filter(true)).active =
        !library.supported;
    button(label("other"), left, top + 40, filters, () -> filter(false)).active =
        library.supported;
    int listTop = top + 18;
    int per =
        Math.max(1, (foot - listTop - (library.mode == LobbyLibrary.Mode.RECORD ? 49 : 27)) / 22);
    List<JsonObject> rows =
        library.entries.stream().filter(r -> library.supported(r) == library.supported).toList();
    int last = Math.max(0, (rows.size() - 1) / per);
    library.listPage = Math.clamp(library.listPage, 0, last);
    int y = listTop;
    for (int i = library.listPage * per;
        i < Math.min(rows.size(), (library.listPage + 1) * per);
        i++, y += 22) {
      var row = rows.get(i);
      var name = description(row);
      var b =
          addRenderableWidget(new CompatButton(rowsX, y, rowsWidth, 20, Component.literal(name),
              ignored -> library.enter(row), supplier -> supplier.get()) {
            @Override protected void drawButton(GuiGraphics g, int mx, int my, float dt) {
              //? if >=1.20.2 {
        GuiCompat.blitSprite(g, SalasasaScreen.BUTTON_SPRITES.get(this.active, (this.isHovered() || this.isFocused())), getX(), getY(), getWidth(), getHeight());
        //?}
              g.drawString(font, font.plainSubstrByWidth(getMessage().getString(), getWidth() - 12),
                  getX() + 6, getY() + (getHeight() - font.lineHeight) / 2 + 1,
                  active ? 0xfff3f0e8 : 0xffaeb4b7, false);
            }
          });
      b.setTooltip(
          Tooltip.create(
              Component.literal(name)
                  .append(
                      library.supported
                          ? Component.empty()
                          : Component.literal(" · ").append(label("unsupported")))));
      b.active = library.supported && library.id.isEmpty();
    }
    int third = (rowsWidth - 6) / 3;
    int nav = foot - (library.mode == LobbyLibrary.Mode.RECORD ? 44 : 22);
    button(
                label("previous"),
                rowsX,
                nav,
                third,
                () -> {
                  library.listPage--;
                  refresh();
                })
            .active =
        library.listPage > 0;
    button(label("refresh"), rowsX + third + 3, nav, third, () -> library.fetch(false)).active =
        !library.listing && library.id.isEmpty();
    button(
                label(library.listPage < last ? "next" : "load_more"),
                rowsX + 2 * third + 6,
                nav,
                rowsWidth - 2 * third - 6,
                () -> {
                  if (library.listPage < last) {
                    library.listPage++;
                    refresh();
                  } else library.fetch(true);
                })
            .active =
        library.listPage < last || library.more && !library.listing;
    if (library.mode == LobbyLibrary.Mode.RECORD) {
      var id = addRenderableWidget(new EditBox(font, rowsX, foot - 22, rowsWidth - 79, 20, label("id")));
      id.setHint(label("id"));
      id.setMaxLength(100);
      id.setValue(lookup);
      id.setResponder(v -> lookup = v);
      button(label("open"), left + span - 75, foot - 22, 75, () -> library.enter(lookup.trim()))
              .active =
          library.id.isEmpty();
    }
    button(label("back"), left, foot, 76, library::back);
  }

  private String description(JsonObject row) {
    String rule = SalasasaScreen.ruleName(LobbyLibrary.rules(row));
    String name =
        String.join(
            " · ",
            List.of(0, 1, 2, 3).stream()
                .map(i -> SalasasaClient.str(row, "player" + (i + 1) + "_name", ""))
                .filter(s -> !s.isBlank())
                .toList());
    if (library.mode == LobbyLibrary.Mode.RECORD) {
      name = SalasasaClient.str(row, "created_at", "");
      var players = row.getAsJsonArray("players");
      if (players != null && !players.isEmpty())
        name +=
            " · "
                + String.join(
                    " / ",
                    players.asList().stream()
                        .map(p -> SalasasaClient.str(p.getAsJsonObject(), "username", ""))
                        .filter(s -> !s.isBlank())
                        .limit(4)
                        .toList());
    }
    return rule + "   " + name;
  }

  private void filter(boolean value) {
    library.supported = value;
    library.listPage = 0;
    refresh();
  }

  private void playback() {
    int n = library.table.steps(library.round);
    int col = (span - 12) / 5;
    String nav = col < 68 ? "nav_short." : "";
    button(label(nav + "previous_round"), left, foot, col, () -> navigate(-1, 0)).active =
        library.round > 0;
    button(label(nav + "previous_step"), left + col + 3, foot, col, () -> navigate(0, -1)).active =
        library.step > 0;
    button(
        label(library.auto ? "pause" : "play"),
        left + 2 * (col + 3),
        foot,
        col,
        library::togglePlay);
    button(label(nav + "next_step"), left + 3 * (col + 3), foot, col, () -> navigate(0, 1)).active =
        library.step < n;
    button(
                label(nav + "next_round"),
                left + 4 * (col + 3),
                foot,
                span - 4 * (col + 3),
                () -> navigate(1, 0))
            .active =
        library.round + 1 < library.table.roundCount();
    button(label("back"), 5, 4, 64, library::back);
    int menuWidth = Math.clamp(font.width(label("perspective", library.identity(library.viewer))) + 20,
                              106, Math.max(107, width / 3));
    int menuX = width - 5 - menuWidth;
    var current = label("perspective", library.identity(library.viewer)).getString();
    var head = button(Component.literal(font.plainSubstrByWidth(current, menuWidth - 21)
        + (viewpointsOpen ? " ▴" : " ▾")), menuX, 4, menuWidth, () -> {
          viewpointsOpen = !viewpointsOpen;
          refresh();
        });
    head.setTooltip(Tooltip.create(Component.literal(current)));
    if (viewpointsOpen) {
      for (int i = 0; i < library.table.playerCount(); i++) {
        int player = i;
        String name = library.identity(player);
        var option = button(Component.literal(font.plainSubstrByWidth(name, menuWidth - 10)),
            menuX, 25 + 20 * i, menuWidth, () -> {
          viewpointsOpen = false;
          library.viewpoint(player);
        });
        option.active = player != library.viewer;
        option.setTooltip(Tooltip.create(Component.literal(name)));
      }
    } else if (library.mode == LobbyLibrary.Mode.WATCH) {
      button(label("latest"), menuX, 26, menuWidth, library::latest);
    }
    int toolsY = library.client.board.toolsY(width, height);
    boolean compact = PlayBoard.compactHud(width);
    int h = compact ? 15 : 18;
    int step = h + 2;
    boolean expanded = !library.toolsCollapsed;
    int expandedW = Math.min(width / 3, Math.max(58, java.util.stream.Stream.of("show_cuts", "open_hands", "hide_names", "dora_hints")
        .mapToInt(k -> font.width(label(k))).max().orElse(0) + 14));
    int barWidth = expanded ? expandedW : (compact ? 18 : 22);
    var fold = button(Component.literal(expanded ? "‹" : "›"), 4, toolsY, barWidth, () -> {
      library.toolsCollapsed = !library.toolsCollapsed;
      refresh();
    });
    GuiCompat.setHeight(fold, h);
    fold.setTooltip(Tooltip.create(label(expanded ? "collapse_tools" : "expand_tools")));
    int ty = toolsY + step;
    replayTool("show_cuts", net.minecraft.client.resources.language.I18n.get("salasasa.replay.short.show_cuts"), library.showDrawnDiscards, ty, barWidth, h, expanded, () -> library.showDrawnDiscards = !library.showDrawnDiscards);
    ty += step;
    replayTool("open_hands", net.minecraft.client.resources.language.I18n.get("salasasa.replay.short.open_hands"), library.openHands, ty, barWidth, h, expanded, () -> library.openHands = !library.openHands);
    ty += step;
    replayTool("hide_names", net.minecraft.client.resources.language.I18n.get("salasasa.replay.short.hide_names"), library.anonymous, ty, barWidth, h, expanded, () -> library.anonymous = !library.anonymous);
    if (library.table.riichi()) {
      replayTool("dora_hints", net.minecraft.client.resources.language.I18n.get("salasasa.replay.short.dora_hints"), PlayPreferences.replayDoraHints(), ty + step, barWidth, h,
          expanded, PlayPreferences::toggleReplayDoraHints);
    }
  }

  private void replayTool(String key, String shortGlyph, boolean enabled, int y, int w, int h, boolean expanded, Runnable toggle) {
    Component caption = expanded ? label(key) : Component.literal(shortGlyph);
    var b = button(caption, 4, y, w, () -> {
      toggle.run();
      library.renderFrame();
      refresh();
    });
    GuiCompat.setHeight(b, h);
    if (!expanded) b.setTooltip(Tooltip.create(label(key)));
    if (enabled) b.setMessage(b.getMessage().copy().withStyle(st -> st.withColor(0xffbc72)));
  }

  private void navigate(int rounds, int steps) {
    library.auto = false;
    library.move(rounds, steps);
  }

  @Override
  public boolean mouseClicked(double mx, double my, int button) {
    if (super.mouseClicked(mx, my, button)) return true;
    if (library.table != null && !viewpointsOpen) {
      if (button == 0) {
        navigate(0, 1);
        return true;
      }
      if (button == 1) {
        navigate(0, -1);
        return true;
      }
    }
    return false;
  }

  @Override
  public boolean keyPressed(int key, int scanCode, int modifiers) {
    if (library.table != null) {
      if (viewpointsOpen && key == InputConstants.KEY_ESCAPE) {
        viewpointsOpen = false;
        refresh();
        return true;
      }
      if (!viewpointsOpen) {
        if (key == InputConstants.KEY_SPACE) {
          library.togglePlay();
          return true;
        }
        if (key == InputConstants.KEY_LEFT || key == InputConstants.KEY_RIGHT
            || key == InputConstants.KEY_A || key == InputConstants.KEY_D) {
          int sign = (key == InputConstants.KEY_RIGHT || key == InputConstants.KEY_D) ? 1 : -1;
          boolean shift = (modifiers & 1) != 0;
          navigate(shift ? sign : 0, shift ? 0 : sign);
          return true;
        }
      }
    }
    return super.keyPressed(key, scanCode, modifiers);
  }

  @Override
  public void tick() {
    library.tick();
  }

  @Override
  public boolean isPauseScreen() {
    return false;
  }

  @Override
  public void onClose() {
    library.back();
  }

  //? if >=1.20.2 {
    @Override public void renderBackground(GuiGraphics g, int mx, int my, float dt) {}
    //?} else {
    /*@Override public void renderBackground(GuiGraphics g) {}
    *///?}

  @Override
  public void render(GuiGraphics g, int mx, int my, float dt) {
    if (library.table == null) {
      g.fill(left - 4, top - 3, left + span + 4, foot + 24, 0xe91a2b33);
      g.drawString(font, title, rowsX + 6, top, 0xfff3f0e8, false);
      boolean empty =
          library.entries.stream().noneMatch(row -> library.supported(row) == library.supported);
      if (empty && !library.listing)
        g.drawString(font, label("empty"), rowsX + 6, top + 24, 0xffb8c5c8, false);
      g.drawString(
          font,
          font.plainSubstrByWidth(library.status.getString(), span - 85),
          left + 81,
          foot + 6,
          0xffe5cf97,
          false);
    } else {
      // A new frame or viewpoint can replace tiles under a stationary pointer.
      if (hoverDirty || mx != hoverX || my != hoverY) {
        hoverDirty = false;
        hoverX = mx;
        hoverY = my;
        if (viewpointsOpen || getChildAt(mx, my).isPresent()) library.client.board.clearHover();
        else library.client.board.hover(mx, my, width, height);
      }
      library.client.board.renderSeats(g, font, width, height);
      var event = library.table.event(library.round, library.step);
      boolean shortFooter = PlayBoard.sideFooter(height);
      Component progress =
          label(
              shortFooter ? "progress_short" : "progress",
              library.round + 1,
              library.table.roundCount(),
              library.step,
              library.table.steps(library.round),
              eventText(event));
      var keys = label(shortFooter ? "keys_short" : "keys");
      int available = shortFooter ? library.client.board.scoreSlot(library.client.board.viewer, width, height).x() - 8 : width - 10;
      int w = Math.min(available, Math.max(font.width(keys), font.width(progress)) + 8);
      g.fill(4, foot - 28, 4 + w, foot - 2, 0xcb142026);
      SeatCompass.drawFittedLine(g, font, progress.getString(), 8, foot - 25, w, 0xffedebe5);
      g.drawString(font, keys, 8, foot - 13, 0xffbec8cb, false);
    }
    super.render(g, mx, my, dt);
  }

  static String eventText(JsonArray event) {
    String code = event.isEmpty() ? "opening" : event.get(0).getAsString();
    String key = code;
    if ((code.equals("liuju") || code.equals("blood")) && event.size() > 1 && event.get(1).isJsonPrimitive()) {
      String step = event.get(1).getAsString();
      if (java.util.Set.of("reveal_hu", "settle_hu", "chajiao", "settle_gang", "cha_refund", "final").contains(step)) {
        key = "settlement." + step;
      }
    }
    String action = GuiCompat.hasTranslation("salasasa.library." + key)
        ? label(key).getString() : code;
    if (event.size() > 1 && java.util.Set.of("c", "d", "gd", "bd", "bh", "p", "cl", "cm", "cr", "g", "ag", "jg", "dora").contains(code)) {
      action += " · " + PlayBoard.label(event.get(1).getAsInt());
    }
    if (java.util.Set.of("g", "ag", "jg").contains(code) && event.contains(new JsonPrimitive("gs"))) {
      action += " · " + label("gs").getString();
    }
    return action;
  }
}
