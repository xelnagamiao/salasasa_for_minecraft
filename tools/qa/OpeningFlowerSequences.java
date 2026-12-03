package cn.salasasa.local;

import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.JsonObject;
import java.io.BufferedWriter;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import static cn.salasasa.local.Wire.*;

/** Opening flower chains on unmodified, seeded Guobiao walls, with a separate tail-draw oracle. */
public final class OpeningFlowerSequences {
    private static final int[] KINDS = {-1, 0, 2, 3};
    private static final String[] SPEEDS = {"instant", "fast", "medium", "slow"};
    private static boolean flower(int tile) { return tile >= 51 && tile <= 58; }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void verifyPrivateViews(LocalMatch game) {
        for (var viewer : game.seats) {
            if (viewer.bot >= 0) continue;
            var info=game.snapshot(viewer).getAsJsonObject("game_info");
            for (var raw : info.getAsJsonArray("players_info")) {
                var player=raw.getAsJsonObject();
                int seat=num(player,"player_index",-1);
                var owner=game.seats.get(seat);
                require(num(player,"hand_tiles_count",-1)==(seat==0?14:13), "Wrong visible hand size before first discard");
                require(player.has("hand_tiles") == (viewer==owner), "Private hand sent to a different seat");
                if (owner==viewer) require(ints(player.getAsJsonArray("hand_tiles")).equals(owner.hand), "Rebuilt hand changed");
            }
        }
    }

    private static void play(String preset, int roster, int speed, int policy, long seed,
                             BufferedWriter summaries, BufferedWriter replacements) throws Exception {
        var names=new LinkedHashMap<UUID,String>();
        var bots=new HashMap<UUID,Integer>();
        int rotation=new TableRandom(BigInteger.valueOf(seed)).below(4);
        for (int i=0;i<4;i++) {
            int seat=Math.floorMod(i-rotation,4);
            var id=new UUID(0,seat+1);
            names.put(id,"Flower"+seat);
            int kind=KINDS[(roster >>> (2*seat)) & 3];
            if(kind>=0)bots.put(id,kind);
        }
        var opts=obj("random_seed","%064x".formatted(seed),"bot_speed",SPEEDS[speed],"game_round",1,"use_flowers",true);
        var events=new ArrayList<JsonObject>();
        try(var clock=new MixedSeatMatrix.Clock()) {
            var game=new LocalMatch(clock,events::add,preset,names,bots,opts,()->clock.clock);
            game.start();
            var wall=new ArrayList<>(game.wall.tiles);
            require(wall.size()==91,"Unexpected initial MCR wall");
            int draws=0,passes=0,flowerDraws=0,iterations=0,initialMax=0;
            for (var p:game.seats) initialMax=Math.max(initialMax,(int)p.hand.stream().filter(OpeningFlowerSequences::flower).count());
            verifyPrivateViews(game);
            while(game.phase==LocalMatch.Phase.FLOWERS) {
                require(++iterations<=16,"Opening flower requests did not finish");
                int seat=game.turn;
                var actor=game.seats.get(seat);
                require(game.asks.size()==1 && LocalMatch.choices(game.asks.get(actor)).equals(List.of("buhua","pass")),
                        "Another player can act during opening replacement");
                var held=actor.hand.stream().filter(OpeningFlowerSequences::flower).toList();
                require(!held.isEmpty(),"Replacement offered to an empty hand");
                int prior=actor.flowers.size();
                events.clear();
                if(actor.bot<0) {
                    boolean skip=policy==2 || policy==3 && prior>0;
                    int selected=policy==1 ? held.getLast() : 0;
                    var action=SalasasaProtocol.action(game.channel,game.id,skip?"pass":"buhua",selected,0,null,null,game.tick,null);
                    game.action(actor.id,action);
                    if(!skip)require(actor.flowers.getLast().equals(policy==1?held.getLast():held.getFirst()),"Wrong held flower was exposed");
                } else {
                    int beforeTick=game.tick;
                    for (int callback=0;callback<16 && game.phase==LocalMatch.Phase.FLOWERS && game.turn==seat && game.tick==beforeTick;callback++)
                        clock.next();
                }
                if(actor.flowers.size()==prior) {
                    require(wall.equals(game.wall.tiles),"Passing changed the wall");
                    require(game.phase!=LocalMatch.Phase.FLOWERS || seat!=game.turn,"No progress after pass");
                    passes++;
                } else {
                    require(actor.flowers.size()==prior+1,"Multiple flowers removed at once");
                    int expected=wall.remove(wall.size()-(draws%2==0?2:1));
                    int exposed=actor.flowers.getLast();
                    require(held.contains(exposed) && expected==actor.hand.getLast() && game.wall.tiles.equals(wall),"Replacement tile did not come from the expected tail slot");
                    int witnesses=0;
                    for(var event:events) {
                        var packet=event.getAsJsonObject("packet");
                        if(packet==null || !packet.has("do_action_info"))continue;
                        var data=packet.getAsJsonObject("do_action_info");
                        if(!data.getAsJsonArray("action_list").toString().contains("\"deal_buhua_tile\""))continue;
                        boolean own=str(event,"player","").equals(actor.id.toString());
                        require(num(data,"action_player",-1)==seat && flag(data,"opening_buhua",false),"Incorrect public replacement actor");
                        require(data.has("deal_tile")==own && (!own || num(data,"deal_tile",0)==expected),"Incorrect private draw recipient");
                        require(num(data,"tile_count",-1)==wall.size(),"Incorrect visible remaining wall");
                        witnesses++;
                    }
                    require(witnesses==4-bots.size(),"Missing public flower draw");
                    if(flower(expected))flowerDraws++;
                    replacements.write(preset+","+roster+","+SPEEDS[speed]+","+policy+","+seed+","+seat+","+actor.bot+","+draws+","+exposed+","+expected+","+wall.size()+"\n");
                    draws++;
                }
                verifyPrivateViews(game);
            }
            require(game.phase==LocalMatch.Phase.HAND && game.turn==0,"Opening did not yield to the dealer");
            require(game.asks.size()==1 && LocalMatch.choices(game.asks.get(game.seats.getFirst())).contains("cut"),"Dealer cannot discard");
            for(int i=1;i<4;i++)require(!game.seats.get(i).drawn,"Another player's thirteenth tile is marked as a draw");
            summaries.write(preset+","+roster+","+SPEEDS[speed]+","+policy+","+seed+","+initialMax+","+draws+","+passes+","+flowerDraws+"\n");
        }
    }

    public static void main(String[] args) throws Exception {
        String preset=args[0];Path target=Path.of(args[1]);int iterations=Integer.parseInt(args[2]);
        try (var sums=Files.newBufferedWriter(target.resolve(preset+"-games.csv"));
             var draws=Files.newBufferedWriter(target.resolve(preset+"-draws.csv"))) {
            sums.write("preset,roster,speed,human_policy,seed,max_dealt_flowers,draws,passes,drawn_flowers\n");
            draws.write("preset,roster,speed,human_policy,seed,seat,kind,draw_number,exposed,replacement,remaining\n");
            for(int roster=0;roster<256;roster++) {
                int mask=roster;
                if((mask&3)!=0 && ((mask>>2)&3)!=0 && ((mask>>4)&3)!=0 && ((mask>>6)&3)!=0)continue;
                for (int speed=0;speed<SPEEDS.length;speed++)for (int policy=0;policy<4;policy++) {
                    for(int n=0;n<iterations;n++) {
                        long seed=1+((((long)roster*4+speed)*4+policy)*iterations+n);
                        play(preset,roster,speed,policy,seed,sums,draws);
                    }
                }
            }
        }
    }
}
