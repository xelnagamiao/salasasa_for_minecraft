package cn.satori.mahjong;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TableRoomLabelTest {
    @Test void localAndPublishedTableLabelsOnlyShowWeatherDuringJinluo() {
        var room = new JsonObject();
        room.addProperty("hepai_limit", 14);
        room.addProperty("open_cuohe", false);
        room.addProperty("tian_di_ren_he", false);
        room.addProperty("jinluo_weather", "consecutive_pairs");
        for (boolean online : new boolean[]{false, true}) {
            room.addProperty("jinluo_mode", false);
            String off = TableRoomLabel.describe("advanced", room, online);
            assertTrue(off.contains("金锣赛 关"));
            assertFalse(off.contains("金锣天气"));
            assertTrue(off.contains("起和 14"));
            room.addProperty("jinluo_mode", true);
            String on = TableRoomLabel.describe("advanced", room, online);
            assertTrue(on.contains("金锣赛 开"));
            assertTrue(on.contains("金锣天气 连对"));
            assertTrue(on.contains("起和 8"));
            assertTrue(on.contains("错和 开"));
            assertTrue(on.contains("天地人和 开"));
        }
    }
}
