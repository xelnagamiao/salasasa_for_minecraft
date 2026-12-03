"""Run two isolated Unity desktop Players and two Minecraft clients against a fixture service."""
import argparse
import json
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path


def compile_driver(unity_data, managed, out):
    assembly = out / "MixedDesktopQA.dll"
    args = ["-nologo", "-target:library", "-nostdlib", "-langversion:latest", f'-out:"{assembly}"']
    args.extend(f'-r:"{dll}"' for dll in managed.glob("*.dll"))
    args.append(f'"{Path(__file__).with_name("MixedDesktopSeat.cs").resolve()}"')
    rsp = out / "driver.rsp"
    rsp.write_text("\n".join(args), encoding="utf8")
    subprocess.run([unity_data / "NetCoreRuntime/dotnet.exe", unity_data / "DotNetSdkRoslyn/csc.dll",
                    "@" + str(rsp)], check=True)
    return assembly


def prepare_player(player, out, seat, assembly):
    dest = out / f"player-{seat}"
    shutil.copytree(player.parent, dest)
    data = dest / (player.stem + "_Data")
    original = b"Salasasa Studio"
    replacement = f"Salasasa QA000{seat}".encode()
    for file in ("app.info", "globalgamemanagers"):
        path = data / file
        contents = path.read_bytes()
        if len(original) != len(replacement) or contents.count(original) != 1:
            raise ValueError("Unrecognized Player company settings")
        path.write_bytes(contents.replace(original, replacement))
    path = data / "RuntimeInitializeOnLoads.json"
    callbacks = json.loads(path.read_text(encoding="utf-8-sig"))
    for method, mode in [("Configure", 1), ("Launch", 0)]:
        callbacks["root"].insert(0, dict(assemblyName=assembly.stem, nameSpace="",
                                         className="MixedDesktopSeat", methodName=method,
                                         loadTypes=mode, isUnityClass=False))
    path.write_text(json.dumps(callbacks), encoding="utf8")
    path = data / "ScriptingAssemblies.json"
    script_assemblies = json.loads(path.read_text(encoding="utf-8-sig"))
    script_assemblies["names"].append(assembly.name)
    script_assemblies["types"].append(16)
    path.write_text(json.dumps(script_assemblies), encoding="utf8")
    shutil.copyfile(assembly, data / "Managed" / assembly.name)
    return dest / player.name


def run(a):
    if a.mixed_service_port in (80, 443, 8081) or not 1024 <= a.mixed_service_port <= 65535:
        raise ValueError("Use a dedicated, unprivileged loopback test port")
    out = a.output.resolve()
    out.mkdir(parents=True, exist_ok=False)
    player = a.player.resolve()
    accounts = json.loads(a.accounts.read_text(encoding="utf8"))
    if len(accounts) != 4 or not all(set(("uid", "name", "password")) <= r.keys() for r in accounts):
        raise ValueError("Provide four dedicated test account records")
    assembly = compile_driver(a.unity_data.resolve(), player.with_name(player.stem+"_Data") / "Managed", out)
    players = {i: prepare_player(player, out, i, assembly) for i in (2, 3)}
    match = out / "match"
    runner = Path(__file__).resolve().parents[1] / "four_clients.py"
    args = [sys.executable, str(runner), "--external-peers", "--mixed-service-port", str(a.mixed_service_port),
            "--minecraft", str(a.minecraft.resolve()), "--java", str(a.java.resolve()),
            "--artifacts", str(a.artifacts.resolve()), "--accounts", str(a.accounts.resolve()),
            "--output", str(match)]
    children = []
    with (out / "minecraft.log").open("w", encoding="utf8") as log:
        mc = subprocess.Popen(args, stdout=log, stderr=log)
    try:
        stop = time.monotonic() + 270
        while time.monotonic() < stop:
            if mc.poll() is not None:
                raise RuntimeError("Minecraft ended before publishing its room")
            peer = match / "peer-0.log"
            room = re.search(r"^room=([^\r\n]+)", peer.read_text(encoding="utf8"), re.M) if peer.exists() else None
            if room:
                break
            time.sleep(.5)
        else:
            raise TimeoutError("Minecraft room was not published")
        room_file = match / "platform-room.txt"
        room_file.write_text(room.group(1), encoding="utf8")
        for seat, exe in players.items():
            config = out / f"fixture-{seat}.json"
            config.write_text(json.dumps(dict(**accounts[seat], peer=seat, output=str(match),
                                              roomFile=str(room_file),
                                              endpoint=f"ws://127.0.0.1:{a.mixed_service_port}/game")), encoding="utf8")
            info = subprocess.STARTUPINFO()
            info.dwFlags |= subprocess.STARTF_USESHOWWINDOW
            info.wShowWindow = 0
            cmd = [str(exe), "-screen-width", "880", "-screen-height", "500", "-screen-fullscreen", "0",
                   "-popupwindow", "-force-d3d11", "-logFile", str(match/f"unity-{seat}.log"),
                   "--local-services", "--mixed-desktop-fixture", str(config)]
            children.append(subprocess.Popen(cmd, cwd=exe.parent, startupinfo=info))
            time.sleep(1.2)
        if mc.wait(480):
            raise RuntimeError("Check the Minecraft and Unity fixture results")
        print("PASS: two Minecraft and two Unity desktop Players discarded at one table")
    finally:
        if match.exists():
            (match / "stop").touch()
        for child in [mc, *children]:
            try:
                child.wait(25)
            except subprocess.TimeoutExpired:
                child.terminate()
                child.wait()
        for path in out.glob("fixture-*.json"):
            path.unlink()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ("player", "unity-data", "minecraft", "java", "artifacts", "accounts", "output"):
        parser.add_argument("--" + arg, type=Path, required=True)
    parser.add_argument("--mixed-service-port", type=int, required=True)
    run(parser.parse_args())
