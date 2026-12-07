package cn.salasasa.local;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.RandomAccess;

/** Rules use deal order. A manual arrangement keeps references to the physical copies. */
final class LocalHand extends AbstractList<Integer> implements RandomAccess {
    private record Copy(int face, int id) {}

    private final List<Copy> copies = new ArrayList<>();
    private List<Copy> arrangement;
    private int revision;
    private int nextId;

    @Override public Integer get(int index) { return copies.get(index).face(); }
    @Override public int size() { return copies.size(); }

    @Override
    public void add(int index, Integer face) {
        var copy = new Copy(face, ++nextId);
        copies.add(index, copy);
        if (arrangement != null) arrangement.add(copy);
        revision++;
        modCount++;
    }

    @Override
    public Integer remove(int index) {
        var copy = copies.remove(index);
        if (arrangement != null) arrangement.remove(copy);
        revision++;
        modCount++;
        return copy.face();
    }

    @Override
    public Integer set(int index, Integer face) {
        // Used by the rules engine to sort bot hands. Humans keep their physical deal order.
        var old = copies.get(index);
        if (old.face() != face) {
            var copy = new Copy(face, ++nextId);
            copies.set(index, copy);
            if (arrangement != null) arrangement.set(arrangement.indexOf(old), copy);
            revision++;
        }
        return old.face();
    }

    @Override
    public void clear() {
        copies.clear();
        arrangement = null;
        revision++;
        modCount++;
    }

    int revision() { return revision; }

    List<Integer> order() {
        return arrangement == null ? List.of() : arrangement.stream().map(copies::indexOf).toList();
    }

    void arrange(List<Integer> order) {
        arrangement = new ArrayList<>(order.stream().map(copies::get).toList());
        revision++;
    }

    void automatic() {
        if (arrangement == null) return;
        arrangement = null;
        revision++;
    }

}
