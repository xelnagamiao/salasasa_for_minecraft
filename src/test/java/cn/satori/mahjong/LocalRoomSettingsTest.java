package cn.satori.mahjong;

import cn.salasasa.platform.LobbyRules;
import com.google.gson.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LocalRoomSettingsTest {
    @Test void preservesAllUnitySpeedChoicesAndTheLegacyFastAlias() {
        var form = new JsonObject();
        assertEquals("medium", LocalRoomSettings.read("beginner", form).get("bot_speed").getAsString());
        for (String speed : List.of("instant", "fast", "medium", "slow", "standard")) {
            form.addProperty("bot_speed", speed);
            assertEquals(speed.equals("standard") ? "fast" : speed,
                    LocalRoomSettings.read("beginner", form).get("bot_speed").getAsString());
        }
        assertThrows(IllegalArgumentException.class, () -> LocalRoomSettings.botSpeed("turbo"));
    }
    @Test void acceptsEveryUneditedCreationFormAndPreservesSettings() {
        for (String preset : List.of("beginner", "intermediate", "advanced", "majsoul", "tenhou", "sichuan",
                "sichuan_exchange", "classical", "zhongyong", "hongzhong", "nanchang", "beijing", "shanghai", "wuhan")) {
            var form = LobbyRules.tableConfig(preset, new JsonObject());
            form.addProperty("roomname","同桌练习");
            form.addProperty("stepTimerValue", 9);
            assertEquals(form, LocalRoomSettings.read(preset, form));
        }
    }

    @Test void invalidSettingsAreRejectedBeforeCreatingARoom() {
        var form = new JsonObject();
        form.addProperty("roundTimerValue", -1);
        assertThrows(IllegalArgumentException.class, () -> LocalRoomSettings.read("advanced", form));
        form.remove("roundTimerValue");
        form.addProperty("starting_score", 12345);
        assertThrows(IllegalArgumentException.class, () -> LocalRoomSettings.read("majsoul", form));
        form.remove("starting_score");
        form.addProperty("random_seed", "abcd");
        assertThrows(IllegalArgumentException.class, () -> LocalRoomSettings.read("sichuan", form));
    }

    @Test void rejectsInvalidEditsAndAcceptsBoundaryValuesForCustomRooms() {
        for (var bad : List.of(
                List.of("beginner", "{'roomname':'   '}"),
                List.of("beginner", "{'use_flowers':'true'}"),
                List.of("beginner", "{'hepai_limit':'8'}"),
                List.of("beginner", "{'stepTimerValue':100.5}"),
                List.of("advanced", "{'hepai_limit':65}"),
                List.of("advanced", "{'jinluo_weather':'unsupported'}"),
                List.of("majsoul", "{'hepai_way':'unknown'}"),
                List.of("tenhou", "{'detailed_config':{'extension_rounds':9999}}"),
                List.of("sichuan", "{'real_time':true}"),
                List.of("sichuan_exchange", "{'tactical_grace_seconds':2}"))) {
            var input = com.google.gson.JsonParser.parseString(bad.get(1).replace('\'','"')).getAsJsonObject();
            assertThrows(IllegalArgumentException.class, () -> LocalRoomSettings.read(bad.getFirst(), input), bad.toString());
        }
        var edited = new JsonObject();
        for (String seed : List.of("", "0", "A".repeat(64), "0x" + "f".repeat(64))) {
            edited.addProperty("random_seed", seed);
            edited.addProperty("hepai_limit", 64);
            edited.addProperty("stepTimerValue", 0);
            assertEquals(seed,LocalRoomSettings.read("advanced",edited).get("random_seed").getAsString());
        }
    }
}
