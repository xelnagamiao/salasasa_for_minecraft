"""Open one isolated native Minecraft world at its physical mahjong table and leave it playable."""
import argparse
import shutil
import subprocess
import time
import uuid
from pathlib import Path

from minecraft_launcher_lib.command import get_minecraft_command
from seat_capture import gametest_modules


def main():
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--minecraft",type=Path,required=True)
    cli.add_argument("--java",type=Path,required=True)
    cli.add_argument("--artifacts",type=Path,required=True)
    cli.add_argument("--gradle-home",type=Path,required=True)
    cli.add_argument("--output",type=Path,required=True)
    cli.add_argument("--world",type=Path,required=True)
    args=cli.parse_args()
    root=args.minecraft.resolve(strict=True)
    java=str(args.java.resolve(strict=True))
    stage=args.artifacts.resolve(strict=True)
    world=args.world.resolve(strict=True)
    if not (world/"level.dat").is_file():cli.error("Select the prepared playable world")
    profile="fabric-loader-0.19.5-1.21.11"
    packaged=list(stage.glob("*.jar"))
    if len(packaged)!=2 or sum(p.name.endswith("-client-test.jar") for p in packaged)!=1:
        cli.error("Select one frozen production and matching native helper JAR")
    modules=[*packaged,next((root/"versions"/profile/"mods").glob("fabric-api-*.jar")),*gametest_modules(args.gradle_home)]
    d=args.output.resolve();d.mkdir(parents=True,exist_ok=False)
    mods=d/"mods";mods.mkdir()
    for jar in modules:shutil.copy2(jar,mods/jar.name)
    shutil.copytree(world,d/"saves"/"Salasasa")
    (d/"options.txt").write_text(
        "lang:zh_cn\nonboardAccessibility:false\npauseOnLostFocus:false\nfullscreen:false\n"
        "renderDistance:6\nsimulationDistance:5\nmaxFps:60\nguiScale:2\nenableVsync:true\n",encoding="utf8")
    opts=dict(username="Mikan",uuid=uuid.uuid3(uuid.NAMESPACE_DNS,"Salasasa interactive preview").hex,token="0",
              gameDirectory=str(d),executablePath=java,nativesDirectory=str(d/"natives"),customResolution=True,
              resolutionWidth="1280",resolutionHeight="800",jvmArguments=["-Xmx2200M","-Xms256M","-XX:ActiveProcessorCount=4",
                                                                       "-Dsalasasa.demo.interactive=true"])
    cmd=get_minecraft_command(profile,root,opts)+["--quickPlaySingleplayer","Salasasa"]
    file=d/"game.args"
    file.write_text("\n".join('"'+p.replace("\\","/").replace('"','\\"')+'"' for p in cmd[1:]),encoding="utf8")
    with (d/"client.log").open("wb") as log:
        proc=subprocess.Popen([java,"@"+str(file)],cwd=d,stdout=log,stderr=log,
                              creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))
    (d/"demo.pid").write_text(str(proc.pid),encoding="ascii")
    print("Opened interactive Minecraft process",proc.pid,flush=True)
    deadline=time.monotonic()+190
    while time.monotonic()<deadline:
        if proc.poll() is not None:raise RuntimeError(f"Demo exited before sitting; see {d/'client.log'}")
        if (d/"demo-ready.txt").is_file() and (d/"live-seat.png").is_file():
            print("Ready:",d/"live-seat.png",flush=True)
            return
        time.sleep(.4)
    raise RuntimeError(f"Minecraft is still running; check {d/'client.log'}")


if __name__=="__main__":main()
