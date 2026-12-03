package cn.satori.mahjong.client;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;

/** Exercises the three native replay toggles at the same saved move from all four perspectives. */
final class ReplayToolMatrixCapture {
    private record Point(String file, int round, int step) {}
    private static final String[] TOOLS = {"show_cuts", "open_hands", "hide_names"};
    private static final Gson JSON = new Gson();

    static void run(ClientGameTestContext ctx, Path records) {
        var lib = SalasasaClient.INSTANCE.library;
        var points = new Point[] {new Point("guobiao", 0, 40), new Point("riichi", 4, 43), new Point("sichuan-2026", 0, 17)};
        try (var report = Files.newBufferedWriter(Path.of("replay-tool-matrix.jsonl"))) {
            for (var point : points) {
                var body = JsonParser.parseString(Files.readString(records.resolve(point.file + ".json"))).getAsJsonObject();
                ctx.runOnClient(mc -> {
                    lib.reset();
                    lib.mode = LobbyLibrary.Mode.RECORD;
                    lib.id = body.getAsJsonObject("game_title").get("game_instance_id").getAsString();
                    var detail = new JsonObject();
                    detail.addProperty("game_id", lib.id);
                    for (String key : new String[]{"rule", "sub_rule"})
                        detail.add(key,body.getAsJsonObject("game_title").get(key));
                    detail.add("record",body);
                    var response = new JsonObject();
                    response.addProperty("success", true);
                    response.add("record_detail",detail);
                    require(lib.receive(response,"data/get_record_by_id") && lib.table != null, "Record was not opened");
                    if (point.round > 0) lib.move(point.round,0);
                    lib.move(0,point.step);
                });
                ctx.waitTicks(32);
                for (int i=0; i<8; i++) {
                    int mask = i ^ (i >> 1);
                    ctx.runOnClient(mc -> {
                        boolean[] actual = {lib.showDrawnDiscards, lib.openHands, lib.anonymous};
                        for (int bit=0; bit<3; bit++)
                            if (actual[bit] != ((mask & (1<<bit)) != 0))
                                click(mc,button(mc,LobbyLibrary.label(TOOLS[bit]).getString(),true));
                    });
                    for (int p=0; p<4; p++) {
                        int player = p;
                        ctx.runOnClient(mc -> {
                            if (lib.viewer == player) choosePlayer(mc,lib,(player + 1) % 4);
                            choosePlayer(mc,lib,player);
                        });
                        ctx.waitTicks(3);
                        var proof = ctx.computeOnClient(mc -> verify(mc,lib,point,mask,player));
                        String name="replay-matrix-" + point.file + "-tools-" + mask + "-player-" + player;
                        ctx.takeScreenshot(name);
                        proof.addProperty("screenshot",name);
                        report.write(proof.toString()); report.newLine(); report.flush();
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static JsonObject verify(Minecraft mc, LobbyLibrary lib, Point point, int mask, int player) {
        boolean cuts = (mask & 1) != 0, open = (mask & 2) != 0, hidden = (mask & 4) != 0;
        var board = lib.client.board;
        int seat = lib.table.playerSeat(point.round,player);
        require(mc.screen instanceof LobbyLibraryScreen && lib.viewer == player && board.viewer == seat
                && lib.showDrawnDiscards == cuts && lib.openHands == open && lib.anonymous == hidden,
                "Native replay state and selected controls disagree");
        var packet = lib.table.frame(point.round,point.step,seat).getAsJsonObject("game_info");
        var expectedCuts = new HashSet<String>();
        var expectedNames = new String[4];
        int handCount = 0;
        for (var item : packet.getAsJsonArray("players_info")) {
            var row = item.getAsJsonObject();
            int actualSeat = row.get("player_index").getAsInt();
            int original = row.get("original_player_index").getAsInt();
            expectedNames[actualSeat] = hidden ? LobbyLibrary.label("anonymous_"+original).getString() : lib.table.playerName(original);
            require(expectedNames[actualSeat].equals(hudName(board,actualSeat)),"Incorrect name on seat " + actualSeat);
            var flags = row.getAsJsonArray("discard_moqie_flags");
            for(int i=0; i<flags.size(); i++) if(flags.get(i).getAsBoolean()) expectedCuts.add("river-"+actualSeat+"-"+i);
            handCount += row.getAsJsonArray("hand_tiles").size();
        }
        require(!expectedCuts.isEmpty(),"Select a point with visible drawn discards");
        var all = board.tiles();
        var hands = all.stream().filter(t -> t.key().startsWith("hand-")).toList();
        require(hands.size() == handCount && hands.stream().allMatch(t -> t.pitch() == (open ? -90 : 0)),
                "Hand poses disagree with the selected tool");
        Set<String> gray = new HashSet<>();
        for (var tile : all) if (tile.key().startsWith("river-") && (board.presentation.style(tile) & PlayHints.GRAY) != 0)
            gray.add(tile.key());
        require(gray.equals(cuts ? expectedCuts : Set.of()),"Gray discard material does not match recorded tile instances");
        var perspective = SalasasaClientCapture.buttons(mc).stream().filter(b -> b.getMessage().getString().endsWith("▾")).findFirst().orElseThrow();
        require(perspective.getMessage().getString().contains(lib.name(player)),
                "Selected ID is missing from the collapsed perspective menu");
        var proof = new JsonObject();
        proof.addProperty("record",point.file); proof.addProperty("round",point.round+1); proof.addProperty("step",point.step);
        proof.addProperty("tools",mask); proof.addProperty("player",player); proof.addProperty("seat",seat);
        proof.add("names_by_seat",JSON.toJsonTree(expectedNames));
        proof.addProperty("hand_tiles",hands.size()); proof.addProperty("hand_pitch",open ? -90 : 0);
        proof.add("gray_river_keys",JSON.toJsonTree(new java.util.TreeSet<>(gray)));
        return proof;
    }

    private static String hudName(PlayBoard board, int seat) {
        try {
            var field=PlayBoard.class.getDeclaredField("seats");
            field.setAccessible(true);
            var value=((Object[])field.get(board))[seat];
            var name=value.getClass().getDeclaredMethod("displayName");
            name.setAccessible(true);
            return (String)name.invoke(value);
        } catch (ReflectiveOperationException e) {throw new AssertionError(e);}
    }

    private static void choosePlayer(Minecraft mc, LobbyLibrary lib, int player) {
        click(mc,button(mc,"▾",true));
        for (int n=0;n<4;n++) button(mc,lib.identity(n),false);
        click(mc,button(mc,lib.identity(player),false));
    }

    private static Button button(Minecraft mc,String label,boolean suffix) {
        return SalasasaClientCapture.buttons(mc).stream().filter(b -> suffix
                ? b.getMessage().getString().endsWith(label) : b.getMessage().getString().equals(label)).findFirst().orElseThrow();
    }

    private static void click(Minecraft mc,Button button) {
        var event=new MouseButtonEvent(button.getX()+button.getWidth()*.5,button.getY()+button.getHeight()*.5,new MouseButtonInfo(0,0));
        require(mc.screen.mouseClicked(event,false),"Native screen rejected "+button.getMessage().getString());
        mc.screen.mouseReleased(event);
    }

    private static void require(boolean condition,String reason) {
        if(!condition)throw new AssertionError(reason);
    }
}
