"""Trace native bot dispatch and a completed type-3 decision during one real four-seat opening.

Arguments: rules directory, preset, JSONL trace path, numeric seed, optionally --require-kong.
"""
import asyncio
import sys
from collections import Counter
from contextlib import ExitStack
from importlib import import_module
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parent))
import verify_match


async def verify(preset):
    rule = ("riichi" if preset in ("majsoul", "tenhou") else
            "sichuan" if preset.startswith("sichuan") else "guobiao")
    module, high_entry, hand_plan = {
        "guobiao": ("public.ai.guobiao_heuristic_ai", "guobiao_heuristic_action", "_choose_hand_plan"),
        "riichi": ("public.ai.riichi_heuristic_bot", "heuristic_bot_action", "choose_hand_plan"),
        "sichuan": ("game_sichuan.heuristic_bot", "heuristic_bot_action", "choose_hand_action"),
    }[rule]
    high = import_module("server.gamestate." + module)
    broadcast = import_module("server.gamestate.game_" + rule + ".broadcast")
    entries, plans, kong_plans = Counter(), Counter(), Counter()
    require_kong = "--require-kong" in sys.argv
    native_cpu = high.run_room_bot_cpu

    async def cpu(state, decision, *args, **kwargs):
        result = await native_cpu(state, decision, *args, **kwargs)
        plans[decision.__name__] += 1
        if rule == "riichi" and decision.__name__ == hand_plan:
            for kind, tile in args[4]:
                assert kind in ("angang", "jiagang") and type(tile) is int
                kong_plans[kind] += 1
        return result

    def trace(kind, native):
        async def action(state, seat, *args, **kwargs):
            assert state.player_list[seat].user_id == kind
            entries[kind] += 1
            return await native(state, seat, *args, **kwargs)
        return action

    def observed():
        return set(entries) == {0, 2, 3} and plans[hand_plan] > 0 and (bool(kong_plans) or not require_kong)

    with ExitStack() as hooks:
        hooks.enter_context(patch.object(high, "run_room_bot_cpu", cpu))
        for kind, name in [(0, "auto_cut_action"), (2, "smart_bot_action"), (3, high_entry)]:
            hooks.enter_context(patch.object(broadcast, name, trace(kind, getattr(broadcast, name))))
        await verify_match.play(preset, observed)
    assert observed(), (preset, entries, plans)
    print(preset, "4 physical seats discarded; dispatch", dict(entries),
          "completed high-performance decisions", dict(plans), "legal kong targets", dict(kong_plans), flush=True)


if __name__ == "__main__":
    if len(sys.argv) not in (5, 6):
        sys.exit("Expected rules directory, preset, JSONL trace path, numeric seed, optionally --require-kong")
    sys.argv.append("--bots=0,2,3")
    asyncio.run(verify(sys.argv[2]))
