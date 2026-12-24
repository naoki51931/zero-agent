"""Offline U09 evidence. Source checks and a fictional UI, no Android execution."""
import json
import unittest
from decimal import Decimal
from pathlib import Path

APP = Path(__file__).resolve().parents[1] / "app/src/main/java/com/zeroagent/app"
UNKNOWN = "不明"


class FakePanel:
    """One fictional request at a time. No totals, persistence or real price units."""

    def start(self, task, model, prices, tokens):
        self.active = object(), task, model
        self.actual = self.estimate = UNKNOWN
        price = prices.get(model)
        if price and price[1] == "TST" and type(tokens) is int and tokens >= 0:
            rate = price[0]
            if isinstance(rate, Decimal) and rate.is_finite() and rate >= 0:
                self.estimate = f"推定 {rate * tokens} TST"
        return self.active

    def stop(self):
        self.active = None
        self.actual = self.estimate = UNKNOWN

    def finish(self, request, status, body):
        if not self.active or request != self.active:
            return
        self.active = None
        if status != 200:
            return
        try:
            reply = json.loads(body, parse_float=Decimal, parse_int=Decimal)
            usage = reply["usage"]
            cost = usage["cost"]
            if (reply["model"] == request[2] and usage["currency"] == "TST"
                    and isinstance(cost, Decimal) and cost.is_finite() and cost >= 0):
                self.actual = f"応答報告額 {cost} TST"
        except (ValueError, KeyError, TypeError):
            pass


class Evidence(unittest.TestCase):
    def test_android_source_only(self):
        main = (APP / "MainActivity.kt").read_text()
        client = (APP / "openrouter/OpenRouterClient.kt").read_text()
        self.assertIn('setContent { ZeroAgentApp(', main)
        self.assertIn('LaunchedEffect(Unit) { loadModels() }', main)
        self.assertEqual(main.count('openRouter.createPlan('), 2)
        self.assertIn('OpenRouterModel(val id: String, val name: String)', client)
        self.assertNotIn('"pricing"', client)
        for path in ("openrouter/OpenRouterClient.kt", "BrowserAgent.kt",
                     "OpenRouterActionGateway.kt", "CharacterDraftStore.kt",
                     "ResearchVisionReviewer.kt"):
            source = (APP / path).read_text()
            self.assertIn('"choices"', source)
            self.assertNotIn('"usage"', source)
        section = main.split('Text("OpenRouter AI"')[1].split('OutlinedTextField')[0]
        self.assertIn('Text("AI料金の見積りは不明です。実際の利用額もこのアプリでは確認できません。', section)
        self.assertNotRegex(section, '無料|0円')

    def setUp(self):
        self.ui = FakePanel()
        self.prices = {"fake/a": (Decimal("0.03"), "TST")}

    def start(self):
        return self.ui.start("first", "fake/a", self.prices, 7)

    def test_reported_amount_and_duplicate(self):
        for cost in ("0", "0.001"):
            req = self.start()
            self.assertEqual(self.ui.estimate, "推定 0.21 TST")
            self.assertEqual(self.ui.actual, UNKNOWN)
            self.ui.finish(req, 200, '{"model":"fake/a","usage":{"currency":"TST","cost":'
                           + cost + ',"total_tokens":9}}')
            self.ui.finish(req, 200, GOOD)
            self.assertEqual(self.ui.actual, f"応答報告額 {cost} TST")

    def test_unavailable(self):
        for status, body in [(429, GOOD), (None, ""), (200, GOOD[:-1]), (200, "{}"),
                             (200, GOOD.replace('TST', 'ALT')), (200, GOOD.replace('fake/a','fake/b')),
                             (200, GOOD.replace('"currency":"TST",', '')),
                             (200, GOOD.replace('"cost"', '"total_tokens"'))] + [
                                 (200, GOOD.replace("42", bad))
                                 for bad in ('null', 'true', '"0"', '-1', 'NaN', 'Infinity')]:
            req = self.start()
            self.ui.finish(req, status, body)
            self.ui.finish(req, 200, GOOD)
            self.assertEqual(self.ui.actual, UNKNOWN)
            self.assertEqual(self.ui.estimate, "推定 0.21 TST")

    def test_late(self):
        old = self.start()
        self.ui.stop()
        self.ui.finish(old, 200, GOOD)
        self.assertEqual(self.ui.actual, UNKNOWN)
        for task, model in [('other', 'fake/a'), ('first', 'fake/b'), ('first', 'fake/a')]:
            old = self.start()
            self.ui.start(task, model, {}, 7)
            self.ui.finish(old, 200, GOOD)
            self.assertEqual((self.ui.actual, self.ui.estimate), (UNKNOWN, UNKNOWN))
        req = self.start()
        self.ui.finish(req, 200, GOOD)
        self.assertEqual(self.ui.actual, "応答報告額 42 TST")
        self.start()
        self.assertEqual(self.ui.actual, UNKNOWN)


GOOD = '{"model":"fake/a","usage":{"currency":"TST","cost":42}}'
if __name__ == "__main__":
    unittest.main()
