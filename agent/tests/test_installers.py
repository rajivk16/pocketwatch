"""Static checks of the one-line installers: pinned to a release, checksum-verified, never sudo, never main."""
import re
import shutil
import subprocess
import unittest
from pathlib import Path

import support  # noqa: F401

SCRIPTS = Path(__file__).resolve().parents[2] / "scripts"
SHA256 = re.compile(r"[0-9a-f]{64}")


class Installers(unittest.TestCase):
    def read(self, name):
        return (SCRIPTS / name).read_text(encoding="utf-8")

    def test_both_carry_the_release_placeholders(self):
        for name in ("install.sh", "install.ps1"):
            text = self.read(name)
            for placeholder in ("__PW_VERSION__", "__PW_WHEEL_SHA256__", "__PW_LOCK_SHA256__"):
                self.assertIn(placeholder, text, name)

    def test_nothing_installs_from_a_branch(self):
        for name in ("install.sh", "install.ps1"):
            text = self.read(name)
            self.assertNotRegex(text, r"@main\b|/main/|refs/heads", name)
            self.assertNotIn("git+", text, name)

    def test_no_sudo_and_no_elevation(self):
        code = "\n".join(line for line in self.read("install.sh").splitlines() if not line.lstrip().startswith("#"))
        self.assertNotRegex(code, r"\bsudo\b")
        self.assertNotIn("RunAs", self.read("install.ps1"))

    def test_uv_itself_is_pinned_by_hash(self):
        sh = self.read("install.sh")
        self.assertRegex(sh, r'UV_VERSION="\d+\.\d+\.\d+"')
        self.assertRegex(sh, r'UV_INSTALLER_SHA256="[0-9a-f]{64}"')  # its script embeds the binaries' checksums
        self.assertLess(sh.index("UV_INSTALLER_SHA256\" ]"), sh.index('sh "$tmp_uv"'))
        ps = self.read("install.ps1")
        self.assertRegex(ps, r'\$UvVersion = "\d+\.\d+\.\d+"')
        self.assertEqual(len(SHA256.findall(ps.split("$UvZip")[1])), 2)  # x64 and arm64 zips, pinned
        self.assertNotRegex(ps, r"astral\.sh/uv/\$UvVersion")  # the release zip, not a script that checks nothing
        self.assertLess(ps.index("Test-Sha256 -Path $zip"), ps.index("Expand-Archive"))

    def test_every_download_is_verified_before_use(self):
        sh = self.read("install.sh")
        self.assertLess(sh.index("$PW_WHEEL_SHA256"), sh.index("uv tool install"))
        self.assertLess(sh.index("$PW_LOCK_SHA256"), sh.index("uv tool install"))
        ps = self.read("install.ps1")
        self.assertLess(ps.index("$PwWheelSha256)"), ps.index("uv tool install"))
        self.assertLess(ps.index("$PwLockSha256)"), ps.index("uv tool install"))

    def test_dependencies_are_installed_from_the_hashed_lock(self):
        for name in ("install.sh", "install.ps1"):
            text = self.read(name)
            self.assertIn("--require-hashes", text, name)
            self.assertIn("-c ", text.split("uv tool install")[1].splitlines()[0], name)  # exact versions too
            self.assertIn("uv tool uninstall pocketwatch", text, name)  # a mismatch leaves nothing behind

    def test_the_windows_installer_never_closes_the_pasted_shell(self):
        # `irm ... | iex` runs in the person's own window: `exit` would close it.
        code = [line for line in self.read("install.ps1").splitlines() if not line.lstrip().startswith("#")]
        self.assertFalse([line for line in code if re.search(r"(^|\s)exit(\s|$)", line)])

    @unittest.skipUnless(shutil.which("sh") or shutil.which("bash"), "no POSIX shell")
    def test_install_sh_parses(self):
        shell = shutil.which("sh") or shutil.which("bash")
        done = subprocess.run([shell, "-n", str(SCRIPTS / "install.sh")], capture_output=True, text=True)
        self.assertEqual(done.returncode, 0, done.stderr)

    @unittest.skipUnless(shutil.which("powershell"), "no PowerShell")
    def test_install_ps1_parses(self):
        check = ("$t=$null;$e=$null;[void][System.Management.Automation.Language.Parser]::ParseFile("
                 f"'{SCRIPTS / 'install.ps1'}',[ref]$t,[ref]$e); $e.Count")
        done = subprocess.run(["powershell", "-NoProfile", "-Command", check], capture_output=True, text=True)
        self.assertEqual(done.stdout.strip(), "0", done.stderr)


if __name__ == "__main__":
    unittest.main()
