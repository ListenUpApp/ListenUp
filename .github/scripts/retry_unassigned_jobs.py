#!/usr/bin/env python3
"""Rerun CI runs that failed only because GitHub had no machine free for a job.

GitHub cancels a job that waits too long for a hosted machine, which happens to the macOS jobs, and says so in an
annotation on the job. Such a job never ran a step, so nothing about the change is known and running it again is
safe. A run in which any job really failed, ran out of time or was cancelled by someone is left alone.

Looks at the newest run of each branch instead of at one given run, so that a retry can itself be retried whichever
event starts this script.

Env: GH_TOKEN (actions: write, checks: read, pull-requests: read), GITHUB_REPOSITORY.
"""

from __future__ import annotations

import datetime
import json
import os
import subprocess
import urllib.parse
from collections.abc import Callable
from typing import Any

WORKFLOW = "ci.yml"
UNASSIGNED = "was not acquired by Runner"
# Each attempt waits about a quarter of an hour for a machine, so this gives up after an hour and a half or so.
MAX_ATTEMPTS = 6
MAX_AGE = datetime.timedelta(hours=24)

# Takes a method and a path, and returns the parsed answer.
Api = Callable[[str, str], Any]


def gh_api(method: str, path: str) -> Any:
    """Call the GitHub API through the gh CLI, which GitHub's machines come with."""
    done = subprocess.run(["gh", "api", "--method", method, path], check=True, capture_output=True, text=True)
    return json.loads(done.stdout) if done.stdout.strip() else {}


def newest_per_branch(runs: list[dict]) -> list[dict]:
    """The newest run of each branch. Rerunning an older one would cancel the newer: they share a concurrency group."""
    newest: dict[tuple, dict] = {}
    for run in runs:
        key = (run["event"], (run["head_repository"] or {}).get("full_name"), run["head_branch"])
        if key not in newest or run["run_number"] > newest[key]["run_number"]:
            newest[key] = run
    return list(newest.values())


def may_be_retried(run: dict, now: datetime.datetime) -> bool:
    """Whether the run is over, did not pass, and is neither too old nor out of attempts."""
    created = datetime.datetime.fromisoformat(run["created_at"].replace("Z", "+00:00"))
    return (
        run["status"] == "completed"
        and run["conclusion"] in ("cancelled", "failure")
        and run["run_attempt"] < MAX_ATTEMPTS
        and now - created < MAX_AGE
    )


def is_wanted(api: Api, repo: str, run: dict) -> bool:
    """Whether anyone still waits for the run: a push always, a pull request while it is open at that commit."""
    if run["event"] != "pull_request":
        return True
    if not run["head_repository"]:
        return False
    head = urllib.parse.quote(f"{run['head_repository']['owner']['login']}:{run['head_branch']}")
    pulls = api("GET", f"repos/{repo}/pulls?state=open&head={head}")
    return any(pull["head"]["sha"] == run["head_sha"] for pull in pulls)


def only_lacked_a_machine(api: Api, repo: str, run: dict) -> bool:
    """Whether every job that did not pass either got no machine or was waiting for one that did not."""
    jobs = api("GET", f"repos/{repo}/actions/runs/{run['id']}/jobs?per_page=100")["jobs"]
    unfinished = [job for job in jobs if job["conclusion"] not in ("success", "skipped", "neutral")]
    if any(job["conclusion"] != "cancelled" or job["steps"] for job in unfinished):
        return False
    return any(
        UNASSIGNED in (note["message"] or "")
        for job in unfinished
        for note in api("GET", f"repos/{repo}/check-runs/{job['id']}/annotations")
    )


def retry(api: Api, repo: str, now: datetime.datetime) -> list[int]:
    """Rerun what lacked a machine, and return the ids of those runs."""
    runs = api("GET", f"repos/{repo}/actions/workflows/{WORKFLOW}/runs?per_page=100")["workflow_runs"]
    retried = []
    for run in newest_per_branch(runs):
        if may_be_retried(run, now) and is_wanted(api, repo, run) and only_lacked_a_machine(api, repo, run):
            api("POST", f"repos/{repo}/actions/runs/{run['id']}/rerun-failed-jobs")
            print(f"Rerunning {run['html_url']} (attempt {run['run_attempt'] + 1} of {MAX_ATTEMPTS})")
            retried.append(run["id"])
    if not retried:
        print("No run is waiting for a retry.")
    return retried


if __name__ == "__main__":
    retry(gh_api, os.environ["GITHUB_REPOSITORY"], datetime.datetime.now(datetime.timezone.utc))
