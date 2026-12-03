"""Exercise native 1+3 and 2+2 rooms with independent clients and a loopback Fabric host."""
import argparse
from itertools import combinations_with_replacement
import json
import os
from pathlib import Path
import random
import shutil
import socket
import subprocess
import time
import uuid

from minecraft_launcher_lib.command import get_minecraft_command
from four_clients import world
from native_runtime_cache import seed_vanilla_remap
from seat_capture import client_mods


# Chairs are indexed south, west, north, east. A negative bot kind denotes a physical human.
CASES = {
    "solo-mixed-host-dealer": ([0], [-1, 0, 2, 3], 0, "instant", 2),
    "solo-basic-dealer": ([1], [0, -1, 0, 0], 3, "fast", 1),
    "solo-efficiency-dealer": ([2], [2, 2, -1, 2], 1, "medium", 1),
    "solo-performance-dealer": ([3], [3, 3, 3, -1], 2, "slow", 1),
    "solo-two-basic-one-efficiency": ([0], [-1, 0, 2, 0], 1, "fast", 1),
    "solo-two-efficiency-one-performance": ([2], [2, 3, -1, 2], 1, "medium", 1),
    "solo-two-performance-one-basic": ([1], [3, -1, 0, 3], 3, "instant", 1),
    "solo-two-basic-one-performance": ([3], [0, 3, 0, -1], 1, "fast", 1),
    "solo-two-efficiency-one-basic": ([2], [2, 0, -1, 2], 0, "medium", 1),
    "solo-two-performance-one-efficiency": ([0], [-1, 3, 2, 3], 2, "slow", 1),
    "adjacent-host-dealer": ([1, 2], [2, -1, -1, 2], 1, "medium", 1),
    "adjacent-guest-dealer": ([3, 0], [-1, 0, 3, -1], 0, "instant", 1),
    "opposite-basic-dealer": ([0, 2], [-1, 0, -1, 3], 1, "fast", 1),
    "opposite-performance-dealer": ([1, 3], [3, -1, 3, -1], 2, "slow", 1),
    "adjacent-basic-pair": ([0, 1], [-1, -1, 0, 0], 3, "fast", 1),
    "opposite-basic-efficiency": ([3, 1], [2, -1, 0, -1], 0, "medium", 1),
    "adjacent-efficiency-performance": ([3, 2], [3, 2, -1, -1], 1, "instant", 1),
    "adjacent-performance-pair": ([0, 3], [-1, 3, 3, -1], 2, "fast", 1),
    "adjacent-basic-efficiency": ([1, 0], [-1, -1, 0, 2], 3, "medium", 1),
    "opposite-basic-pair": ([0, 2], [-1, 0, -1, 0], 2, "instant", 1),
    "opposite-efficiency-pair": ([2, 0], [-1, 2, -1, 2], 0, "slow", 1),
    "opposite-efficiency-performance": ([1, 3], [2, -1, 3, -1], 0, "fast", 1),
}


def verify_cases():
    bot_types = (0, 2, 3)
    by_shape = {"one": set(), "adjacent": set(), "opposite": set()}
    for chairs, bots, dealer, speed, rounds in CASES.values():
        assert len(chairs) in (1, 2) and len(set(chairs)) == len(chairs)
        assert sorted(chairs) == [i for i, bot in enumerate(bots) if bot < 0]
        assert len(bots) == 4 and dealer in range(4) and speed in ("instant", "fast", "medium", "slow") and rounds >= 1
        shape = "one" if len(chairs) == 1 else "opposite" if abs(chairs[0] - chairs[1]) == 2 else "adjacent"
        by_shape[shape].add(tuple(sorted(kind for kind in bots if kind >= 0)))
    assert by_shape["one"] == set(combinations_with_replacement(bot_types, 3))
    assert by_shape["adjacent"] == by_shape["opposite"] == set(combinations_with_replacement(bot_types, 2))


def wait_for(check, processes, folder, seconds=300):
    deadline = time.monotonic() + seconds
    while not check():
        for fail in folder.glob("failure-*"):
            raise RuntimeError(fail.read_text(encoding="utf8"))
        if any(p.poll() is not None for p in processes):
            raise RuntimeError(f"Process terminated before next step: see {folder}")
        if time.monotonic() >= deadline:
            raise TimeoutError(f"QA timed out; see {folder}")
        time.sleep(.4)


def has_text(path, fragment):
    return path.exists() and fragment in path.read_text(encoding="utf8", errors="replace")


def args_file(path, args):
    path.write_text("\n".join('"' + str(a).replace("\\", "/").replace('"', '\\"') + '"' for a in args), encoding="utf8")


def run(a, name):
    folder = a.output.resolve() / name
    folder.mkdir(parents=True, exist_ok=False)
    humans, bots, dealer_chair, speed, rounds = CASES[name]
    if a.full_match:
        rounds = 4
    rotation = 3 - dealer_chair
    seed = next(i for i in range(1, 1000) if random.Random(i).randrange(4) == rotation)
    scenario = dict(humans=humans, bot_kinds=bots, dealer_chair=dealer_chair, rotation=rotation,
                    seed=f"{seed:064x}", speed=speed, rounds=rounds, whole_match=a.full_match)
    if a.natural_action:
        assert name == "solo-mixed-host-dealer" and not a.full_match
        scenario.update(action=a.natural_action, preset="majsoul" if a.natural_action == "riichi" else "beginner",
                        seed=f"{1798 if a.natural_action == 'riichi' else 9:064x}")
    (folder/"case.json").write_text(json.dumps(scenario, indent=2), encoding="utf8")
    java, mc = a.java.resolve(strict=True), a.minecraft.resolve(strict=True)
    profile = "fabric-loader-0.19.5-1.21.11"
    modules = client_mods(a.artifacts, mc, profile, a.gradle_home)
    production = next(p for p in modules if p.name.startswith("salasasa-") and "client-test" not in p.name)
    with socket.socket() as reserve:
        reserve.bind(("127.0.0.1", 0))
        port = reserve.getsockname()[1]
    running = []
    gameplay_verified = False
    flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)

    def client(peer):
        is_host = peer is None
        d = folder / ("server" if is_host else f"client-{peer}")
        (d/"mods").mkdir(parents=True)
        seed_vanilla_remap(d, profile)
        for p in modules:
            shutil.copy2(p, d/"mods")
        (d/"options.txt").write_text(
            "lang:zh_cn\nonboardAccessibility:false\nskipMultiplayerWarning:true\npauseOnLostFocus:false\n"
            "guiScale:2\nrenderDistance:3\nsimulationDistance:5\nmaxFps:32\nenableVsync:false\n", encoding="utf8")
        player = "RotorHost" if is_host else f"SallasQA{peer}"
        jvm = ["-Xmx900M", "-Xms160M", "-XX:ActiveProcessorCount=2", f"-Dsalasasa.qa.roster={folder}"]
        if a.observe_first_river:
            jvm.append("-Dsalasasa.qa.observeFirstRiver=true")
        if a.opening_clip or a.shutter_clip:
            jvm.append("-Dsalasasa.qa.openingClip=true")
        if a.shutter_clip:
            jvm.append("-Dsalasasa.qa.shutterClip=true")
        if a.reopen_south:
            jvm.append("-Dsalasasa.qa.reopenSouth=true")
        if is_host:
            world(d/"saves"/"QA", mc)
            jvm += ["-Dsalasasa.qa.rosterHost=true", f"-Dsalasasa.qa.port={port}"]
            play = ["--quickPlaySingleplayer", "QA"]
        else:
            jvm.append(f"-Dsalasasa.qa.rosterPeer={peer}")
            play = ["--quickPlayMultiplayer", f"127.0.0.1:{port}"]
        opts = dict(username=player, uuid=uuid.uuid3(uuid.NAMESPACE_DNS, player).hex, token="0",
                    gameDirectory=str(d), executablePath=str(java), nativesDirectory=str(d/"natives"), jvmArguments=jvm)
        args_file(d/"client.args", get_minecraft_command(profile, mc, opts)[1:] + play)
        with (d/"launch.log").open("wb") as log:
            running.append(subprocess.Popen([java, "@client.args"], cwd=d, stdout=log, stderr=log, creationflags=flags))

    def command(line):
        running[0].stdin.write((line+"\n").encode("ascii"))
        running[0].stdin.flush()

    try:
        if a.server_template:
            source = a.server_template.resolve(strict=True)
            if 'eula=true' not in (source/"eula.txt").read_text(encoding="utf8"):
                raise RuntimeError("Supply the existing QA server template with its accepted EULA")
            args = (source/"startup.args").read_text(encoding="utf-8-sig").splitlines()
            cp = args[args.index('"-cp"')+1].strip('"')
            if not all(Path(j).is_file() for j in cp.split(os.pathsep)):
                raise FileNotFoundError("Dedicated server's cached Fabric or Minecraft libraries are missing")
            server = folder/"server"
            (server/"mods").mkdir(parents=True)
            shutil.copy2(production, server/"mods")
            shutil.copy2(source/"eula.txt", server/"eula.txt")
            (server/"server.properties").write_text(
                f"server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\nenforce-secure-profile=false\n"
                "spawn-protection=0\nlevel-name=world\ngamemode=creative\nforce-gamemode=true\nview-distance=3\n"
                "simulation-distance=3\nspawn-monsters=false\ndifficulty=peaceful\n", encoding="utf8")
            world(server/"world", mc)
            args_file(server/"server.args", ["-Xmx760M", "-XX:ActiveProcessorCount=2", "-cp", cp,
                                            "net.fabricmc.loader.impl.launch.knot.KnotServer", "nogui"])
            with (server/"launch.log").open("wb") as log:
                running.append(subprocess.Popen([java, "@server.args"], cwd=server, stdout=log, stderr=log,
                                                stdin=subprocess.PIPE, creationflags=flags))
            server_log = server/"logs/latest.log"
            wait_for(lambda: has_text(server_log, 'For help, type "help"'), running, folder)
            command("forceload add -16 -16 16 16")
            command("fill -4 -60 -4 4 -55 4 air")
            command("fill -4 -61 -4 4 -61 4 smooth_stone")
        else:
            client(None)
            wait_for(lambda: (folder/"listening").exists(), running, folder)
        for peer, chair in enumerate(humans):
            client(peer)
            if not a.server_template:
                wait_for(lambda: (folder/f"joined-{peer}").exists(), running, folder)
                continue
            player = f"SallasQA{peer}"
            wait_for(lambda: has_text(server_log, player + " joined the game"), running, folder)
            dx, dz = [(0, 3), (-3, 0), (0, -3), (3, 0)][chair]
            command(f"tp {player} {dx+.5} -60 {dz+.5} {chair*90+180} 12")
            if peer == 0:
                command(f"give {player} satori_mahjong:table 1")
        if a.server_template:
            (folder/"setup").touch()
        ready = [folder/f"verified-{p}.json" for p in range(len(humans))]
        wait_for(lambda: all(p.is_file() for p in ready), running, folder, 420)
        results = [json.loads(p.read_text(encoding="utf8")) for p in ready]
        if len({r["game"] for r in results}) != 1:
            raise AssertionError("Separate clients reported different match IDs")
        if len({r["natural_action"]["seat"] if a.natural_action else r["rounds"][0]["viewer"]
                for r in results}) != len(humans):
            raise AssertionError("Players did not receive distinct seat perspectives")
        for r in results:
            if a.natural_action:
                assert r["natural_action"]["kind"] == a.natural_action and r["natural_action"]["accepted"]
                continue
            assert r["native_hand_clicks"] > 0 and len(r["rounds"]) == rounds
            for hand in r["rounds"]:
                if a.full_match and "river_counts" not in hand:
                    # A legitimate fast win may occur before all four players discard twice.
                    continue
                assert min(hand["river_counts"]) >= 2 and hand["first_authoritative_discard"] == hand["dealer"]
                if not a.observe_first_river:
                    assert hand["first_discard_seat"] == hand["dealer"]
            if a.full_match:
                assert r["returned_to_physical_seat"] and len(r["final_standings"]) == 4
                assert r["final_standings"] == results[0]["final_standings"]
                assert sorted(v["original_player_index"] for v in r["final_standings"].values()) == [0, 1, 2, 3]
                assert all(1 <= v["rank"] <= 4 for v in r["final_standings"].values())
            if a.reopen_south:
                check = r["south_return"]
                assert check["closed_ask_tick"] == check["reopened_ask_tick"] == check["committed_tick"] - 1
                assert check["private_snapshot"] and check["seat"] == 1
        server_type = "dedicated" if a.server_template else "independent LAN"
        gameplay_verified = True
    finally:
        (folder/"stop").touch()
        for p in reversed(running):
            if a.server_template and p is running[0] and p.poll() is None:
                p.stdin.write(b"stop\n")
                p.stdin.flush()
            try:
                p.wait(timeout=18)
            except subprocess.TimeoutExpired:
                p.terminate()
                p.wait(timeout=10)
        if gameplay_verified:
            crashes = list(folder.glob("*/crash-reports/crash-*.txt"))
            assert not crashes, f"Native client/server crash after gameplay verification: {crashes}"
    print(f"PASS {name}: {len(humans)} native client(s), {server_type} server, {rounds} hand(s)", flush=True)


if __name__ == "__main__":
    verify_cases()
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ("minecraft", "java", "artifacts", "gradle-home", "output"):
        parser.add_argument("--" + arg, type=Path, required=True)
    parser.add_argument("--server-template", type=Path, help="Optional dedicated Fabric template with accepted EULA")
    parser.add_argument("--case", choices=CASES, action="append")
    parser.add_argument("--full-match", action="store_true", help="Play all four hands, inspect final scores and return to the room")
    parser.add_argument("--observe-first-river", action="store_true",
                        help="Record missed first-river frames while continuing the native render lag comparison")
    parser.add_argument("--opening-clip", action="store_true", help="Capture consecutive native frames starting at the dealer's first cut")
    parser.add_argument("--shutter-clip", action="store_true", help="Capture one framebuffer read at a time and wait for the board before the first click")
    parser.add_argument("--reopen-south", action="store_true", help="Close and reopen South's live board before a legal native discard in a complete east match")
    parser.add_argument("--natural-action", choices=("claim","riichi"), help="Use one naturally shuffled room to capture the native player's claim or riichi declaration")
    options = parser.parse_args()
    default = ("solo-mixed-host-dealer", "adjacent-guest-dealer") if options.full_match else CASES
    for fixture in options.case or default:
        run(options, fixture)
