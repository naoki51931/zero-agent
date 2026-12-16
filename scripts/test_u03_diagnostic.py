"""Offline characterization of the current diagnostic expression, without starting Android."""
import re
import unittest
from pathlib import Path

SOURCE = Path(__file__).resolve().parents[1] / "app/src/main/java/com/zeroagent/app"
ACTIVITY = (SOURCE / "CharacterDraftActivity.kt").read_text(encoding="utf-8")
FLOW = (SOURCE / "SeaArtAndroidFlow.kt").read_text(encoding="utf-8")
GATE = (SOURCE / "SeaArtAuthGate.kt").read_text(encoding="utf-8")


def between(source, start, end):
    block = source.split(start, 1)[1]
    if end not in block:
        raise ValueError(end)
    return block.split(end, 1)[0]


def apply_literals(prefs, block):
    # Only replay the simple string writes in the selected branch.
    for key, value in re.findall(r'\.put\("(seaart\w+)",\s*"([^"]*)"\)', block):
        prefs[key] = value


class DiagnosticEvidenceTest(unittest.TestCase):
    def diagnostic(self, prefs):
        # Fail closed if render() starts using additional evidence.
        expression = re.search(
            r'body\.addView\(label\("(直近の操作診断[^"]*)"\s*\+\s*'
            r'LocalSettings\(this\)\.get\("([^"]+)",\s*"([^"]*)"\)\)\)', ACTIVITY
        )
        self.assertIsNotNone(expression)
        prefix, key, fallback = expression.groups()
        label = prefix + prefs.get(key, fallback)
        self.assertNotRegex(label, r"[4４四]枚.*完了")
        return label

    def waiting(self):
        pause = between(FLOW, "is SeaArtAuthGate.Decision.Pause ->", "trace(")
        self.assertIn('settings.put("seaartPendingState", SeaArtAuthGate.WAITING_STATE)', pause)
        waiting = between(GATE, 'const val WAITING_STATE = "', '"')
        prefs = {"seaartPendingState": waiting, "seaartResumeState": "awaiting_create"}
        apply_literals(prefs, pause)
        return prefs

    def test_waiting(self):
        self.assertIn("手動でログイン", self.diagnostic(self.waiting()))

    def test_stop_and_expiry_leave_the_same_stale_diagnostic(self):
        waiting = self.waiting()
        stopped = waiting.copy()
        cancel = between(ACTIVITY, 'button("SeaArt自動操作を中止") {', '})')
        apply_literals(stopped, cancel)
        expired = waiting.copy()
        expiry = between(FLOW, 'else if (!state.endsWith("_unknown"))', 'return')
        apply_literals(expired, expiry)
        self.assertEqual("", stopped["seaartPendingState"])
        self.assertEqual(stopped, expired)
        # Reproduces a defect, not a requirement for future UI.
        self.assertEqual(self.diagnostic(waiting), self.diagnostic(stopped))
        self.assertIn("自動再開します", self.diagnostic(stopped))

    def test_unknown_submission(self):
        prefs = {"seaartPendingState": "generation_submission_unknown"}
        apply_literals(prefs, between(FLOW, 'if (!accepted) ', '\n'))
        label = self.diagnostic(prefs)
        self.assertIn("不明", label)
        self.assertNotIn("自動再開", label)

    def test_normal_start_clears_previous_diagnostic(self):
        prefs = self.waiting()
        start = between(ACTIVITY, 'settings.put("seaartXHandoffReady", "")', 'settings.put("seaartPendingSince"')
        apply_literals(prefs, start)
        self.assertEqual("awaiting_create", prefs["seaartPendingState"])
        self.assertEqual("直近の操作診断: ", self.diagnostic(prefs))


if __name__ == "__main__":
    unittest.main()
