"""Open real four-seat matches and verify preset overrides in the first private snapshots."""
import asyncio
import sys
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(sys.argv[1]).resolve()))
sys.path.insert(0, str(Path(__file__).parent.resolve()))
import host
from server.game_calculation.guobiao_jinluo import WEATHERS


async def start(preset, settings):
    table = host.Table()
    inbox = asyncio.Queue()
    host.emit = lambda event, **data: inbox.put_nowait((event, data))
    seats = [{"uuid": str(uuid.uuid4()), "name": f"QA{i}"} for i in range(4)]
    await table.start(dict(preset=preset, players=seats, options=settings))
    try:
        async with asyncio.timeout(15):
            while True:
                event, data = await inbox.get()
                if event == "failed":
                    raise AssertionError(data)
                packet = data.get("packet", {})
                if packet.get("game_info"):
                    return table.game, packet["game_info"]
    finally:
        await table.cleanup_game_state_complete(table.game.gamestate_id)


async def bot_disconnects(preset):
    from server.gamestate.public.lifecycle import human_players, is_offline
    table = host.Table()
    events = asyncio.Queue()
    host.emit = lambda event, **data: events.put_nowait((event, data))
    seats = [{"uuid": str(uuid.uuid4()), "name": f"QA{i}"} for i in range(4)]
    for seat in seats[2:]:
        seat["bot"] = 0
    await table.start(dict(preset=preset, players=seats, options={"bot_speed": "slow"}))
    game = table.game
    try:
        async with asyncio.timeout(15):
            while True:
                event, data = await events.get()
                if event == "failed":
                    raise AssertionError(data)
                if data.get("packet", {}).get("game_info"):
                    break
            assert game.bot_speed == "slow"
            assert len(human_players(game)) == len(table.server.players) == 2
            await table.dispatch(dict(op="disconnect", player=seats[0]["uuid"]))
            assert sum(map(is_offline, human_players(game))) == 1
            await table.dispatch(dict(op="resume", player=seats[0]["uuid"]))
            assert not any(map(is_offline, human_players(game)))
            for seat in seats[:2]:
                await table.dispatch(dict(op="disconnect", player=seat["uuid"]))
            assert game.gamestate_id not in table.gamestate_id_to_game_state
            assert game.close_reason == "all_humans_offline"
    finally:
        await table.cleanup_game_state_complete(game.gamestate_id)


async def main():
    for preset in ("beginner", "majsoul", "sichuan_exchange"):
        await bot_disconnects(preset)
    for weather in WEATHERS:
        state, snapshot = await start("advanced", dict(jinluo_mode=True, jinluo_weather=weather,
                    hepai_limit=3, open_cuohe=False, tian_di_ren_he=False))
        assert snapshot["jinluo_mode"] and snapshot["jinluo_weather"] == weather
        assert snapshot["open_cuohe"] and snapshot["tian_di_ren_he"] and snapshot["hepai_limit"] == 8
    for variant, score in (("majsoul", 31800), ("tenhou", 40300)):
        state, snapshot = await start(variant, dict(starting_score=score, round_timer=0, step_timer=12))
        assert state.starting_score == score and all(p["score"] == score for p in snapshot["players_info"])
        assert snapshot["round_time"] == 0 and snapshot["step_time"] == 12
    for variant in ("sichuan", "sichuan_exchange"):
        state, snapshot = await start(variant, dict(blood_battle=False, hepai_limit=3,
                    count_tips=True, pointer_tips=False, show_moqie_hint=True,
                    tactical_call=False, claim_protection=False, round_timer=61, step_timer=8))
        assert snapshot["blood_battle"] == (variant == "sichuan_exchange")
        assert snapshot["hepai_limit"] == 3 and not snapshot["show_moqie_hint"]
        assert snapshot["count_tips"] and not snapshot["pointer_tips"]
        assert not snapshot["tactical_call"] and not snapshot["claim_protection"]
        assert snapshot["round_time"] == 61 and snapshot["step_time"] == 8
    for preset, options in (("sichuan", {"hepai_limit": 65}), ("sichuan_exchange", {"real_time": True}),
                            ("advanced", {"jinluo_weather": "unknown"}), ("tenhou", {"starting_score": 25123})):
        try:
            await start(preset, options)
        except ValueError:
            continue
        raise AssertionError((preset, options))
    print("PASS: human disconnect/reconnect and bot-only cleanup in 3 rules; "
          "8 Jinluo weathers, 2 custom riichi scores, 2 Sichuan variants, 4 invalid configurations",
          file=host.OUTPUT)


if __name__ == "__main__":
    asyncio.run(main())
