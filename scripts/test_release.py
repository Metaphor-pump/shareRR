import hashlib
import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import release


class ReleaseTest(unittest.TestCase):
    def test_tag_requires_exactly_one_digest(self):
        sha = "a" * 64
        self.assertEqual(sha, release.tagged_digest(f"ShareRR\n\nSHA256: {sha}"))
        for message in ["", "SHA256: short", f"SHA256: {sha}\nSHA256: {sha}"]:
            with self.assertRaises(SystemExit):
                release.tagged_digest(message)

    def test_drafts_only_allow_the_apk_and_its_checksum(self):
        apk = "ShareRR-0.8.15.apk"
        draft = dict(draft=True, prerelease=False, assets=[dict(name=apk, state="uploaded")])
        self.assertIn(apk, release.draft_assets(draft, apk))
        for change in [dict(draft=False), dict(prerelease=True), dict(assets=[]),
                       dict(assets=[dict(name=apk, state="new")]),
                       dict(assets=draft["assets"] + [dict(name="extra", state="uploaded")])]:
            with self.assertRaises(SystemExit):
                release.draft_assets({**draft, **change}, apk)

    def test_reject_wrong_version_debug_and_foreign_certificate(self):
        info = "package: name='dev.sharerr' versionCode='29' versionName='0.8.15' targetSdkVersion='37'"
        for first in [info.replace("'29'", "'30'"), info + "\napplication-debuggable", info]:
            with patch.object(release, "tool", side_effect=str), \
                 patch.object(release, "output", side_effect=[first, "certificate SHA-256 digest: 123"]), \
                 self.assertRaises(SystemExit):
                release.check_apk(Path("bad.apk"), "0.8.15", "29")

    def test_only_publish_after_verification(self):
        sha = hashlib.sha256(b"apk").hexdigest()
        tag = "v0.8.15"
        draft = dict(id=3, tag_name=tag, draft=True, prerelease=False, upload_url="https://uploads.github.com/test{?name}",
                     assets=[dict(name="ShareRR-0.8.15.apk", id=4, state="uploaded")])
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, {
            "APK_VERSION": "0.8.15", "APK_CODE": "29", "GITHUB_REF": "refs/tags/" + tag,
            "GITHUB_REPOSITORY": "test/repo", "GITHUB_STEP_SUMMARY": str(Path(tmp) / "summary")
        }):
            for contents in [b"changed", b"apk"]:
                calls = []

                def fake_run(*cmd, **kwargs):
                    if "stdout" in kwargs:
                        kwargs["stdout"].write(contents)
                    else:
                        self.assertIn("POST", cmd)
                        checksum = cmd[cmd.index("--input") + 1]
                        self.assertEqual(checksum.read_text(), f"{sha}  ShareRR-0.8.15.apk\n")
                        calls.append("checksum")

                def fake_output(*cmd):
                    if cmd[0] == "git":
                        return f"SHA256: {sha}" if "tag" in cmd else "commit"
                    if "--paginate" in cmd:
                        return json.dumps([[draft]])
                    self.assertIn("PATCH", cmd)
                    calls.append("published")
                    return json.dumps(dict(tag_name=tag, draft=False, html_url="https://github.com/test/repo"))

                with patch.object(release, "run", fake_run), patch.object(release, "output", fake_output), \
                     patch.object(release, "check_apk", side_effect=lambda *_: calls.append("verified")):
                    if contents == b"apk":
                        release.finalize()
                        self.assertEqual(calls, ["verified", "checksum", "published"])
                    else:
                        with self.assertRaises(SystemExit):
                            release.finalize()
                        self.assertEqual(calls, [])


if __name__ == "__main__":
    unittest.main()
