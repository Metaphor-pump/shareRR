"""Build and sign on the maintainer's machine. Verify and publish on GitHub."""
import argparse
import hashlib
import json
import os
import re
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "app/build/outputs/apk/release"
DIST = ROOT / "build/publication"
APP_ID = "dev.sharerr"
# Public fingerprint of the certificate used by existing installations.
CERT = "0e3db03fb2b215e0c9d7433c7bf68ee5c9eaa43be06edd86ddd912de8c21b3f8"


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def output(*cmd):
    return subprocess.check_output(cmd, text=True).strip()


def run(*cmd, **kwargs):
    subprocess.run(cmd, check=True, **kwargs)


def tool(name):
    sdk = os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
    if not sdk:
        local = ROOT / "local.properties"
        if local.exists():
            sdk = next((s[8:] for s in local.read_text().splitlines() if s.startswith("sdk.dir=")), None)
    require(sdk, "Set ANDROID_HOME or sdk.dir in local.properties")
    return Path(sdk) / "build-tools/37.0.0" / name


def metadata():
    data = json.loads((OUTPUT / "output-metadata.json").read_text())
    require(data["variantName"] == "release" and data["applicationId"] == APP_ID, "Wrong build variant")
    item, = data["elements"]
    version = item["versionName"]
    require(re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version), "Expected x.y.z")
    return version, str(item["versionCode"]), OUTPUT / item["outputFile"]


def digest(path):
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def check_apk(apk, version, code):
    info = output(tool("aapt"), "dump", "badging", apk)
    expected = f"package: name='{APP_ID}' versionCode='{code}' versionName='{version}' "
    require(info.startswith(expected) and "application-debuggable" not in info, "Wrong package, version or build type")
    certs = output(tool("apksigner"), "verify", "--print-certs", apk)
    fingerprints = re.findall(r"certificate SHA-256 digest: ([0-9a-f]+)", certs)
    require(set(fingerprints) == {CERT}, "Signing certificate differs from existing installs")
    run(tool("zipalign"), "-c", "4", apk)
    return digest(apk)


def local_release(mode, offline):
    require(not output("git", "status", "--porcelain"), "Commit your changes before preparing the release")
    commit = output("git", "rev-parse", "HEAD")
    if mode != "tag":
        run("./gradlew", *(["--offline"] if offline else []), ":app:assembleRelease")
    version, code, unsigned = metadata()
    tag = "v" + version
    apk = DIST / f"ShareRR-{version}.apk"
    stamp = DIST / f"{tag}.json"
    if mode != "tag":
        DIST.mkdir(parents=True, exist_ok=True)
        # Private distribution keeps the original local Android debug certificate.
        # The key itself never goes to Actions, the draft, or Git.
        keystore = Path(os.getenv("ANDROID_USER_HOME", Path.home() / ".android")) / "debug.keystore"
        require(keystore.is_file(), "Original signing keystore is missing")
        run(tool("apksigner"), "sign", "--ks", keystore, "--ks-key-alias", "androiddebugkey",
            "--ks-pass", "env:ANDROID_DEBUG_STORE_PASSWORD", "--v4-signing-enabled", "false",
            "--out", apk, unsigned, env={**os.environ, "ANDROID_DEBUG_STORE_PASSWORD": "android"})
    sha = check_apk(apk, version, code)
    prepared = {"commit": commit, "sha256": sha}
    if mode == "tag":
        require(json.loads(stamp.read_text()) == prepared, "APK or commit changed after preparation")
    else:
        stamp.write_text(json.dumps(prepared) + "\n")
    print(f"{tag} ({code})  {sha}  {apk}", flush=True)
    if mode == "prepare":
        return
    require(output("git", "rev-parse", "origin/main") == commit, "Push main before tagging")
    require(not output("git", "tag", "--list", tag), "Tag already exists")
    require(not output("git", "ls-remote", "origin", f"refs/tags/{tag}"), "Remote tag already exists")
    if mode == "publish":
        run("gh", "release", "create", tag, apk, "--draft", "--target", commit,
            "--title", f"ShareRR {version}", "--notes-file", f"releases/{tag}.md")
    run("git", "tag", "-a", tag, "-m", f"ShareRR {version}\n\nSHA256: {sha}", commit)
    run("git", "push", "origin", f"refs/tags/{tag}")


def tagged_digest(message):
    matches = re.findall(r"^SHA256: ([a-f0-9]{64})$", message, re.MULTILINE)
    require(len(matches) == 1, "Use scripts/release.py to create the annotated release tag")
    return matches[0]


def draft_assets(release, filename):
    require(release["draft"] and not release["prerelease"], "Only an unpublished release draft may be published")
    assets = {a["name"]: a for a in release["assets"]}
    require(set(assets) in ({filename}, {filename, filename + ".sha256"}), "Unexpected draft attachments")
    require(all(a["state"] == "uploaded" for a in assets.values()), "Incomplete attachment")
    return assets


def finalize():
    version, code = os.environ["APK_VERSION"], os.environ["APK_CODE"]
    tag = "v" + version
    ref = f"refs/tags/{tag}"
    require(os.environ["GITHUB_REF"] == ref, "Tag and APK version differ")
    require(output("git", "rev-parse", ref + "^{commit}") == output("git", "rev-parse", "HEAD"), "Tag moved")
    expected = tagged_digest(output("git", "tag", "-l", tag, "--format=%(contents)"))
    endpoint = f'repos/{os.environ["GITHUB_REPOSITORY"]}/releases'
    pages = json.loads(output("gh", "api", "--paginate", "--slurp", endpoint))
    matches = [r for page in pages for r in page if r["tag_name"] == tag]
    require(len(matches) == 1, f"Expected one draft release for {tag}")
    release = matches[0]
    filename = f"ShareRR-{version}.apk"
    assets = draft_assets(release, filename)
    with tempfile.TemporaryDirectory() as folder:
        apk = Path(folder) / filename
        with apk.open("wb") as target:
            run("gh", "api", "-H", "Accept: application/octet-stream",
                f'{endpoint}/assets/{assets[filename]["id"]}', stdout=target)
        require(digest(apk) == expected, "Draft APK differs from the signed file recorded in the tag")
        check_apk(apk, version, code)
        checksum = apk.with_suffix(".apk.sha256")
        checksum.write_text(f"{expected}  {filename}\n")
        if checksum.name in assets:
            require(assets[checksum.name]["digest"] == "sha256:" + digest(checksum), "Wrong existing checksum")
        else:
            url = release["upload_url"].split("{")[0]
            run("gh", "api", "--method", "POST", f"{url}?name={checksum.name}", "--input", checksum,
                "-H", "Content-Type: text/plain", "--silent")
    published = json.loads(output("gh", "api", "--method", "PATCH", f'{endpoint}/{release["id"]}',
                                  "-F", "draft=false"))
    require(not published["draft"] and published["tag_name"] == tag, "Release not published")
    print(published["html_url"])
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        print(f'[ShareRR {version}]({published["html_url"]}) · SHA-256 `{expected}`', file=summary)


def main():
    os.chdir(ROOT)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=["prepare", "tag", "publish", "check-build", "finalize"])
    parser.add_argument("--offline", action="store_true", help="Use cached Gradle dependencies")
    args = parser.parse_args()
    if args.command == "check-build":
        version, code, apk = metadata()
        require(apk.is_file(), "Release APK not found")
        if os.getenv("GITHUB_REF_TYPE") == "tag":
            require(os.environ["GITHUB_REF_NAME"] == "v" + version, "Tag and APK version differ")
        with open(os.environ["GITHUB_OUTPUT"], "a") as out:
            print(f"version={version}\ncode={code}", file=out)
    elif args.command == "finalize":
        finalize()
    else:
        local_release(args.command, args.offline)


if __name__ == "__main__":
    main()
