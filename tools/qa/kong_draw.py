"""Generate a deterministic RecordedActions capture using the platform's real GB replacement draw."""
import argparse
from copy import deepcopy
import json
import sys
from pathlib import Path
from types import SimpleNamespace


def generate(server_root):
    sys.path.insert(0, str(server_root.resolve()))
    from server.gamestate.game_guobiao.GuobiaoGameState import GuobiaoPlayer
    from server.gamestate.game_guobiao.broadcast import _build_do_action_payload

    state = SimpleNamespace(backward_tiles_list_type="double", sub_rule="guobiao/standard", server_action_tick=1)
    wall = [11, 22, 33]
    hand = [41] * 4 + [42] * 4 + [43] * 4 + [31, 39]
    player = GuobiaoPlayer(100, "P1", hand, 30)
    rows = [dict(player_index=i, username=f"P{i + 1}", score=0, hand_tiles_count=13,
                 discard_tiles=[], combination_mask=[], huapai_list=[]) for i in range(4)]
    rows[0].update(hand_tiles=hand.copy(), hand_tiles_count=14, has_draw_slot=True)
    history = [dict(type="gamestate/GB/game_start", game_info=dict(
        gamestate_id="kan-wall-check", tile_count=len(wall), room_rule="guobiao", sub_rule=state.sub_rule,
        view_player_index=0, current_round=1, max_round=1, players_info=rows))]

    def packet(action, **fields):
        state.server_action_tick += 1
        payload = _build_do_action_payload(state, [action], 0, 0, public_hand_snapshot=[], **fields)
        return dict(type="gamestate/GB/do_action", do_action_info={k: v for k, v in payload.items() if v is not None})

    scenes = []
    for i, (kong, face, slot, remaining) in enumerate(((41, 22, 0, [3, 1]), (42, 33, 1, [3]), (43, 11, 3, [])), 1):
        history.append(packet("angang", combination_mask=[2, kong] * 4, combination_target=f"G{kong}", is_mo_gang=False))
        for _ in range(4):
            hand.remove(kong)
        before = wall.copy()
        if i == 2:
            # A reconnect in the gap between the second kong declaration and its draw.
            rejoin = deepcopy(history[0])
            info = rejoin["game_info"]
            info.update(tile_count=len(wall), action_tick=state.server_action_tick)
            info["players_info"][0].update(hand_tiles=hand.copy(), hand_tiles_count=len(hand),
                                           has_draw_slot=False, combination_mask=[[2, 41] * 4, [2, 42] * 4])
        player.get_gang_tile(wall, state)
        draw = packet("deal_gang_tile", deal_tile=hand[-1])
        assert hand[-1] == face == draw["do_action_info"]["deal_tile"]
        assert wall == [tile for tile in before if tile != face]
        print(f"draw {i}: {before} -> {hand[-1]}, remaining {wall}")
        scenes.append(dict(scene=f"kan-wall-{i}", before=history.copy(), action=draw,
                           wallDrawSlot=slot, wallRemaining=remaining))
        if i == 2:
            scenes.append(dict(scene="kan-wall-rejoin", before=[rejoin], action=draw,
                               wallDrawSlot=slot, wallRemaining=remaining))
            hidden = deepcopy(rejoin)
            hidden["game_info"]["view_player_index"] = 1
            row = hidden["game_info"]["players_info"][0]
            row.pop("hand_tiles")
            row["combination_mask"] = [[2, 0] * 4, [2, 0] * 4]
            payload = _build_do_action_payload(state, ["deal_gang_tile"], 0, 1, deal_tile=face, public_hand_snapshot=[])
            private_draw = dict(type=draw["type"], do_action_info={k: v for k, v in payload.items() if v is not None})
            assert "deal_tile" not in private_draw["do_action_info"]
            scenes.append(dict(scene="kan-wall-hidden", before=[hidden], action=private_draw,
                               wallDrawSlot=slot, wallRemaining=remaining))
        history.append(draw)
    return scenes


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server_root", type=Path, help="Directory containing the platform server package")
    parser.add_argument("output", type=Path, help="JSON file for the captureReplay option")
    args = parser.parse_args()
    args.output.write_text(json.dumps(generate(args.server_root), indent=2), encoding="utf-8")
