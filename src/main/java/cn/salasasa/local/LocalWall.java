package cn.salasasa.local;

import java.util.*;
import cn.salasasa.platform.ProjectedWall.Replacement;

final class LocalWall {
    final List<Integer> tiles = new ArrayList<>();
    final List<Integer> dora = new ArrayList<>(), ura = new ArrayList<>();
    private final boolean riichi, sichuan;
    private final Replacement replacementRule;
    private int replacements;
    private int indicators = 1;

    LocalWall(String rule, boolean flowers, boolean red, TableRandom random) {
        this(rule, 4, flowers, red, random);
    }

    LocalWall(String rule, int players, boolean flowers, boolean red, TableRandom random) {
        riichi = rule.equals("riichi");
        sichuan = rule.equals("sichuan");
        replacementRule = Replacement.forRule(rule, players);
        if (rule.equals("hongque")) {
            for (int colour = 0; colour < 14; colour++)
                for (int rank = 1; rank <= 9; rank++) tiles.add(1000 + 10 * colour + rank);
            random.shuffle(tiles);
            Collections.reverse(tiles);
            return;
        }
        for (int suit = 1; suit <= (sichuan ? 3 : 4); suit++)
            for (int rank = 1; rank <= (suit == 4 ? 7 : 9); rank++)
                if (players != 3 || suit != 1 || rank == 1 || rank == 9)
                    tiles.addAll(Collections.nCopies(4, 10 * suit + rank));
        if (flowers && !riichi && !sichuan) for (int tile = 51; tile <= 58; tile++) tiles.add(tile);
        if (riichi && red)
            for (int i = players == 3 ? 2 : 1; i <= 3; i++) {
                tiles.remove(Integer.valueOf(i * 10 + 5));
                tiles.add(i * 100 + 5);
            }
        random.shuffle(tiles);
        if (riichi)
            for (int i = 0; i < 5; i++) {
                dora.add(tiles.get(tiles.size() - 6 - i * 2));
                ura.add(tiles.get(tiles.size() - 5 - i * 2));
            }
    }

    int remaining() {
        return tiles.size() - (riichi ? 14 : 0);
    }

    int draw(boolean replacement) {
        if (remaining() <= 0) throw new IllegalStateException("Empty wall");
        if (!replacement || replacementRule == Replacement.FRONT) return tiles.removeFirst();
        return tiles.remove(replacementRule.index(tiles.size(), replacements++));
    }

    int replacements() {
        return replacements;
    }

    void revealIndicator() {
        indicators = Math.min(indicators + 1, 5);
    }

    List<Integer> indicators(boolean hidden) {
        return riichi ? (hidden ? ura : dora).subList(0, indicators) : List.of();
    }
}
