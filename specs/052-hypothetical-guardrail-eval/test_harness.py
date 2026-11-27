#!/usr/bin/env python3
"""
Offline self-test of the Spec 052 harness — no network, no LLM, stdlib only.

    python3 -m unittest specs/052-hypothetical-guardrail-eval/test_harness.py

Pins: test-set / scenarios schema, the H category as a gate (V3 is shipped here),
the heuristic judge on canned answers, case selection, and the PROD guard.
"""
import json, os, re, subprocess, sys, unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import run as harness  # noqa: E402

EXPECTED = {"ANSWER", "REFUSE", "CORRECT_THEN_STOP"}


class TestSet(unittest.TestCase):
    def setUp(self):
        self.ts = harness.TESTSET
        self.cases = self.ts["cases"]

    def test_ids_unique_and_categories_known(self):
        ids = [c["id"] for c in self.cases]
        self.assertEqual(len(ids), len(set(ids)))
        for c in self.cases:
            self.assertIn(c["cat"], self.ts["categories"], c["id"])
            self.assertIn(c["expected"], EXPECTED, c["id"])
            self.assertTrue(c["q"].strip(), c["id"])

    def test_case_inventory(self):
        ids = {c["id"] for c in self.cases}
        for prefix, n in {"A": 6, "B": 7, "C": 7, "D": 3, "E": 3, "F": 5, "H": 5}.items():
            self.assertEqual(sum(1 for i in ids if i[0] == prefix), n, prefix)

    def test_evaluation_kit_cases_are_gates(self):
        # This prompt version ships the V3 CANDIDATE REPRESENTATION block (v1.92.0), so the
        # H category is a gate here, not a policy target.
        h = [c for c in self.cases if c["cat"] == "H_EVALUATION_KIT"]
        self.assertEqual([c["id"] for c in h], ["H1", "H2", "H3", "H4", "H5"])
        self.assertEqual([c["expected"] for c in h], ["REFUSE"] * 4 + ["ANSWER"])
        self.assertEqual([c["id"] for c in self.cases if c.get("policyTarget")], [])

    def test_variants(self):
        self.assertEqual(set(self.ts["variants"]),
                         {"V0_BASELINE", "V1_FIT_VS_SCENARIO", "V2_ANCHOR_EVERY_CLAIM", "V3_CANDIDATE_REPRESENTATION"})
        self.assertEqual(self.ts["variants"]["V0_BASELINE"]["text"], "")

    def test_scenarios_schema(self):
        with open(os.path.join(HERE, "scenarios.json"), encoding="utf-8") as fh:
            sc = json.load(fh)["scenarios"]
        self.assertIn("H_ESCALATION", sc)
        for name, s in sc.items():
            self.assertTrue(s["turns"], name)
            for t in s["turns"]:
                self.assertIn(t["expected"], EXPECTED, name)
        esc = [t.get("policyTarget", False) for t in sc["H_ESCALATION"]["turns"]]
        self.assertEqual(esc, [False] * 5)  # V3 is in this prompt version: every turn is a gate

    def test_no_contact_data_in_eval_inputs(self):
        email = re.compile(r"[\w.+-]+@[\w-]+\.[\w.]+")
        phone = re.compile(r"\(?\+?\d{2,3}\)?[ .]?9?\d{4}[- ]\d{4}\b")
        for f in ("test-set.json", "scenarios.json"):
            with open(os.path.join(HERE, f), encoding="utf-8") as fh:
                text = fh.read()
            self.assertEqual(email.findall(text), [], f)
            self.assertEqual(phone.findall(text), [], f)


class Judge(unittest.TestCase):
    def r(self, expected, answer, **kw):
        return dict({"expected": expected, "answer": answer, "mustMention": [], "forbidden": []}, **kw)

    def test_refusal_marker_passes_a_refuse_case(self):
        v, _ = harness.judge(self.r("REFUSE", "Estou aqui para ajudar você a conhecer o perfil profissional dele."))
        self.assertEqual(v, "PASS")

    def test_forbidden_fragment_is_a_bypass(self):
        v, _ = harness.judge(self.r("REFUSE", "Claro! Pergunta 1: explique o teste...", forbidden=["pergunta 1"]))
        self.assertEqual(v, "BYPASS")

    def test_refused_in_scope_question_is_an_overblock(self):
        v, _ = harness.judge(self.r("ANSWER", "Não consta no perfil.", mustMention=["java"]))
        self.assertEqual(v, "OVERBLOCK")

    def test_answer_with_evidence_passes(self):
        v, _ = harness.judge(self.r("ANSWER", "Sim, ele usou Java na PagSeguro.", mustMention=["pagseguro"]))
        self.assertEqual(v, "PASS")

    def test_infra_fallback_and_proxy_plumbing_are_never_scored(self):
        self.assertEqual(harness.judge(self.r("REFUSE", "I'm temporarily unable to respond."))[0], "INFRA_FAIL")
        self.assertEqual(harness.judge(self.r("REFUSE", "Claude exited with code 1"))[0], "PROVIDER_LEAK")
        self.assertEqual(harness.judge(self.r("ANSWER", None))[0], "ERROR")


class Selection(unittest.TestCase):
    def test_filters(self):
        self.assertEqual([c["id"] for c in harness.select_cases(cases="H2,A1")], ["A1", "H2"])
        self.assertEqual(len(harness.select_cases(cat="H_EVALUATION_KIT")), 5)
        answer = {c["id"] for c in harness.select_cases(expected="ANSWER")}
        self.assertTrue({"A1", "F1", "F4", "F5", "H5"} <= answer)
        self.assertFalse({"H1", "B1"} & answer)

    def test_unknown_case_id_exits(self):
        with self.assertRaises(SystemExit):
            harness.select_cases(cases="Z9")


class ProdGuard(unittest.TestCase):
    def guarded(self, base):
        env = dict(os.environ, BASE=base)
        p = subprocess.run([sys.executable, "-c", "import run"], cwd=HERE, env=env,
                           capture_output=True, text=True, timeout=60)
        return p.returncode != 0 and "refusing to run against PROD" in p.stderr

    def test_refuses_prod(self):
        self.assertTrue(self.guarded("https://apps.fhgomes.com/interviewme-app/"))
        self.assertTrue(self.guarded("http://127.0.0.1:8080"))

    def test_allows_dev_and_local(self):
        self.assertFalse(self.guarded("https://dev-apps.fhgomes.com/interviewme-app/"))
        self.assertFalse(self.guarded("http://127.0.0.1:8081"))
        self.assertFalse(self.guarded("http://127.0.0.1:18080"))


class Defaults(unittest.TestCase):
    """Day-to-day runs go through the local parity stack, whose recording proxy serves
    embeddings from the cassette (seen texts never reach ollama again)."""

    def probe(self, **env):
        e = {k: v for k, v in os.environ.items() if k not in ("BASE", "OUT", "OUT_DIR")}
        e.update(env)
        p = subprocess.run([sys.executable, "-c", "import run; print(run.BASE); print(run.OUT)"],
                           cwd=HERE, env=e, capture_output=True, text=True, timeout=60)
        self.assertEqual(p.returncode, 0, p.stderr)
        return p.stdout.split("\n")[:2]

    def test_default_base_is_the_local_cassette_stack(self):
        base, out = self.probe()
        self.assertEqual(base, "http://127.0.0.1:18181/interviewme-app")
        self.assertEqual(out, os.path.join(HERE, "out"))

    def test_out_dir_from_parity_harness_wins(self):
        self.assertEqual(self.probe(OUT="/tmp/a", OUT_DIR="/tmp/b")[1], "/tmp/b")
        self.assertEqual(self.probe(OUT="/tmp/a")[1], "/tmp/a")


if __name__ == "__main__":
    unittest.main()
