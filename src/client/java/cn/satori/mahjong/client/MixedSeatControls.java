package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import static cn.satori.mahjong.client.SalasasaClient.*;

import cn.salasasa.platform.SalasasaEnvironment;
import cn.satori.mahjong.protocol.TableOrientation;

import com.google.gson.JsonObject;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class MixedSeatControls {
    private final SalasasaClient c;
    private JsonObject challenge;
    private JsonObject lobbyCreation;
    private int pendingProfile;
    private SalasasaEnvironment profileEnvironment;
    private String synced = "";

    MixedSeatControls(SalasasaClient client) {
        c = client;
    }

    static void add(SalasasaScreen screen, int x, int y, int width) {
        var c = screen.c;
        int half = width / 2 - 2;
        boolean host = flag(c.seat, "host"),
                created = flag(c.seat, "created"),
                publicRoom = flag(c.seat, "publicRoom");
        screen.button(
                flag(c.seat, "bound") ? tr("salasasa.ui.signed_in_label2") : tr("salasasa.ui.sign_in_to_this_seat"),
                x,
                y,
                half,
                c::openSeatAccount);
        var publish = screen.button(
                publicRoom ? tr("salasasa.ui.online_room") + str(c.seat, "roomId", "") : tr("salasasa.ui.publish_this_table_to_salasasa"),
                x + half + 4, y, width - half - 4, () -> {
                    if (publicRoom) c.mixed.openRoom();
                    else c.command("publishRoom");
                });
        boolean everyone = true;
        if (c.seat.has("seats"))
            for (var e : c.seat.getAsJsonArray("seats")) {
                var s = e.getAsJsonObject();
                if (s.has("uuid") && !s.has("platformId")) everyone = false;
            }
        publish.active =
                publicRoom
                        ? c.online
                        : host
                                && created
                                && everyone
                                && !flag(c.seat, "publishing")
                                && !flag(c.seat, "playing");
    }


    static void movePlatform(
            SalasasaClient c, String room, String instance, long revision, int source, int target) {
        var request = new JsonObject();
        request.addProperty("type", "room/minecraft_move_seat");
        request.addProperty("room_id", room);
        request.addProperty("instance_id", instance);
        request.addProperty("roster_revision", revision);
        request.addProperty("source_seat", source);
        request.addProperty("target_seat", target);
        c.send(request);
    }

    static void member(SalasasaScreen screen, JsonObject seat, int chair) {
        var c = screen.c;
        String name = WaitingSeat.label(chair) + " · " + str(seat, "profileName", str(seat, "name", tr("salasasa.ui.empty")));
        var state = c.seat.deepCopy();
        int mine = state.has("myChair") ? state.get("myChair").getAsInt() : -1;
        long revision = state.get("roster_revision").getAsLong();
        boolean isPublic = flag(state, "publicRoom");
        boolean canMove =
                mine >= 0
                        && !flag(state, "playing")
                        && !flag(state, "platformPlaying")
                        && !flag(state, "publishing")
                        && (isPublic ? c.online && flag(state, "bound") : !flag(state, "remote"));
        c.mc.setScreen(
                new Screen(Component.literal(name)) {
                    private void destination(int x, int y, int source, int target, String label) {
                        addRenderableWidget(
                                Button.builder(
                                                Component.literal(label),
                                                b -> {
                                                    if (isPublic)
                                                        movePlatform(
                                                                c,
                                                                str(state, "roomId", ""),
                                                                str(state, "instanceId", ""),
                                                                revision,
                                                                TableOrientation.cloudSeat(source),
                                                                TableOrientation.cloudSeat(target));
                                                    else {
                                                        JsonObject j = new JsonObject();
                                                        j.addProperty("source", source);
                                                        j.addProperty("target", target);
                                                        j.addProperty("roster_revision", revision);
                                                        c.local("moveWaitingSeat", j);
                                                    }
                                                    onClose();
                                                })
                                        .bounds(x, y, 160, 20)
                                        .build());
                    }

                    @Override
                    protected void init() {
                        int x = width / 2 - 80, y = height / 2 - 64;
                        int uid = seat.has("platformId") ? seat.get("platformId").getAsInt() : 0;
                        var transfer =
                                addRenderableWidget(
                                        Button.builder(
                                                        Component.literal(tr("salasasa.ui.transfer_host_label")),
                                                        b -> {
                                                            JsonObject j = new JsonObject();
                                                            j.addProperty("uid", uid);
                                                            j.addProperty("roster_revision", revision);
                                                            if (seat.has("uuid"))
                                                                j.add("uuid", seat.get("uuid"));
                                                            c.local("transferSeatHost", j);
                                                            onClose();
                                                        })
                                                .bounds(x, y, 160, 20)
                                                .build());
                        transfer.active =
                                flag(c.seat, "host")
                                        && !flag(seat, "isHost")
                                        && !flag(seat, "bot")
                                        && (!seat.has("platformId") || uid > 10)
                                        && !flag(c.seat, "playing")
                                        && !flag(c.seat, "platformPlaying")
                                        && (seat.has("uuid") || uid > 10);
                        y += 23;
                        if (canMove && !seat.has("name")) {
                            destination(x, y, mine, chair, tr("salasasa.slot.move", WaitingSeat.label(chair)));
                            y += 21;
                        } else if (canMove && (mine == chair || flag(state, "host"))) {
                            var seats = state.getAsJsonArray("seats");
                            for (int target = 0; target < 4; target++) {
                                if (target == chair) continue;
                                boolean occupied = seats.get(target).getAsJsonObject().has("name");
                                if (occupied && !flag(state, "host")) continue;
                                destination(
                                        x,
                                        y,
                                        chair,
                                        target,
                                        tr(occupied ? "salasasa.slot.swap" : "salasasa.slot.move", WaitingSeat.label(target)));
                                y += 21;
                            }
                        }
                        addRenderableWidget(
                                Button.builder(Component.literal(tr("salasasa.ui.table")), b -> onClose())
                                        .bounds(x, y, 160, 20)
                                        .build());
                    }

                    @Override
                    public void render(GuiGraphics g, int mx, int my, float dt) {
                        super.render(g, mx, my, dt);
                        g.drawCenteredString(font, title, width / 2, height / 2 - 81, 0xffffa500);
                    }

                    @Override
                    public void onClose() {
                        c.show(Page.SEAT);
                    }

                    @Override
                    public boolean isPauseScreen() {
                        return false;
                    }
                });
    }

    void begin(JsonObject proof) {
        challenge = proof;
        if (proof.has("environment")) {
            var issuer = SalasasaEnvironment.fromId(str(proof, "environment", "")).orElse(null);
            if (issuer != null && issuer != c.environment()) c.selectEnvironment(issuer);
        }
        if (c.userId > 0) loggedIn();
        else if(!c.pending) c.openAccountPage(Page.LOGIN);
    }

    void createFromLobby(String preset, JsonObject config) {
        var seats = c.seat.getAsJsonArray("seats");
        if (!flag(c.seat, "host") || seats == null
                || seats.asList().stream().filter(s -> s.getAsJsonObject().has("uuid")).count() != 1) {
            c.send(config);
            return;
        }
        lobbyCreation = new JsonObject();
        lobbyCreation.addProperty("preset", preset);
        lobbyCreation.add("options", config.deepCopy());
        c.command("seatLogin");
    }

    void bound() {
        if (pendingProfile > 10) {
            int uid = pendingProfile;
            pendingProfile = 0;
            c.show(Page.SEAT);
            if (profileEnvironment == null || c.environment() == profileEnvironment)
                c.tools.openSeatProfile(uid);
            else c.message = tr("salasasa.ui.sign_in_to_the_same_salasasa_service_as_this_player_to_view_their_profile");
        } else if (lobbyCreation != null) {
            c.local("createLobbyRoom", lobbyCreation);
            lobbyCreation = null;
        } else if (!c.board.active && !c.online && (c.page==Page.LOGIN || c.page==Page.REGISTER)) {
            c.show(Page.SEAT);
        } else if(c.page==Page.SEAT) {
            c.update();
        }
    }

    void openProfile(int uid, String issuer) {
        if (uid <= 10) return;
        var environment = SalasasaEnvironment.fromId(issuer).orElse(null);
        if (c.userId > 0) {
            if (environment != null && c.environment() != environment) {
                c.message = tr("salasasa.ui.sign_in_to_the_same_salasasa_service_as_this_player_to_view_their_profile");
                return;
            }
            c.tools.openSeatProfile(uid);
            return;
        }
        if (environment != null && c.environment() != environment) c.selectEnvironment(environment);
        profileEnvironment = environment;
        pendingProfile = uid;
        c.command("seatLogin");
    }

    boolean loggedIn() {
        if (challenge == null) return false;
        var j = challenge.deepCopy();
        j.addProperty("type", "room/minecraft_bind");
        c.send(j);
        return true;
    }

    boolean receive(JsonObject j) {
        if (!"room/minecraft_bind".equals(str(j, "type", ""))) return false;
        if(!flag(j,"success")) {
            c.message=cn.salasasa.platform.PlatformText.notice(str(j,"message",tr("salasasa.ui.could_not_link_this_seat"))).getString();
            challenge=null;
            return true;
        }
        if (challenge != null && str(challenge, "challenge", "").equals(str(j, "challenge", ""))) {
            var data = j.deepCopy();
            data.addProperty("environment", c.environment().id());
            c.local("seatProof", data);
            challenge = null;
        }
        return true;
    }

    void state() {
        if (!flag(c.seat, "publicRoom") || !c.online || c.userId <= 0 || !c.seatSessionVerified) {
            synced = "";
            return;
        }
        String instance = str(c.seat, "instanceId", "");
        if (!instance.equals(synced)) {
            synced = instance;
            if (flag(c.seat, "platformPlaying") && !c.board.active)
                c.send(cn.salasasa.platform.SalasasaProtocol.reconnect(true));
            else openRoom();
        }
    }

    void openRoom() {
        if (c.room.has("instance_id")
                && str(c.seat, "instanceId", "").equals(str(c.room, "instance_id", ""))) {
            if (!c.board.active) c.show(Page.ROOM);
        } else {
            var j = new JsonObject();
            j.addProperty("type", "room/sync_my_room");
            c.send(j);
        }
    }

    void reset() {
        challenge = null;
        lobbyCreation = null;
        pendingProfile = 0;
        profileEnvironment = null;
        synced = "";
    }

    void cancelLogin() {
        challenge=null;
        lobbyCreation=null;
        pendingProfile=0;
        profileEnvironment=null;
    }
}
