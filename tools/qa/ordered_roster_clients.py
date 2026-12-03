"""Exercise ordered seats using independent Fabric TCP clients, keeping the same connections between tables."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import socket
import subprocess
import tempfile
import time
import uuid

from minecraft_launcher_lib.command import get_minecraft_command
from bot_roster_clients import args_file
from four_clients import world
from native_runtime_cache import seed_vanilla_remap
from seat_capture import client_mods


KINDS = (-1, 0, 2, 3)
PRESETS = ("beginner","intermediate","advanced","majsoul","tenhou","sichuan","sichuan_exchange")


def read(path):
    return json.loads(path.read_text(encoding="utf8"))


def save(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf8")


def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def complete_png(path):
    try:
        with path.open("rb") as f:
            if f.seek(0, 2) < 12:
                return False
            f.seek(-12, 2)
            return f.read() == bytes.fromhex("0000000049454e44ae426082")
    except FileNotFoundError:
        return False


def arm_kinds(roster):
    return [KINDS[roster >> (seat * 2) & 3] for seat in range(4)]


def validate(folder, count, prod, fixture):
    group = folder.parent
    spec = read(folder / "case.json")
    results = [read(folder / f"verified-{i}.json") for i in range(count)]
    assert (folder / "closed").exists()
    assert len({data["game"] for data in results}) == 1
    seats = set()
    first = None
    for peer, data in enumerate(results):
        record = data["transport"]
        if "preset" in spec:
            preset=spec["preset"]
            family="sichuan" if preset.startswith("sichuan") else "riichi" if preset in ("majsoul","tenhou") else "guobiao"
            assert record["room_rule"]==family, (preset,record)
            if family=="sichuan":
                assert data.get("nativeVoidSuit") in (1,2,3), (preset,data)
            if preset=="sichuan_exchange":
                assert data.get("nativeExchangeConfirmed"), (preset,data)
        viewer = record["view"]
        assert viewer == 3 - spec["humans"][peer] and spec["ordered_kinds"][viewer] == -1
        assert viewer not in seats and record["privateHandMask"] == 1 << viewer
        seats.add(viewer)
        assert data["native_hand_clicks"] >= 1 and record["nativeClickCommitTick"] == record["nativeClickRequestTick"] + 1
        assert data["rounds"][0]["dealer_first_visible"] and data["rounds"][0]["viewer"] == viewer
        cuts = record["firstCuts"]
        assert set(cuts) == {"0", "1", "2", "3"} and all(v["tile"] > 0 for v in cuts.values())
        assert min(cuts, key=lambda seat: cuts[seat]["tick"]) == "0"
        if first is not None:
            assert first == cuts
        first = cuts
    assert len(seats) == count
    roster = spec["roster"]
    output = dict(roster=roster, kinds=spec["ordered_kinds"], physicalChairs=spec["bot_kinds"], seed=spec["seed"],
                  humans=count, preset=spec.get("preset","beginner"),speed="instant" if count < 4 else None, game=results[0]["game"],
                  productionSHA256=prod, fixtureSHA256=fixture, firstCuts=first,
                  clients=[r["transport"] for r in results], batch=group.name, rawFolder=folder.name,
                  nativeFrames=[digest(folder / f"confirmed-first-circuit-{i}.png") for i in range(count)])
    if "preset" in spec:
        output["openingControls"]=[{k:r[k] for k in ("nativeVoidSuit","nativeExchangeConfirmed") if k in r} for r in results]
    return output


def run(a):
    root = a.output.resolve()
    root.mkdir(parents=True, exist_ok=True)
    receipts = root / "receipts"
    receipts.mkdir(exist_ok=True)
    mc = a.minecraft.resolve(strict=True)
    profile = "fabric-loader-0.19.5-1.21.11"
    jars = client_mods(a.artifacts, mc, profile, a.gradle_home)
    product, test = (next(j for j in jars if j.name.startswith("salasasa-") and
                          j.name.endswith("-client-test.jar") == match) for match in (False, True))
    prod, fixture = digest(product), digest(test)
    if a.expected_sha and prod != a.expected_sha:
        raise ValueError("Unexpected production JAR")
    requested = a.roster or [n for n in range(256) if arm_kinds(n).count(-1) == a.humans]
    assert all(arm_kinds(n).count(-1) == a.humans and 0 <= n <= 255 for n in requested)
    planned = []
    for preset in dict.fromkeys(a.presets or ["beginner"]):
        for n in dict.fromkeys(requested):
            key = f"{preset}-{n:03}" if a.presets else f"{n:03}"
            f = receipts / (key+".json")
            if f.exists():
                previous=read(f)
                assert previous["productionSHA256"]==prod and previous["preset"]==preset
            else:
                planned.append((n,preset,key))
    if a.limit:
        planned = planned[:a.limit]
    if not planned:
        return
    batch = Path(tempfile.mkdtemp(dir=root, prefix=f"h{a.humans}-"))
    jobs = []
    for roster,preset,key in planned:
        kinds = arm_kinds(roster)
        name = f"roster-{key}"
        directory = batch / name
        directory.mkdir()
        physical = list(reversed(kinds))
        # Seed 2 draws wall rotation zero. The production physical-to-game mapping is 3 - chair.
        save(directory / "case.json", dict(roster=roster, ordered_kinds=kinds, bot_kinds=physical,
                 **({"preset":preset} if a.presets else {}),
                 **({"opening_film":True} if a.opening_film else {}),
                 humans=[i for i,t in enumerate(physical) if t==-1], dealer_chair=3, rotation=0,
                 seed=f"{2:064x}", speed="instant", rounds=1, whole_match=False))
        jobs.append(name)
    save(batch / "batch.json", jobs)
    with socket.socket() as port:
        port.bind(("127.0.0.1",0))
        listen_port = port.getsockname()[1]
    children = []
    flags = getattr(subprocess,"CREATE_NO_WINDOW",0)

    def launch(peer):
        host = peer < 0
        d = batch / ("host" if host else f"client-{peer}")
        (d / "mods").mkdir(parents=True)
        seed_vanilla_remap(d, profile)
        for jar in jars:
            shutil.copy2(jar, d / "mods")
        (d / "options.txt").write_text(
            "lang:zh_cn\nonboardAccessibility:false\nskipMultiplayerWarning:true\npauseOnLostFocus:false\n"
            "guiScale:2\nrenderDistance:3\nsimulationDistance:5\nmaxFps:32\nenableVsync:false\n", encoding="utf8")
        name = "RotorHost" if host else f"SallasQA{peer}"
        jvm = ["-Xms128M","-Xmx850M","-XX:ActiveProcessorCount=2",f"-Dsalasasa.qa.orderedRosters={batch}",
               f"-Dsalasasa.qa.batchPeerCount={a.humans}",f"-Dsalasasa.qa.rosterPeer={peer}",f"-Dsalasasa.qa.port={listen_port}"]
        if host:
            world(d / "saves" / "QA", mc)
        argv = get_minecraft_command(profile, mc, dict(username=name,uuid=uuid.uuid3(uuid.NAMESPACE_DNS,name).hex,token="0",
                     gameDirectory=str(d),executablePath=str(a.java),nativesDirectory=str(d/"natives"),jvmArguments=jvm))
        play = ["--quickPlaySingleplayer","QA"] if host else ["--quickPlayMultiplayer",f"127.0.0.1:{listen_port}"]
        args_file(d / "native.args", argv[1:]+play)
        with (d/"launch.log").open("wb") as log:
            children.append(subprocess.Popen([str(a.java),"@native.args"],cwd=d,stdout=log,stderr=log,creationflags=flags))
        assert digest(d / "mods" / product.name) == prod and digest(d / "mods" / test.name) == fixture

    def wait(path, seconds=420, ready=Path.is_file):
        until=time.monotonic()+seconds
        while not ready(path):
            failure=next(batch.glob("failed-*"),None)
            if failure is not None:
                raise AssertionError(failure.read_text(encoding="utf8"))
            if any(proc.poll() is not None for proc in children) or time.monotonic()>=until:
                raise RuntimeError(f"Native transport failed waiting for {path}")
            time.sleep(.3)
    try:
        launch(-1)
        wait(batch / "listening")
        for peer in range(a.humans):
            launch(peer)
        for (n,preset,key), name in zip(planned, jobs):
            directory=batch/name
            wait(directory/"closed")
            for peer in range(a.humans):
                wait(directory / f"confirmed-first-circuit-{peer}.png", ready=complete_png)
            info=validate(directory,a.humans,prod,fixture)
            save(receipts/(key+".json"),info)
            print("PASS",preset,n,"native seats",a.humans,info["game"],flush=True)
        wait(batch / "batch-complete")
    finally:
        (batch/"stop").touch()
        for proc in reversed(children):
            try: proc.wait(timeout=20)
            except subprocess.TimeoutExpired:
                proc.terminate()
                proc.wait(timeout=15)
    if list(batch.glob("*/crash-reports/crash-*.txt")):
        raise RuntimeError("Native crash report in "+str(batch))
    print("Completed",len(jobs),"tables in",batch,flush=True)


if __name__ == "__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    for option in ("minecraft","java","artifacts","gradle-home","output"):
        cli.add_argument("--"+option,type=Path,required=True)
    cli.add_argument("--humans",type=int,choices=range(1,5),required=True)
    cli.add_argument("--roster",action="append",type=int)
    cli.add_argument("--presets",nargs="+",choices=PRESETS)
    cli.add_argument("--opening-film",action="store_true")
    cli.add_argument("--limit",type=int)
    cli.add_argument("--expected-sha")
    run(cli.parse_args())

