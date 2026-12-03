package cn.salasasa.platform;

import java.util.List;
import org.junit.jupiter.api.Test;
import static cn.salasasa.platform.QuickActionPolicy.choose;
import static org.junit.jupiter.api.Assertions.assertEquals;

class QuickActionPolicyTest {
    @Test void waitingForAFlowerOrAClaimDoesNotInventADiscard() {
        assertEquals("", choose(List.of("pass"), true,false,false,true,true,true));
        assertEquals("", choose(List.of("cut"), true,false,false,true,false,true));
        assertEquals("", choose(List.of("cut"), true,false,true,true,true,false));
    }
    @Test void preservesWinAndKongDecisionsAndRequiresALegalDraw() {
        assertEquals("hu_self", choose(List.of("cut","hu_self","buhua"), true,false,true,true,true,true));
        assertEquals("buhua", choose(List.of("cut","hu_self","buhua"), true,false,false,true,true,true));
        for (String action : List.of("hu_self","angang","jiagang","buhua","hu_flower","initial_hu"))
            assertEquals("", choose(List.of("cut",action), true,false,false,false,true,true));
        assertEquals("", choose(List.of("cut","hu_self","buhua"), true,true,true,true,true,true));
        assertEquals("", choose(List.of("cut"), true,false,false,false,true,false));
        assertEquals("cut", choose(List.of("cut"), true,false,false,false,true,true));
    }
    @Test void claimsNeverDiscardAndAutoWinOnlyAnswersAnOfferedWin() {
        assertEquals("hu_second", choose(List.of("pass","peng","hu_second"), false,false,true,true,true,true));
        assertEquals("", choose(List.of("pass","peng"), false,false,true,true,true,true));
        assertEquals("", choose(List.of("pass","hu"), false,false,false,true,true,true));
    }
}
