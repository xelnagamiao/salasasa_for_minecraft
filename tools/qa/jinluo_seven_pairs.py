"""Cross-check Jinluo seven-pairs qualification through the actual public scorer on both implementations."""
import argparse
import ast
from collections import Counter
from functools import lru_cache
import hashlib
import itertools
import json
from pathlib import Path
import subprocess
import sys
from zipfile import ZipFile, ZIP_DEFLATED

from guobiao_reference import ROOT, original


def pair_shapes(reference):
    path = reference / "server/game_calculation/test_guobiao_jinluo.py"
    tree = ast.parse(path.read_text("utf8"))
    cases = next(ast.literal_eval(n.value) for n in tree.body if isinstance(n, ast.Assign)
                 and any(isinstance(t, ast.Name) and t.id == "WEATHER_CASES" for t in n.targets))
    special = next(n for n in tree.body if isinstance(n, ast.FunctionDef) and n.name == "test_special_seven_pairs")
    examples = ast.literal_eval(special.decorator_list[0].args[1])
    shapes = {tuple(sorted(pairs)) for _, yes, no in cases for pairs in (yes, no)}
    shapes.update(tuple(sorted(pairs)) for pairs in examples)
    assert len(cases) == 8 and len(examples) >= 7
    for shape in shapes:
        assert len(shape) == 7 and max(Counter(shape).values()) <= 2
    return sorted(shapes), hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--reference-engine", type=Path, required=True)
    p.add_argument("--classpath", required=True)
    p.add_argument("--jar", type=Path, required=True)
    p.add_argument("--java", required=True)
    p.add_argument("--output", type=Path, required=True)
    p.add_argument("--release", required=True)
    p.add_argument("--agent", type=Path)
    args = p.parse_args()
    ref = args.reference_engine.resolve()
    sys.path.insert(0, str(ref))
    from server.game_calculation import guobiao_jinluo as jinluo
    from server.game_calculation.gb_tingpai_check import Chinese_Tingpai_Check
    from server.game_calculation.guobiao_hepai_check import Chinese_Hepai_Check
    shapes, fixture_sha = pair_shapes(ref)
    listener = Chinese_Tingpai_Check()
    scorer = Chinese_Hepai_Check()

    class Waits:
        @staticmethod
        @lru_cache(maxsize=None)
        def cached(hand, melds):
            return tuple(listener.tingpai_check(list(hand), list(melds)))

        def tingpai_check(self, hand, melds):
            return self.cached(tuple(hand), tuple(melds))

    waits = Waits()
    results = []
    total = 0
    args.output.mkdir(parents=True, exist_ok=True)
    archive = args.output / (args.release + "-jinluo-weather-rows.zip")
    with ZipFile(archive, "w", ZIP_DEFLATED) as z:
        for weather in ["off", *sorted(jinluo.WEATHERS)]:
            contexts = []
            for shape, seat, wind, drawn, flowers in itertools.product(shapes, range(4), range(4), (False, True), (0, 2, 8)):
                hand = sorted(shape * 2)
                tile = hand.pop()
                contexts.append(dict(hand=hand, winning=tile, melds=[], self=drawn, seatWind=seat,
                                     roundWind=wind, flowers=flowers, minimum=8, config={
                                         "jinluo_mode": weather != "off",
                                         "jinluo_weather": "dragon_pairs" if weather == "off" else weather}))
            extra = []
            if args.agent:
                dest = args.agent.parent / (args.release + "-seven-pairs-" + weather + ".exec")
                extra = [f"-javaagent:{args.agent}=destfile={dest},includes=cn.salasasa.*,append=false"]
            probe = ROOT / "src/test/java/cn/salasasa/local/gb/GuobiaoReferenceProbe.java"
            proc = subprocess.run([args.java, "-Xmx256m", "-XX:ActiveProcessorCount=2", "-Dstdout.encoding=UTF-8",
                                   *extra, "-cp", args.classpath, str(probe)],
                                  input="".join(json.dumps(c) + "\n" for c in contexts),
                                  capture_output=True, text=True, encoding="utf8", check=True)
            detail = []
            legal = 0
            for c, line in zip(contexts, proc.stdout.splitlines(), strict=True):
                observed = json.loads(line)
                expected = original(c, scorer, waits, jinluo)
                assert observed == expected, dict(context=c, actual=observed, platform=expected)
                legal += expected["legal"]
                detail.append(json.dumps(dict(context=c, verified=observed), ensure_ascii=False, separators=(",", ":")))
            assert 0 < legal <= len(contexts)
            if weather != "off":
                assert legal < len(contexts)
            z.writestr(weather + ".jsonl", "\n".join(detail) + "\n")
            results.append(dict(weather=weather, hands=len(contexts), legal=legal, ineligible=len(contexts)-legal))
            total += len(contexts)
            print(weather, len(contexts), legal, flush=True)
    report = dict(release_jar_sha256=hashlib.sha256(args.jar.read_bytes()).hexdigest(), cases=total,
                  physical_shapes=len(shapes), shapes=shapes, source_weather_fixture_sha256=fixture_sha,
                  levels=dict(seats=4, round_winds=4, wins=["ron","self draw"], flowers=[0,2,8]),
                  asserted=["can form winning hand","win eligibility","fan total","ordered fan list","wait faces"],
                  groups=results, evidence=archive.name)
    (args.output / (args.release + "-jinluo-weather.json")).write_text(json.dumps(report, indent=2)+"\n","utf8")


if __name__ == "__main__":
    main()

