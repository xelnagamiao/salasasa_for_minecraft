package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.JsonObject;

final class RoomBotPicker {
    static String name(int kind) {
        return switch (kind) {
            case 2 -> tr("salasasa.ui.tile_efficiency_robert");
            case 3 -> tr("salasasa.ui.high_performance_robert");
            default -> tr("salasasa.ui.mahjong_robert");
        };
    }

    static void add(SalasasaClient client, boolean platform, int seat, String room, Long revision, int kind) {
        if (platform) {
            client.send(SalasasaProtocol.addBot(room, seat, kind));
        } else {
            var payload = new JsonObject();
            payload.addProperty("chair", seat);
            payload.addProperty("botKind", kind);
            if (revision != null) payload.addProperty("roster_revision", revision);
            client.local("addLocalBot", payload);
        }
    }
}
