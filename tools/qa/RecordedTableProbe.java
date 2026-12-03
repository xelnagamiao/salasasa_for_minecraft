import cn.salasasa.platform.RecordedTable;
import com.google.gson.*;
import java.nio.file.*;

/** Walk every event in real game_end records saved by the local engine QA runner. */
class RecordedTableProbe {
    static JsonObject record(JsonElement value) {
        if (!value.isJsonObject()) return null;
        var object=value.getAsJsonObject();
        if (object.has("game_round") && object.has("game_title")) return object;
        for (var field:object.entrySet()) {
            var result=record(field.getValue());
            if (result!=null) return result;
        }
        return null;
    }
    public static void main(String[] args) throws Exception {
        for (String file:args) try (var lines=Files.lines(Path.of(file))) {
            var payload=lines.filter(line->line.contains("\"game_title\"")).map(line->record(JsonParser.parseString(line)))
                    .filter(p->p!=null).findFirst().orElseThrow();
            var game=new RecordedTable("fixture",payload);
            int count=0;
            for(int r=0;r<game.roundCount();r++)for(int i=0;i<=game.steps(r);i++){
                try { game.frame(r,i,i%4);count++; }
                catch(Exception e) {throw new AssertionError(file+" round="+r+" step="+i+" action="+game.event(r,i),e);}
            }
            System.out.println(Path.of(file).getFileName()+" "+game.roundCount()+" rounds "+count+" frames");
        }
    }
}
