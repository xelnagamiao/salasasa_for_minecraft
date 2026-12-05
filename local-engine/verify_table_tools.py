"""Exercise the real local game loop, safe-point pause and seat-scoped spectator stream."""
import asyncio
import importlib.util
import sys
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(sys.argv[1]).resolve()))
spec = importlib.util.spec_from_file_location("local_rules",Path(__file__).with_name("host.py"))
host = importlib.util.module_from_spec(spec)
spec.loader.exec_module(host)
sys.stdout = host.OUTPUT


async def run():
    table = host.Table()
    traffic = asyncio.Queue()
    host.emit = lambda event, **data: traffic.put_nowait((event,data))
    seats = [dict(uuid=str(uuid.uuid4()),name=f"MC{i}") for i in range(4)]
    await table.start(dict(players=seats,preset="majsoul",options=dict(game_round=1,
        random_seed="0"*63+"1",round_timer=60,step_timer=5)))
    actor = seats[0]["uuid"]
    game = table.game
    async def send(player,kind,**payload):
        await table.dispatch(dict(op="action",player=player,packet=dict(
            type=kind,gamestate_id=game.gamestate_id,**payload)))
    try:
        for _ in range(24):
            event,data=await asyncio.wait_for(traffic.get(),5)
            if event=="packet" and data["packet"].get("game_info"):
                break
        observer = str(uuid.uuid4())
        await table.dispatch(dict(op="watch", player=observer, target=actor))
        await send(actor,"gamestate/vote_start",vote_type="pause")
        for seat in seats:
            await send(seat["uuid"],"gamestate/vote_response",vote="agree")
        assert game.vote_manager.phase in ("pause_pending","paused")
        phases=set()
        saw_snapshot=False
        async with asyncio.timeout(35):
            while "paused" not in phases or not saw_snapshot:
                event,data=await traffic.get()
                packet=data.get("packet",{})
                if event == "packet" and data["player"] == observer and (info := packet.get("game_info")):
                    private=[p["player_index"] for p in info["players_info"] if p.get("hand_tiles")]
                    assert private == [info["view_player_index"]]
                    saw_snapshot=True
                if event == "packet" and data["player"] == observer:
                    continue
                if event!="packet": continue
                if (info:=packet.get("vote_info")):
                    phases.add(info["phase"])
                ask=packet.get("ask_hand_action_info") or packet.get("ask_other_action_info") or {}
                actions=ask.get("action_list",[])
                if not actions:continue
                player=data["player"]
                if "cut" in actions:
                    p=next(p for p in game.player_list if p.user_id==table.server.players[player].user_id)
                    await send(player,"gamestate/riichi/cut_tile",TileId=p.hand_tiles[-1],cutIndex=-1,
                               cutClass=True,action_tick=ask["action_tick"])
                elif "pass" in actions:
                    await send(player,"gamestate/riichi/send_action",action="pass",targetTile=0,
                               chiComboIndex=0,action_tick=ask["action_tick"])
        await send(actor,"gamestate/vote_resume")
        for s in seats:
            await send(s["uuid"],"gamestate/vote_response",vote="agree")
        async with asyncio.timeout(12):
            while game.vote_manager.phase!="idle":
                event,data=await traffic.get()
                info=data.get("packet",{}).get("vote_info")
                if info: phases.add(info["phase"])
        assert {"paused","resume_voting","resume_countdown"} <= phases, phases
        await table.dispatch(dict(op="unwatch", player=observer))
        assert not table.observers
        print("Four game seats paused and resumed; local single-seat observation opened and closed.", flush=True)
    finally:
        if table.task:
            table.task.cancel()
            await asyncio.gather(table.task,return_exceptions=True)
        await table.cleanup_game_state_complete(game.gamestate_id)


asyncio.run(run())
