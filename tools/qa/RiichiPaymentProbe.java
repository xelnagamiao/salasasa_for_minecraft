import cn.salasasa.local.riichi.Riichi;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** Compare public release settlement results to independent platform reference rows. */
public final class RiichiPaymentProbe {
    public static void main(String[] args) throws Exception {
        int cases = 0;
        try (var rows = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = rows.readLine()) != null) {
                JsonObject row = JsonParser.parseString(line).getAsJsonObject();
                JsonArray actual = Riichi.payments(row.getAsJsonObject("score"), row.get("winner").getAsInt(),
                        row.get("discarder").getAsInt(), row.get("dealer").getAsInt(), row.get("honba").getAsInt(),
                        row.get("deposits").getAsInt(), row.getAsJsonObject("config"));
                if (!actual.equals(row.getAsJsonArray("expected"))) {
                    throw new AssertionError("Four-seat settlement mismatch at row " + cases + " " + line + " actual=" + actual);
                }
                cases++;
            }
        }
        System.out.println(cases);
    }
}
