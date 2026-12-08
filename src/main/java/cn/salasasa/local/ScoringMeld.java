package cn.salasasa.local;

import java.util.Collections;
import java.util.List;

/** Declared and concealed groups as consumed by the regional scoring calculators. */
record ScoringMeld(int tile, Kind kind, boolean concealed, List<Integer> tiles) {
    enum Kind { SEQUENCE, TRIPLET, KONG }

    ScoringMeld(int tile, Kind kind, boolean concealed) {
        this(tile, kind, concealed, switch (kind) {
            case SEQUENCE -> List.of(tile - 1, tile, tile + 1);
            case TRIPLET -> Collections.nCopies(3, tile);
            case KONG -> Collections.nCopies(4, tile);
        });
    }

    int suit() { return tile / 10; }

    int rank() { return tile < 40 ? tile % 10 : 0; }
}
