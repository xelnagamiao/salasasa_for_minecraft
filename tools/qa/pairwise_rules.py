"""Play all pairs of exposed rule setting values with every human count and bot speed."""
import argparse
import csv
import hashlib
import itertools
import json
import os
from pathlib import Path
import subprocess
from concurrent.futures import ThreadPoolExecutor
from zipfile import ZipFile, ZIP_DEFLATED

PRESETS = ("beginner", "intermediate", "advanced", "majsoul", "tenhou", "sichuan", "sichuan_exchange")
SPEEDS = ("instant", "fast", "medium", "slow")
ROSTERS = {
    n: [r for r in range(256) if sum(((r >> (2 * seat)) & 3) == 0 for seat in range(4)) == n]
    for n in range(1, 5)
}


def covering_array(sizes):
    rows = [list(pair) for pair in itertools.product(range(sizes[0]), range(sizes[1]))]
    for col in range(2, len(sizes)):
        missing = {(i, v, w) for i in range(col) for v in range(sizes[i]) for w in range(sizes[col])}
        for row in rows:
            def score(w):
                return sum((i, v, w) in missing for i, v in enumerate(row))
            w = max(range(sizes[col]), key=score)
            missing.difference_update((i, v, w) for i, v in enumerate(row))
            row.append(w)
        while missing:
            pos, value, w = min(missing)
            row = []
            for i in range(col):
                v = value if i == pos else max(range(sizes[i]), key=lambda v: ((i, v, w) in missing, -v))
                missing.discard((i, v, w))
                row.append(v)
            rows.append([*row, w])
    return rows


def verify_pairs(rows, sizes):
    total = 0
    for i, j in itertools.combinations(range(len(sizes)), 2):
        actual = {(r[i], r[j]) for r in rows}
        expected = set(itertools.product(range(sizes[i]), range(sizes[j])))
        assert actual == expected, (i, j, expected - actual)
        total += len(actual)
    return total


def encode(x):
    return json.dumps(x, ensure_ascii=False, separators=(",", ":"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, required=True)
    parser.add_argument("--gson", type=Path, required=True)
    parser.add_argument("--java-bin", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--publish", type=Path, required=True)
    parser.add_argument("--tag", default="release")
    parser.add_argument("--workers", type=int, default=2)
    parser.add_argument("--agent", type=Path)
    args = parser.parse_args()
    work = args.output.resolve()
    classes = work / "classes"
    classes.mkdir(parents=True, exist_ok=True)
    exe = ".exe" if os.name == "nt" else ""
    java = args.java_bin / ("java" + exe)
    cp = os.pathsep.join(str(p.resolve()) for p in (classes, args.jar, args.gson))
    sources = [Path(__file__).parent / (name + ".java")
               for name in ("MixedSeatMatrix", "MixedRuleOptions", "MixedPairwiseRules")]
    subprocess.run([args.java_bin / ("javac" + exe), "-encoding", "UTF-8", "-cp", cp, "-d", classes, *sources], check=True)
    entry = "cn.salasasa.local.MixedPairwiseRules"

    def play(preset):
        run = work / preset
        run.mkdir(exist_ok=True)
        domain = json.loads(subprocess.check_output([java, "-cp", cp, entry, "--domains", preset]))
        keys = sorted(domain, key=lambda k: (-len(domain[k]), k))
        sizes = [len(domain[k]) for k in keys]
        rows = covering_array(sizes)
        pairs = verify_pairs(rows, sizes)
        # Four speeds per row give 108 different single-person rosters in at most 27 rows.
        needed = (len(ROSTERS[1]) + len(SPEEDS) - 1) // len(SPEEDS)
        while len(rows) < needed:
            rows.append([len(rows) % s for s in sizes])
        (run / "factors.json").write_text(encode(dict(keys=keys, domains=domain, rows=rows)), "utf8")
        ordered = {}
        with (run / "tables.jsonl").open("w", encoding="utf8") as out:
            for i, row in enumerate(rows):
                options = {}
                for key, v in zip(keys, row):
                    for field, val in domain[key][v].items():
                        if field == "detailed_config":
                            options.setdefault(field, {}).update(val)
                        else:
                            assert field not in options
                            options[field] = val
                for n in range(1, 5):
                    for s, speed in enumerate(SPEEDS):
                        ix = i * 4 + s
                        roster = ROSTERS[n][ix % len(ROSTERS[n])]
                        seed = 202612030000 + PRESETS.index(preset) * 100000 + ix * 4 + n
                        rec = dict(row=i, humans=n, speed=speed, roster=roster, seed=seed, options=options)
                        out.write(encode(rec) + "\n")
                        ordered[i, n, speed] = (roster, seed)
        opts = []
        if args.agent:
            dest = args.agent.parent / f"{args.tag}-paired-settings-{preset}.exec"
            opts.append(f"-javaagent:{args.agent}=destfile={dest},includes=cn.salasasa.*,append=false")
        cmd = [java, "-Xmx280m", "-XX:ActiveProcessorCount=2", *opts, "-cp", cp, entry, preset,
               run / "tables.jsonl", run / "outcomes.csv"]
        print(preset, len(rows), "configurations,", pairs, "value pairs", flush=True)
        with (run / "engine.log").open("w", encoding="utf8") as log:
            subprocess.run(cmd, stdout=log, stderr=log, check=True)
        measured = []
        discards = 0
        with (run / "outcomes.csv").open(newline="") as src:
            for item in csv.DictReader(src):
                row, n = int(item["row"]), int(item["humans"])
                key = (row, n, item["speed"])
                assert ordered.pop(key) == (int(item["roster"]), int(item["seed"]))
                assert item["finish"] in ("settled", "unlimited_vote") and int(item["discards"]) > 0
                measured.append((row, n, item["speed"], int(item["roster"])))
                discards += int(item["discards"])
        assert not ordered
        for n, speed in itertools.product(range(1, 5), SPEEDS):
            assert verify_pairs([rows[r] for r, h, s, _ in measured if h == n and speed == s], sizes) == pairs
        assert len({r for _, _, _, r in measured}) == 175
        return dict(preset=preset, factors=len(keys), configurations=len(rows), pairs=pairs,
                    seats_and_speeds=16, complete_matches=len(measured), discards=discards, unique_rosters=175)

    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        batches = list(pool.map(play, PRESETS))
    args.publish.mkdir(parents=True, exist_ok=True)
    archive = args.publish / (args.tag + "-paired-settings-rows.zip")
    with ZipFile(archive, "w", ZIP_DEFLATED) as dest:
        for preset in PRESETS:
            for name in ("factors.json", "tables.jsonl", "outcomes.csv"):
                dest.write(work / preset / name, preset + "/" + name)
    report = dict(production_jar_sha256=hashlib.sha256(args.jar.read_bytes()).hexdigest(), batches=batches,
                  matches=sum(b["complete_matches"] for b in batches), discards=sum(b["discards"] for b in batches),
                  distinct_value_pairs_across_presets=sum(b["pairs"] for b in batches), archive=archive.name,
                  scope="All cross-factor value pairs in each catalog are played in all 16 human-count/bot-speed combinations. The roster cycles through all 175 seated arrangements per preset. The host and bot scheduling logic are the release JAR, waits are virtual, human decisions use private protocol packets. Enumerated values are exhaustive. Free integers use selected examples and edges. Performance and rare scoring outcomes are separately measured.")
    (args.publish / (args.tag + "-paired-settings.json")).write_text(json.dumps(report, indent=2) + "\n", "utf8")
    print(report["matches"], "matches", report["discards"], "discards", flush=True)


if __name__ == "__main__":
    main()

