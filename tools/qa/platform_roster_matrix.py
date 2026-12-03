"""Play each supported online preset with one native MC client and 0–3 authenticated platform peers."""
import argparse
import ast
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import tempfile

from minecraft_launcher_lib.command import get_minecraft_command
from native_runtime_cache import seed_vanilla_remap
from seat_capture import client_mods


PRESETS = ("beginner", "intermediate", "advanced", "majsoul", "tenhou", "sichuan", "sichuan_exchange")
BOT_KINDS = {1: [0, 2, 3], 2: [2, 3], 3: [3], 4: []}


def sha256(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def server_requests(log, game):
    found = []
    with log.open("rb") as source:
        for line in source:
            if game.encode() not in line or b"cutIndex" not in line or b"gamestate/" not in line:
                continue
            start = line.find(b"{")
            if start < 0:
                continue
            try:
                packet = ast.literal_eval(line[start:].decode("ascii").strip())
            except (ValueError, SyntaxError, UnicodeDecodeError):
                continue
            if packet.get("gamestate_id") == game and packet["type"].endswith("/cut_tile"):
                found.append(packet)
    return found


def confirm(proof, platform, preset, humans):
    assert proof["case"] == f"{preset}-{humans}" and proof["confirmed_room_preset"]["preset"] == preset
    assert proof["expected_bot_kinds"] == BOT_KINDS[humans]
    sources = proof["discard_sources"]
    assert {int(i) for i in sources} == set(range(4)) and {int(i) for i in proof["server_discards"]} == set(range(4))
    assert sum(v["source"] == "native_minecraft" for v in sources.values()) == 1
    assert sum(v["source"] == "authenticated_platform_player" for v in sources.values()) == humans - 1
    assert sorted(v["bot_kind"] for v in sources.values() if v["source"] == "platform_bot") == BOT_KINDS[humans]
    wire = server_requests(platform / "api.log", proof["game"])
    # The live server accepts Sichuan requests on its shared GB input endpoint.
    channel = "riichi" if preset in ("majsoul", "tenhou") else "GB"
    matched = {}
    for seat, who in sources.items():
        event = proof["server_discards"][seat]
        assert int(seat) == event["action_player"] and who["committed_tile"] == event["cut_tile"]
        if who["source"] == "platform_bot":
            continue
        request = next((r for r in wire if r["action_tick"] + 1 == event["action_tick"]
                        and r["TileId"] == event["cut_tile"] and r["type"] == f"gamestate/{channel}/cut_tile"), None)
        if request is None:
            raise AssertionError(f"{proof['case']} seat {seat}: no matching native/peer cut in real service log")
        matched[seat] = request
    proof["matched_authenticated_client_requests"] = matched


def archive_game(d, result, jars, platform, preset, humans, product_hash, fixture_hash):
    for jar in jars:
        assert sha256(d / "mods" / jar.name) == sha256(jar)
    proof = json.loads((d / "platform-bots-proof.json").read_text(encoding="utf8"))
    confirm(proof, platform, preset, humans)
    shots = sorted((d / "screenshots").glob("*platform-bots*.png"))
    assert len(shots) == 2
    proof.update(productionSHA256=product_hash, fixtureSHA256=fixture_hash,
                 captureDirectory=d.name, screenshots=[f.name for f in shots])
    result.write_text(json.dumps(proof, ensure_ascii=False, indent=2), encoding="utf8")
    print("PASS", proof["case"], proof["game"], flush=True)


def run(a, jars, profile, product_hash, fixture_hash, case):
    preset, humans = case
    name = f"{preset}-{humans}"
    result = a.output / (name + ".json")
    if result.exists():
        old = json.loads(result.read_text(encoding="utf8"))
        if old["productionSHA256"] != product_hash or old["fixtureSHA256"] != fixture_hash:
            raise ValueError("Cannot mix runtime builds in " + str(a.output))
        confirm(old, a.platform, preset, humans)
        print("Verified existing", name, flush=True)
        return
    completed = sorted(a.output.glob(name + "-*/platform-bots-proof.json"))
    if completed:
        archive_game(completed[-1].parent, result, jars, a.platform, preset, humans, product_hash, fixture_hash)
        return
    d = Path(tempfile.mkdtemp(dir=a.output, prefix=name + "-"))
    (d / "mods").mkdir()
    seed_vanilla_remap(d, profile)
    for src in jars:
        shutil.copy2(src, d / "mods" / src.name)
    accounts = Path(subprocess.check_output(
        [str(a.platform_python), str(a.platform / "new_lobby_group.py")], cwd=a.platform, text=True
    ).strip().splitlines()[-1]).resolve(strict=True)
    if accounts.parent != a.platform:
        raise ValueError("Disposable credential file isn't in the isolated platform")
    (d / "options.txt").write_text(
        "lang:zh_cn\nonboardAccessibility:false\npauseOnLostFocus:false\nrenderDistance:3\n"
        "simulationDistance:5\nguiScale:2\nmaxFps:32\nenableVsync:false\n", encoding="utf8")
    port = json.loads((a.platform / "ports.json").read_text(encoding="utf8"))["api"]
    if port in (8081, 80, 443):
        raise ValueError("Use the dedicated QA service port")
    jvm = ["-Xmx1000M", "-Xms160M", "-XX:ActiveProcessorCount=2", "-Dfabric.client.gametest",
           "-Dfabric.client.gametest.disableNetworkSynchronizer", f"-Dsalasasa.platformBots={accounts}",
           f"-Dsalasasa.botPreset={preset}", f"-Dsalasasa.botHumans={humans}",
           f"-Dsalasasa.endpoint=ws://127.0.0.1:{port}/game",
           f"-Dsalasasa.tableEndpoint=http://127.0.0.1:{port}/game/minecraft-table"]
    opts = dict(username="TableCapture", uuid="00000000000030008000000000000100", token="0",
                gameDirectory=str(d), executablePath=str(a.java), nativesDirectory=str(d / "natives"),
                jvmArguments=jvm, disableMultiplayer=True)
    argv = get_minecraft_command(profile, a.minecraft, opts)[1:]
    (d / "client.args").write_text("\n".join('"' + v.replace("\\", "/").replace('"', '\\"') + '"' for v in argv), encoding="utf8")
    print("Starting", name, flush=True)
    with (d / "capture.log").open("wb") as log:
        result_code = subprocess.run([str(a.java), "@client.args"], cwd=d, stdout=log, stderr=log,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0), timeout=600).returncode
    proof_file = d / "platform-bots-proof.json"
    if result_code or not proof_file.exists():
        raise RuntimeError(f"{name} failed; inspect {d / 'capture.log'}")
    archive_game(d, result, jars, a.platform, preset, humans, product_hash, fixture_hash)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for opt in ("minecraft", "java", "artifacts", "gradle-home", "output", "platform", "platform-python"):
        parser.add_argument("--" + opt, type=Path, required=True)
    parser.add_argument("--jobs", type=int, choices=(1, 2), default=2)
    parser.add_argument("--case", choices=tuple(f"{p}:{h}" for p in PRESETS for h in BOT_KINDS), action="append")
    args = parser.parse_args()
    for key in ("minecraft", "java", "artifacts", "gradle_home", "platform", "platform_python"):
        setattr(args, key, getattr(args, key).resolve(strict=True))
    args.output = args.output.resolve()
    args.output.mkdir(parents=True, exist_ok=True)
    manifest = json.loads((args.artifacts / "manifest.json").read_text(encoding="utf8"))
    profile = f"fabric-loader-{manifest['loaderVersion']}-{manifest['minecraft']}"
    jars = client_mods(args.artifacts, args.minecraft, profile, args.gradle_home)
    product_hash = sha256(args.artifacts / manifest["file"])
    assert product_hash == manifest["sha256"]
    fixture_hash = sha256(next(p for p in jars if p.name.endswith("-client-test.jar")))
    cases = [(p, int(h)) for p, h in (s.split(":") for s in args.case)] if args.case else [
        (p, h) for h in (4, 1, 3, 2) for p in PRESETS]
    if len(cases) != len(set(cases)):
        parser.error("Each case should be requested once")
    def checked(case):
        try:
            run(args, jars, profile, product_hash, fixture_hash, case)
        except Exception as error:
            print(f"FAIL {case}: {error}", flush=True)
            return False
        return True
    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        passed = list(pool.map(checked, cases))
    if not all(passed):
        raise SystemExit(1)
