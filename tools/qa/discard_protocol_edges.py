"""Run the offline physical-copy and click-protocol matrix on an exact remapped release JAR."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess


def run(args):
    repo = Path(__file__).resolve().parents[2]
    out = args.output.resolve()
    out.mkdir(exist_ok=True, parents=True)
    classes = out / "probe-classes"
    classes.mkdir(exist_ok=True)
    java = args.java.resolve(strict=True)
    javac = java.with_name("javac" + java.suffix)
    artifact = args.release_jar.resolve(strict=True)
    sha = hashlib.sha256(artifact.read_bytes()).hexdigest()
    if args.sha256 and sha != args.sha256.lower():
        raise ValueError("Unexpected release SHA-256")
    lines = args.minecraft_args.read_text(encoding="utf-8-sig").splitlines()
    # Reuse the dependency classpath only. No account arguments or login are used.
    lines = [line.strip().strip('"') for line in lines]
    libs = lines[lines.index("-cp") + 1]
    classpath = os.pathsep.join(map(str, [classes, artifact, args.gson.resolve(strict=True),
                                args.intermediary.resolve(strict=True), libs]))
    sink = out / "SalasasaClient.java"
    # The release PlayBoard is unmodified. Replace only its network/UI owner during this JVM run.
    sink.write_text("""package cn.satori.mahjong.client;
import com.google.gson.JsonObject;
public final class SalasasaClient {
    public boolean online, spectator;
    public JsonObject sent;
    public void action(JsonObject request) {
        if (sent != null) throw new AssertionError("Two commands for one input");
        sent = request.deepCopy();
    }
    public void update() {}
}
""", encoding="utf-8")

    def invoke(executable, params):
        file = out / (executable.stem + ".args")
        file.write_text("\n".join('"' + str(p).replace("\\", "/").replace('"', '\\"') + '"'
                                  for p in params), encoding="utf-8")
        subprocess.run([executable, "@" + str(file)], check=True)

    invoke(javac, ["--release", "21", "-proc:none", "-encoding", "UTF-8", "-cp", classpath,
                   "-d", classes, sink, *[repo / "tools/qa" / name for name in
                                       ("DiscardClickProbe.java","DiscardProtocolEdges.java","MixedSeatMatrix.java")]])
    vm_args = ["-Xmx300m", "-XX:ActiveProcessorCount=1"]
    if args.agent:
        jacoco = args.exec_file.resolve() if args.exec_file else out / "discard.exec"
        vm_args.append(f"-javaagent:{args.agent.resolve(strict=True)}=destfile={jacoco},append=false,"
                       "includes=cn.salasasa.local.*:cn.satori.mahjong.client.PlayBoard*:cn.salasasa.platform.SalasasaProtocol")
    invoke(java, [*vm_args, "-cp", classpath, "cn.salasasa.local.DiscardProtocolEdges", out])
    (out / "release.json").write_text(json.dumps({"file": artifact.name, "sha256": sha}, indent=2),
                                      encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ("release-jar","java","gson","intermediary","minecraft-args","output"):
        parser.add_argument("--" + key, type=Path, required=True)
    parser.add_argument("--sha256")
    parser.add_argument("--agent", type=Path)
    parser.add_argument("--exec-file", type=Path)
    run(parser.parse_args())
