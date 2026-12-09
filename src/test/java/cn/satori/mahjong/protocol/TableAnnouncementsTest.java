package cn.satori.mahjong.protocol;

import cn.salasasa.platform.TableActionCatalog;
import cn.salasasa.platform.PublicTableCall;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TableAnnouncementsTest {
    @Test
    void claimOrderUsesOneVoicePerSeatAndSilentCommitStillMoves() {
        var scene = new TableScene();
        var game = UUID.randomUUID();
        scene.updateProjected(game, 0, List.of(), null, null, null, new JsonArray(), 0, true);
        scene.updateProjected(game, 1, List.of(), null, null, null, events("""
                [{"type":"voice","actor":1,"announcement":"CHI","voice":"call.chi"}]
                """), 1_000_000_000, false);
        scene.updateProjected(game, 2, List.of(), null, null, null, events("""
                [{"type":"voice","actor":3,"announcement":"PENG","voice":"call.pon"},
                 {"type":"pon","actor":3,"announcement":"PENG","silent":true}]
                """), 1_200_000_000, false);

        var sounds = scene.sounds(0, 2_000_000_000);
        assertEquals(List.of("call.chi", "call.pon"), sounds.stream().map(TableScene.Sound::name).toList());
        var calls = scene.announcements(1_420_000_000);
        assertEquals(List.of(1, 3), calls.stream().map(TableAnnouncements.Call::actor).toList());
        assertEquals(sounds.stream().map(TableScene.Sound::at).toList(), calls.stream().map(TableAnnouncements.Call::at).toList());
        assertEquals("pon", scene.cue(1_420_000_000));
        assertTrue(scene.announcements(2_560_000_000L).isEmpty());

        scene.updateProjected(game, 3, List.of(), null, null, null, new JsonArray(), 1_430_000_000, true);
        assertTrue(scene.sounds(0, 2_000_000_000).isEmpty());
        assertTrue(scene.announcements(1_450_000_000).isEmpty());
    }

    @Test
    void durationAndReplacementArePerSeat() {
        var timeline = new TableAnnouncements();
        var call = new TableAnnouncements.Call(0, TableActionCatalog.GANG, 0);
        timeline.add(call);
        timeline.add(new TableAnnouncements.Call(0, TableActionCatalog.JIAGANG, 500_000_000));
        timeline.add(new TableAnnouncements.Call(2, TableActionCatalog.PENG, 500_000_000));
        assertEquals(0, call.opacity(0));
        assertEquals(.5f, call.opacity(60_000_000), .001f);
        assertEquals(1, call.opacity(1_020_000_000));
        assertEquals(.5f, call.opacity(1_185_000_000), .001f);
        assertEquals(0, call.opacity(TableAnnouncements.DURATION));
        assertEquals(List.of(TableActionCatalog.JIAGANG, TableActionCatalog.PENG),
                timeline.visible(530_000_000).stream().map(TableAnnouncements.Call::action).toList());
    }

    @Test
    void publicEventsKeepOnlyActionAndActorAndExcludeSilentDuplicates() {
        var action = JsonParser.parseString("""
                {"action_player":2,"action_list":["chi_left","chi_mid"],"cut_tile":19,"private_hand":[11]}
                """).getAsJsonObject();
        var calls = PublicTableCall.fromAction(action, "guobiao");
        assertEquals(1, calls.size());
        assertEquals(JsonParser.parseString("""
                {"actor":2,"action":"CHI"}
                """), calls.getFirst().payload());
        action.addProperty("silent", true);
        assertTrue(PublicTableCall.fromAction(action, "guobiao").isEmpty());
        assertEquals(TableActionCatalog.PENG, PublicTableCall.fromHongque(JsonParser.parseString("""
                {"type":"claim_apply","kind":"triplet","player":3}
                """).getAsJsonObject()).action());
        assertEquals(TableActionCatalog.ANGANG, TableActionCatalog.resolve("ag", "riichi"));
        assertEquals(TableActionCatalog.FORCE_PASS, TableActionCatalog.resolve("force_pass"));
        assertNull(PublicTableCall.meld(0, TableActionCatalog.PASS));
    }

    private static JsonArray events(String json) { return JsonParser.parseString(json).getAsJsonArray(); }
}
