package cn.salasasa.local;

import java.util.*;
import cn.salasasa.platform.ProjectedWall;
import cn.salasasa.platform.ProjectedWall.Replacement;

final class LocalWall {
    final List<Integer> tiles = new ArrayList<>();
    final List<Integer> dora = new ArrayList<>(), ura = new ArrayList<>();
    private final boolean riichi;
    private int reservedTiles;
    private final Replacement replacementRule;
    private int replacements;
    private int indicators = 1;

    LocalWall(String rule, boolean flowers, boolean red, TableRandom random) {
        this(rule, 4, flowers, red, random);
    }

    LocalWall(String rule, int players, boolean flowers, boolean red, TableRandom random) {
        riichi = rule.equals("riichi");
        boolean sichuan = rule.equals("sichuan");
        reservedTiles = ProjectedWall.reservedTiles(rule);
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
                if ((!rule.equals("hongzhong") || suit <= 3 || rank == 5)
                        && (players != 3 || suit != 1 || rank == 1 || rank == 9))
                    tiles.addAll(Collections.nCopies(4, 10 * suit + rank));
        if (flowers && !riichi && !sichuan) for (int tile = 51; tile <= 58; tile++) tiles.add(tile);
        if (rule.equals("beijing") || rule.equals("nanchang") || rule.equals("hongzhong") || rule.equals("wuhan")
                || rule.equals("shanghai")) {
            var ordered = tiles.stream().filter(tile -> tile <= 47).distinct().toList();
            tiles.removeIf(tile -> tile <= 47);
            for (int i = 0; i < 4; i++) tiles.addAll(i * ordered.size(), ordered);
        }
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
        return tiles.size() - reservedTiles;
    }

    void reserve(int tiles) {
        reservedTiles = tiles;
    }

    int draw(boolean replacement) {
        if (remaining() <= 0) throw new IllegalStateException("Empty wall");
        if (!replacement || replacementRule == Replacement.FRONT) return cn.satori.mahjong.Java17Compat.removeFirst(tiles);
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
