#!/usr/bin/env python3
"""Publish built release JARs in build/release/ to CurseForge Upload API.

Zero third-party dependencies. Reads CURSEFORGE_TOKEN from environment.
Supports --dry-run to inspect every payload without uploading.
"""

from __future__ import annotations

import argparse
import json
import mimetypes
import os
import re
import sys
import urllib.error
import urllib.request
import uuid
from pathlib import Path

API_BASE = "https://minecraft.curseforge.com"
USER_AGENT = "xelnagamiao/mod-publisher (https://github.com/xelnagamiao)"
JAR_RE = re.compile(r"^(?P<artifact>.+)-(?P<ver>[^+]+)\+mc(?P<mc>.+)-(?P<loader>fabric|forge|neoforge)\.jar$")


def build_multipart(fields: list[tuple[str, str]], files: list[tuple[str, str, bytes, str]]) -> tuple[bytes, str]:
    boundary = f"----CurseForgeBoundary{uuid.uuid4().hex}"
    chunks: list[bytes] = []
    for name, value in fields:
        chunks.append(f"--{boundary}\r\n".encode())
        chunks.append(f'Content-Disposition: form-data; name="{name}"\r\n\r\n'.encode())
        chunks.append(value.encode("utf-8"))
        chunks.append(b"\r\n")
    for name, filename, content, content_type in files:
        chunks.append(f"--{boundary}\r\n".encode())
        chunks.append(f'Content-Disposition: form-data; name="{name}"; filename="{filename}"\r\n'.encode())
        chunks.append(f"Content-Type: {content_type}\r\n\r\n".encode())
        chunks.append(content)
        chunks.append(b"\r\n")
    chunks.append(f"--{boundary}--\r\n".encode())
    return b"".join(chunks), f"multipart/form-data; boundary={boundary}"


def fetch_game_versions(token: str) -> dict[str, int]:
    """Return mapping from version name (e.g. '1.21.1', 'Fabric', 'Forge', 'NeoForge', 'Client', 'Server') to CurseForge ID."""
    req = urllib.request.Request(
        f"{API_BASE}/api/game/versions",
        headers={"X-Api-Token": token, "User-Agent": USER_AGENT},
    )
    with urllib.request.urlopen(req, timeout=30) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    mapping: dict[str, int] = {}
    if isinstance(data, list):
        for item in data:
            if isinstance(item, dict) and "name" in item and "id" in item:
                mapping[str(item["name"])] = int(item["id"])
    return mapping


def loader_tag_name(loader: str) -> str:
    return {"fabric": "Fabric", "forge": "Forge", "neoforge": "NeoForge"}[loader]


def main() -> int:
    parser = argparse.ArgumentParser(description="Publish release JARs to CurseForge.")
    parser.add_argument("--project-id", default=os.environ.get("CURSEFORGE_PROJECT_ID", ""), help="CurseForge numeric Project ID")
    parser.add_argument("--release-dir", default="build/release", help="Directory containing built JARs")
    parser.add_argument("--release-type", default="release", choices=["release", "beta", "alpha"])
    parser.add_argument("--changelog", default="Automated release.", help="Changelog markdown text")
    parser.add_argument("--changelog-file", help="Path to markdown file for changelog")
    parser.add_argument("--dry-run", action="store_true", help="Print payloads without uploading")
    args = parser.parse_args()

    if not args.project_id:
        print("Error: --project-id or CURSEFORGE_PROJECT_ID is required.", file=sys.stderr)
        return 1

    token = os.environ.get("CURSEFORGE_TOKEN", "").strip()
    if not args.dry_run and not token:
        print("Error: CURSEFORGE_TOKEN environment variable is required (unless --dry-run).", file=sys.stderr)
        return 1

    changelog = args.changelog
    if args.changelog_file:
        changelog = Path(args.changelog_file).read_text(encoding="utf-8")

    release_dir = Path(args.release_dir)
    jars = sorted(release_dir.glob("*.jar"))
    if not jars:
        print(f"Error: no JAR files found in {release_dir}", file=sys.stderr)
        return 1

    version_ids: dict[str, int] = {}
    if token and not args.dry_run:
        version_ids = fetch_game_versions(token)

    uploaded = 0
    skipped = 0
    failed = 0

    for jar in jars:
        match = JAR_RE.match(jar.name)
        if not match:
            print(f"Skipping unrecognized JAR name: {jar.name}")
            skipped += 1
            continue

        ver = match.group("ver")
        mc = match.group("mc")
        loader = match.group("loader")
        display_name = f"{ver} ({mc} {loader.title()})"
        loader_name = loader_tag_name(loader)

        if args.dry_run:
            metadata = {
                "displayName": display_name,
                "releaseType": args.release_type,
                "changelog": changelog,
                "changelogType": "markdown",
                "gameVersions": [mc, loader_name, "Client", "Server"],
            }
            if loader == "fabric":
                metadata["relations"] = {"projects": [{"slug": "fabric-api", "type": "requiredDependency"}]}
            print(f"[DRY-RUN] Would upload {jar.name} -> {json.dumps(metadata, ensure_ascii=False)}")
            uploaded += 1
            continue

        gv_ids: list[int] = []
        missing: list[str] = []
        for label in (mc, loader_name, "Client", "Server"):
            vid = version_ids.get(label)
            if vid is not None:
                gv_ids.append(vid)
            elif label in (mc, loader_name):
                missing.append(label)

        if missing:
            print(f"Skipping {jar.name}: CurseForge version tag(s) not found: {', '.join(missing)}")
            skipped += 1
            continue

        metadata = {
            "displayName": display_name,
            "releaseType": args.release_type,
            "changelog": changelog,
            "changelogType": "markdown",
            "gameVersions": gv_ids,
        }
        if loader == "fabric":
            metadata["relations"] = {"projects": [{"slug": "fabric-api", "type": "requiredDependency"}]}

        ctype = mimetypes.guess_type(jar.name)[0] or "application/java-archive"
        body, content_type = build_multipart(
            fields=[("metadata", json.dumps(metadata, ensure_ascii=False))],
            files=[("file", jar.name, jar.read_bytes(), ctype)],
        )
        req = urllib.request.Request(
            f"{API_BASE}/api/projects/{args.project_id}/upload-file",
            data=body,
            method="POST",
            headers={
                "X-Api-Token": token,
                "User-Agent": USER_AGENT,
                "Content-Type": content_type,
            },
        )
        try:
            with urllib.request.urlopen(req, timeout=120) as resp:
                result = json.loads(resp.read().decode("utf-8"))
                print(f"[OK] Uploaded {jar.name} -> file id {result.get('id')}")
                uploaded += 1
        except urllib.error.HTTPError as exc:
            detail = exc.read().decode("utf-8", errors="replace")
            print(f"[FAIL] {jar.name}: HTTP {exc.code} {detail}", file=sys.stderr)
            failed += 1

    print(f"Summary: uploaded={uploaded}, skipped={skipped}, failed={failed}")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
