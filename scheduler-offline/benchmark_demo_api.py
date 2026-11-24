"""Measure the four scheduler demo strategies on the three local cohort scenarios."""

import argparse
from base64 import b64encode
from http.cookiejar import CookieJar
import json
import os
from pathlib import Path
import re
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import HTTPCookieProcessor, HTTPRedirectHandler, ProxyHandler, Request, build_opener
from uuid import UUID


API_PATH = "/api/v2/scheduler-demo"
ORIGIN = "http://127.0.0.1:5173"
SCENARIOS = ("cohort-5", "cohort-20", "cohort-50")
STRATEGIES = {
    "MIN_MAKESPAN", "MIN_TOTAL_WAITING_TIME", "MIN_MAX_WAITING_TIME", "MIN_TOTAL_TARDINESS",
}
SOLVED = {"OPTIMAL", "FEASIBLE"}
FAILED = {"INFEASIBLE", "UNKNOWN", "CHECK_FAILED", "TIMEOUT", "SOLVER_ERROR"}
RESULT_FIELDS = (
    "objectiveType", "solverStatus", "objectiveValue", "bestBound", "relativeGap", "runtimeSec",
    "inputHash", "javaValidation", "publicationStatus", "errorCode", "metrics",
)


def local_url(value):
    try:
        url = urlsplit(value)
        port = url.port
    except ValueError:
        raise argparse.ArgumentTypeError("expected a loopback backend origin") from None
    if (url.scheme not in {"http", "https"} or url.hostname not in {"127.0.0.1", "localhost", "::1"}
            or url.username is not None or url.password is not None or url.path not in {"", "/"}
            or url.query or url.fragment or port == 0):
        raise argparse.ArgumentTypeError("expected a loopback backend origin")
    host = f"[{url.hostname}]" if url.hostname == "::1" else url.hostname
    return f"{url.scheme}://{host}" + (f":{port}" if port is not None else "")


class NoRedirects(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class DemoClient:
    def __init__(self, base_url, username, password):
        self.base_url = base_url + API_PATH
        basic = b64encode(f"{username}:{password}".encode("utf-8")).decode("ascii")
        self.headers = {"Accept": "application/json", "Authorization": f"Basic {basic}", "Origin": ORIGIN}
        self.opener = build_opener(ProxyHandler({}), HTTPCookieProcessor(CookieJar()), NoRedirects())

    def request(self, path, method="GET", csrf=None):
        headers = dict(self.headers)
        if csrf is not None:
            headers["X-HC-SCHEDULER-CSRF"] = csrf
        request = Request(self.base_url + path, headers=headers, method=method)
        try:
            with self.opener.open(request, timeout=10) as response:
                return json.load(response)
        except HTTPError as error:
            error.close()
            raise ValueError(f"{method} {path} returned HTTP {error.code}") from None
        except (URLError, TimeoutError):
            raise ValueError(f"{method} {path} could not reach the local demo API") from None


def verify_job(job, scenario, job_id):
    if (job["id"] != job_id or job["scenarioId"] != scenario
            or job["publicationStatus"] != "NOT_PUBLISHED"):
        raise ValueError(f"{scenario} returned an unexpected job")
    if job["status"] not in {"RUNNING", "COMPLETED"}:
        raise ValueError(f"{scenario} returned an unexpected job status")


def summarize(scenario, rows):
    if len(rows) != len(STRATEGIES) or {row["objectiveType"] for row in rows} != STRATEGIES:
        raise ValueError(f"{scenario} did not return one result per strategy")

    input_hash = rows[0]["inputHash"]
    if not isinstance(input_hash, str) or not re.fullmatch(r"[a-f0-9]{64}", input_hash):
        raise ValueError(f"{scenario} returned an invalid input hash")
    for row in rows:
        if row["inputHash"] != input_hash or row["publicationStatus"] != "NOT_PUBLISHED":
            raise ValueError(f"{scenario} returned inconsistent input or publication metadata")
        status = row["solverStatus"]
        if status in FAILED:
            if row["byVisit"] != [] or row["byStation"] != [] or row["metrics"] is not None:
                raise ValueError(f"{scenario} returned schedule data for an unsuccessful strategy")
        elif status not in SOLVED:
            raise ValueError(f"{scenario} returned an unexpected solver status")
        elif (row["javaValidation"] != "PASSED" or not isinstance(row["metrics"], dict)
              or not row["byVisit"] or not row["byStation"]):
            raise ValueError(f"{scenario} returned an unverified successful strategy")

    return {
        "scenarioId": scenario,
        "publicationStatus": "NOT_PUBLISHED",
        "results": [{field: row[field] for field in RESULT_FIELDS} for row in rows],
    }


def compare(client, scenario, timeout_sec):
    token = client.request("/csrf")["token"]
    if not isinstance(token, str) or not token:
        raise ValueError("demo API returned an invalid CSRF token")
    submitted = client.request(f"/scenarios/{scenario}/comparisons", "POST", token)
    job_id = str(UUID(submitted["id"]))
    verify_job(submitted, scenario, job_id)

    deadline = time.monotonic() + timeout_sec
    while time.monotonic() < deadline:
        job = client.request(f"/jobs/{job_id}")
        verify_job(job, scenario, job_id)
        if job["status"] == "COMPLETED":
            return summarize(scenario, job["results"])
        time.sleep(min(0.5, max(0, deadline - time.monotonic())))
    raise ValueError(f"{scenario} did not complete within {timeout_sec} seconds")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", type=local_url, default="http://127.0.0.1:8080")
    parser.add_argument("--timeout-sec", type=int, default=120, help="maximum polling time per cohort")
    parser.add_argument("--output", type=Path, help="write aggregate JSON to a file instead of stdout")
    args = parser.parse_args()
    if args.timeout_sec <= 0:
        parser.error("--timeout-sec must be positive")
    username = os.environ.get("V2_TEST_USERNAME")
    password = os.environ.get("V2_TEST_PASSWORD")
    if not username or not password:
        parser.error("set V2_TEST_USERNAME and V2_TEST_PASSWORD in the environment")

    client = DemoClient(args.base_url, username, password)
    try:
        scenarios = [compare(client, scenario, args.timeout_sec) for scenario in SCENARIOS]
        data = json.dumps({"scenarios": scenarios}, indent=2, ensure_ascii=False, allow_nan=False) + "\n"
        if args.output is None:
            print(data, end="")
        else:
            args.output.write_text(data, encoding="utf-8", newline="\n")
    except (KeyError, TypeError, AttributeError):
        parser.exit(1, "benchmark failed: unexpected demo API response shape\n")
    except (ValueError, OSError) as error:
        parser.exit(1, f"benchmark failed: {error}\n")


if __name__ == "__main__":
    main()
