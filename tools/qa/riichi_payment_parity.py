"""Compare the MC four-seat ledger with the platform's score, pao and tsumo routines."""
from collections import Counter
from functools import lru_cache
from itertools import product
from pathlib import Path
from types import SimpleNamespace
from zipfile import ZipFile, ZIP_DEFLATED
import argparse
import hashlib
import json
import os
import subprocess
import sys


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ("reference", "jar", "gson", "java", "agent", "output"):
        parser.add_argument("--" + key, type=Path, required=True)
    parser.add_argument("--tag", required=True)
    args = parser.parse_args()
    sys.path.insert(0, str(args.reference.resolve()))
    from mahjong.constants import EAST
    from mahjong.hand_calculating.hand_config import HandConfig, OptionalRules
    from mahjong.hand_calculating.scores import ScoresCalculator
    from server.game_calculation.riichi.sanma import tsumo_payments
    from server.gamestate.game_riichi.rule_logic import apply_daiminkan_pao, apply_pao, honba_count

    @lru_cache(maxsize=None)
    def cost(fan, fu, units, winner_wind, selfdraw, kiriage, limit):
        options = OptionalRules(kiriage=kiriage, kazoe_limit={
            "yakuman": HandConfig.KAZOE_LIMITED, "unlimited": HandConfig.KAZOE_NO_LIMIT,
            "sanbaiman": HandConfig.KAZOE_SANBAIMAN}[limit])
        context = HandConfig(is_tsumo=selfdraw, player_wind=EAST + winner_wind, options=options)
        return ScoresCalculator.calculate_scores(fan, fu, context, units > 0)

    def expected(score, config, dealer, winner, outgoing, honba, deposits):
        wind = lambda seat: (seat - dealer) % 4
        own = wind(winner)
        selfdraw = outgoing < 0
        players = [SimpleNamespace(pao_liability={}) for _ in range(4)]
        players[own].pao_liability = {name: wind(seat) for name, seat in score["pao_liability"].items()}
        game = SimpleNamespace(detailed_config=config, player_list=players, honba=honba, _is_langyong=lambda: False,
                               hu_class="hu_self" if selfdraw else "hu_first",
                               current_player_index=own if selfdraw else wind(outgoing))
        result = dict(score)
        if "daiminkan_pao_liable" in result:
            result["daiminkan_pao_liable"] = wind(result["daiminkan_pao_liable"])
        points = cost(score["fan"], score["fu"], score["yakuman_multiplier"], own, selfdraw,
                      config.get("kiriage_mangan", False), config.get("kazoe_limit", "yakuman"))
        changes = dict.fromkeys(range(4), 0)
        if selfdraw:
            for payer, share in tsumo_payments(points, own, 4).items():
                changes[payer] -= share + 100 * honba_count(game)
        else:
            changes[wind(outgoing)] = -points["main"] - 300 * honba_count(game)
        changes[own] = -sum(changes.values()) + 1000 * deposits
        apply_pao(game, changes, own, result, True)
        apply_daiminkan_pao(game, changes, own, result)
        result = [changes[wind(i)] for i in range(4)]
        assert sum(result) == 1000 * deposits
        return result

    def cases():
        for dealer, winner in product(range(4), repeat=2):
            others = [i for i in range(4) if i != winner]
            for outgoing in [-1, *others]:
                for fan, fu in [(1, 30), (2, 25), (3, 60), (4, 30), (5, 30), (6, 40), (8, 30),
                                (11, 30), (13, 30), (26, 30), (39, 30)]:
                    for limit, kiriage, honba_on in product(("yakuman", "sanbaiman", "unlimited"), (False, True), (False, True)):
                        cfg = dict(kazoe_limit=limit, kiriage_mangan=kiriage, honba_enabled=honba_on)
                        score = dict(legal=True, fan=fan, fu=fu, yakuman_multiplier=0, pao_liability={}, yakuman_components={})
                        yield "ordinary-and-counted", dealer, winner, outgoing, score, cfg, 2, 1
                for first, second in product(others, repeat=2):
                    for name, components, liabilities in (
                        ("single-liability", {"大三元": 1}, {"大三元": first}),
                        ("partial-liability", {"大四喜": 2, "字一色": 1}, {"大四喜": first}),
                        ("two-liabilities", {"大三元": 1, "四杠子": 1}, {"大三元": first, "四杠子": second}),
                    ):
                        if name != "two-liabilities" and second != first:
                            continue
                        units = sum(components.values())
                        for pao, scope, payer, honba_on, rinshan in product(
                                (False, True), ("liable", "all"), ("liable", "discarder"), (False, True), (False, True)):
                            cfg = dict(pao=pao, pao_scope=scope, pao_honba=payer, honba_enabled=honba_on,
                                       pao_daiminkan_rinshan=rinshan)
                            # A daiminkan payer exists only on the following draw. Exercise separate and overlapping payers.
                            kan_seats = [None, *others] if outgoing == -1 and rinshan else [None]
                            for kan in kan_seats:
                                score = dict(legal=True, fan=13 * units, fu=25, yakuman_multiplier=units,
                                             pao_liability=liabilities, yakuman_components=components)
                                if kan is not None:
                                    score["daiminkan_pao_liable"] = kan
                                yield name, dealer, winner, outgoing, score, cfg, 2, 1

    args.output.mkdir(exist_ok=True, parents=True)
    agent = f"-javaagent:{args.agent}=destfile={args.agent.parent / (args.tag+'-riichi-payments.exec')},includes=cn.salasasa.*,append=false"
    source = Path(__file__).with_name("RiichiPaymentProbe.java")
    command = [args.java, "-Xmx192m", "-XX:ActiveProcessorCount=2", "-Dfile.encoding=UTF-8", agent, "-cp",
               os.pathsep.join(map(str, (args.jar, args.gson))), source]
    counts = Counter()
    seats = Counter()
    hash_rows = hashlib.sha256()
    stem = args.tag + "-riichi-payments"
    with subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, encoding="utf-8") as child:
        with ZipFile(args.output / (stem+"-rows.zip"), "w", ZIP_DEFLATED) as archive:
            with archive.open("four-seat-payments.jsonl", "w") as records:
                for name, dealer, winner, outgoing, score, config, honba, deposits in cases():
                    delta = expected(score, config, dealer, winner, outgoing, honba, deposits)
                    row = dict(group=name, winner=winner, discarder=outgoing, dealer=dealer, score=score, honba=honba,
                               deposits=deposits, config=config, expected=delta)
                    line = json.dumps(row, ensure_ascii=False, separators=(",", ":")) + "\n"
                    child.stdin.write(line)
                    raw = line.encode("utf8")
                    records.write(raw)
                    hash_rows.update(raw)
                    counts[name] += 1
                    seats[f"{dealer}/{winner}/{outgoing}"] += 1
        child.stdin.close()
        actual = child.stdout.read().strip()
        assert child.wait() == 0 and int(actual) == sum(counts.values()), actual
    with args.jar.open("rb") as release:
        release_digest = hashlib.file_digest(release, "sha256").hexdigest()
    spec = dict(release_sha256=release_digest,
                scope="Four-seat public payment ledger after a legal score is provided. The platform uses dealer-relative winds and the mod absolute seats. Declared-score inputs are constructed, no naturally dealt hand is implied.",
                reference="Platform's installed ScoresCalculator, tsumo_payments, honba_count, apply_pao and apply_daiminkan_pao",
                cases=sum(counts.values()), by_case=counts, by_physical_seat=seats, rows_sha256=hash_rows.hexdigest(),
                parameters={"dealer": [0,1,2,3], "winner": [0,1,2,3], "outcome": ["self", "all three discarders"],
                            "honba": 2, "deposits": 1})
    (args.output / (stem+".json")).write_text(json.dumps(spec, indent=2, ensure_ascii=False), "utf8")
    print(spec["cases"], dict(counts), flush=True)


if __name__ == "__main__":
    main()
