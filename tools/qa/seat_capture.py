"""Run one native seated UI game test in a new isolated Minecraft directory."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
from urllib.parse import urlsplit
from zipfile import ZipFile

from minecraft_launcher_lib.command import get_minecraft_command


def gametest_modules(gradle_home):
    cache = gradle_home.resolve()/"caches/modules-2/files-2.1/net.fabricmc.fabric-api"
    modules = []
    for api in ("fabric-client-gametest-api-v1", "fabric-gametest-api-v1"):
        matches = [p for p in (cache/api).rglob("*.jar") if not p.name.endswith(("-sources.jar", "-javadoc.jar"))]
        if len(matches) != 1:
            raise ValueError(f"Expected one cached {api} for this Fabric profile")
        modules.append(matches[0])
    return modules


def client_mods(artifacts, minecraft, profile, gradle_home):
    packaged = list(artifacts.resolve().glob("*.jar"))
    if len(packaged) != 2 or sum(p.name.endswith("-client-test.jar") for p in packaged) != 1:
        raise ValueError("Expected production and client-test JARs in --artifacts")
    production = next(p for p in packaged if not p.name.endswith("-client-test.jar"))
    with ZipFile(production) as jar:
        bundled_api = any(name.startswith("META-INF/jars/fabric-api-") and name.endswith(".jar") for name in jar.namelist())
    if not bundled_api:
        packaged.append(next((minecraft/"versions"/profile/"mods").glob("fabric-api-*.jar")))
    return packaged + gametest_modules(gradle_home)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--minecraft", type=Path, required=True)
    cli.add_argument("--java", type=Path, required=True)
    cli.add_argument("--artifacts", type=Path, required=True)
    cli.add_argument("--gradle-home", type=Path, required=True)
    cli.add_argument("--output", type=Path, required=True)
    cli.add_argument("--workflow", choices=("accounts", "restore", "bots", "forms", "jinluo", "long-style", "current-waits", "locale", "quick-controls", "seat-geometry", "room-design", "survival-crafting", "ui-overhaul"), required=True)
    cli.add_argument("--tag", default="before", help="Screenshot prefix tag for ui-overhaul")
    cli.add_argument("--endpoint", help="ws://127.0.0.1:port/game for a dedicated QA platform")
    cli.add_argument("--accounts", type=Path, help="File containing dedicated synthetic QA identities")
    cli.add_argument("--scenes", help="Comma-separated subset of scene names to record")
    args = cli.parse_args()
    d = args.output.resolve()
    profile = "fabric-loader-0.19.5-1.21.11"
    jvm = ["-Xmx2G", "-XX:ActiveProcessorCount=4", "-Dfabric.client.gametest", "-Dfabric.client.gametest.disableNetworkSynchronizer"]
    if args.workflow in ("accounts", "restore"):
        uri = urlsplit(args.endpoint or "")
        if uri.scheme != "ws" or uri.hostname != "127.0.0.1" or uri.port in (None, 8081) or uri.path != "/game" or not args.accounts:
            cli.error("Account QA requires an isolated loopback platform and synthetic account file")
        jvm += [f"-Dsalasasa.endpoint={args.endpoint}",
                f"-Dsalasasa.tableEndpoint=http://127.0.0.1:{uri.port}/game/minecraft-table",
                f"-Dsalasasa.captureSeatAccount={args.accounts.resolve(strict=True)}"]
    if args.workflow == "restore":
        if not (d/"seat-account-verified.txt").is_file():
            cli.error("Restore requires the prior accounts run in this game directory")
        jvm.append("-Dsalasasa.capturePersisted=true")
    if args.workflow == "bots":
        jvm.append("-Dsalasasa.captureLocalBots=true")
    if args.workflow == "room-design":
        jvm.append("-Dsalasasa.captureRoomDesign=true")
    if args.workflow == "survival-crafting":
        jvm.append("-Dsalasasa.captureSurvivalCrafting=true")
    if args.workflow == "jinluo":
        jvm.append("-Dsalasasa.captureJinluo=true")
    if args.workflow == "current-waits":
        jvm.append("-Dsalasasa.captureWaitBadge=true")
    if args.workflow == "seat-geometry":
        jvm.append("-Dsalasasa.captureSeatGeometry=true")
    if args.workflow in ("locale", "seat-geometry"):
        jvm.append("-Dsalasasa.captureEnglish=true")
    if args.workflow == "quick-controls":
        jvm.append("-Dsalasasa.captureQuickControls=true")
    if args.workflow == "long-style":
        jvm.append("-Dsalasasa.captureLongStyle=true")
    if args.workflow == "ui-overhaul":
        jvm.append(f"-Dsalasasa.captureUiOverhaul={args.tag}")
    mc = args.minecraft.resolve()
    packaged = client_mods(args.artifacts, mc, profile, args.gradle_home)
    d.mkdir(exist_ok=args.workflow == "restore", parents=True)
    (d/"mods").mkdir(exist_ok=args.workflow == "restore")
    for p in packaged:
        shutil.copy2(p,d/"mods"/p.name)
    java = str(args.java.resolve(strict=True))
    opts = dict(username="WisteriaMoonbeam" if args.workflow=="long-style" else "TableCapture", uuid="00000000000030008000000000000100", token="0",
                gameDirectory=str(d), executablePath=java, nativesDirectory=str(d/"natives"),
                jvmArguments=jvm, disableMultiplayer=True)
    cmd = get_minecraft_command(profile, mc, opts)
    argfile = d/"game.args"
    argfile.write_text("\n".join('"'+v.replace('\\','/').replace('"','\\"')+'"' for v in cmd[1:]),encoding="utf8")
    env = os.environ.copy()
    if args.scenes: env["SALASASA_CAPTURE_SCENES"] = args.scenes
    log_file = d/("restore.log" if args.workflow == "restore" else "capture.log")
    with log_file.open("wb") as log:
        status = subprocess.run([java,"@"+str(argfile)],cwd=d,stdout=log,stderr=log,env=env,
                                creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0)).returncode
    if status or not any((d/"screenshots").glob("*clip-*.png")):
        raise SystemExit(f"Native client run failed (exit {status}); see {log_file}")
    print("Captured",args.workflow,"in",d/"screenshots")


if __name__ == "__main__":
    main()
