package cn.satori.mahjong;

import cn.salasasa.platform.SalasasaEnvironment;
import java.util.*;

/** Waiting-room creation is table-wide. Platform browsing and watch targets belong to a rider. */
final class TableLobbyState {
    record Watch(String target, SalasasaEnvironment environment) {}
    private final Set<UUID> browsing = new HashSet<>();
    private final Map<UUID, Watch> watches = new HashMap<>();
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
        if (created || !id.equals(host) || !watches.isEmpty()) return false;
        openRoom();
        return true;
    }
    void openRoom() {
        browsing.clear();
        watches.clear();
        created = true;
    }
    void leave(UUID id) {
        browsing.remove(id);
        watches.remove(id);
    }
    void watch(UUID id, String target, SalasasaEnvironment issuer) {
        if (browsing(id)) watches.put(id,new Watch(target,issuer));
    }
    void clearWatch(UUID id) { watches.remove(id); }
    Watch watch(UUID id) { return watches.get(id); }
    boolean hasWatch() { return !watches.isEmpty(); }
    void clear() {
        created = false;
        browsing.clear();
        watches.clear();
    }
}
