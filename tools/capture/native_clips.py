"""Instrument a disposable upstream Satori checkout's native game test and encode its sampled frames."""
from argparse import ArgumentParser
from pathlib import Path
import subprocess
import re

SCENES = {
    "sit without a personal login": "01-seat",
    "switch physical table to Sichuan": "02-change-rule",
    "open help for Sichuan table": "03-rule-help",
    "length changes without flicker": "04-round-length",
    "add AI 0": "05-fill-seat",
    "ready automatically starts": "06-ready-deal",
    "active hand and decisions stay stable while pending": "07-hand-action",
    "leave active game": "08-leave",
    "highlight active physical table": "09-highlight",
    "rejoin same active game": "10-rejoin",
    "finish fixture match": "11-result",
    "confirm whole match": "12-confirm",
}


def prepare(checkout):
    fixture = checkout / "src/testFixtures/java/cn/satori/mahjong/client/HostedInteractionChecks.java"
    fixture_text = fixture.read_text(encoding="utf8")
    # Rejoin first shows a read-only lobby, then asynchronously receives its live controls.
    fixture_text = fixture_text.replace('"rejoin preparation",\n                        this::lobby,',
        '"rejoin preparation",\n                        () -> lobby() && !buttons("create.hanchan").isEmpty() && button("create.hanchan").active,')
    fixture.write_text(fixture_text, encoding="utf8")
    target = checkout / "src/gametest/java/cn/satori/mahjong/client/HostedTableGameTest.java"
    text = target.read_text(encoding="utf8")
    original_loop = 'for (var step : checks.steps()) {'
    clipboard_skip = 'if (step.name().contains("feedback")) continue;'
    if clipboard_skip not in text:
        text = text.replace(original_loop, original_loop + '\n                    ' + clipboard_skip)
    if "captureBurst(" in text:
        target.write_text(configure_recording(text), encoding="utf8")
        return
    anchor = "context.runOnClient(mc -> step.action().run());"
    if text.count(anchor) != 1: raise ValueError("Expected the upstream native interaction loop")
    entries = ",\n".join(f'java.util.Map.entry("{name}", "{slug}")' for name, slug in SCENES.items())
    class_declaration = "public final class HostedTableGameTest implements FabricClientGameTest {"
    helper = """
    private static final java.util.Map<String, String> CLIPS = java.util.Map.ofEntries(ENTRIES);

    private static void captureBurst(ClientGameTestContext context, String step, int start, int end) {
        String slug = CLIPS.get(step);
        if (slug == null) return;
        for (int frame = start; frame < end; frame++) {
            context.waitTicks(2);
            context.takeScreenshot("clip-" + slug + "-" + String.format(java.util.Locale.ROOT, "%04d", frame));
        }
    }
""".replace("ENTRIES", entries)
    text = text.replace(class_declaration, class_declaration + helper)
    text = text.replace(anchor, 'captureBurst(context, step.name(), 0, 6);\n                    ' +
                        anchor + '\n                    captureBurst(context, step.name(), 6, 32);')
    target.write_text(configure_recording(text), encoding="utf8")


def configure_recording(text):
    anchor = "if (slug == null) return;"
    if "SALASASA_CLIP_FIRST" not in text:
        text = text.replace(anchor, anchor + '\n        if (Integer.parseInt(slug.substring(0, 2)) < Integer.parseInt(System.getenv().getOrDefault("SALASASA_CLIP_FIRST", "1"))) return;')
    anchor = 'captureBurst(context, step.name(), 6, 32);'
    if 'if (!step.name().equals("ready automatically starts"))' in text:
        return text
    # The upstream game test checks the opening animation immediately after "ready".
    return text.replace(anchor, 'if (!step.name().equals("ready automatically starts")) ' + anchor +
        '\n                    if (step.name().equals("capture-hosted-game")) captureBurst(context,"ready automatically starts",6,32);')


def encode(source, dest, ffmpeg, selected=None, minimum=None):
    dest.mkdir(parents=True, exist_ok=True)
    groups = {}
    for path in sorted(source.rglob("*clip-*.png")):
        match = re.fullmatch(r"(?:\d+_)?clip-([\w-]+)-(\d{4})", path.stem)
        if match and (not selected or match[1] in selected):
            groups.setdefault(match[1], {})[int(match[2])] = path
    for slug, indexed in groups.items():
        frames = [indexed[i] for i in sorted(indexed)]
        if not frames:
            continue
        expected = len(frames) if minimum else 32
        if (minimum and len(frames) < minimum) or sorted(indexed) != list(range(expected)):
            print(f"Skipping incomplete recording {slug}: {len(frames)} frames")
            continue
        path = dest / (slug + ".mp4")
        subprocess.run([str(ffmpeg), "-hide_banner", "-loglevel", "error", "-y", "-f", "image2pipe",
                        "-framerate", "10", "-i", "pipe:0",
                        "-vf", "scale=960:-2", "-c:v", "libx264", "-threads", "2", "-crf", "20",
                        "-pix_fmt", "yuv420p", "-movflags", "+faststart", str(path)], check=True,
                       input=b"".join(frame.read_bytes() for frame in frames))
        print(path)


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="mode", required=True)
    commands.add_parser("prepare").add_argument("upstream_checkout", type=Path)
    enc = commands.add_parser("encode")
    for name in ("screenshots", "clips", "ffmpeg"):
        enc.add_argument(name, type=Path)
    enc.add_argument("--only", nargs="+", help="Replace just these named clips after a UI change.")
    enc.add_argument("--min-frames",type=int,help="Accept a variable-length native sample once all sequential frames are present")
    args = parser.parse_args()
    if args.mode == "prepare":
        prepare(args.upstream_checkout)
    else:
        encode(args.screenshots, args.clips, args.ffmpeg, args.only, args.min_frames)

