"""Offline regressions for collecting complete, truthful device-run records."""
import unittest
import tempfile
from pathlib import Path
import json
from types import SimpleNamespace
from unittest.mock import patch

import run as runner


class RunLogTest(unittest.TestCase):
    def test_resume_preserves_the_mode_and_previous_requests(self):
        log = """00:00:00 [session] start id=s1 goal=查快递
00:00:00 [session] mode auto_confirm=false trial=none
00:00:01 [session] launching loop resume=false access=true
00:00:02 [planner] request model=example
00:00:03 settle: ASKING steps=1 msg=哪个平台
00:00:04 [session] launching loop resume=true access=true
00:00:05 [planner] request model=example
00:00:06 [review] request model=example
00:00:07 settle: COMPLETED steps=3 msg=已读到结果
"""
        scope = runner.current_scope(log)
        self.assertIn("auto_confirm=false", scope)
        self.assertEqual(3, runner.parse_log(log)["model_calls"])
        self.assertEqual(3, runner.parse_log(log)["steps"])
        self.assertEqual("COMPLETED", runner.latest_settle(log)[0])

    def test_a_new_goal_excludes_the_previous_result(self):
        log = """[session] start id=old goal=旧任务
00:00:01 [planner] request model=example
00:00:02 settle: COMPLETED steps=30 msg=旧结果
00:00:03 [session] start id=new goal=新任务
00:00:03 [session] mode auto_confirm=false trial=none
00:00:04 [session] launching loop resume=false access=true
00:00:05 [planner] request model=example
00:00:06 settle: PAUSED steps=1 msg=新结果
"""
        parsed = runner.parse_log(log)
        self.assertEqual(1, parsed["model_calls"])
        self.assertEqual(1, parsed["steps"])
        self.assertEqual("新结果", parsed["system_message"])

    def test_usage_counts_planning_and_review_without_adapter_duplicates(self):
        log = """00:00:01 usage prompt=100 completion=10 cached=80 rate=80%
00:00:01 [planner] usage prompt=100 completion=10 cached=80
00:00:02 usage prompt=50 completion=5 cached=20 rate=40%
"""
        parsed = runner.parse_log(log)
        self.assertEqual(150, parsed["prompt_tokens"])
        self.assertEqual(15, parsed["completion_tokens"])
        self.assertEqual(100, parsed["cached_tokens"])

    def test_interactive_collection_waits_through_a_person_step(self):
        paused = """[session] start id=s1 goal=准备草稿
00:00:01 settle_flags: needs_person=true
00:00:01 settle: PAUSED steps=8 msg=请本人粘贴
"""
        finished = paused + """00:00:02 settle_flags: needs_person=false
00:00:02 settle: PAUSED steps=11 msg=结果需要核对
"""
        with patch.object(runner, "read_log", side_effect=[paused, finished]), \
                patch.object(runner.time, "sleep"):
            status, message = runner.wait_for_settle(30, "")
        self.assertEqual("PAUSED", status)
        self.assertEqual("结果需要核对", message)
        with patch.object(runner, "read_log", return_value=paused):
            self.assertEqual("请本人粘贴", runner.wait_for_settle(30, "", wait_for_answer=False)[1])

    def test_old_logs_still_parse_without_new_metadata(self):
        log = """[session] launching loop resume=false access=true
00:00:01 [planner] request model=example
00:00:02 step=4 calls=wait{}
00:00:03 settle: IMPOSSIBLE steps=5 msg=做不到
"""
        self.assertEqual(1, runner.parse_log(log)["model_calls"])
        self.assertEqual(5, runner.parse_log(log)["steps"])
        self.assertFalse(runner.waiting_for_person("IMPOSSIBLE", log))

    def test_a_flag_for_an_unwritten_outcome_cannot_finish_a_person_step(self):
        log = """[session] start id=s1 goal=测试
00:00:01 settle_flags: needs_person=true
00:00:01 settle: PAUSED steps=1 msg=请本人操作
00:00:02 settle_flags: needs_person=false
"""
        self.assertTrue(runner.waiting_for_person("PAUSED", log))

    def test_manifest_keeps_the_effective_mode_and_returned_model(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "app/src").mkdir(parents=True)
            (root / "core/src/main").mkdir(parents=True)
            log_path = root / "synthetic-run.log"
            log_path.write_text("""[session] start id=synthetic goal=测试
00:00:00 [session] mode auto_confirm=false trial=none
00:00:01 [session] launching loop resume=false access=true
00:00:02 [planner] response model=returned-model
""", encoding="utf-8")
            with patch.object(runner, "ROOT", root), \
                    patch.object(runner, "shell", return_value=""), \
                    patch.object(runner.subprocess, "run", return_value=SimpleNamespace(returncode=0, stdout="")):
                runner.freeze_run(log_path, {"DEEPSEEK_MODEL": "requested-model"})
            metadata = json.loads(log_path.with_suffix(".manifest.json").read_text())
        self.assertFalse(metadata["effective_auto_confirm"])
        self.assertTrue(metadata["log_complete"])
        self.assertEqual("requested-model", metadata["model"])
        self.assertEqual(["returned-model"], metadata["response_models"])


if __name__ == "__main__":
    unittest.main()
