#!/usr/bin/env python3
"""Offline tests for retry_unassigned_jobs.py. Run: python3 .github/scripts/test_retry_unassigned_jobs.py"""

from __future__ import annotations

import contextlib
import datetime
import io
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import retry_unassigned_jobs as subject  # noqa: E402

REPO = "o/r"
NOW = datetime.datetime(2026, 12, 27, 18, 0, tzinfo=datetime.timezone.utc)
NO_MACHINE = "The job was not acquired by Runner of type hosted even after multiple attempts"


def run(run_id=1, **changes):
    return {
        "id": run_id,
        "run_number": run_id,
        "event": "pull_request",
        "head_branch": "feat/a",
        "head_sha": "sha1",
        "head_repository": {"full_name": REPO, "owner": {"login": "o"}},
        "status": "completed",
        "conclusion": "cancelled",
        "run_attempt": 1,
        "created_at": "2026-12-27T17:00:00Z",
        "html_url": f"https://example.test/{run_id}",
    } | changes


def job(job_id, conclusion="success", steps=5, note=None):
    return {"id": job_id, "conclusion": conclusion, "steps": [{}] * steps, "note": note}


UNASSIGNED = job(10, "cancelled", steps=0, note=NO_MACHINE)


class FakeGitHub:
    """Answers the four GETs from what it is given and records the reruns."""

    def __init__(self, runs, jobs, open_shas=("sha1",)):
        self.runs, self.jobs, self.open_shas = runs, jobs, open_shas
        self.rerun = []

    def __call__(self, method, path):
        if method == "POST":
            self.rerun.append(path)
            return {}
        if "/workflows/" in path:
            return {"workflow_runs": self.runs}
        if "/pulls?" in path:
            assert "head=o%3Afeat/a" in path, path
            return [{"head": {"sha": sha}} for sha in self.open_shas]
        if "/jobs?" in path:
            return {"jobs": self.jobs}
        job_id = int(path.split("/")[-2])
        return [{"message": item["note"]} for item in self.jobs if item["id"] == job_id and item["note"]]


class RetryTest(unittest.TestCase):
    def retried(self, runs, jobs, **github):
        fake = FakeGitHub(runs, jobs, **github)
        with contextlib.redirect_stdout(io.StringIO()):
            ids = subject.retry(fake, REPO, NOW)
        self.assertEqual(fake.rerun, [f"repos/{REPO}/actions/runs/{i}/rerun-failed-jobs" for i in ids])
        return ids

    def test_reruns_a_job_that_got_no_machine(self):
        self.assertEqual(self.retried([run()], [job(1), job(2, "skipped", 0), UNASSIGNED]), [1])

    def test_reruns_when_a_job_that_needed_it_was_cancelled_with_it(self):
        self.assertEqual(self.retried([run()], [UNASSIGNED, job(11, "cancelled", steps=0)]), [1])

    def test_reruns_a_retry_that_got_no_machine_either(self):
        self.assertEqual(self.retried([run(run_attempt=5)], [UNASSIGNED]), [1])

    def test_leaves_a_real_failure_alone_even_next_to_a_job_without_a_machine(self):
        self.assertEqual(self.retried([run(conclusion="failure")], [job(1, "failure"), UNASSIGNED]), [])

    def test_leaves_a_job_that_was_stopped_while_it_ran_alone(self):
        self.assertEqual(self.retried([run()], [job(1, "cancelled"), UNASSIGNED]), [])

    def test_leaves_a_run_someone_cancelled_before_it_got_a_machine_alone(self):
        self.assertEqual(self.retried([run()], [job(1, "cancelled", steps=0)]), [])

    def test_leaves_an_older_run_alone_whatever_the_newer_one_does(self):
        newer = run(2, status="in_progress", conclusion=None)
        self.assertEqual(self.retried([newer, run(1)], [UNASSIGNED]), [])
        self.assertEqual(self.retried([run(1), newer], [UNASSIGNED]), [])

    def test_a_fork_with_the_same_branch_name_is_another_branch(self):
        fork = run(2, status="in_progress", conclusion=None, head_repository={"full_name": "x/r", "owner": {"login": "x"}})
        self.assertEqual(self.retried([fork, run(1)], [UNASSIGNED]), [1])

    def test_leaves_a_closed_or_moved_pull_request_alone(self):
        self.assertEqual(self.retried([run()], [UNASSIGNED], open_shas=()), [])
        self.assertEqual(self.retried([run()], [UNASSIGNED], open_shas=("sha2",)), [])
        self.assertEqual(self.retried([run(head_repository=None)], [UNASSIGNED]), [])

    def test_reruns_a_push_without_a_pull_request(self):
        self.assertEqual(self.retried([run(event="push", head_branch="main")], [UNASSIGNED], open_shas=()), [1])

    def test_stops_after_the_last_attempt_and_after_a_day(self):
        self.assertEqual(self.retried([run(run_attempt=subject.MAX_ATTEMPTS)], [UNASSIGNED]), [])
        self.assertEqual(self.retried([run(created_at="2026-12-26T17:59:00Z")], [UNASSIGNED]), [])


if __name__ == "__main__":
    unittest.main()
