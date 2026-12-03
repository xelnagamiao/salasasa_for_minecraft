"""Compare the shipped Java scorer with an independently supplied original Salasasa rules tree."""
import argparse
from collections import Counter
import json
from pathlib import Path
import random
import subprocess
import sys
from types import SimpleNamespace


ROOT = Path(__file__).resolve().parents[2]
FACES = [tile for tile in range(11, 48) if tile % 10]
WINDS = "东南西北"


def combo_code(mask):
    values = sorted(mask[1::2])
    if len(values) == 4:
        return ("G" if 2 in mask[::2] else "g") + str(values[0])
    if values[0] == values[2]:
        return "k" + str(values[0])
    return "s" + str(values[1])


def random_hands(count, rng, weathers):
    for index in range(count):
        suit = rng.randint(1, 3)
        faces = [suit * 10 + n for n in range(1, 10)] if index % 5 == 0 else FACES
        full, masks, public = [], [], []
        for _ in range(4):
            if rng.random() < 0.55:
                middle = rng.choice([n for n in faces if n < 40 and 2 <= n % 10 <= 8])
                values = [middle - 1, middle, middle + 1]
                kind = "s"
            else:
                kind = rng.choice("kkgG")
                values = [rng.choice(faces)] * 3
            if rng.random() < 0.33:
                if kind in "gG":
                    values.append(values[0])
                public.extend(values)
                masks.append([v for i, tile in enumerate(values)
                              for v in (2 if kind == "G" else int(i == 0), tile)])
            else:
                full.extend(values)
        full.extend([rng.choice(faces)] * 2)
        if max(Counter(full + public).values()) > 4:
            continue
        winning = full.pop(rng.randrange(len(full)))
        context = dict(hand=full, winning=winning, melds=masks, self=rng.choice([True, False]),
                       seatWind=rng.randrange(4), roundWind=rng.randrange(4),
                       minimum=rng.choice([1, 6, 8, 12]), flowers=rng.randrange(9) if index % 7 == 0 else 0,
                       lastCopy=index % 13 == 0, lastTile=index % 11 == 0)
        if index % 4 == 0:
            context["config"] = dict(jinluo_mode=True, jinluo_weather=rng.choice(list(weathers)))
        yield context


def original(context, scorer, listener, jinluo):
    hand = context["hand"] + [context["winning"]]
    tile = context["winning"]
    combos = [combo_code(mask) for mask in context["melds"]]
    waits = sorted(listener.tingpai_check(list(context["hand"]), combos))
    seat, round_wind = context["seatWind"], context["roundWind"]
    tags = ["自风" + WINDS[seat], "场风" + WINDS[round_wind], "自摸" if context["self"] else "点和"]
    flowers = context.get("flowers", 0)
    tags.extend(["花牌"] * flowers)
    if context.get("lastTile"):
        tags.append("last_deal" if context["self"] else "last_cut")
    for flag, name in (("lastCopy", "和绝张"), ("afterKong", "杠上开花"), ("robKong", "抢杠和")):
        if context.get(flag):
            tags.append(name)
    if len(waits) == 1 and not context.get("firstTurn"):
        tags.append("和单张")
    config = context.get("config", {})
    if context.get("openingWin") and (config.get("jinluo_mode") or config.get("tian_di_ren_he")):
        tags.append(context["openingWin"])
    if config.get("jinluo_mode"):
        game = SimpleNamespace(jinluo_weather=config["jinluo_weather"], current_round=1 + 4 * round_wind)
        score, names = jinluo.hepai_check(game, hand, combos, tags, tile, seat)
        legal = jinluo.allows_state_win(game, (score, names), hand, combos, seat)
    else:
        score, names = scorer.hepai_check(sorted(hand), combos, tags, tile)
        legal = bool(names) and score - flowers >= context.get("minimum", config.get("hepai_limit", 8))
    return dict(win=bool(names), legal=bool(legal), fan=score, names=names, waits=waits)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--reference-engine", type=Path, required=True,
                        help="Root containing the original server/game_calculation package")
    parser.add_argument("--classpath", required=True, help="Java release JAR (or main classes) plus Gson")
    parser.add_argument("--java", default="java", help="Java 21 JDK executable")
    parser.add_argument("--samples", type=int, default=15000, help="Number of seeded random hand attempts")
    args = parser.parse_args()
    sys.path.insert(0, str(args.reference_engine.resolve()))
    from server.game_calculation.gb_tingpai_check import Chinese_Tingpai_Check
    from server.game_calculation.guobiao_hepai_check import Chinese_Hepai_Check
    from server.game_calculation import guobiao_jinluo

    examples = ROOT / "src/test/resources/cn/salasasa/local/gb/original-scores.jsonl"
    contexts = [json.loads(line)["context"] for line in examples.read_text(encoding="utf8").splitlines()]
    contexts.extend(random_hands(args.samples, random.Random(20261202), guobiao_jinluo.WEATHERS))
    probe = ROOT / "src/test/java/cn/salasasa/local/gb/GuobiaoReferenceProbe.java"
    process = subprocess.run([args.java, "-Dstdout.encoding=UTF-8", "-cp", args.classpath, str(probe)],
                             input="".join(json.dumps(context) + "\n" for context in contexts),
                             capture_output=True, text=True, encoding="utf8")
    if process.returncode:
        raise RuntimeError(process.stderr)
    scorer, listener, coverage = Chinese_Hepai_Check(), Chinese_Tingpai_Check(), set()
    for context, line in zip(contexts, process.stdout.splitlines(), strict=True):
        actual = json.loads(line)
        expected = original(context, scorer, listener, guobiao_jinluo)
        if actual != expected:
            raise AssertionError(json.dumps(dict(context=context, expected=expected, actual=actual), ensure_ascii=False))
        coverage.update(name.split("*")[0] for name in actual["names"])
    print(f"{len(contexts)} hands matched, including wait sets; {len(coverage)} fan names covered.")


if __name__ == "__main__":
    main()
