package cn.salasasa.local.gb;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/** Line-based test adapter for the independent Python reference checker. */
public final class GuobiaoReferenceProbe {
    public static void main(String[] args) throws Exception {
        try (var reader =
                new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null; ) {
                var context = JsonParser.parseString(line).getAsJsonObject();
                var hand = new ArrayList<Integer>();
                for (var tile : context.getAsJsonArray("hand")) hand.add(tile.getAsInt());
                var result = Guobiao.score(context);
                var waits = new JsonArray();
                Guobiao.waits(hand, context.getAsJsonArray("melds")).forEach(waits::add);
                result.add("waits", waits);
                System.out.println(result);
            }
        }
    }
}
