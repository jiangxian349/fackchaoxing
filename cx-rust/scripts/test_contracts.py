"""Inject mismatches in memory. The production sources are never edited."""
import unittest
from unittest.mock import patch

import check_contracts as checks


class ContractTests(unittest.TestCase):
    def mismatch(self, action, filename, old, new, reason):
        read = checks.read

        def changed(path):
            data = read(path)
            if path.name == filename:
                self.assertIn(old, data)
                return data.replace(old, new)
            return data

        with patch.object(checks, "read", side_effect=changed):
            with self.assertRaisesRegex(ValueError, reason):
                action()

    def test_bridge(self):
        for name, old, new, reason in [
            ("Engine.java", 'op("resolve")', 'op("renamed")', "Engine operations"),
            ("Native.java", "byte[] pageScript(", "byte[] other(", "JNI symbols"),
        ]:
            with self.subTest(name=name):
                self.mismatch(checks.bridge, name, old, new, reason)

    def test_web(self):
        for name, old, new, reason in [
            ("web.rs", "web/dom.js", "web/missing.js", "Bundled adapters"),
            ("page.js", "case 'drop'", "case 'skip'", "WebView commands"),
            ("choices.js", "'option_click'", "'option_tap'", "Option signals"),
            ("StudySession.java", 'case "commit"', 'case "complete"', "Reducer effects"),
        ]:
            with self.subTest(name=name):
                self.mismatch(checks.web, name, old, new, reason)

    def test_release_architectures(self):
        for extra in ("armeabi-v7a", "x86_64"):
            with self.subTest(extra=extra), patch.object(checks, "MODULE_ABIS", ("arm64-v8a", extra)):
                with self.assertRaisesRegex(ValueError, "ARM64 only"):
                    checks.release_identity()

    def test_dependencies_and_release(self):
        self.mismatch(checks.boundaries, "Settings.kt", "import android.view.Window\n",
                      "import dev.cx.study.platform.Native\n", "View bypasses model")
        self.mismatch(checks.boundaries, "answer.rs", "mod kind;",
                      "mod kind;\nuse crate::client::Https;", "Wrong dependency direction")
        self.mismatch(checks.release_identity, "scope.list", checks.SCOPE, "example.invalid", "Module scope")
        self.mismatch(checks.release_identity, "Cargo.toml", f'version = "{checks.VERSION}"',
                      'version = "0.0.0-test"', "Gradle vs Cargo version")


if __name__ == "__main__":
    unittest.main()
