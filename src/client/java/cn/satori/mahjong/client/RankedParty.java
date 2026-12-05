package cn.satori.mahjong.client;

import cn.salasasa.platform.PlatformText;
import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import static cn.satori.mahjong.client.SalasasaClient.flag;
import static cn.satori.mahjong.client.SalasasaClient.str;

final class RankedParty {
    private final SalasasaClient client;
    private final Map<String, JsonObject> invites = new LinkedHashMap<>();
    private final Map<Integer, JsonObject> outgoing = new LinkedHashMap<>();
    private JsonObject party = new JsonObject();
    private JsonArray friends = new JsonArray();
    private Component notice = Component.empty();

    RankedParty(SalasasaClient client) { this.client = client; }

    void reset() {
        party = new JsonObject();
        friends = new JsonArray();
        invites.clear();
        outgoing.clear();
        notice = Component.empty();
    }

    void open() {
        client.mc.setScreen(new Panel(client.mc.screen));
        send("get");
        client.send(SalasasaProtocol.friends());
    }

    void send(String operation) { send(operation, new JsonObject()); }

    private void send(String operation, JsonObject fields) {
        fields.addProperty("type", "party/" + operation);
        client.send(fields);
    }

    private void target(String operation, int id) {
        var fields = new JsonObject();
        fields.addProperty("target_user_id", id);
        if (operation.equals("invite")) fields.addProperty("kind", "party");
        send(operation, fields);
    }

    private void respond(String id, boolean accept) {
        var fields = new JsonObject();
        fields.addProperty("invite_id", id);
        fields.addProperty("accept", accept);
        send("respond", fields);
        if (accept) send("get");
    }

    private void revoke(String id) {
        var fields = new JsonObject();
        fields.addProperty("invite_id", id);
        send("revoke", fields);
    }

    boolean receive(String type, JsonObject packet) {
        if (type.equals("friend/list_friends") && packet.has("friend_list")) {
            friends = packet.getAsJsonArray("friend_list");
            refresh();
        }
        if (!type.startsWith("party/")) return false;
        if (packet.has("party") && packet.get("party").isJsonObject()) {
            var next = packet.getAsJsonObject("party");
            if (!str(next, "party_id", "").equals(str(party, "party_id", ""))
                    || TableTools.integer(next, "revision", 0) >= TableTools.integer(party, "revision", 0)) party = next;
        }
        if (packet.has("party_invites")) {
            invites.clear();
            for (var value : packet.getAsJsonArray("party_invites")) remember(value.getAsJsonObject());
        }
        if (packet.has("party_invite") && packet.get("party_invite").isJsonObject()) {
            var invite = packet.getAsJsonObject("party_invite");
            int to = TableTools.integer(invite, "to_user_id", -1);
            if (type.equals("party/incoming")) {
                remember(invite);
                if (!(client.mc.screen instanceof Panel) && client.mc.player != null) {
                    client.mc.player.displayClientMessage(label("received"), false);
                }
            } else if (type.equals("party/invite_closed") || type.equals("party/respond") && flag(packet, "success")) {
                invites.remove(str(invite, "invite_id", ""));
            }
            if (type.equals("party/invite") && flag(packet, "success") && str(invite, "kind", "").equals("party"))
                outgoing.put(to, invite);
            if (type.equals("party/invite_closed") || type.equals("party/revoke") && flag(packet, "success"))
                outgoing.remove(to);
        }
        if (packet.has("message") && !str(packet, "message", "").isBlank()) {
            notice = PlatformText.notice(str(packet, "message", ""));
        }
        refresh();
        return true;
    }

    private void remember(JsonObject invite) {
        if (str(invite, "kind", "").equals("party")) invites.put(str(invite, "invite_id", ""), invite);
    }

    private void refresh() {
        if (client.mc.screen instanceof Panel screen) screen.refresh();
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("salasasa.party." + key, args);
    }

    private final class Panel extends Screen {
        private final Screen parent;
        private int left, span, page;

        Panel(Screen parent) { super(label("title")); this.parent = parent; }

        void refresh() { rebuildWidgets(); }

        private Button button(Component text, int x, int y, int w, Runnable press) {
            return addRenderableWidget(Button.builder(text, b -> press.run()).bounds(x, y, w, 18).build());
        }

        @Override protected void init() {
            span = Math.min(width - 18, 340);
            left = (width - span) / 2;
            int half = (span - 4) / 2;
            int right = left + half + 4;
            var members = party.has("members") ? party.getAsJsonArray("members") : new JsonArray();
            String state = str(party, "state", "idle");
            boolean queued = state.equals("queueing"), playing = state.equals("in_game");
            int leader = TableTools.integer(party, "leader_user_id", -1);
            for (int i = 0; i < members.size(); i++) {
                var member = members.get(i).getAsJsonObject();
                int uid = TableTools.integer(member, "user_id", -1);
                int y = 26 + 20 * i;
                String name = str(member, "username", "");
                button(label(uid == leader ? "leader" : "member", name), left, y, half, () -> {}).active = false;
                if (!queued && !playing && leader == client.userId && uid != leader) {
                    int actionW = (half - 4) / 2;
                    button(label("transfer"), right, y, actionW, () -> target("transfer", uid));
                    button(label("kick"), right + actionW + 4, y, actionW, () -> target("kick", uid));
                }
            }
            int y = 69;
            var actions = new java.util.ArrayList<Runnable>();
            var captions = new java.util.ArrayList<Component>();
            double now = System.currentTimeMillis() / 1000d;
            for (var invite : invites.values()) {
                if (invite.has("expires_at") && invite.get("expires_at").getAsDouble() <= now) continue;
                String id = str(invite, "invite_id", "");
                captions.add(label("accept", str(invite, "from_username", "")));
                actions.add(() -> respond(id, true));
                captions.add(label("decline", str(invite, "from_username", "")));
                actions.add(() -> respond(id, false));
            }
            if (!queued && !playing && (members.isEmpty() || members.size() == 1 && leader == client.userId)) {
                for (var value : friends) {
                    var friend = value.getAsJsonObject();
                    int id = TableTools.integer(friend, "user_id", -1);
                    if (id <= 0 || id == client.userId) continue;
                    var sent = outgoing.get(id);
                    boolean pending = sent != null && sent.get("expires_at").getAsDouble() > now;
                    captions.add(label(pending ? "revoke" : "invite", str(friend, "username", "")));
                    actions.add(pending ? () -> revoke(str(sent, "invite_id", "")) : () -> target("invite", id));
                }
            }
            int rows = Math.max(1, (height - y - 64) / 20);
            int capacity = rows * 2;
            int last = Math.max(0, (actions.size() - 1) / capacity);
            page = Math.clamp(page, 0, last);
            for (int i = page * capacity; i < Math.min(actions.size(), (page + 1) * capacity); i++) {
                int relative = i - page * capacity;
                button(captions.get(i), relative % 2 == 0 ? left : right, y + relative / 2 * 20, half, actions.get(i));
            }
            int foot = height - 48;
            if (last > 0) {
                button(LobbyLibrary.label("previous"), left, foot - 20, half, () -> { page--; refresh(); }).active = page > 0;
                button(LobbyLibrary.label("next"), right, foot - 20, half, () -> { page++; refresh(); }).active = page < last;
            }
            button(label(queued ? "cancel" : "queue"), left, foot, half, () -> send(queued ? "cancel" : "queue"))
                    .active = !playing && (queued || members.size() == 2);
            button(label("leave"), right, foot, half, () -> send("leave")).active = !playing && !members.isEmpty();
            button(LobbyLibrary.label("back"), left, height - 25, span, this::onClose);
        }

        @Override public boolean isPauseScreen() { return false; }
        @Override public void onClose() { client.mc.setScreen(parent); }

        @Override public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
            g.fill(left - 4, 4, left + span + 4, height - 2, 0xf2172530);
            super.render(g, mouseX, mouseY, delta);
            g.drawCenteredString(font, title, width / 2, 10, 0xffffd479);
            if (!notice.getString().isBlank()) {
                String message = font.plainSubstrByWidth(notice.getString(), span);
                g.drawCenteredString(font, message, width / 2, 61, 0xffffd479);
            }
        }
    }
}
