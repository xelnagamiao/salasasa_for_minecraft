"""Reuse a completed vanilla remap in isolated native QA clients of the same Fabric profile."""
import errno
import os
from pathlib import Path
import shutil


def seed_vanilla_remap(game, profile):
    configured = os.environ.get("SALASASA_QA_VANILLA_REMAP")
    if not configured:
        return
    loader, minecraft = profile.removeprefix("fabric-loader-").split("-", 1)
    cache_key = f"minecraft-{minecraft}-{loader}"
    source = Path(configured).resolve(strict=True)
    if source.name != "client-intermediary.jar" or source.parent.name != cache_key:
        raise ValueError(f"Expected a completed {cache_key} vanilla Fabric client remap")
    destination = game / ".fabric" / "remappedJars" / cache_key / source.name
    destination.parent.mkdir(parents=True, exist_ok=True)
    try:
        os.link(source, destination)
    except FileExistsError:
        if not destination.samefile(source):
            raise
    except OSError as error:
        if error.errno != errno.EXDEV and getattr(error, "winerror", None) not in (1, 17, 50):
            raise
        shutil.copy2(source, destination)

