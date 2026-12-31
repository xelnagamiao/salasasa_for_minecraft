package cn.salasasa.platform;

import cn.satori.mahjong.protocol.TableWall;
import java.util.ArrayList;
import java.util.List;

/** Stable physical slots in platform draw order. The platform supplies the face separately. */
public final class ProjectedWall {
    public enum Replacement {
        PAIRED_TAIL, RINSHAN, SANMA_RINSHAN, FRONT;

        public static Replacement forRule(String roomRule, int players) {
            return switch (roomRule) {
                case "GB", "guobiao", "qingque", "hongque", "classical", "zhongyong",
                        "hongzhong", "nanchang", "beijing", "shanghai", "wuhan" -> PAIRED_TAIL;
                case "riichi" -> players == 3 ? SANMA_RINSHAN : RINSHAN;
                case "sichuan" -> FRONT;
                default -> throw new IllegalArgumentException("Unsupported wall rule " + roomRule);
            };
        }

        public int index(int size, int previousReplacements) {
            return switch (this) {
                case PAIRED_TAIL -> size - (previousReplacements % 2 == 0 && size > 1 ? 2 : 1);
                case RINSHAN -> size - 1;
                case SANMA_RINSHAN -> Math.max(0, size - (previousReplacements < 4 ? 1 : 11));
                case FRONT -> 0;
            };
        }
    }

    public static int reservedTiles(String rule) {
        return switch (rule) {
            case "riichi", "classical", "zhongyong" -> 14;
            default -> 0;
        };
    }

    private final List<Integer> slots = new ArrayList<>(136);
    private Replacement rule = Replacement.FRONT;
    private int tailDraws;
    private int drawn = -1;

    public void restore(Replacement rule, int count, int completedReplacements) {
        this.rule = rule;
        slots.clear();
        count = Math.clamp(count, 0, 136);
        int completed = rule == Replacement.FRONT ? 0 : Math.clamp(completedReplacements, 0, 136 - count);
        // A stack has an even upper slot and an odd lower slot. Normal draws take the upper first.
        // The four riichi rinshan faces are serialized last-first, starting with the upper tile.
        for (int depth = count + completed; depth > 0; depth--) {
            int slot = (depth - 1) ^ 1; // depth 2 = upper slot 0, depth 1 = lower slot 1
            if ((rule == Replacement.RINSHAN || rule == Replacement.SANMA_RINSHAN) && slot < 4) slot ^= 1;
            slots.add(slot);
        }
        tailDraws = 0;
        for (int i = 0; i < completed; i++) draw(true);
        drawn = -1;
    }

    public void draw(boolean replacement) {
        if (slots.isEmpty()) {
            drawn = -1;
            return;
        }
        int index = 0;
        if (replacement && rule != Replacement.FRONT) {
            if (rule == Replacement.SANMA_RINSHAN && tailDraws >= 4 && slots.size() > 11) {
                int lower = slots.size() - 11;
                // Keep each physical stack ordered upper-before-lower while leaving the five indicator pairs intact.
                index = (slots.get(lower) & 1) == 1 && slots.get(lower - 1) == (slots.get(lower) ^ 1)
                        ? lower - 1 : lower;
            } else {
                index = rule.index(slots.size(), tailDraws);
            }
            tailDraws++;
        }
        drawn = slots.remove(index);
    }

    public TableWall frame(int authoritativeCount) {
        return frame(authoritativeCount, false);
    }

    public TableWall frame(int authoritativeCount, boolean hongque) {
        if (slots.size() != authoritativeCount) restore(rule, authoritativeCount, tailDraws);
        return hongque ? TableWall.projectedHongque(slots, drawn)
                : TableWall.projected(slots, drawn, rule == Replacement.SANMA_RINSHAN ? 3 : 4,
                        rule == Replacement.RINSHAN || rule == Replacement.SANMA_RINSHAN);
    }
}
