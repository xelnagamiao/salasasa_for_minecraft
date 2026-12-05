package cn.satori.mahjong;

import java.util.*;

/** Waiting-room creation is table-wide. Platform browsing belongs to a rider. */
final class TableLobbyState {
    private final Set<UUID> browsing = new HashSet<>();
    private boolean created;

    boolean created() { return created; }
    boolean canTransferHost(UUID actor, UUID owner, UUID target, Collection<UUID> riders,
                            long expectedRevision, long currentRevision) {
        return expectedRevision == currentRevision && actor.equals(owner) && !actor.equals(target)
                && riders.contains(actor) && riders.contains(target);
    }
    boolean browsing(UUID id) { return browsing.contains(id); }
    boolean anyBrowsing() { return !browsing.isEmpty(); }
    boolean connect(UUID id) {
        if (created) return false;
        browsing.add(id);
        return true;
    }
    boolean createLocal(UUID id, UUID host) {
        if (created || !id.equals(host)) return false;
        openRoom();
        return true;
    }
    void openRoom() {
        browsing.clear();
        created = true;
    }
    void leave(UUID id) {
        browsing.remove(id);
    }
    void clear() {
        created = false;
        browsing.clear();
    }
}
