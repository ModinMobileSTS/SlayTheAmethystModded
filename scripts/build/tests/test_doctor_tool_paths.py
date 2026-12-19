import os
import sys
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

from scripts.build.lib import doctor


class DoctorToolPathsTest(unittest.TestCase):
    def test_java_home_takes_precedence_over_path(self):
        for platform, name in (("win32", "java.exe"), ("linux", "java")):
            with self.subTest(platform=platform), TemporaryDirectory() as tmp:
                home = Path(tmp) / "My JDK"
                java = home / "bin" / name
                java.parent.mkdir(parents=True)
                java.touch()
                with (
                    patch.object(sys, "platform", platform),
                    patch.dict(os.environ, {"JAVA_HOME": str(home)}),
                    patch.object(doctor.shutil, "which", return_value="other/java"),
                    patch.object(doctor, "_run", return_value=(0, 'openjdk version "21"')) as run,
                ):
                    result = doctor.check_java()
                self.assertEqual(doctor.OK, result.status)
                self.assertEqual("21 via JAVA_HOME", result.detail)
                run.assert_called_once_with([str(java), "-version"])

    def test_invalid_java_home_cannot_be_masked_by_path(self):
        with (
            TemporaryDirectory() as empty,
            patch.dict(os.environ, {"JAVA_HOME": empty}),
            patch.object(doctor.shutil, "which", return_value="other/java"),
            patch.object(doctor, "_run", return_value=(0, 'openjdk version "21"')) as run,
        ):
            result = doctor.check_java()
        self.assertEqual(doctor.FAIL, result.status)
        self.assertIn("JAVA_HOME", result.detail)
        run.assert_not_called()

    def test_java_on_path_without_java_home(self):
        with (
            patch.dict(os.environ, {"JAVA_HOME": ""}),
            patch.object(doctor.shutil, "which", return_value="bin/java"),
            patch.object(doctor, "_run", return_value=(0, 'openjdk version "17"')),
        ):
            result = doctor.check_java()
        self.assertEqual(doctor.OK, result.status)
        self.assertEqual("17 via PATH", result.detail)

    def test_windows_keytool_in_quoted_java_home(self):
        with TemporaryDirectory() as tmp:
            keytool = Path(tmp) / "bin" / "keytool.exe"
            keytool.parent.mkdir()
            keytool.touch()
            with (
                patch.object(sys, "platform", "win32"),
                patch.dict(os.environ, {"JAVA_HOME": f'"{tmp}"'}),
                patch.object(doctor.shutil, "which", return_value=None),
                patch.object(doctor, "_run", return_value=(0, "")) as run,
            ):
                doctor._probe_keystore(Path("debug.jks"), "test", "debug")
            run.assert_called_once()
            self.assertEqual(str(keytool), run.call_args.args[0][0])

    def test_escaped_sdk_dir_takes_precedence_over_android_home(self):
        sdk = Path(r"D:\Android SDK\Sdk")
        with (
            patch.object(doctor, "_parse_local_properties", return_value={"sdk.dir": r"D\:\\Android SDK\\Sdk"}),
            patch.dict(os.environ, {"ANDROID_HOME": "other-sdk"}),
            patch.object(Path, "is_dir", lambda path: path in (sdk, Path("other-sdk"))),
        ):
            self.assertEqual((sdk, "local.properties"), doctor._resolve_android_sdk())
