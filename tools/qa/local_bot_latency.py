"""Compare two real Minecraft products using an identical seed, UI, bot roster and isolated worlds."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("before", "after", "test-jar", "minecraft", "java", "gradle-home", "output"):
        parser.add_argument("--" + name, type=Path, required=True)
    args = parser.parse_args()
    root = args.output.resolve()
    root.mkdir(parents=True)
    env = os.environ.copy()
    env["JAVA_TOOL_OPTIONS"] = "-Dsalasasa.localBotTiming=true"
    env["SALASASA_CAPTURE_SCENES"] = "01-sit"
    metrics = {}
    for label, product in (("before", args.before), ("after", args.after)):
        stage = root / label
        mods = stage / "artifacts"
        mods.mkdir(parents=True)
        shutil.copy2(product, mods)
        shutil.copy2(args.test_jar, mods)
        client = stage / "client"
        for sample in ("cold", "warm"):
            print(label, sample, time.strftime("%H:%M:%S"), flush=True)
            if sample == "cold":
                log = client / "capture.log"
                cmd = [sys.executable, str(Path(__file__).with_name("seat_capture.py")),
                       "--workflow", "bots", "--minecraft", str(args.minecraft.resolve()),
                       "--java", str(args.java.resolve()), "--gradle-home", str(args.gradle_home.resolve()),
                       "--artifacts", str(mods), "--output", str(client), "--scenes", "01-sit"]
                subprocess.run(cmd, env=env, check=True)
            else:
                log = client / "warm.log"
                with log.open("w", encoding="utf8") as out:
                    subprocess.run([str(args.java.resolve()), "@" + str(client / "game.args")],
                                   env=env, cwd=client, stdout=out, stderr=out, check=True,
                                   creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
            report = (client / "local-bot-timing.txt").read_text(encoding="utf8")
            if "no gameplay commands sent" not in report:
                raise ValueError(report)
            (stage / (sample + ".txt")).write_text(report, encoding="utf8")
            match = re.search(r"LOCAL_BOT_TIMING click (\d+) (\[.*\])", log.read_text(encoding="utf8", errors="replace"))
            assert match and json.loads(match[2])[3]["botKind"] == 3, "The high-performance bot must sit east"
            click = int(match[1])
            runtime = next((client / "config" / "salasasa" / "runtimes").glob("*/python.exe")).parent
            files = [f.stat().st_birthtime for f in runtime.rglob("*") if f.is_file()]
            metrics[label + "-" + sample] = dict(report=report,
                unpack_first_file_relative_ms=round(min(files)*1000)-click,
                unpack_last_file_relative_ms=round(max(files)*1000)-click)
            print(json.dumps(metrics[label + "-" + sample]), flush=True)
            (root / "metrics.json").write_text(json.dumps(metrics, indent=2), encoding="utf8")


if __name__ == "__main__":
    run()
