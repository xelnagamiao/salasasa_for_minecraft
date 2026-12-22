package cn.satori.mahjong.client;

import cn.salasasa.platform.PlatformText;

import com.google.gson.JsonObject;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.Tooltip;

import java.util.ArrayList;
import java.util.List;

/** Central lobby and recovery controls; readiness is always confirmed by a cloud snapshot. */
final class GameRoomScreen extends SatoriScreen {
    private final List<Checkbox> ready = new ArrayList<>();
    private long version = -1;
    private boolean wasBusy;
    private boolean readinessPending;

    GameRoomScreen(ClientController client) {
        super(client, "room.title");
    }

    private boolean owner() {
        return client.view != null
                && client.user() != null
                && client.view.owner().equals(client.user().id());
    }

    @Override
    protected void build() {
        ready.clear();
        var view = client.view;
        version = view == null ? -1 : view.version;
        int half = (panelWidth - 28) / 2;
        int row = Math.min(40, (panelHeight - 122) / 4);
        if (view != null) {
            var seats = view.publicData().getAsJsonArray("seats");
            for (int i = 0; i < 4; i++) {
                var seat = seats.get(i).getAsJsonObject();
                int index = i;
                //? if >=1.20.3 {
                var box =
                        Checkbox.builder(tr("room.ready"), font)
                                .pos(left + panelWidth - 84, top + 49 + row * i)
                                .selected(seat.get("ready").getAsBoolean())
                                .onValueChange(
                                        (widget, checked) -> {
                                            if (client.view == null
                                                    || client.view.version != version) return;
                                            JsonObject body = new JsonObject();
                                            body.addProperty("ready", checked);
                                            readinessPending = true;
                                            client.command("PUT", "/ready", body);
                                            // Do not optimistically show a readiness value that
                                            // Rust has not accepted.
                                            widget.active = false;
                                            init();
                                        })
                                .build();
                //?} else {
                /*var box = new ReadyCheckbox(left + panelWidth - 84, top + 49 + row * i, 80, 20,
                        tr("room.ready"), seat.get("ready").getAsBoolean(), checked -> {
                    if (client.view == null || client.view.version != version) return;
                    JsonObject body = new JsonObject();
                    body.addProperty("ready", checked);
                    readinessPending = true;
                    client.command("PUT", "/ready", body);
                });
                box.setOnToggle(() -> {
                    box.active = false;
                    init();
                });
                *///?}
                box.setTooltip(
                        Tooltip.create(
                                tr(
                                        index == view.viewerSeat
                                                ? "room.ready_help"
                                                : "room.other_ready")));
                ready.add(addRenderableWidget(box));
            }
        }
        String status = view == null ? "connecting" : view.status();
        int y = panelHeight - 74;
        if (status.equals("waiting_players") || status.equals("ready"))
            button(
                    tr("table.start"),
                    12,
                    y,
                    half,
                    () -> owner() && client.view.status().equals("ready") && connected(),
                    () -> client.command("POST", "/start", new JsonObject()));
        else if (status.equals("paused"))
            button(
                    tr("table.manage"),
                    12,
                    y,
                    half,
                    this::owner,
                    () -> RenderCompat.setScreen(minecraft, new ManageScreen(client)));
        else if (status.equals("finished"))
            button(
                    "table.result",
                    12,
                    y,
                    half,
                    () -> RenderCompat.setScreen(minecraft, new MatchResultScreen(client)));
        else
            button(
                    tr("room.table"),
                    12,
                    y,
                    half,
                    () ->
                            client.view != null
                                    && client.view.status().equals("playing")
                                    && SeatedCamera.active(),
                    client::showGame);
        button(
                tr("table.reconnect"),
                16 + half,
                y,
                half,
                () -> client.game != null,
                () -> client.join(client.game.gameId.toString(), false));
        button(
                "games.title",
                12,
                panelHeight - 46,
                half,
                () -> RenderCompat.setScreen(minecraft, new TableScreen(client)));
        button(
                tr("table.copy_id"),
                16 + half,
                panelHeight - 46,
                half,
                () -> client.game != null,
                () -> {
                    minecraft.keyboardHandler.setClipboard(client.game.gameId.toString());
                    client.message = "id_copied";
                });
    }

    private boolean connected() {
        return client.game != null
                && client.connection.equals("connected")
                && !client.game.hasPending();
    }

    @Override
    public void tick() {
        if ((client.view == null ? -1 : client.view.version) != version
                || wasBusy && !client.busy
                || readinessPending && !client.busy) {
            readinessPending = false;
            init();
        }
        wasBusy = client.busy;
        super.tick();
    }

    @Override
    public void refreshButtons() {
        super.refreshButtons();
        for (int i = 0; i < ready.size(); i++)
            ready.get(i).active =
                    !client.busy
                            && connected()
                            && client.view != null
                            && i == client.view.viewerSeat
                            && (client.view.status().equals("waiting_players")
                                    || client.view.status().equals("ready"));
    }

    @Override
    public void render(GuiGraphics g, int x, int y, float delta) {
        super.render(g, x, y, delta);
        var view = client.view;
        label(
                g,
                tr(view == null ? "games.loading" : "status." + view.status()),
                12,
                32,
                0xFFFFD78C);
        if (view == null) return;
        int row = Math.min(40, (panelHeight - 122) / 4);
        var seats = view.publicData().getAsJsonArray("seats");
        for (int i = 0; i < 4; i++) {
            var seat = seats.get(i).getAsJsonObject();
            int yy = 49 + row * i;
            String id =
                    seat.get("kind").getAsString().equals("ai")
                            ? "AI " + (i + 1)
                            : seat.get("user_id").getAsString();
            String prefix =
                    new String[] {PlatformText.tr("salasasa.ui.east_label"), PlatformText.tr("salasasa.ui.south"), PlatformText.tr("salasasa.ui.west"), PlatformText.tr("salasasa.ui.north")}[i]
                            + (i == view.viewerSeat ? " · " + tr("room.you").getString() : "");
            label(g, prefix, 12, yy, 0xFFB4D7CE);
            fittedLabel(g, id, 12, yy + 11, panelWidth - 108, 0xFFFFFFFF);
        }
    }

    //? if <1.20.3 {
    /*private static final class ReadyCheckbox extends Checkbox {
        private final java.util.function.Consumer<Boolean> onValue;
        private Runnable onToggle = () -> {};

        ReadyCheckbox(int x, int y, int width, int height, net.minecraft.network.chat.Component message, boolean selected,
                      java.util.function.Consumer<Boolean> onValue) {
            super(x, y, width, height, message, selected);
            this.onValue = onValue;
        }

        void setOnToggle(Runnable onToggle) {
            this.onToggle = onToggle;
        }

        @Override
        public void onPress() {
            super.onPress();
            onValue.accept(selected());
            onToggle.run();
        }
    }
    *///?}
}
