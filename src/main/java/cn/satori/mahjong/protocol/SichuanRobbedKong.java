package cn.satori.mahjong.protocol;

import java.util.ArrayList;
import java.util.List;

/** Reconciles the two legal event orders for a robbed added kong in Sichuan blood battle. */
public final class SichuanRobbedKong {
    private SichuanRobbedKong() {}

    public static int reconcile(List<List<Integer>> melds,List<Integer> hand,int tile,int remaining) {
        if (tile <= 0) return -1;
        for (int group = 0; group < melds.size(); group++) {
            var mask = melds.get(group);
            for (int i = 0; i + 1 < mask.size(); i += 2) {
                if (mask.get(i) != 3 || mask.get(i + 1) != tile) continue;
                // A platform declaration already took the fourth tile from the hand.
                var pung = new ArrayList<>(mask);
                pung.subList(i, i + 2).clear();
                melds.set(group, pung);
                return -1;
            }
        }
        // The local engine keeps the previous pung until the robbing window closes.
        if (remaining < 0 || hand.size() != remaining + 1) return -1;
        int known = hand.indexOf(tile);
        return known >= 0 ? known : hand.lastIndexOf(0);
    }
}
