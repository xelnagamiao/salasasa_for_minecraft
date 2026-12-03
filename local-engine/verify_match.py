"""Simulate four human inputs through the production adapter; verify private snapshots and settlement."""
import asyncio
import importlib.util
import json
import sys
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(sys.argv[1]).resolve()))
spec = importlib.util.spec_from_file_location("local_rules", Path(__file__).with_name("host.py"))
host = importlib.util.module_from_spec(spec)
spec.loader.exec_module(host)
sys.stdout = host.OUTPUT


async def play(preset, on_all_seats_discarded=None):
    from server.gamestate.public.ai.smart_bot_logic import find_best_cut, count_visible_tiles
    from server.gamestate.public.hand_slot_utils import normalize_tile
    table = host.Table()
    recording = Path(sys.argv[3]).open("w", encoding="utf8") if len(sys.argv) > 3 else None
    inbox = asyncio.Queue()
    host.emit = lambda event, **data: inbox.put_nowait((event, data))
    seats = [{"uuid": str(uuid.uuid4()), "name": f"MC{i}"} for i in range(4)]
    bots = next((arg.split("=")[1] for arg in sys.argv[5:] if arg.startswith("--bots=")), "")
    for seat, kind in zip(seats[1:], bots.split(",") if bots else []):
        seat["bot"] = int(kind)
    humans = {seat["uuid"] for seat in seats if "bot" not in seat}
    cuts = set()
    order = []
    rounds = next((int(arg.split("=")[1]) for arg in sys.argv[5:] if arg.startswith("--rounds=")), 1)
    await table.start(dict(players=seats, preset=preset, options=dict(
        game_round=rounds, random_seed=format(int(sys.argv[4]) if len(sys.argv)>4 else 20261202, "064x"), round_timer=1000, step_timer=100, bot_speed="instant")))
    game = table.game
    commands = set()
    own_starts = set()
    uid_map = {}
    count = 0
    endings = 0
    observer = str(uuid.uuid4()) if "--watch" in sys.argv[5:] else None
    observer_started = False
    observer_views = set()
    observer_ended = False
    observer_index = -1
    try:
        while True:
            event, data = await asyncio.wait_for(inbox.get(), timeout=45)
            if recording:
                print(json.dumps({"event": event, **data}, ensure_ascii=False), file=recording)
            if event == "started":
                uid_map = data["seats"]
                continue
            if event == "failed":
                raise RuntimeError(data)
            if event == "ended":
                break
            if event == "seating":
                assert set(data["players"]) == set(uid_map)
                order = data["players"]
                continue
            player = data["player"]
            packet = data["packet"]
            kind = packet["type"].rsplit("/", 1)[-1]
            action_info = packet.get("do_action_info") or {}
            if "cut_tile" in action_info:
                cuts.add(order[action_info["action_player"]])
                if on_all_seats_discarded and len(cuts) == 4 and on_all_seats_discarded():
                    return
            if observer and player == observer:
                if packet.get("game_info"):
                    snapshot = packet["game_info"]
                    projected = [p["user_id"] for p in snapshot["players_info"] if p.get("hand_tiles")]
                    assert projected == [uid_map[seats[0]["uuid"]]]
                    observer_index = snapshot["view_player_index"]
                    assert snapshot["players_info"][observer_index]["user_id"] == projected[0]
                    observer_views.add(snapshot["current_round"])
                action = packet.get("do_action_info", {})
                if action.get("deal_tile"):
                    assert action["action_player"] == observer_index
                result = packet.get("show_result_info", {})
                if result.get("is_zimo") and game.room_rule == "sichuan" and result.get("hepai_player_index") != observer_index:
                    assert not result.get("hepai_tile")
                observer_ended |= kind == "game_end"
                continue
            if kind == "game_start":
                assert player in humans
                views = packet["game_info"]["players_info"]
                assert [p["user_id"] for p in sorted(views, key=lambda p: p["player_index"])] == [
                    uid_map[identity] for identity in order
                ]
                assert [p["user_id"] for p in views if p.get("hand_tiles")] == [uid_map[player]]
                own_starts.add(player)
                if observer and not observer_started:
                    observer_started = True
                    await table.dispatch(dict(op="watch", player=observer, target=seats[0]["uuid"]))
            if kind == "game_end":
                endings += 1
            info = packet.get("ask_hand_action_info") or packet.get("ask_other_action_info") or {}
            choices = info.get("action_list", [])
            if not choices:
                continue
            p = next(p for p in game.player_list if p.user_id == uid_map[player])
            prefix = "gamestate/riichi/" if game.room_rule == "riichi" else "gamestate/GB/"
            action = next((a for a in choices if a.startswith("hu_") and
                           (game.room_rule != "riichi" or not game.result_dict.get(a, {}).get("no_yaku"))), None)
            msg = {"gamestate_id": game.gamestate_id, "action_tick": info["action_tick"]}
            target = None
            if "xueliu_exchange_three" in choices:
                action = "xueliu_exchange_three"
                suits = [[tile for tile in p.hand_tiles if tile // 10 == suit] for suit in (1, 2, 3)]
                msg["selectedTiles"] = min((tiles for tiles in suits if len(tiles) >= 3), key=len)[:3]
            if "dingque" in choices:
                action = "dingque"
                target = min((1, 2, 3), key=lambda suit: sum(tile // 10 == suit for tile in p.hand_tiles))
            if not action and "buhua" in choices:
                action = "buhua"
            for candidate in ("angang", "jiagang"):
                if action or candidate not in choices:
                    continue
                normal = [normalize_tile(t) for t in p.hand_tiles]
                if candidate == "angang":
                    target = next((t for t in normal if normal.count(t) >= 4), None)
                else:
                    target = next((t for t in normal if f"k{t}" in p.combination_tiles), None)
                if target is not None:
                    action = candidate
            if not action and "cut" in choices:
                action = "cut"
                tile = p.hand_tiles[-1]
                if "riichi_cut" in choices and p.riichi_candidate_cuts:
                    action = "riichi_cut"
                    tile = next(iter(p.riichi_candidate_cuts))
                elif "riichi" not in p.tag_list:
                    forbidden = set(map(normalize_tile, getattr(p, "kuikae_forbidden_tiles", ())))
                    tile, _ = find_best_cut(p.hand_tiles, len(p.combination_tiles), count_visible_tiles(game), forbidden)
                    if game.room_rule == "sichuan":
                        missing = [t for t in p.hand_tiles if t // 10 == p.dingque_suit]
                        if missing and tile not in missing:
                            tile = missing[0]
                if tile not in p.hand_tiles:
                    tile = next(actual for actual in p.hand_tiles if normalize_tile(actual)==normalize_tile(tile))
                drew = bool(p.has_draw_slot and tile == p.hand_tiles[-1])
                index = len(p.hand_tiles)-1 if drew else p.hand_tiles.index(tile)
                msg.update(type=prefix+("cut_tile" if action=="cut" else action), cutClass=drew, TileId=tile, cutIndex=index)
            else:
                action = action or next((a for a in ["ready", "dealer_end", "dealer_continue", "gang", "peng", "chi_left", "chi_mid", "chi_right", "pass", "buhua"] if a in choices), choices[0])
                msg.update(type=prefix+"send_action", action=action)
                if target is not None:
                    msg["targetTile"] = target
            commands.add(action)
            # Delivery normally occurs on another connection after the waiting window opens.
            await asyncio.sleep(0.01)
            await table.dispatch(dict(op="action", player=player, packet=msg))
            count += 1
            if count > 7000:
                raise RuntimeError("Match failed to terminate")
        assert own_starts == humans
        assert endings == len(humans) and "cut" in commands
        if bots:
            assert cuts == set(uid_map), cuts
        if observer:
            assert observer_ended and observer_views
        print(preset, count, "human inputs;", len(humans), "private finishes;", len(cuts), "distinct physical seats discarded", sorted(commands), flush=True)
    finally:
        await table.cleanup_game_state_complete(game.gamestate_id)
        if recording:
            recording.close()


if __name__ == "__main__":
    asyncio.run(play(sys.argv[2]))


