"""Check ordered seat, rule and speed coverage, and publish the exact result rows."""
import argparse
import csv
import json
import zipfile
from collections import Counter
from pathlib import Path


PRESETS = ("beginner", "intermediate", "advanced", "majsoul", "tenhou", "sichuan", "sichuan_exchange")
SPEEDS = ("instant", "fast", "medium", "slow")
CATALOG = Path(__file__).resolve().parents[2] / "src/main/resources/data/salasasa/platform/riichi.json"


def expected_options(preset):
    switches = set("tourist_limit allow_spectator count_tips pointer_tips show_moqie_hint tips claim_protection".split())
    values = {"winds": (1, 2, 4), "stepTime": (0, 1, 100), "bank": (0, 1, 1000)}
    if preset.startswith("sichuan"):
        switches.update(("blood_battle", "tactical_call"))
        values["minimum"] = (0, 8, 64)
    elif preset in ("majsoul", "tenhou"):
        switches.update(("red_dora", "allow_kuikae", "open_xiru", "open_tobi", "open_cuohe", "dora_tips"))
        values.update(minimum=(1, 8, 64), ron=("head_bump", "multi_ron", "three_ron_abort"),
                      points=(1000, 25000, 1000000))
        for row in json.loads(CATALOG.read_text(encoding="utf-8"))["options"]:
            values[row["key"]] = [str(v).lower() if isinstance(v, bool) else v for v in row["values"]]
    else:
        switches.update(("open_cuohe", "tactical_call", "use_flowers", "tian_di_ren_he", "jinluo_mode"))
        values.update(minimum=(1, 8, 64), cuohe_type=(0, 1),
                      weather=("dragon_pairs", "seat_round_winds", "terminal_pairs", "all_simples",
                               "missing_suit", "consecutive_pairs", "same_rank_pairs", "four_of_a_kind"))
    values.update({key: ("on", "off") for key in switches})
    return {f"{key}={v}" for key, options in values.items() for v in options}


def human_count(pattern):
    return sum(((pattern >> shift) & 3) == 0 for shift in (0, 2, 4, 6))


def read_csv(path):
    with path.open(encoding="utf-8", newline="") as f:
        return list(csv.DictReader(f))


def verify(folder, match_suffix, option_suffix, output, production_hash, opening_suffix="fullhand"):
    patterns = {pattern for pattern in range(256) if human_count(pattern)}
    expected = {(speed, pattern) for speed in SPEEDS for pattern in patterns}
    totals, per_preset, files = Counter(), {}, []
    for preset in PRESETS:
        detail = {}
        for kind, suffix in (("opening_hand", opening_suffix), ("complete_match", match_suffix)):
            path = folder / f"{preset}-{suffix}.csv"
            rows = read_csv(path)
            actual = {(r["speed"], int(r["seat_pattern"])) for r in rows}
            if actual != expected or len(rows) != len(expected) or any(r["preset"] != preset for r in rows):
                raise ValueError(f"Incomplete or duplicate cases in {path.name}: {len(rows)}")
            cuts = [int(r["discards"]) for r in rows]
            detail[kind] = dict(cases=len(rows), discards=sum(cuts), minimum=min(cuts), maximum=max(cuts))
            totals[kind] += len(rows)
            totals[kind + "_discards"] += sum(cuts)
            files.append(path)
        path = folder / f"{preset}-{option_suffix}.csv"
        rows = read_csv(path)
        options = {r["option"] for r in rows}
        required = expected_options(preset)
        if options != required:
            raise ValueError(f"{path.name}: missing {required - options}, unexpected {options - required}")
        if (len(rows) != 4*len(options) or
                {(r["option"], int(r["humans"])) for r in rows} != {(o,h) for o in options for h in (1,2,3,4)}):
            raise ValueError(f"Missing rule settings or seat counts in {path.name}")
        for row in rows:
            if (row["preset"] != preset or int(row["humans"]) != human_count(int(row["seat_pattern"]))
                    or row["finish"] not in ("settled","unlimited_vote")):
                raise ValueError(f"Invalid option run: {row}")
        detail["options"] = dict(cases=len(rows), option_values=len(options),
                                 discards=sum(int(r["discards"]) for r in rows),
                                 finish=dict(Counter(r["finish"] for r in rows)))
        totals["options"] += len(rows)
        totals["options_discards"] += detail["options"]["discards"]
        per_preset[preset] = detail
        files.append(path)
    output.mkdir(parents=True, exist_ok=True)
    (output / "matrix.json").write_text(json.dumps(dict(
        match_and_option_jar=production_hash, opening_hand_dataset=opening_suffix, presets=per_preset, totals=totals,
        speed_levels=SPEEDS, patterns_by_human_count=dict(sorted(Counter(map(human_count, patterns)).items())),
        seat_encoding=["human","bot:0","bot:2","bot:3"],
        first_seat_bits="0–1", scope="Java rules host, virtual waiting time, human actions through the client protocol"),
        ensure_ascii=False, indent=2), encoding="utf-8")
    with zipfile.ZipFile(output / "matrix-rows.zip","w",zipfile.ZIP_DEFLATED) as archive:
        for source in files:
            archive.write(source,source.name)
    print(json.dumps(totals))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder",type=Path)
    parser.add_argument("match_suffix")
    parser.add_argument("option_suffix")
    parser.add_argument("output",type=Path)
    parser.add_argument("production_hash")
    parser.add_argument("--opening-suffix", default="fullhand")
    args=parser.parse_args()
    verify(args.folder,args.match_suffix,args.option_suffix,args.output,args.production_hash,args.opening_suffix)
