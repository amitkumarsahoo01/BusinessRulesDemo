"""Saves the mortgage-assessment test cases on a running deployment and (optionally) runs them.

  python seed/samples/load_mortgage_test_cases.py <base-url> <username> <password> [--import] [--run]

  --import  first upload seed/samples/mortgage-assessment.dmn as a draft (skip if the model exists)
  --run     validate the current draft and run all saved tests, printing each result and the
            engine's actual Assessment outcome

Uses HTTP Basic auth (see Help -> REST API). Test cases already saved with the same name are skipped.
"""
import base64
import json
import sys
import urllib.error
import urllib.request
import uuid
from pathlib import Path

HERE = Path(__file__).parent
MODEL = "mortgage-assessment"


def main():
    base, user, password = sys.argv[1].rstrip("/"), sys.argv[2], sys.argv[3]
    flags = set(sys.argv[4:])
    auth = "Basic " + base64.b64encode(f"{user}:{password}".encode()).decode()

    def call(method, path, body=None, raw=None, content_type="application/json"):
        data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
        req = urllib.request.Request(base + path, data=data, method=method,
                                     headers={"Authorization": auth, "Content-Type": content_type})
        try:
            with urllib.request.urlopen(req, timeout=120) as resp:
                return json.loads(resp.read() or "null")
        except urllib.error.HTTPError as e:
            sys.exit(f"{method} {path} -> {e.code}: {e.read().decode()[:400]}")

    if "--import" in flags:
        boundary = uuid.uuid4().hex
        dmn = (HERE / "mortgage-assessment.dmn").read_bytes()
        body = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"modelKey\"\r\n\r\n{MODEL}\r\n"
                f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"mortgage-assessment.dmn\"\r\n"
                f"Content-Type: application/xml\r\n\r\n").encode() + dmn + f"\r\n--{boundary}--\r\n".encode()
        result = call("POST", "/api/models/import", raw=body, content_type=f"multipart/form-data; boundary={boundary}")
        print("imported", MODEL, "as draft", result["version"]["version"])

    existing = {tc["name"] for tc in call("GET", f"/api/models/{MODEL}/test-cases")}
    cases = json.loads((HERE / "mortgage-assessment.test-cases.json").read_text(encoding="utf-8"))
    for case in cases:
        if case["name"] in existing:
            print("exists   ", case["name"])
        else:
            call("POST", f"/api/models/{MODEL}/test-cases", case)
            print("saved    ", case["name"])

    if "--run" in flags:
        versions = call("GET", f"/api/models/{MODEL}/versions")
        draft = next(v for v in versions if v["status"] in ("DRAFT", "VALIDATED", "TESTED"))
        if draft["status"] == "DRAFT":
            validation = call("POST", f"/api/models/{MODEL}/drafts/{draft['id']}/validate")
            print("validate ", "ok" if validation["ok"] else validation["messages"])
        run = call("POST", f"/api/models/{MODEL}/drafts/{draft['id']}/tests/run")
        for r in run["results"]:
            outcome = (r["actualOutputs"].get("Assessment") or {}).get("outcome")
            mismatched = {k: r["actualOutputs"].get(k) for k, v in r["expectedOutputs"].items()
                          if not r["passed"]}
            print(f"{'PASS' if r['passed'] else 'FAIL'}  [{outcome}]  {r['name']}"
                  + (f"\n        actual: {json.dumps(mismatched)}" if mismatched else ""))
        print("all passed:", run["allPassed"], "-> version status", run["status"])


if __name__ == "__main__":
    main()
