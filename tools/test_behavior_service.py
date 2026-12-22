"""Offline checks for the private extension runner. Requires Java 21, prlimit and Bubblewrap."""
from pathlib import Path
import os
import subprocess
import tempfile
import unittest

from extension_runner import expand
from integration_lab import evaluate, trial


class BehaviorTrials(unittest.TestCase):
    def test_candidate_tests_cannot_stand_in_for_integration_tests(self):
        for name in ("candidateone","candidatetwo"):
            with self.assertRaises(ValueError):
                evaluate({}, [name])

    @unittest.skipUnless(os.getenv("NPC_QUARRY_TEST")=="true","requires staged GameTest pack")
    def test_gather_with_dead_required_branch(self):
        result=trial({
            "scene":"quarry","stock":{"minecraft:iron_axe":1},"state":{},"required":["wait"],
            "plan":{"skill":"logs","action":"plan","goal":{"item":"minecraft:oak_log","count":1},
                    "steps":[{"action":"if","var":"missing","op":"gt","value":0,
                              "then":[{"action":"wait","ticks":5}]},
                             {"action":"gather","block":"minecraft:oak_log","count":1,"radius":8}]}
        })
        self.assertFalse(result["passed"])
        self.assertEqual(result["report"].count("Required action never executed: wait"),2)



class Extensions(unittest.TestCase):
    def test_reviewed_source_reloads_without_host_access(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder)
            source=root/"Table.java"
            src=Path(__file__).with_name("extensions").joinpath("Table.java").read_text()
            context={"extension":"Table","context":{"goal":{"item":"minecraft:crafting_table"}}}
            source.write_text(src)
            result=expand(context,root)
            self.assertEqual(result["skill"],"table")
            source.write_text(src.replace('"skill":"table"', '"skill":"revised"'))
            self.assertEqual(expand(context,root)["skill"],"revised")
            with self.assertRaises(subprocess.CalledProcessError):
                expand(dict(extension="Table",context={}),root)
            source.write_text(src.replace('"action":"plan"', '"action":"shell"'))
            with self.assertRaises(ValueError):
                expand(context,root)

    def test_only_named_sources_in_approved_directory(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder)
            (root/"Alias.java").symlink_to(Path(__file__).resolve())
            for name in ["Alias","Missing","../Table","/tmp/Other","Table.java"]:
                with self.assertRaises(ValueError):
                    expand({"extension":name,"context":{}},root)


if __name__=="__main__":
    unittest.main()
