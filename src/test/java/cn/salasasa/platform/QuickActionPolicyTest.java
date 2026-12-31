package cn.salasasa.platform;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;
import static cn.salasasa.platform.QuickActionPolicy.choose;
import static cn.salasasa.platform.QuickActionPolicy.Draw.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class QuickActionPolicyTest {
    @Test void onlyTheFirstHandPromptAfterOurLiveDrawCanAutoWin() {
        var window = new QuickActionPolicy.DrawWindow();
        var actions = List.of("cut", "hu_self", "buhua");
        window.action(true, "deal_tile", 11);
        window.prompt(true, "");
        for (int tick = 0; tick < 3; tick++)
            assertEquals("hu_self", choose(actions, true, window.current(), true, true, true, true));
        window.prompt(true, "deal_tile");
        assertEquals("", choose(actions, true, window.current(), true, true, true, true));
        window.action(true, "deal_tile", 12);
        window.prompt(true, "deal_tile");
        assertEquals(NORMAL, window.current());
        window.reset();
        window.prompt(true, "deal_tile");
        assertEquals(NONE, window.current());
    }

    @Test void handOperationsAndReplacementDrawsInvalidateAnEarlierDraw() {
        var window = new QuickActionPolicy.DrawWindow();
        for (String action : List.of("kong", "supplement", "jiagang", "deal_gang_tile", "deal_buhua_tile",
                "deal_nuki_tile", "redeem", "cut", "peng")) {
            window.action(true, "deal_tile", 11);
            window.action(true, action, 12);
            window.prompt(true, "deal_tile");
            assertEquals("", choose(List.of("hu_self", "cut", "buhua"), true, window.current(),
                    true, true, true, true), action);
        }
        window.action(true, "deal_tile", 11);
        window.prompt(true, "deal_buhua_tile");
        assertEquals(NONE, window.current());
        window.prompt(true, "deal_gang_tile");
        assertEquals(KONG, window.current());
    }

    @Test void missedHiddenAndOtherDrawsDoNotQualifyAndAnyPromptConsumesTheDraw() {
        var window = new QuickActionPolicy.DrawWindow();
        for (boolean own : List.of(false, true)) {
            window.action(own, "deal_tile", own ? 0 : 11);
            window.prompt(true, "deal_tile");
            assertEquals(NONE, window.current());
            window.action(true, "deal_tile", 12);
            window.prompt(own, "");
            window.prompt(true, "deal_tile");
            assertEquals(NONE, window.current());
        }
    }

    @Test void manualWinBlocksAutoFlowerButUnrelatedShortcutsRemainAvailable() {
        assertEquals("", choose(List.of("hu_flower", "buhua"), true, NONE, true, true, true, true));
        assertEquals("hu_flower", choose(List.of("hu_flower", "buhua"), true, NORMAL, true, true, true, true));
        assertEquals("initial_hu", choose(List.of("initial_hu"), true, NONE, true, true, true, true));
        assertEquals("buhua", choose(List.of("buhua"), true, NONE, true, true, true, true));
        assertEquals("pass", choose(List.of("pass", "peng"), false, NONE, true, true, true, true, true));
    }

    @Test void hongqueRequiresExactlyOneWinCandidate() {
        var candidates = JsonParser.parseString("""
                [{"kind":"kong","id":"other"},{"kind":"win","id":"selected"}]
                """).getAsJsonArray();
        assertEquals("selected", HongqueWire.uniqueWinId(candidates));
        candidates.add(JsonParser.parseString("""
                {"kind":"win","id":"another"}
                """));
        assertNull(HongqueWire.uniqueWinId(candidates));
        candidates.remove(1);
        candidates.remove(1);
        assertNull(HongqueWire.uniqueWinId(candidates));
        for (String invalid : List.of("null", "{}", "{\"kind\":\"win\"}", "{\"kind\":\"win\",\"id\":\"\"}")) {
            candidates.add(JsonParser.parseString(invalid));
            assertNull(HongqueWire.uniqueWinId(candidates));
            candidates.remove(1);
        }
    }

    @Test void waitingForAFlowerOrAClaimDoesNotInventADiscard() {
        assertEquals("", choose(List.of("pass"), true,NONE,false,true,true,true));
        assertEquals("", choose(List.of("cut"), true,NONE,false,true,false,true));
        assertEquals("", choose(List.of("cut"), true,NONE,true,true,true,false));
    }
    @Test void preservesWinAndKongDecisionsAndRequiresALegalDraw() {
        assertEquals("hu_self", choose(List.of("cut","hu_self","buhua"), true,NORMAL,true,true,true,true));
        assertEquals("buhua", choose(List.of("cut","hu_self","buhua"), true,NORMAL,false,true,true,true));
        for (String action : List.of("hu_self","angang","jiagang","buhua","hu_flower","initial_hu"))
            assertEquals("", choose(List.of("cut",action), true,NONE,false,false,true,true));
        assertEquals("", choose(List.of("cut","hu_self","buhua"), true,KONG,true,true,true,true));
        assertEquals("", choose(List.of("cut"), true,NONE,false,false,true,false));
        assertEquals("cut", choose(List.of("cut"), true,NONE,false,false,true,true));
    }
    @Test void claimsNeverDiscardAndAutoWinOnlyAnswersAnOfferedWin() {
        assertEquals("", choose(List.of("hu_self"), false, NONE, true, true, true, true));
        assertEquals("hu_second", choose(List.of("pass","peng","hu_second"), false,NONE,true,true,true,true));
        assertEquals("", choose(List.of("pass","peng"), false,NONE,true,true,true,true));
        assertEquals("", choose(List.of("pass","hu"), false,NONE,false,true,true,true));
    }
}
