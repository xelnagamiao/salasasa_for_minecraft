#!/usr/bin/env python3
"""Publish built release JARs in build/release/ to Modrinth API v2.

Zero third-party dependencies. Reads MODRINTH_TOKEN from environment.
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

API_BASE = "https://api.modrinth.com/v2"
FABRIC_API_PROJECT_ID = "P7dR8mSH"
USER_AGENT = "xelnagamiao/mod-publisher (https://github.com/xelnagamiao)"
JAR_RE = re.compile(r"^(?P<artifact>.+)-(?P<ver>[^+]+)\+mc(?P<mc>.+)-(?P<loader>fabric|forge|neoforge)\.jar$")


def build_multipart(fields: list[tuple[str, str]], files: list[tuple[str, str, bytes, str]]) -> tuple[bytes, str]:
    boundary = f"----ModrinthBoundary{uuid.uuid4().hex}"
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


def api_get(path: str, token: str | None = None) -> object:
    req = urllib.request.Request(f"{API_BASE}{path}", headers={"User-Agent": USER_AGENT})
    if token:
        req.add_header("Authorization", token)
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


def existing_version_numbers(project_id: str, token: str) -> set[str]:
    try:
        data = api_get(f"/project/{project_id}/version", token)
        if isinstance(data, list):
            return {str(item.get("version_number", "")) for item in data}
    except urllib.error.HTTPError as exc:
        print(f"Warning: could not list existing versions (HTTP {exc.code}); continuing.", file=sys.stderr)
    return set()


def supported_game_versions() -> set[str]:
    data = api_get("/tag/game_version")
    if isinstance(data, list):
        return {str(item["version"]) for item in data if isinstance(item, dict) and "version" in item}
    return set()


def main() -> int:
    parser = argparse.ArgumentParser(description="Publish release JARs to Modrinth.")
    parser.add_argument("--project-id", default=os.environ.get("MODRINTH_PROJECT_ID", ""), help="Modrinth Project ID")
    parser.add_argument("--release-dir", default="build/release", help="Directory containing built JARs")
    parser.add_argument("--version-type", default="release", choices=["release", "beta", "alpha"])
    parser.add_argument("--changelog", default="Automated release.", help="Changelog markdown text")
    parser.add_argument("--changelog-file", help="Path to markdown file for changelog")
    parser.add_argument("--dry-run", action="store_true", help="Print payloads without uploading")
    args = parser.parse_args()

    if not args.project_id:
        print("Error: --project-id or MODRINTH_PROJECT_ID is required.", file=sys.stderr)
        return 1

    token = os.environ.get("MODRINTH_TOKEN", "").strip()
    if not args.dry_run and not token:
        print("Error: MODRINTH_TOKEN environment variable is required (unless --dry-run).", file=sys.stderr)
        return 1

    changelog = args.changelog
    if args.changelog_file:
        changelog = Path(args.changelog_file).read_text(encoding="utf-8")

    release_dir = Path(args.release_dir)
    jars = sorted(release_dir.glob("*.jar"))
    if not jars:
        print(f"Error: no JAR files found in {release_dir}", file=sys.stderr)
        return 1

    valid_mc = supported_game_versions()
    already_published = set() if args.dry_run or not token else existing_version_numbers(args.project_id, token)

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
        version_number = f"{ver}+mc{mc}-{loader}"

        if valid_mc and mc not in valid_mc:
            print(f"Skipping {jar.name}: Minecraft version '{mc}' not listed on Modrinth.")
            skipped += 1
            continue

        if version_number in already_published:
            print(f"Skipping {jar.name}: version '{version_number}' already exists on Modrinth.")
            skipped += 1
            continue

        deps = []
        if loader == "fabric":
            deps.append({"project_id": FABRIC_API_PROJECT_ID, "dependency_type": "required"})

        payload = {
            "name": f"{ver} ({mc} {loader.title()})",
            "version_number": version_number,
            "changelog": changelog,
            "dependencies": deps,
            "game_versions": [mc],
            "version_type": args.version_type,
            "loaders": [loader],
            "featured": False,
            "project_id": args.project_id,
            "file_parts": ["primary"],
            "primary_file": "primary",
        }

        if args.dry_run:
            print(f"[DRY-RUN] Would upload {jar.name} -> {json.dumps(payload, ensure_ascii=False)}")
            uploaded += 1
            continue

        ctype = mimetypes.guess_type(jar.name)[0] or "application/java-archive"
        body, content_type = build_multipart(
            fields=[("data", json.dumps(payload, ensure_ascii=False))],
            files=[("primary", jar.name, jar.read_bytes(), ctype)],
        )
        req = urllib.request.Request(
            f"{API_BASE}/version",
            data=body,
            method="POST",
            headers={
                "Authorization": token,
                "User-Agent": USER_AGENT,
                "Content-Type": content_type,
            },
        )
        try:
            with urllib.request.urlopen(req, timeout=120) as resp:
                result = json.loads(resp.read().decode("utf-8"))
                print(f"[OK] Uploaded {jar.name} -> version id {result.get('id')}")
                uploaded += 1
        except urllib.error.HTTPError as exc:
            detail = exc.read().decode("utf-8", errors="replace")
            if exc.code == 400 and "already exists" in detail.lower():
                print(f"[SKIP] {jar.name}: version already exists on Modrinth.")
                skipped += 1
            else:
                print(f"[FAIL] {jar.name}: HTTP {exc.code} {detail}", file=sys.stderr)
                failed += 1

    print(f"Summary: uploaded={uploaded}, skipped={skipped}, failed={failed}")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
