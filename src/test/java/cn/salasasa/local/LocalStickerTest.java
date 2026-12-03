package cn.salasasa.local;

import cn.salasasa.platform.TurtleSticker;
import com.google.gson.JsonObject;
import java.util.*;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import org.junit.jupiter.api.Test;
import static cn.salasasa.local.Wire.*;
import static org.junit.jupiter.api.Assertions.*;

class LocalStickerTest {
    @Test void broadcastReachesEachAuthorizedViewOnceWithoutConsumingTheHandPrompt() {
        var events = new ArrayList<JsonObject>();
        var names = new LinkedHashMap<UUID,String>();
        for (int i=0;i<4;i++) names.put(new UUID(0,i+1), "Player"+i);
        var ids = List.copyOf(names.keySet());
        var watcher = new UUID(1,0);
        try (var loop = new ScheduledThreadPoolExecutor(1)) {
            var game = new LocalMatch(loop, events::add, "beginner", names, Map.of(ids.get(3), 0),
                    obj("round_timer",60,"step_timer",60,"use_flowers",false,"bot_speed","slow"));
            game.start();
            try {
                var actor = game.human(ids.getFirst());
                game.watch(watcher,actor.id);
                game.relay(actor.id,true);
                var pending = new HashMap<>(game.asks);
                int tick = game.tick;
                events.clear();
                var sticker = TurtleSticker.request(game.id,6);
                sticker.addProperty("player_index",99);
                game.action(actor.id,sticker);
                assertEquals(5,events.size());
                for (var e : events) {
                    var info = e.getAsJsonObject("packet").getAsJsonObject("sticker_info");
                    assertEquals(game.seats.indexOf(actor),num(info,"player_index",-1));
                    assertEquals(actor.original,num(info,"original_player_index",-1));
                }
                assertEquals(Set.of(ids.get(0),ids.get(1),ids.get(2),watcher), events.stream()
                        .filter(e->str(e,"event","").equals("packet")).map(e->UUID.fromString(str(e,"player",""))).collect(java.util.stream.Collectors.toSet()));
                events.clear();
                game.action(actor.id,sticker);
                assertTrue(events.isEmpty());
                game.action(ids.get(1),obj("type","gamestate/send_sticker","gamestate_id",game.id,"sticker","turtle/10"));
                assertTrue(events.isEmpty());
                game.action(ids.get(1),sticker);
                assertEquals(5,events.size());
                assertThrows(IllegalArgumentException.class,()->game.action(watcher,sticker));
                assertThrows(IllegalArgumentException.class,()->game.action(ids.get(3),sticker));
                assertEquals(tick,game.tick);
                assertEquals(pending,game.asks);
            } finally { game.clearWindow(); loop.shutdownNow(); }
        }
    }
}
