"""Frame two native Minecraft clients on an isolated, loopback-only copy of a QA Salasasa database."""
import argparse
import ast
import json
import os
import shutil
import socket
import subprocess
import time
from pathlib import Path
from zipfile import ZipFile

from four_clients import world
from seat_capture import gametest_modules
from minecraft_launcher_lib.command import get_minecraft_command


def wait(predicate, children, seconds, description):
    deadline=time.monotonic()+seconds
    while not predicate():
        if any(child.poll() is not None for child in children) or time.monotonic()>deadline:
            raise RuntimeError("Timed out or a process stopped before "+description)
        time.sleep(.4)


def endpoint_open(port):
    with socket.socket() as sock:
        sock.settimeout(.15)
        return sock.connect_ex(("127.0.0.1",port))==0


def run_process(command, cwd, log, env=None):
    with log.open("wb") as file:
        return subprocess.Popen(command,cwd=cwd,stdout=file,stderr=file,env=env,
                                creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))


def client(role, args, out, game, api, net, accounts):
    profile="fabric-loader-0.19.5-1.21.11"
    mods=game/"mods";mods.mkdir(parents=True)
    jars=[args.mod,args.test_mod,*gametest_modules(Path(__file__).resolve().parents[2]/".work/gradle")]
    with ZipFile(args.mod) as mod:
        if not any(name.startswith("META-INF/jars/fabric-api-") and name.endswith(".jar") for name in mod.namelist()):
            jars.append(next((args.minecraft/"versions"/profile/"mods").glob("fabric-api-*.jar")))
    for jar in jars:
        shutil.copy2(jar,mods/jar.name)
    opts=dict(username="TableBamboo" if role=="observer" else "TableCedar",
              uuid="c0def00d000030008000000000000132" if role=="observer" else "c0def00d000030008000000000000131",
              token="0",gameDirectory=str(game),nativesDirectory=str(game/"natives"),executablePath=str(args.java),
              jvmArguments=["-Xmx900M","-Xms128M","-XX:ActiveProcessorCount=2",f"-Dsalasasa.qa.tableStatus={role}",
                            f"-Dsalasasa.qa.accounts={accounts}",f"-Dsalasasa.qa.report={out}",f"-Dsalasasa.qa.port={net}",
                            f"-Dsalasasa.endpoint=ws://127.0.0.1:{api}/game",f"-Dsalasasa.tableEndpoint=http://127.0.0.1:{api}/game/minecraft-table"])
    (game/"options.txt").write_text("lang:zh_cn\nonboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\nmaxFps:24\nenableVsync:false\nrenderDistance:4\nsimulationDistance:5\n")
    if getattr(args,"library_only",False):
        opts["jvmArguments"].append("-Dsalasasa.qa.libraryOnly=true")
    cmd=get_minecraft_command(profile,str(args.minecraft),opts)
    cmd.extend(["--quickPlayMultiplayer",f"127.0.0.1:{net}"] if role=="observer" else ["--quickPlaySingleplayer","TableStatus"])
    cmd.extend(["--width","1080","--height","648"])
    argfile=game/"client.args"
    argfile.write_text("\n".join('"'+arg.replace("\\","/").replace('"','\\"')+'"' for arg in cmd[1:]),encoding="utf8")
    return run_process([args.java,"@"+str(argfile)],game,game/"run.log")


def run(a):
    root=Path(__file__).resolve().parents[2]
    for key in ("stage","output","java","minecraft","mod","test_mod"):
        setattr(a,key,getattr(a,key).resolve())
    out=a.output;out.mkdir(parents=True,exist_ok=False)
    stage=a.stage
    ports=json.loads((stage/"ports.json").read_text())
    api,pg=ports["api"],ports["pg"]
    source=Path(ports["pgdata"]).resolve()
    if source.parent!=stage or not (source/"PG_VERSION").is_file() or (source/"postmaster.pid").exists():
        raise RuntimeError("Requires a stopped, private QA cluster inside the supplied stage")
    conf=ast.parse((stage/"open_mahjong_server/server/local_config.py").read_text())
    vals={n.targets[0].id:n.value.value for n in ast.walk(conf) if isinstance(n,ast.Assign) and isinstance(n.targets[0],ast.Name) and isinstance(n.value,ast.Constant)}
    if (vals.get("host"),vals.get("user"),vals.get("port"))!=("127.0.0.1","mc_test",pg):
        raise RuntimeError("Requires the loopback QA database configuration")
    if endpoint_open(api) or endpoint_open(pg):raise RuntimeError("QA ports already in use")
    data=out/"pg";shutil.copytree(source,data)
    pgbin=Path("C:/Program Files/PostgreSQL/17/bin")
    accounts=stage/"capture-users.json"
    if not accounts.is_file():raise RuntimeError("Missing synthetic test identities")
    with socket.socket() as sock:
        sock.bind(("127.0.0.1",0));net=sock.getsockname()[1]
    env=dict(os.environ,MAHJONG_CPU_BUDGET="1",BOT_CPU_WORKERS="1",BOT_CPU_EXECUTOR="thread")
    postgres=run_process([pgbin/"postgres.exe","-D",data,"-h","127.0.0.1","-p",str(pg)],out,out/"pg.log")
    api_server=None;clients=[];peer=None
    try:
        wait(lambda:endpoint_open(pg),[postgres],35,"PostgreSQL ready")
        api_server=run_process([root.parent/"open_mahjong_server/.venv/Scripts/python.exe","-B","-m","uvicorn","server.server:app","--host","127.0.0.1","--port",str(api)],stage/"open_mahjong_server",out/"api.log",env)
        wait(lambda:endpoint_open(api),[api_server],90,"private API ready")
        world(out/"host/saves/TableStatus",a.minecraft)
        if a.library:
            peer=run_process([root.parent/"open_mahjong_server/.venv/Scripts/python.exe","-B",root/"tools/qa/lobby_library_peer.py",stage,out,str(api)],out,out/"peers.log")
            wait(lambda:(out/"record-id").is_file(),[api_server,peer],45,"private cloud record")
            clients.append(client("library",a,out,out/"host",api,net,accounts))
            wait(lambda:(out/"done").is_file(),clients,550,"real queue, cloud record and live delayed spectator")
            if getattr(a,"library_only",False):
                gid=(out/"live-id").read_bytes().strip()
                def left_game():
                    lines=[line for line in (out/"api.log").read_bytes().splitlines() if gid in line]
                    requests=[line for line in lines if b"/add_spectator'" in line or b"/remove_spectator'" in line]
                    return len(requests)>=2 and b"/add_spectator'" in requests[-2] and b"/remove_spectator'" in requests[-1]
                wait(left_game,[api_server],10,"server removal of the delayed spectator")
            print((out/"done").read_text(),flush=True)
            return
        clients.append(client("host",a,out,out/"host",api,net,accounts))
        wait(lambda:(out/"listening").exists(),clients,180,"host table")
        clients.append(client("observer",a,out,out/"observer",api,net,accounts))
        wait(lambda:(out/"done").exists(),clients,260,"authenticated spectator frame")
        print((out/"published").read_text(),(out/"done").read_text(),flush=True)
    finally:
        (out/"stop").touch()
        for child in reversed(clients):
            try:child.wait(20)
            except subprocess.TimeoutExpired:child.terminate();child.wait()
        if peer is not None:
            try:peer.wait(10)
            except subprocess.TimeoutExpired:peer.terminate();peer.wait()
        if api_server and api_server.poll() is None:api_server.terminate();api_server.wait()
        if postgres.poll() is None:
            subprocess.run([pgbin/"pg_ctl.exe","-D",data,"-m","fast","-w","stop"],stdout=subprocess.DEVNULL)
            postgres.wait(20)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--library",action="store_true")
    parser.add_argument("--library-only",action="store_true",help="Skip the ranked UI after exercising records and delayed spectating")
    for name in ("stage","output","java","minecraft","mod","test-mod"):
        parser.add_argument("--"+name,type=Path,required=True)
    run(parser.parse_args())
