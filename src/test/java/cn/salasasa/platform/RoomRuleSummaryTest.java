package cn.salasasa.platform;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoomRuleSummaryTest {
    @Test void jinluoUsesPlatformValuesForAllThreeTiersWhileKeepingTheOrdinaryLimitDraft() {
        for (String tier : List.of("beginner", "intermediate", "advanced")) {
            var room = LobbyRules.createGuobiao("测试桌", tier, "dongfeng");
            room.addProperty("hepai_limit", 14);
            room.addProperty("tian_di_ren_he", false);
            room.addProperty("open_cuohe", false);
            boolean tips = room.get("tips").getAsBoolean();
            LobbyRules.toggleRoomOption(room, "jinluo_mode", true);
            assertEquals(tips, room.get("tips").getAsBoolean());
            assertTrue(LobbyRules.jinluoLocks(room, "hepai_limit"));
            LobbyRules.toggleRoomOption(room, "open_cuohe", false);
            LobbyRules.toggleRoomOption(room, "tian_di_ren_he", false);
            LobbyRules.toggleRoomOption(room, "tips", true);
            assertTrue(room.get("open_cuohe").getAsBoolean());
            assertTrue(room.get("tian_di_ren_he").getAsBoolean());
            assertEquals(14, room.get("hepai_limit").getAsInt());
            var platform = LobbyRules.effectiveRoom(room);
            assertEquals(8, platform.get("hepai_limit").getAsInt());
            assertTrue(platform.get("tips").getAsBoolean());
            assertEquals(8, LobbyRules.tableConfig(tier, room).get("hepai_limit").getAsInt());
            // A room cached on an older release can still contain the original contradictory options.
            var legacy = room.deepCopy();
            legacy.addProperty("open_cuohe", false);
            legacy.addProperty("tian_di_ren_he", false);
            var rows = RoomRuleSummary.rows(legacy, "国标");
            assertTrue(rows.contains(new RoomRuleSummary.Row("错和", "开启")));
            assertTrue(rows.contains(new RoomRuleSummary.Row("天地人和", "开启")));
            assertTrue(rows.contains(new RoomRuleSummary.Row("起和门槛", "8 番")));
            LobbyRules.toggleRoomOption(room, "jinluo_mode", false);
            assertEquals(14, LobbyRules.effectiveRoom(room).get("hepai_limit").getAsInt());
            assertFalse(room.get("tips").getAsBoolean());
            assertTrue(room.get("open_cuohe").getAsBoolean());
            assertTrue(room.get("tian_di_ren_he").getAsBoolean());
            LobbyRules.toggleRoomOption(room, "tips", true);
            assertFalse(room.get("open_cuohe").getAsBoolean());
            LobbyRules.toggleRoomOption(room, "open_cuohe", true);
            assertFalse(room.get("tips").getAsBoolean());
        }
    }

    @Test void staleJinluoFlagCannotChangeAnotherRuleset() {
        for (String preset : List.of("sichuan", "sichuan_exchange", "majsoul", "tenhou")) {
            var room = LobbyRules.tableConfig(preset, new JsonObject());
            room.addProperty("jinluo_mode", true);
            assertFalse(LobbyRules.jinluoLocks(room, "hepai_limit"));
            assertSame(room, LobbyRules.effectiveRoom(room));
        }
    }

    @Test void weatherRemainsSelectedWhileHiddenInBothTheEditorAndRoomSummary() {
        var room = LobbyRules.createGuobiao("桌", "beginner", "dongfeng");
        room.addProperty("jinluo_weather", "same_rank_pairs");
        var weather = new RoomRuleSummary.Row("金锣天气", "同对");
        for (boolean enabled : List.of(false, true, false, true)) {
            room.addProperty("jinluo_mode", enabled);
            assertEquals(enabled, RoomRuleSummary.showsOption(room, "jinluo_weather"));
            var rows = RoomRuleSummary.rows(room, "国标麻将");
            assertTrue(rows.contains(new RoomRuleSummary.Row("金锣赛", enabled ? "开启" : "关闭")));
            assertEquals(enabled, rows.contains(weather));
            assertEquals("same_rank_pairs", room.get("jinluo_weather").getAsString());
        }
        room.remove("jinluo_mode");
        assertFalse(RoomRuleSummary.rows(room, "国标麻将").contains(weather));
    }

    @Test void localAndPlatformRoomFieldsHaveTheSameDisplay() {
        var local = LobbyRules.tableConfig("tenhou", new JsonObject());
        var platform = local.deepCopy();
        platform.add("game_round", platform.remove("gameround"));
        platform.add("round_timer", platform.remove("roundTimerValue"));
        platform.add("step_timer", platform.remove("stepTimerValue"));
        platform.remove("password");
        platform.addProperty("has_password", false);
        platform.addProperty("room_rule", "riichi");
        platform.add("player_list", new JsonArray());
        var summary = RoomRuleSummary.rows(local, "立直麻将");
        assertEquals(summary, RoomRuleSummary.rows(platform, "立直麻将"));
        var labels = summary.stream().map(RoomRuleSummary.Row::label).toList();
        for (var option : LobbyRules.riichiOptions())
            assertTrue(labels.contains(option.getAsJsonObject().get("label").getAsString()));
        assertTrue(summary.contains(new RoomRuleSummary.Row("局时", "20 秒")));
    }

    @Test void otherRulesKeepTheirOwnDetailsAndPrivateRoomDataIsNeverRendered() {
        var room = LobbyRules.createSichuan("桌", "sichuan_exchange");
        room.addProperty("password", "not-for-display");
        room.addProperty("random_seed", "a".repeat(64));
        room.addProperty("is_player_set_random_seed", false);
        room.add("detailed_config", new JsonObject());
        List<RoomRuleSummary.Row> summary = RoomRuleSummary.rows(room, "四川麻将");
        assertTrue(summary.contains(new RoomRuleSummary.Row("房间密码", "有")));
        assertTrue(summary.contains(new RoomRuleSummary.Row("随机种子", "随机生成")));
        assertFalse(summary.stream().anyMatch(row -> row.label().equals("血战到底")));
        assertFalse(summary.toString().contains("not-for-display"));
        assertFalse(summary.toString().contains("a".repeat(64)));
        assertFalse(summary.stream().anyMatch(row -> row.label().equals("起和线")));
    }

    @Test void roomEditorsOnlyExposeSupportedUserOptions() {
        for (String preset : List.of("beginner", "advanced", "majsoul", "riichi_sanma", "qingque",
                "sichuan", "sichuan_exchange", "sichuan_doubles", "sichuan_xueliu_exchange", "hongque")) {
            var config = LobbyRules.tableConfig(preset, new JsonObject());
            for (String key : List.of("internal_test", "hongque_colourless", "hongque_min_fan",
                    "hongque_min_points", "blood_battle", "unlimited_rounds", "max_player", "show_moqie_hint"))
                assertFalse(RoomRuleSummary.showsEditorOption(config, key), preset + " leaked " + key);
            assertTrue(RoomRuleSummary.showsEditorOption(config, "pointer_tips"));
        }
        var hongque = LobbyRules.createHongque("虹雀");
        hongque.addProperty("hongque_min_fan", 200);
        hongque.addProperty("hepai_way", "three_ron_abort");
        var effective = LobbyRules.effectiveRoom(hongque);
        assertEquals(0, effective.get("hongque_min_fan").getAsInt());
        assertEquals("multi_ron", effective.get("hepai_way").getAsString());
        assertTrue(RoomRuleSummary.showsEditorOption(hongque, "hepai_way"));
    }
}
