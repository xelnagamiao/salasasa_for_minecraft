"""Enumerate vote, disconnect and timeout outcomes on a frozen production JAR."""
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import argparse
import csv
import hashlib
import json
import os
import subprocess

PRESETS = ("beginner", "intermediate", "advanced", "majsoul", "tenhou", "sichuan", "sichuan_exchange")
VOTES = ("pause", "resume", "end")
SPEEDS = ("instant", "fast", "medium", "slow")


def count_orders(others):
    return 1 if not others else 1 + others * (2 * count_orders(others - 1) + 1)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--jar", type=Path, required=True)
    p.add_argument("--java-bin", type=Path, required=True)
    p.add_argument("--gson", type=Path, required=True)
    p.add_argument("--output", type=Path, required=True)
    p.add_argument("--publish", type=Path, required=True)
    p.add_argument("--tag", required=True)
    p.add_argument("--agent", type=Path)
    p.add_argument("--pilot", action="store_true")
    args = p.parse_args()
    out = args.output
    classes = out / "classes"
    classes.mkdir(parents=True, exist_ok=True)
    tool = Path(__file__).resolve().parent
    cp = os.pathsep.join(map(str, (classes, args.jar, args.gson)))
    subprocess.run([args.java_bin/"javac", "-encoding", "UTF-8", "-cp", cp, "-d", classes,
                    tool/"MixedVoteOrders.java", tool/"MixedSeatMatrix.java"], check=True)
    limit = 1 if args.pilot else 256
    expected = {}
    for roster in range(limit):
        humans = [seat for seat in range(4) if (roster >> (seat * 2) & 3) == 0]
        for owner in humans:
            for speed in SPEEDS:
                for vote in VOTES:
                    expected[roster, owner, speed, vote] = count_orders(len(humans) - 1)

    def run(preset):
        name = preset + ("-pilot.csv" if args.pilot else ".csv")
        evidence = out/name
        flags = []
        if args.agent and not args.pilot:
            destination = args.agent.parent / f"{args.tag}-vote-orders-{preset}.exec"
            flags = [f"-javaagent:{args.agent}=destfile={destination},includes=cn.salasasa.*,append=false"]
        subprocess.run([args.java_bin/"java", "-Xmx320m", "-XX:ActiveProcessorCount=2",
                        *flags, "-cp", cp, "cn.salasasa.local.MixedVoteOrders", preset, evidence, str(limit)], check=True)
        counts = Counter()
        outcomes = Counter()
        seen = set()
        with evidence.open(newline="") as stream:
            for row in csv.DictReader(stream):
                assert row["preset"] == preset
                group = int(row["roster"]), int(row["initiator"]), row["speed"], row["ballot"]
                key = (*group, row["ordered_responses"])
                assert key not in seen
                seen.add(key)
                outcomes[row["outcome"]] += 1
                counts[group] += 1
        assert counts == expected
        assert outcomes.keys() == {"refused", "unanimous", "timed_out"}
        print(preset, len(seen), dict(outcomes), flush=True)
        return preset, outcomes

    presets = ["beginner"] if args.pilot else PRESETS
    with ThreadPoolExecutor(max_workers=2) as pool:
        by_preset = dict(pool.map(run, presets))
    if args.pilot:
        return
    report = dict(release_jar_sha256=hashlib.sha256(args.jar.read_bytes()).hexdigest(),
                  ordered_rosters=175, human_initiators=256, ballot_types=VOTES, speeds=SPEEDS,
                  by_preset=by_preset, cases=sum(sum(c.values()) for c in by_preset.values()),
                  input_legend={"A":"explicit agree", "D":"disconnect", "R":"refuse"},
                  evidence="Public SalasasaProtocol.vote and connection messages on the production LocalMatch. Accepted human votes survive disconnect/reconnect. A temporarily offline pending vote reverts when the player returns while voting. Unanswered votes use the production timer on a virtual clock. Bots do not count towards the human quorum.")
    args.publish.mkdir(parents=True,exist_ok=True)
    (args.publish/(args.tag+"-vote-orders.json")).write_text(json.dumps(report,indent=2),"utf8")
    with ZipFile(args.publish/(args.tag+"-vote-order-rows.zip"),"w",ZIP_DEFLATED) as archive:
        for preset in presets:
            archive.write(out/(preset+".csv"),preset+".csv")


if __name__ == "__main__":
    main()
