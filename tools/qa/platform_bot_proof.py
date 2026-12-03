"""Verify four-seat platform discards against the private QA server's actual inbound commands."""

import argparse
import ast
import json
from pathlib import Path


def verify(report, server_log):
    game_id = report["game"]
    seen = {}
    with server_log.open("rb") as stream:
        for line in stream:
            if game_id.encode() not in line or b"cutIndex" not in line:
                continue
            try:
                request = ast.literal_eval(line[line.index(b"{"):].decode("ascii").strip())
            except (ValueError, UnicodeError, SyntaxError):
                continue
            if request.get("gamestate_id") == game_id and request.get("type", "").endswith("/cut_tile"):
                seen[(request["action_tick"], request["TileId"])] = request
    seats = report["seat_ids"]
    commits = report["server_discards"]
    assert set(seats) == set(commits) == {"0", "1", "2", "3"}
    assert len(set(seats.values())) == 4
    verified = {}
    for seat, uid in seats.items():
        commit = commits[seat]
        assert commit["action_player"] == int(seat) and "cut" in commit["action_list"] and commit["cut_tile"] > 0
        if uid > 10:
            key = commit["action_tick"] - 1, commit["cut_tile"]
            if key not in seen:
                raise AssertionError(f"{report['case']}: no signed-in player command for seat {seat}, tick/tile {key}")
            verified[seat] = seen[key]
    assert str(report["mc_seat"]) in verified
    report["matched_client_requests"] = verified
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server_log", type=Path)
    parser.add_argument("reports", type=Path, nargs="+")
    args = parser.parse_args()
    for path in args.reports:
        report = verify(json.loads(path.read_text(encoding="utf-8")), args.server_log)
        path.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
        print(f"{report['case']}: four accepted discards, {len(report['matched_client_requests'])} human requests matched")
