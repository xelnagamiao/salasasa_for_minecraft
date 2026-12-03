"""Exercise a real Minecraft save/reload in a private game directory, optionally importing a prior QA save."""
import argparse
import json
import os
import shutil
import socket
import subprocess
import time
from pathlib import Path
from zipfile import ZipFile

import nbtlib
from minecraft_launcher_lib.command import get_minecraft_command
from four_clients import world
from seat_capture import gametest_modules


def launch(args,out,phase,extra=(),guest_port=None):
    mc = args.minecraft.resolve(strict=True)
    java = args.java.resolve(strict=True)
    mods = out / "mods"
    mods.mkdir()
    profile = "fabric-loader-0.19.5-1.21.11"
    jars = [args.mod, args.test_mod, *gametest_modules(args.gradle_home)]
    with ZipFile(args.mod) as packed:
        if not any(n.startswith("META-INF/jars/fabric-api-") and n.endswith(".jar") for n in packed.namelist()):
            jars.append(next((mc / "versions" / profile / "mods").glob("fabric-api-*.jar")))
    for jar in jars:
        shutil.copy2(jar, mods / jar.name)
    (out / "options.txt").write_text("lang:en_us\nonboardAccessibility:false\npauseOnLostFocus:false\n"
                                    "maxFps:24\nenableVsync:false\nrenderDistance:3\nsimulationDistance:5\n")
    options = dict(username="SeatWitnessQA" if guest_port else "SeatReloadQA",
                   uuid="c0def00d000030008000000000000124" if guest_port else "c0def00d000030008000000000000123", token="0",
                   gameDirectory=str(out), executablePath=str(java), nativesDirectory=str(out / "natives"),
                   jvmArguments=["-Xmx900M", "-Xms128M", "-XX:ActiveProcessorCount=2",
                                 "-Dsalasasa.qa.seatReload=" + phase,*extra])
    if phase=="neighbor-observer":
        options.update(username="SeatObserverQA",uuid="c0def00d000030008000000000000125")
    cmd = get_minecraft_command(profile, str(mc), options)
    cmd.extend(["--quickPlayMultiplayer",f"127.0.0.1:{guest_port}"] if guest_port else ["--quickPlaySingleplayer","SeatReload"])
    cmd.extend(["--width","640","--height","360"])
    argfile = out / "client.args"
    argfile.write_text("\n".join('"'+a.replace("\\","/").replace('"','\\"')+'"' for a in cmd[1:]),encoding="utf8")
    with (out/"run.log").open("wb") as log:
        return subprocess.Popen([str(java),"@"+str(argfile)], cwd=out, stdout=log, stderr=log,
                                creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))


def wait_for(path,children,timeout,match=None):
    end=time.monotonic()+timeout
    while not path.is_file() or match is not None and match not in path.read_bytes():
        if any(child.poll() is not None for child in children) or time.monotonic()>end:
            raise RuntimeError(f"Client stopped or timed out before {path.name}")
        time.sleep(.3)


def run(args):
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=False)
    save = out / "saves/SeatReload"
    if args.phase in ("save", "blocked", "standing","neighbor"):
        world(save,args.minecraft.resolve(strict=True))
    else:
        source = args.previous.resolve(strict=True)
        if not any((source / f"chair-{phase}.json").is_file() for phase in ("save","blocked","standing")):
            raise ValueError("Provide a save created by this fixture")
        shutil.copytree(source / "saves/SeatReload", save)
    if args.phase=="neighbor":
        with socket.socket() as sock:
            sock.bind(("127.0.0.1",0))
            port=sock.getsockname()[1]
        extra=[f"-Dsalasasa.qa.report={out}",f"-Dsalasasa.qa.port={port}"]
        if args.ending_on_exit:
            extra.append("-Dsalasasa.qa.endingOnExit=true")
        observe=getattr(args,"watch_service_port",None)
        if observe:
            extra.extend(["-Dsalasasa.qa.endingWitness=true",f"-Dsalasasa.endpoint=ws://127.0.0.1:{observe}/game",
                          f"-Dsalasasa.watchVerifier=http://127.0.0.1:{observe}/game/local-watch-ticket",
                          f"-Dsalasasa.qa.watcherAccount={args.watcher_account.resolve(strict=True)}"])
            if getattr(args,"watch_lifecycle",False):
                extra.append("-Dsalasasa.qa.watchLifecycle=true")
        children=[launch(args,out,"neighbor-host",extra)]
        try:
            wait_for(out/"listening",children,160)
            guest=out/"guest";guest.mkdir()
            children.append(launch(args,guest,"neighbor-guest",extra,port))
            if observe:
                wait_for(out/"run.log",children,360,b"SeatWitnessQA joined the game")
                spectator=out/"observer";spectator.mkdir()
                children.append(launch(args,spectator,"neighbor-observer",extra,port))
                wait_for(out/"observer.json",children,420)
            wait_for(out/"neighbor.json",children,190)
        finally:
            (out/"stop").touch()
            for child in reversed(children):
                try: child.wait(20)
                except subprocess.TimeoutExpired: child.terminate();child.wait()
        print((out/"neighbor.json").read_text());return
    result=launch(args,out,args.phase)
    try:
        result.wait(210)
    except subprocess.TimeoutExpired:
        result.terminate();result.wait()
        raise
    report = out / f"chair-{args.phase}.json"
    if result.returncode or not report.is_file():
        raise RuntimeError(f"Native {args.phase} failed; see {out/'run.log'}")
    observed = json.loads(report.read_text())
    if args.phase == "verify" and not {"walked", "reseated", "left"} <= observed.keys():
        raise RuntimeError("Incomplete native movement and seating check")
    if args.phase in ("save","blocked","standing"):
        saved = nbtlib.load(save/"level.dat")["Data"]["Player"]
        observed["savedPos"] = list(map(float,saved["Pos"]))
        vehicle = saved.get("RootVehicle")
        observed["savedVehicleType"] = str(vehicle.get("Entity",{}).get("id","")) if vehicle is not None else None
        report.write_text(json.dumps(observed,indent=2))
    print(observed)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("minecraft", "java", "mod", "test-mod", "output"):
        parser.add_argument("--"+name,type=Path,required=True)
    parser.add_argument("--phase",choices=("save","blocked","standing","observe","verify","neighbor"),required=True)
    parser.add_argument("--previous",type=Path)
    parser.add_argument("--ending-on-exit",action="store_true",
                        help="Exercise the live two-player table's simultaneous departure after a confirmed triple ron")
    parser.add_argument("--watch-service-port",type=int)
    parser.add_argument("--watcher-account",type=Path)
    parser.add_argument("--watch-lifecycle",action="store_true",
                        help="Stop and re-enter a signed spectator session, then disconnect and reconnect before settlement")
    parser.add_argument("--gradle-home",type=Path,default=Path(".work/gradle"))
    settings = parser.parse_args()
    if settings.phase in ("observe","verify") and not settings.previous:
        parser.error("reload requires --previous")
    if settings.ending_on_exit and settings.phase!="neighbor":
        parser.error("--ending-on-exit requires the two-client neighbor phase")
    if settings.watch_service_port and not (settings.ending_on_exit and settings.watcher_account):
        parser.error("--watch-service-port requires --ending-on-exit and --watcher-account (isolated service only)")
    if settings.watch_lifecycle and not settings.watch_service_port:
        parser.error("--watch-lifecycle requires --watch-service-port")
    run(settings)
