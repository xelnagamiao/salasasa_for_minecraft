"""Compare private Fabric projections of one seeded local game, at matching action ticks."""

import hashlib
import json
import random


def verify_wait_rejoin(out, peers):
    events = [(out / f"wait-cut-{i}").read_text().split() for i in range(peers)]
    chosen = (out / "wait-chosen").read_text().split()
    assert len({tuple(row[:4]) for row in events}) == 1
    assert events[2][3:] == chosen[1:3]
    assert all(row[-1] == "null" for i,row in enumerate(events) if i != 2)
    assert (out / "wait-before-2").read_bytes() == (out / "wait-rejoined-2").read_bytes()
    assert all((out / f"wait-{phase}-2.png").is_file() for phase in ("before","rejoined","draw","after-cut"))
    auto = [(out / f"wait-auto-cut-{i}").read_text().split() for i in range(peers)]
    assert all(row == auto[0] for row in auto) and int(auto[0][1]) > int(events[2][1])
    for actor,owner in ((1,0),(2,-1),(3,2)):
        for i in range(peers):
            assert (out / f"draw-audit-{actor}-{i}").read_text() == ("private draw" if i==owner else "face absent")


def verify_vote_membership(out, peers):
    game = (out / "voter-left").read_text(encoding="utf8")
    for marker in ["voter-rejoined-paused"] + [
        f"{stage}-{i}" for stage in ("quorum-paused", "rejected", "resume-done") for i in range(peers)
    ]:
        assert (out / marker).read_text(encoding="utf8") == game, marker
    def record(marker):
        return json.loads((out / marker).read_text(encoding="utf8"))
    left, returned = (record(k) for k in ("server-ack-left","server-ack-return"))
    assert not left["online"] and returned["online"] and left["name"] == returned["name"]
    assert left["vote"]["phase"] == returned["vote"]["phase"] == "voting"
    assert left["vote"]["votes"] == returned["vote"]["votes"]
    refused = record("server-refused-left")
    ended = record("server-all-offline-ended")
    assert not refused["online"] and refused["vote"]["phase"] == "rejected"
    assert refused["vote"]["refuse"] == ended["vote"]["refuse"] == 1
    events = [json.loads(line) for line in (out / "server-ballots.jsonl").read_text(encoding="utf8").splitlines()]
    assert events[-1] == ended and ended["phase"] == "FINISHED"
    assert sum(event["phase"] == "FINISHED" for event in events) == 1


def verify_opening(out, peers, seed, bot_kind):
    traces = []
    for peer in range(peers):
        lines = (out / f"opening-{peer}.jsonl").read_text(encoding="utf8").splitlines()
        by_tick = {}
        for line in lines:
            row = json.loads(line)
            if row["event"] != "snapshot":
                by_tick[(row["tick"], row["event"])] = row
        traces.append(by_tick)
    common = sorted(set.intersection(*(set(t) for t in traces)))
    completed = [k for k in common if k[1] == "opening_complete"]
    assert len(completed) == 1, ("Missing opening completion in views", completed)
    close = completed[0]
    start = traces[0][close]
    assert [len(r["river"]) for r in start["seats"]] == [0]*4
    assert [len(r["flowers"]) for r in start["seats"]] == [1, 1, 0, 0], start
    assert [r["hand"] for r in start["seats"]] == [14, 13, 13, 13]
    assert not any(r["draw"] for r in start["seats"][1:])
    assert start["wall"] == 89
    assert any(r["manualFlowers"] for r in traces[1].values()), "Manual replacement toggle never used"
    assert not any(r["manualFlowers"] for r in traces[0].values())
    bot_seats = [i for i,r in enumerate(start["seats"]) if r["uid"] < 100]
    assert len(bot_seats) == 4-peers
    if bot_seats:
        assert start["seats"][bot_seats[0]]["uid"] == bot_kind
    rng = random.Random(int(hashlib.sha256((f"{seed:064x}1").encode()).hexdigest(),16))
    wall = [10*s+i for s,n in ((1,9),(2,9),(3,9),(4,7)) for i in range(1,n+1) for _ in range(4)]
    wall += list(range(51,59))
    rng.shuffle(wall)
    replacements = 0
    common_cuts = 0
    for k in common:
        rows = [t[k] for t in traces]
        first = rows[0]
        for row in rows[1:]:
            for field in ("wall","seats","physicalDraw"):
                assert row[field] == first[field], (k,field,first,row)
        if k[1] == "cut":
            common_cuts += 1
        if k[1] not in ("deal_tile","deal_gang_tile","deal_buhua_tile"):
            continue
        actor = first["actor"]
        for row in rows:
            assert ("face" in row) == (row["viewer"] == actor), (k,row)
        if k[1] != "deal_buhua_tile" or k > close:
            continue
        expected_tile = wall[-2] if replacements == 0 else wall[-1]
        assert first["physicalDraw"] == replacements, (k,first)
        assert all(r.get("face",expected_tile) == expected_tile for r in rows)
        replacements += 1
    assert replacements == 2 and common_cuts >= 4, (replacements, common_cuts)
    reported_south_draw = next((r for k in common for r in [traces[0][k]]
                                if k[1] == "deal_tile" and r["actor"] == 1 and r["wall"] == 83
                                and [len(s["river"]) for s in r["seats"]] == [2,1,1,1]
                                and [len(s["flowers"]) for s in r["seats"]] == [1,2,0,0]),None)
    report = dict(peers=peers, bot=bot_kind if bot_seats else None, botSeat=bot_seats,
                  seed=seed, compared=len(common), discards=common_cuts, replacements=replacements,
                  completion=start, southDrawAt83=reported_south_draw)
    (out/"opening-comparison.json").write_text(json.dumps(report,indent=2),encoding="utf8")
