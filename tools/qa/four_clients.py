"""Run four isolated Fabric client processes against one loopback-only test world.

Requires the installed Fabric 1.21.11 profile, minecraft-launcher-lib and nbtlib.
All account names and state belong to the fixture.
"""
import argparse
import json
import os
import shutil
import socket
import subprocess
import time
import uuid
import zipfile
from pathlib import Path

import nbtlib as n
from minecraft_launcher_lib.command import get_minecraft_command
from seat_capture import client_mods
from verify_turn import verify_opening, verify_vote_membership, verify_wait_rejoin


def nbt(value):
    if isinstance(value, dict):
        return n.Compound({k: nbt(v) for k, v in value.items()})
    if isinstance(value, list):
        return n.List([nbt(v) for v in value])
    if isinstance(value, bool):
        return n.Byte(value)
    if isinstance(value, int):
        return n.Int(value)
    return n.String(value)


def world(directory, minecraft):
    version = "1.21.11"
    with zipfile.ZipFile(minecraft / "versions" / version / (version + ".jar")) as jar:
        preset = json.loads(jar.read("data/minecraft/worldgen/world_preset/flat.json"))
    directory.mkdir(parents=True)
    data = nbt(dict(DataVersion=4671, version=19133, initialized=True, LevelName="Salasasa QA",
                    GameType=1, allowCommands=True, hardcore=False, Difficulty=0, SpawnX=0,
                    SpawnY=-60, SpawnZ=0, Version=dict(Name=version, Id=4671, Series="main", Snapshot=False),
                    DataPacks=dict(Enabled=["vanilla"], Disabled=[]), DragonFight={}))
    data["WorldGenSettings"] = n.Compound(dict(seed=n.Long(483), generate_features=n.Byte(0),
                                              bonus_chest=n.Byte(0), dimensions=nbt(preset["dimensions"])))
    n.File({"Data": data}, gzipped=True).save(directory/"level.dat")


def verified_desktop_seats(out, accounts, mc_logs):
    reports = [out / f"unity-{peer}.json" for peer in (2, 3)]
    if not all(p.is_file() for p in reports):
        return False
    sessions = [json.loads(p.read_text(encoding="utf8")) for p in reports]
    if not all(s["status"] == "passed" for s in sessions):
        return False
    game, roster = sessions[0]["game"], sessions[0]["roster"]
    assert set(roster.values()) == {a["name"] for a in accounts}
    for s, expected in zip(sessions, accounts[2:]):
        assert s["game"] == game and s["roster"] == roster
        assert s["userId"] == expected["uid"] and roster[str(s["seat"])] == expected["name"]
        assert set(s["cutters"]) == {0, 1, 2, 3} and s["acceptedClicks"] > 0
    for log, expected in zip(mc_logs, accounts[:2]):
        chair = next(i for i, name in roster.items() if name == expected["name"])
        assert f"game={game} viewer={chair}" in log
    return True


def run(a):
    profile = "fabric-loader-0.19.5-1.21.11"
    root = a.minecraft.resolve()
    legacy_public = getattr(a, "legacy_public_return", None)
    if legacy_public:
        legacy_public = legacy_public.resolve(strict=True)
        data = json.loads((legacy_public / "chair-save.json").read_text(encoding="utf8"))
        if data.get("savedPos") != [1.5, -60.0790625, 3.5] or data.get("savedVehicleType") != "":
            raise ValueError("Use the old chair-reload/baseline-save fixture with an empty RootVehicle")
    stage = a.artifacts.resolve()
    out = a.output.resolve()
    out.mkdir(parents=True, exist_ok=False)
    mod_jars = client_mods(stage, root, profile, a.gradle_home)
    external_accounts = json.loads(a.accounts.read_text(encoding="utf8")) if a.external_peers else []
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    children=[]
    try:
        peers = a.turn_humans if a.three_humans else 2 if a.mixed_service_port else (5 if a.watch_service_port else 4)
        for i in range(peers):
            if i==1:
                deadline=time.monotonic()+150
                while not (out/"peer-0.log").exists():
                    if children[0].poll() is not None or time.monotonic()>deadline:
                        raise RuntimeError("Loopback listener did not start")
                    time.sleep(.5)
            if i >= 2:
                # Serialize resource loading: five simultaneous texture atlas builds can
                # exhaust GPU memory before any client has reached the LAN listener.
                preceding = out / f"client-{i-1}" / "logs" / "latest.log"
                deadline = time.monotonic() + 120
                while not (preceding.is_file() and "Loaded 2 advancements" in preceding.read_text(encoding="utf8", errors="replace")):
                    if children[-1].poll() is not None or time.monotonic() > deadline:
                        raise RuntimeError(f"Client {i-1} did not connect: exit={children[-1].poll()}")
                    time.sleep(1)
            d=out/f"client-{i}"
            mods=d/"mods"
            mods.mkdir(parents=True)
            for jar in mod_jars:
                shutil.copy2(jar,mods/jar.name)
            style_names=("Mikan","Kohaku","Yuki","Hotaru")
            name=style_names[i] if a.seat_styles else f"SFMTest{i}"
            (d/"options.txt").write_text(
                "lang:zh_cn\nonboardAccessibility:false\nskipMultiplayerWarning:true\npauseOnLostFocus:false\n"
                "renderDistance:3\nsimulationDistance:5\nmaxFps:24\nguiScale:2\nenableVsync:false\n",encoding="utf8")
            opts=dict(username=name,uuid=uuid.uuid3(uuid.NAMESPACE_DNS,name).hex,token="0",
                      gameDirectory=str(d),executablePath=str(a.java),nativesDirectory=str(d/"natives"),
                      jvmArguments=["-Xmx900M","-Xms160M","-XX:ActiveProcessorCount=2",
                                    f"-Dsalasasa.qa.port={port}",
                                    f"-Dsalasasa.qa.report={out}"])
            if i < 4:
                opts["jvmArguments"].append(f"-Dsalasasa.qa.peer={i}")
            else:
                opts["jvmArguments"].append("-Dsalasasa.qa.observer=true")
            if a.three_humans:
                opts["jvmArguments"].extend([
                    "-Dsalasasa.qa.threeHumans=true", f"-Dsalasasa.qa.humans={peers}",
                    f"-Dsalasasa.qa.seed={a.turn_seed}", f"-Dsalasasa.qa.botKind={a.bot_kind}",
                    f"-Dsalasasa.qa.turnSmoke={str(a.turn_smoke).lower()}"])
                if a.claim_preset:
                    opts["jvmArguments"].append(f"-Dsalasasa.qa.claim={a.claim_preset}")
                    opts["jvmArguments"].append(f"-Dsalasasa.qa.oldPause={str(a.claim_old_pause).lower()}")
                    if a.vote_membership:
                        opts["jvmArguments"].append("-Dsalasasa.qa.voteMembership=true")
                    if a.rejoin_wait:
                        opts["jvmArguments"].append("-Dsalasasa.qa.rejoinWait=true")
            if a.wind_replay:
                opts['jvmArguments'].append(f"-Dsalasasa.qa.windReplay={a.wind_replay.resolve()}")
            if a.seat_layout_port:
                opts['jvmArguments'].extend([
                    f"-Dsalasasa.qa.layoutAccounts={a.accounts.resolve(strict=True)}",
                    f"-Dsalasasa.endpoint=ws://127.0.0.1:{a.seat_layout_port}/game",
                    f"-Dsalasasa.tableEndpoint=http://127.0.0.1:{a.seat_layout_port}/game/minecraft-table",
                ])
                if a.seat_styles:
                    opts['jvmArguments'].append("-Dsalasasa.qa.styleNames="+",".join(style_names))
            if a.mixed_service_port:
                if legacy_public:
                    opts["jvmArguments"].append("-Dsalasasa.qa.activePublicReturn=true")
                if a.external_peers:
                    opts["jvmArguments"].append("-Dsalasasa.qa.externalPeers=true")
                opts['jvmArguments'].extend([
                    f"-Dsalasasa.qa.mixedAccounts={a.accounts.resolve()}",
                    f"-Dsalasasa.endpoint=ws://127.0.0.1:{a.mixed_service_port}/game",
                    f"-Dsalasasa.tableEndpoint=http://127.0.0.1:{a.mixed_service_port}/game/minecraft-table",
                ])
            if a.watch_service_port:
                opts['jvmArguments'].extend([
                    "-Dsalasasa.qa.localWatch=true",
                    f"-Dsalasasa.endpoint=ws://127.0.0.1:{a.watch_service_port}/game",
                    f"-Dsalasasa.watchVerifier=http://127.0.0.1:{a.watch_service_port}/game/local-watch-ticket",
                ])
            cmd=get_minecraft_command(profile,root,opts)
            if i==0:
                if legacy_public:
                    shutil.copytree(legacy_public / "saves/SeatReload", d / "saves/QA",
                                    ignore=shutil.ignore_patterns("session.lock"))
                else:
                    world(d/"saves"/"QA",root)
                cmd+=["--quickPlaySingleplayer","QA"]
            else:
                cmd+=["--quickPlayMultiplayer",f"127.0.0.1:{port}"]
            args=d/"client.args"
            args.write_text("\n".join('"'+v.replace('\\','/').replace('"','\\"')+'"' for v in cmd[1:]),encoding="utf8")
            with (d/"client.log").open("wb") as log:
                child=subprocess.Popen([str(a.java),"@"+str(args)],cwd=d,stdout=log,stderr=log,
                                       creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))
                children.append(child)
                print(name,child.pid,flush=True)
        restarted = False
        voter_restarted = False
        deadline=time.monotonic()+360
        while time.monotonic()<deadline:
            logs=[(out/f"peer-{i}.log") for i in range(min(4,peers))]
            values=[p.read_text(encoding="utf8") if p.exists() else "" for p in logs]
            spectator = out / "spectator.log"
            watching = spectator.read_text(encoding="utf8") if spectator.is_file() else ""
            target = next((s for s in values[0].splitlines() if s.startswith("game=")), None)
            verified_watch = not a.watch_service_port or (
                target and target in watching and "target=SFMTest0" in watching
                and watching.count("river=")>=2 and len(list(out.glob("watch-*.png"))) >= 70)
            if a.three_humans:
                if a.vote_membership and not voter_restarted and (out/"voter-left").is_file() and children[2].poll() is not None:
                    d=out/"client-2"
                    with (d/"vote-restart.log").open("wb") as log:
                        children[2]=subprocess.Popen([str(a.java),"@"+str(d/"client.args")],cwd=d,stdout=log,stderr=log,creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))
                    voter_restarted=True
                if not restarted and (out/"peer2-rejoin").is_file() and children[2].poll() is not None:
                    d=out/"client-2"
                    with (d/"restart.log").open("wb") as log:
                        children[2]=subprocess.Popen([str(a.java),"@"+str(d/"client.args")],cwd=d,stdout=log,stderr=log,creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))
                    restarted=True
                if a.claim_preset:
                    if a.rejoin_wait and restarted and all((out/f"wait-auto-cut-{i}").is_file() for i in range(peers)):
                        verify_wait_rejoin(out,peers)
                        print("PASS: ready hand after a cold TCP restart, same order and wait, private draws and manual discard confirmed on every peer",flush=True)
                        return
                    if a.vote_membership and (out/"server-all-offline-ended").is_file():
                        assert voter_restarted
                        verify_vote_membership(out,peers)
                        print("PASS: final pending client quit TCP and returned to a paused match; explicit agree survived leaving and rejoining; refusal survived leaving; last human departure ended match",flush=True)
                        return
                    if restarted and all((out/f"claim-finished-{n}").is_file()
                            and (out/f"settled-scores-{n}.png").is_file() for n in range(peers)):
                        for key in ("score-","ledger-end-","resume-done-","claim-finished-"):
                            assert len({(out/f"{key}{n}").read_text(encoding="utf8") for n in range(peers)})==1,key
                        assert (out/"offer-0").read_text().split()[0]==(out/"offer-2").read_text().split()[0]
                        assert (out/"rejoined-private").is_file()
                        if a.vote_membership:
                            assert voter_restarted and (out/"voter-rejoined-paused").is_file() and all(
                                (out/f"quorum-paused-{n}").is_file() for n in range(peers))
                        print(f"PASS: {a.claim_preset} two simultaneous human claims, TCP rejoin, pause/resume and four score rows including settlement",flush=True)
                        return
                    exited = {i: ch.returncode for i,ch in enumerate(children) if ch.poll() is not None}
                    if (not voter_restarted and a.vote_membership and (out/"voter-left").exists()
                            or not restarted and (out/"peer2-rejoin").exists()):
                        exited.pop(2,None)
                    if exited:raise RuntimeError(f"Claim test clients exited prematurely: {exited}")
                    time.sleep(1)
                    continue
                ids = [out/f"verified-{i}" for i in range(peers)]
                if not a.turn_smoke:
                    ids.extend([out/"peer2-rejoin", out/"recovered-0", out/"recovered-1"])
                if (restarted or a.turn_smoke) and all(f.is_file() for f in ids) and all(
                    (out/f"private-turn-{i}.png").is_file() for i in range(peers)
                ):
                    assert len({f.read_text().strip() for f in ids})==1
                    verify_opening(out, peers, a.turn_seed, a.bot_kind)
                    print(f"PASS: {peers} native clients, same-tick opening, individual hands and discards"
                          + ("" if a.turn_smoke else ", private recovery and real reconnect"),flush=True)
                    return
            elif a.seat_layout_port:
                if a.seat_styles:
                    if all("verified four looks" in log for log in values) and all(
                            (out/f"style-{scheme}-{role}.png").is_file()
                            for scheme in ("current","a","b","c") for role in ("host","guest")):
                        print("PASS: four actual players, original and three styles, real function-key switching",flush=True)
                        return
                if all("verified three four-seat designs" in log for log in values) and all(
                    (out/f"{scheme}-{role}.png").is_file() for scheme in "abc" for role in ("host","guest")
                ):
                    print("PASS: all four native clients saw six authorized host transfers, six fixed-camera screenshots",flush=True)
                    return
            elif a.wind_replay:
                if ("verified GB physical wind change" in values[0] and
                        all("game=" in s for s in values) and len(list(out.glob("clip-22-gb-wind-change-*.png"))) >= 40):
                    print("PASS: four native Minecraft clients, two passengers exchanged seats, recorded GB wind change moved real entities",flush=True)
                    return
            elif a.mixed_service_port:
                remote_verified = "verified four published seats discarded" in values[0]
                if legacy_public:
                    remote_verified = remote_verified and (out / "active-public-return.json").is_file()
                if a.external_peers:
                    remote_verified = verified_desktop_seats(out, external_accounts, values)
                if (remote_verified and "host GUI discard started" in values[0]
                        and all("game=" in s and "action=" in s and "verified physical chair=" in s for s in values)
                        and len(list(out.glob("clip-20-mixed-play-*.png"))) >= 64):
                    opponents = "Unity desktop players" if a.external_peers else "independent platform peers"
                    print(f"PASS: two native Minecraft clients published, two {opponents} joined and all four discarded",flush=True)
                    return
            elif verified_watch and all("game=" in s and s.count("action=")>=2 for s in values) and len(list(out.glob("frame-*.png")))>=96:
                print("PASS: four connected Minecraft clients occupied distinct seats and submitted actions",flush=True)
                return
            exited = {i: ch.returncode for i, ch in enumerate(children) if ch.poll() is not None}
            if exited:
                raise RuntimeError(f"Test clients exited before validation: {exited}")
            time.sleep(2)
        raise RuntimeError("Timed out waiting for four clients' actions and capture frames")
    finally:
        (out/"stop").touch()
        for ch in reversed(children):
            try: ch.wait(timeout=12)
            except subprocess.TimeoutExpired: ch.terminate()


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--minecraft",type=Path,required=True)
    parser.add_argument("--java",type=Path,required=True)
    parser.add_argument("--artifacts",type=Path,required=True)
    parser.add_argument("--output",type=Path,required=True)
    parser.add_argument("--gradle-home",type=Path,default=Path(os.environ.get("GRADLE_USER_HOME", ".work/gradle")),
                        help="Gradle cache containing the Fabric game-test APIs used by the QA entry points")
    parser.add_argument("--three-humans",action="store_true",help="Run three human clients, one robot and one real reconnect")
    parser.add_argument("--turn-humans",type=int,choices=(3,4),default=3)
    parser.add_argument("--claim-preset",choices=("beginner","majsoul","tenhou"))
    parser.add_argument("--claim-old-pause",action="store_true",help="Demonstrate the lost pause prompt on the old candidate")
    parser.add_argument("--vote-membership",action="store_true",help="Disconnect the final undecided voter, then rejoin the paused table")
    parser.add_argument("--rejoin-wait",action="store_true",help="Reconnect a naturally tenpai player; compare waits, raw and displayed hands and actual cuts")
    parser.add_argument("--turn-smoke",action="store_true",help="Verify opening and the first three personal discards without fault injection")
    parser.add_argument("--turn-seed",type=int,default=707,help="Opening seed selected for dealer and non-dealer initial flowers")
    parser.add_argument("--bot-kind",type=int,choices=(0,2,3),default=0)
    parser.add_argument("--watch-service-port",type=int,help="Include a fifth spectator authenticated by this isolated platform")
    parser.add_argument("--mixed-service-port",type=int,help="Run two native clients and two platform peers on a disposable loopback service")
    parser.add_argument("--legacy-public-return", type=Path,
                        help="Copy a legacy chair-reload fixture, dismount midgame and reclaim its private platform seat")
    parser.add_argument("--seat-layout-port",type=int,help="Photograph three uncreated-table layouts, with two synthetic authenticated seats")
    parser.add_argument("--seat-styles",action="store_true",help="Compare the accepted layout's original and three text styles on one table")
    parser.add_argument("--accounts",type=Path,help="Four disposable account records for the mixed-table test")
    parser.add_argument("--external-peers",action="store_true",help="Wait for two Unity QA Players to join and verify real discards")
    parser.add_argument("--wind-replay",type=Path,help="Captured GB round-four/five events relayed onto four real Minecraft passengers")
    args=parser.parse_args()
    if args.seat_layout_port and (args.seat_layout_port == 8081 or not args.accounts or args.mixed_service_port or args.watch_service_port or args.wind_replay):
        parser.error("Layout capture requires a dedicated loopback port and two synthetic accounts")
    if args.seat_styles and not args.seat_layout_port:
        parser.error("--seat-styles needs --seat-layout-port")
    if args.external_peers and not args.mixed_service_port:
        parser.error("--external-peers requires --mixed-service-port")
    if args.legacy_public_return and (not args.mixed_service_port or args.external_peers or args.three_humans):
        parser.error("--legacy-public-return requires the normal two-client --mixed-service-port fixture")
    if args.mixed_service_port and (not args.accounts or args.watch_service_port):
        parser.error("A mixed table needs --accounts and a dedicated --mixed-service-port")
    run(args)
