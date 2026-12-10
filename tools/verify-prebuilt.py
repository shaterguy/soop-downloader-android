#!/usr/bin/env python3
"""Validate a locally built unsigned APK against the canonical source checkout."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import zipfile


def require(condition, message):
    if not condition:
        raise SystemExit(message)


source = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
tree = subprocess.check_output(["git", "rev-parse", "HEAD^{tree}"], text=True).strip()
input_commit = os.environ["INPUT_COMMIT"]
expected_hash = os.environ["UNSIGNED_SHA256"]
require(re.fullmatch(r"[0-9a-f]{40}", input_commit), "Invalid input commit")
require(re.fullmatch(r"[0-9a-f]{64}", expected_hash), "Invalid unsigned SHA-256")
require(source == os.environ["GITHUB_SHA"], "Source checkout mismatch")
require(os.environ["GITHUB_REPOSITORY"] == "shaterguy/soop-downloader-android", "Wrong repository")
require(os.environ["GITHUB_REF"] == "refs/heads/main", "Only main may release")
require(os.environ["GITHUB_ACTOR"] == "shaterguy", "Only the owner may dispatch signing")
require(os.environ["GITHUB_TRIGGERING_ACTOR"] == "shaterguy", "Only the owner may rerun signing")

stage = Path(os.environ["RUNNER_TEMP"]) / "soop-prebuilt"
manifest = json.loads((stage / "build-input.json").read_text())
commit = json.loads((stage / "input-commit.json").read_text())
require(commit["sha"] == input_commit, "Input commit mismatch")
require([p["sha"] for p in commit["parents"]] == [source], "Input must be a direct child of the verified source")
require(manifest["schema"] == "soop-prebuilt-v1", "Unsupported input manifest")
require(manifest["source_sha"] == source and manifest["source_tree"] == tree, "Input source identity mismatch")
require(manifest["unsigned_sha256"] == expected_hash, "Input digest mismatch")
require(manifest["package"] == "com.shaterguy.soopdownloader", "Wrong package")
require(type(manifest["version_code"]) is int and manifest["version_code"] > 0, "Invalid version code")
require(re.fullmatch(r"\d+\.\d+\.\d+", manifest["version"]), "Not a stable version")
pin = Path("signing/certificate.sha256").read_text().strip()
require(manifest["certificate_sha256"] == pin, "Wrong signing lineage")
gradle = Path("app/build.gradle").read_text()
require(re.search(r"versionCode\s+(\d+)", gradle).group(1) == str(manifest["version_code"]), "Source version code mismatch")
require(re.search(r"versionName\s+'([^']+)'", gradle).group(1) == manifest["version"], "Source version name mismatch")

apk = stage / "unsigned.apk"
raw = apk.read_bytes()
require(hashlib.sha256(raw).hexdigest() == expected_hash, "Unsigned APK digest mismatch")
with zipfile.ZipFile(apk) as archive:
    require(archive.testzip() is None, "Corrupt APK")
    require({"AndroidManifest.xml", "classes.dex"}.issubset(archive.namelist()), "Invalid APK structure")
    require(not any(re.match(r"META-INF/.*\.(RSA|DSA|EC|SF)$", n, re.I) for n in archive.namelist()), "Input has a v1 signature")
    require(raw[archive.start_dir - 16:archive.start_dir] != b"APK Sig Block 42", "Input has an APK signing block")
badging = (stage / "package.txt").read_text()
for key, value in (("name", manifest["package"]), ("versionCode", str(manifest["version_code"])), ("versionName", manifest["version"])):
    require(re.search(r"\b" + key + r"='([^']*)'", badging).group(1) == value, "APK identity mismatch: " + key)

with open(os.environ["GITHUB_ENV"], "a") as output:
    for key, value in (("VERSION", manifest["version"]), ("VERSION_CODE", manifest["version_code"]), ("PACKAGE_ID", manifest["package"]), ("SOURCE_TREE", tree)):
        output.write(f"{key}={value}\n")
print(json.dumps({"source_sha": source, "source_tree": tree, "input_commit": input_commit,
                  "unsigned_sha256": expected_hash, "package": manifest["package"],
                  "version": manifest["version"], "version_code": manifest["version_code"],
                  "input_signature": "UNSIGNED_VERIFIED"}, sort_keys=True))
