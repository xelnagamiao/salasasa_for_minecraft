"""Encode a native game framebuffer sequence using its measured monotonic frame times."""

import argparse
import hashlib
import json
import re
import subprocess
import tempfile
from pathlib import Path

import imageio_ffmpeg


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def read(path):
    return json.loads(path.read_text(encoding="utf8"))


def encode(source, output, expected, visible_frame, meld_frame):
    jars = list((source / "client-0/mods").glob("salasasa-*.jar"))
    product = next(p for p in jars if "client-test" not in p.name)
    assert digest(product) == expected
    receipt = read(source / "verified-0.json")
    first = receipt["rounds"][0]
    assert first["dealer_first_visible"] and first["first_visible_rivers"][first["dealer"]] == 1
    assert first["dealer"] == first["first_authoritative_discard"]
    stamps = sorted(source.glob("clip-dealer-*-0.time.json"))
    assert len(stamps) == 36
    rows, public, methods = [], {}, set()
    for i, path in enumerate(stamps):
        assert path.name == f"clip-dealer-{i:03d}-0.time.json"
        stamp = read(path)
        methods.add(bool(stamp.get("single_pending_read")))
        png = path.with_name(path.name.replace(".time.json", ".png"))
        rows.append({"file": png.name, "sha256": digest(png),
                     **{key: stamp[key] for key in ("tick", "request_ns", "ready_ns")}})
        assert stamp["round"] == 1 and stamp["ready_ns"] >= stamp["request_ns"]
        for event in stamp["opening_actions"]:
            if {"action_tick", "action_player", "action_list"} <= event.keys():
                public[event["action_tick"]] = event
    ticks = [r["tick"] for r in rows]
    assert len(methods) == 1
    shutter = methods.pop()
    if shutter:
        assert all(a < b for a, b in zip(ticks, ticks[1:]))
    else:
        assert ticks == list(range(ticks[0], ticks[0] + len(rows)))
    timestamps = [round((r["request_ns"] - rows[0]["request_ns"]) / 1_000_000) for r in rows]
    assert all(a < b for a, b in zip(timestamps, timestamps[1:])), timestamps
    assert len({r["sha256"] for r in rows}) > 1
    opening = [x for _, x in sorted(public.items()) if "cut" in x["action_list"] and not x.get("is_claim")]
    assert opening and opening[0]["action_player"] == first["dealer"]
    image_hash = digest(source / "first-discard-1-0.png")
    matching = [n for n, row in enumerate(rows) if row["sha256"] == image_hash]
    assert matching, "The framebuffer sampled when the scene first reports a river is missing"
    ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        listing = Path(tmp) / "frames.ffconcat"
        lines = ["ffconcat version 1.0"]
        for idx, row in enumerate(rows):
            image = source.joinpath(row["file"]).as_posix().replace("'", "'\\''")
            lines += [f"file '{image}'", "option framerate 1000"]
            if idx + 1 < len(rows):
                lines.append(f"duration {(timestamps[idx+1]-timestamps[idx])/1000:.3f}")
        listing.write_text("\n".join(lines) + "\n", encoding="utf8")
        subprocess.run([ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-f", "concat",
                        "-safe", "0", "-i", str(listing), "-fps_mode", "vfr", "-enc_time_base", "1:1000",
                        "-c:v", "libx264", "-threads", "2", "-crf", "16", "-pix_fmt", "yuv420p",
                        "-video_track_timescale", "1000", "-movflags", "+faststart", str(output)], check=True)
    result = subprocess.run([ffmpeg, "-hide_banner", "-i", str(output), "-vf", "showinfo", "-f", "null", "-"],
                            capture_output=True, check=True)
    pts = [round(float(s) * 1000) for s in re.findall(r"\bpts_time:([\d.]+)", result.stderr.decode(errors="replace"))]
    assert pts == timestamps, (pts, timestamps)
    proof = {"productionSHA256": expected, "testSHA256": digest(next(p for p in jars if "client-test" in p.name)),
             "game": receipt["game"], "dealerSeat": first["dealer"], "dealerCut": opening[0],
             "openingEvents": list(public.values()), "firstVisibleRivers": first["first_visible_rivers"],
             "sceneSampleScreenshotSHA256": image_hash, "sceneSampleMatches": matching,
             "sceneSampleTiming": "MC can report the new scene while the previously submitted image is still on screen.",
             "singlePendingFramebufferRead": shutter,
             "clock": "Elapsed monotonic time at each native framebuffer read request, rounded to the nearest millisecond. "
                      "ready_ns records when MC supplied the pixels. The MP4 has one frame per sample.",
             "source": source.name, "frames": rows, "decodedPresentationMilliseconds": pts,
             "encodedFile": output.name, "encodedSHA256": digest(output)}
    if visible_frame is not None:
        assert 0 <= visible_frame < len(rows)
        proof["visualReview"] = {"firstFrameShowingDealerTile": visible_frame,
                                 "dealerTileAtMs": pts[visible_frame]}
    if meld_frame is not None:
        assert visible_frame is not None and visible_frame < meld_frame < len(rows)
        proof["visualReview"].update(firstFrameShowingNextSeatMeld=meld_frame, meldAtMs=pts[meld_frame])
    output.with_name(output.stem + "-video.json").write_text(
        json.dumps(proof, indent=2, ensure_ascii=False) + "\n", encoding="utf8")
    print("Confirmed", len(pts), "timestamped original frames,", pts[-1], "ms between first and last;",
          "scene-trigger screenshot in frame(s)", matching, flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--expected-sha", required=True)
    parser.add_argument("--visible-frame", type=int, help="First framebuffer manually verified to show the dealer tile")
    parser.add_argument("--meld-frame", type=int, help="First framebuffer manually verified to show the subsequent meld")
    args = parser.parse_args()
    encode(args.source.resolve(strict=True), args.output, args.expected_sha, args.visible_frame, args.meld_frame)
