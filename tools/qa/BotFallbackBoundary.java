package cn.salasasa.local.bot;

import com.google.gson.JsonObject;

/** QA-only access for distinguishing forced generic evaluation from normal strategy dispatch. */
public final class BotFallbackBoundary {
    private BotFallbackBoundary() {}
    public static JsonObject generic(JsonObject privateView) {
        return BotStrategy.efficiencyFallback(privateView);
    }
}
