"""Compare complete native table renderings captured by bot_roster_clients.py --full-match."""
import argparse
import hashlib
import json
from pathlib import Path


CASES = ("solo-mixed-host-dealer", "adjacent-guest-dealer")


def mod_hash(case, fixture=False):
    jars = [p for p in (case / "client-0" / "mods").glob("salasasa-for-minecraft-*.jar")
            if p.name.endswith("-client-test.jar") == fixture]
    if len(jars) != 1:
        raise RuntimeError(f"Expected one production mod in {case}")
    with jars[0].open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def collect(folder, key):
    case = folder / key
    config = json.loads((case / "case.json").read_text("utf8"))
    if not config["whole_match"] or config["speed"] != "instant":
        raise ValueError(f"Expected an instant-speed full match in {case}")
    rows = []
    for peer in range(len(config["humans"])):
        report = json.loads((case / f"verified-{peer}.json").read_text("utf8"))
        if len(report["rounds"]) != 4 or not report["returned_to_physical_seat"]:
            raise ValueError(f"Incomplete match in {case}")
        for hand in report["rounds"]:
            samples = hand.get("samples_after_all_four_rivers", 0)
            rows.append({"peer": peer, "round": hand["round"], "samples": samples,
                         "dealer_visible_in_first_sample": hand.get("dealer_first_visible"),
                         "peak_table_tiles": hand.get("peak_missing_river_tiles", 0),
                         "peak_one_seat_tiles": hand.get("peak_missing_at_one_seat", 0),
                         "oldest_missing_ms": hand.get("oldest_missing_river_ms", 0)})
    if not any(row["samples"] for row in rows):
        raise ValueError(f"No post-opening render samples in {case}")
    return config, {"production_sha256": mod_hash(case), "test_sha256": mod_hash(case, True),
                    "source": str(case.resolve()),
                    "samples": sum(row["samples"] for row in rows),
                    **{k: max(row[k] for row in rows)
                       for k in ("peak_table_tiles", "peak_one_seat_tiles", "oldest_missing_ms")},
                    "hands": rows}


def comparison(before, after):
    result = {}
    for key in CASES:
        old_case, old = collect(before, key)
        new_case, new = collect(after, key)
        if old_case != new_case or old["test_sha256"] != new["test_sha256"]:
            raise ValueError(f"Fixture, roster, seed or speed changed for {key}")
        result[key] = {"setup": old_case, "before": old, "after": new}
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("before", type=Path)
    parser.add_argument("after", type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    report = {"measurement": ("On the same client tick and hand, compare latest accepted river "
              "tiles to the drawn scene by seat, river index and face. Measurements start only "
              "once every seat has an on-screen discard. Ages are monotonic observed lower bounds."),
              "cases": comparison(args.before, args.after)}
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf8")
