"""Check clockwise physical chairs, Guobiao wind swaps and seat-restricted live views."""
import asyncio
import importlib.util
import sys
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(sys.argv[1]).resolve()))
spec = importlib.util.spec_from_file_location("local_rules", Path(__file__).with_name("host.py"))
host = importlib.util.module_from_spec(spec)
spec.loader.exec_module(host)


async def verify(preset):
    from server.gamestate.public.next_game_round import next_game_round_guobiao_switchseat
    identities = [str(uuid.uuid4()) for _ in range(4)]
    chairs = {identity: 3 - index for index, identity in enumerate(identities)}
    seats = [dict(uuid=i, name=f"Test{chair}") for i, chair in chairs.items()]
    observer = str(uuid.uuid4())
    table = host.Table()
    events = []
    host.emit = lambda kind, **fields: events.append((kind, fields))
    await table.start(dict(players=seats, preset=preset, options=dict(game_round=4, random_seed=format(190, "064x"), step_timer=100)))
    game = table.game
    try:
        async with asyncio.timeout(20):
            while not any(k == "packet" and f["packet"]["type"].endswith("game_start") for k, f in events):
                await asyncio.sleep(.01)
        opening = list(table.last_order)
        assert len({(chairs[p] + i) % 4 for i, p in enumerate(opening)}) == 1, opening
        for target in (identities[0], identities[2]):
            events.clear()
            await table.dispatch(dict(op="watch", player=observer, target=target))
            state = next(f["packet"]["game_info"] for k, f in events if k == "packet" and
                         f["player"] == observer and f["packet"]["type"].endswith("game_start"))
            visible = [p["user_id"] for p in state["players_info"] if p.get("hand_tiles")]
            assert visible == [table.server.players[target].user_id]
            assert table.last_order[state["view_player_index"]] == target
            assert len(game.realtime_spectators) == 1
        for command in (dict(op="watch", player=identities[1], target=identities[0]),
                        dict(op="action", player=observer, packet={})):
            try:
                await table.dispatch(command)
            except (KeyError, ValueError):
                continue
            raise AssertionError(f"Unauthorized operation succeeded: {command['op']}")
        await table.dispatch(dict(op="unwatch", player=observer))
        assert not game.realtime_spectators and not table.observers
        if preset == "beginner":
            changed = []
            for round_number in range(2, 17):
                next_game_round_guobiao_switchseat(game)
                table.sync_seating()
                order = table.last_order
                votes = [sum((chairs[p] + i) % 4 == offset for i, p in enumerate(order)) for offset in range(4)]
                best = votes.index(max(votes))
                updated = {p: (best - i) % 4 for i, p in enumerate(order)}
                if updated != chairs:
                    changed.append(round_number)
                chairs = updated
                assert len({(chairs[p] + i) % 4 for i, p in enumerate(order)}) == 1
            assert changed == [5, 9, 13], changed
        print(preset, "four chairs aligned, targeted private hand only, wrong seat and observer actions denied",
              file=host.OUTPUT)
    finally:
        await table.cleanup_game_state_complete(game.gamestate_id)


async def main():
    for preset in ("beginner", "intermediate", "advanced", "tenhou", "majsoul"):
        await verify(preset)


if __name__ == "__main__":
    asyncio.run(main())
