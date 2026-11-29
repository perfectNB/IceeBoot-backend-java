#!/usr/bin/env python3
"""Measure the published chat SSE endpoint, one new session per request."""
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from ipaddress import ip_address
import json
import math
import os
import time
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlsplit
from urllib.request import build_opener, HTTPRedirectHandler, Request
from uuid import uuid4


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def measure(url, token, prompt, timeout):
    payload = json.dumps({"input": prompt, "sessionId": "bench_" + uuid4().hex}).encode()
    req = Request(url, data=payload, headers={"Accept": "text/event-stream",
                  "Content-Type": "application/json", "Authorization": "Bearer " + token})
    start = time.monotonic()
    metrics = {}
    outcome = "incomplete"
    try:
        with build_opener(NoRedirect()).open(req, timeout=timeout) as stream:
            if stream.headers.get_content_type() != "text/event-stream":
                return "unexpected_content_type", metrics
            for line in stream:
                if not line.startswith(b"data:"):
                    continue
                event = json.loads(line[5:])
                if event.get("runId") != event.get("rootRunId"):
                    continue
                elapsed = round((time.monotonic() - start) * 1000)
                kind = event["type"]
                if kind == "TEXT_DELTA" and event.get("text"):
                    metrics.setdefault("client_first_text_ms", elapsed)
                elif kind == "PHASE_FINISHED" and event.get("callId") == "SANDBOX_COLD_START" and event.get("status") == "SUCCEEDED":
                    metrics["cold_sandbox_ms"] = event["durationMs"]
                elif kind == "RUN_FINISHED":
                    metrics["client_completed_ms"] = elapsed
                    outcome = "succeeded"
                    break
                elif kind == "ERROR":
                    outcome = "run_error"
                    break
    except HTTPError as exc:
        outcome = "http_" + str(exc.code)
    except (URLError, OSError, ValueError, KeyError) as exc:
        outcome = type(exc).__name__
    return outcome, metrics


def distribution(values):
    ordered = sorted(values)
    def percentile(q):
        return ordered[math.ceil(q * len(ordered)) - 1] if ordered else None
    return {"samples": len(ordered), "p50": percentile(.5), "p95": percentile(.95)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://localhost:9000/iceeboot")
    parser.add_argument("--agent-code", required=True)
    parser.add_argument("--requests", type=int, default=1)
    parser.add_argument("--concurrency", type=int, default=1)
    parser.add_argument("--timeout", type=int, default=120, help="socket read timeout in seconds")
    parser.add_argument("--prompt", default="请只回复 OK")
    args = parser.parse_args()
    host = urlsplit(args.base_url)
    try:
        local = ip_address(host.hostname or "").is_loopback
    except ValueError:
        local = host.hostname == "localhost"
    if not host.hostname or host.username or host.password or host.query or host.fragment or not (
            host.scheme == "https" or (host.scheme == "http" and local)):
        parser.error("supply HTTPS or a loopback HTTP base URL without credentials")
    token = os.environ.get("ICEEBOOT_BENCH_TOKEN")
    if not token or not 1 <= args.concurrency <= args.requests or args.timeout < 1:
        parser.error("set ICEEBOOT_BENCH_TOKEN, positive timeout and 1 <= concurrency <= requests")
    url = args.base_url.rstrip("/") + "/api/v1/agent-console/agents/by-code/" + quote(args.agent_code, safe="") + "/stream"
    with ThreadPoolExecutor(args.concurrency) as pool:
        runs = list(pool.map(lambda _: measure(url, token, args.prompt, args.timeout), range(args.requests)))
    outcomes = Counter(status for status, _ in runs)
    print(json.dumps({"concurrency": args.concurrency, "requests": args.requests, "outcomes": outcomes,
                      **{key: distribution([m[key] for status, m in runs if status == "succeeded" and key in m])
                         for key in ("client_first_text_ms", "cold_sandbox_ms", "client_completed_ms")}}, indent=2))
    return int(outcomes["succeeded"] != args.requests)


if __name__ == "__main__":
    raise SystemExit(main())
