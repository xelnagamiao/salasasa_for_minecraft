package cn.salasasa.platform;

import com.google.gson.JsonObject;
import java.util.List;
import java.util.Objects;

/** Projection of an existing public meld event for players standing beside the table. */
public record PublicTableCall(int actor, TableActionCatalog action) {
    public JsonObject payload() {
        var cue = new JsonObject();
        cue.addProperty("actor", actor);
        cue.addProperty("action", action.name());
        return cue;
    }

    public static PublicTableCall meld(int actor, TableActionCatalog action) {
        if (actor < 0 || actor > 3 || action == null) return null;
        return switch (action) {
            case CHI, PENG, GANG, ANGANG, JIAGANG, RAINBOW, DOUBLE -> new PublicTableCall(actor, action);
            default -> null;
        };
    }

    public static List<PublicTableCall> fromAction(JsonObject action, String rule) {
        if (action == null || !action.has("action_player") || !action.has("action_list") || silent(action)) return List.of();
        int actor = action.get("action_player").getAsInt();
        return action.getAsJsonArray("action_list").asList().stream()
                .map(word -> TableActionCatalog.resolve(word.getAsString(), rule)).distinct()
                .map(entry -> meld(actor, entry)).filter(Objects::nonNull).toList();
    }

    public static PublicTableCall fromHongque(JsonObject event) {
        if (!event.has("player") || !event.has("type") || silent(event)) return null;
        String type = event.get("type").getAsString();
        if (type.equals("claim_apply") && event.has("kind")) type = event.get("kind").getAsString();
        return meld(event.get("player").getAsInt(), TableActionCatalog.resolve(type, "hongque"));
    }

    private static boolean silent(JsonObject event) {
        return event.has("silent") && event.get("silent").getAsBoolean();
    }
}
