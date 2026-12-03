"""Replay recorded Minecraft clicks through the local platform's real Python input handlers, offline."""
import argparse
import asyncio
import hashlib
import json
import logging
import sys
from collections import Counter
from pathlib import Path
from types import SimpleNamespace


class Socket:
    def __init__(self):
        self.messages = []

    async def send_json(self, packet):
        self.messages.append(packet)


async def run(source, output):
    from server.gamestate.gamestate_router import handle_gamestate_message
    from server.gamestate.public.hand_action_notify import apply_player_cut

    counts = Counter()
    channels = Counter()
    samples = {}
    for line, text in enumerate(source.read_text(encoding="utf-8").splitlines()):
        case = json.loads(text)
        wire = case["wire"]
        actor = line % 4
        connection = "synthetic-qa-connection"
        action = "riichi_cut" if wire["type"].endswith("/riichi_cut") else "cut"
        hand = case["physical_hand"]
        players = [SimpleNamespace(user_id=100+i, player_index=i, hand_tiles=[], has_draw_slot=False)
                   for i in range(4)]
        player = players[actor]
        player.hand_tiles = hand.copy()
        player.has_draw_slot = case["has_draw"]
        state = SimpleNamespace(player_list=players, game_status="waiting_hand_action",
                                current_player_index=actor, waiting_players_list=[actor],
                                action_dict={actor: [action]}, server_action_tick=wire["action_tick"],
                                sub_rule="", action_events=[asyncio.Event() for _ in range(4)],
                                action_queues=[asyncio.Queue() for _ in range(4)])
        def find_state(game_id):
            return state if game_id == wire["gamestate_id"] else None
        server = SimpleNamespace(players={connection: SimpleNamespace(user_id=player.user_id)},
                                 gamestate_manager=SimpleNamespace(get_game_state_by_gamestate_id=find_state))
        state.game_server = server
        socket = Socket()
        queue = state.action_queues[actor]
        # Delivering a formerly valid tick must leave a real queue, and all physical tiles, alone.
        stale = dict(wire, action_tick=wire["action_tick"] - 1)
        await handle_gamestate_message(server, connection, stale, socket)
        assert queue.empty() and not state.action_events[actor].is_set() and player.hand_tiles == hand
        await handle_gamestate_message(server, connection, wire, socket)
        assert not socket.messages and queue.qsize() == 1 and state.action_events[actor].is_set(), wire
        msg = queue.get_nowait()
        assert (msg["action_type"], msg["cutIndex"], msg["cutClass"], msg["TileId"]) == (
            action, wire["cutIndex"], wire["cutClass"], wire["TileId"])
        result = await apply_player_cut(state, actor, msg)
        assert result == (wire["TileId"], wire["cutClass"], wire["cutIndex"]), (wire, result)
        expected = Counter(hand)
        expected.subtract([wire["TileId"]])
        assert Counter(player.hand_tiles) == +expected and not player.has_draw_slot
        counts[case["group"]] += 1
        channels[wire["type"]] += 1
        samples.setdefault(case["group"], {"type": wire["type"], "tile": wire["TileId"],
                                           "claimed_draw": wire["cutClass"], "display_slot": wire["cutIndex"],
                                           "tile_after_removal": result[0]})
    assert counts and set(channels) == {"gamestate/GB/cut_tile", "gamestate/riichi/cut_tile", "gamestate/riichi/riichi_cut"}
    result = {"valid_clicks": sum(counts.values()), "stale_packets_rejected": sum(counts.values()),
              "channels": dict(channels), "scenarios": dict(counts), "examples": samples,
              "input_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
              "environment": "Production router, action queue validation, cut-class resolution and physical removal. In-memory waiting window and four synthetic connections; no socket, database, or UI."}
    output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print({k: result[k] for k in ("valid_clicks", "stale_packets_rejected", "channels")})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("platform", type=Path)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    sys.path.insert(0, str(args.platform.resolve(strict=True)))
    logging.disable(logging.INFO)
    asyncio.run(run(args.source, args.output))
