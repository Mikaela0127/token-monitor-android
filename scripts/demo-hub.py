#!/usr/bin/env python3
"""A stand-in hub that serves sample data, for README screenshots.

Usage: python3 scripts/demo-hub.py [port]   (default 17399)

It listens on 127.0.0.1 only. The Android emulator reaches it as http://10.0.2.2:<port>;
connect with any secret. Dates in the sample are moved so the latest day is yesterday and
the data looks fresh. Nothing here talks to a real hub.
"""
import datetime as dt
import json
import pathlib
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SAMPLE = json.loads((pathlib.Path(__file__).with_name("demo-hub-sample.json")).read_text(encoding="utf-8"))


def shift_months(month: str, by: int) -> str:
    year, mon = map(int, month.split("-"))
    total = year * 12 + mon - 1 + by
    return f"{total // 12:04d}-{total % 12 + 1:02d}"


def stats() -> dict:
    data = json.loads(json.dumps(SAMPLE))
    now = dt.datetime.now(dt.timezone.utc)
    stamp = now.isoformat(timespec="milliseconds").replace("+00:00", "Z")
    data["updatedAt"] = stamp
    data["limits"]["updatedAt"] = stamp
    history = data["historyPreview"]
    last_day = dt.date.fromisoformat(history["daily"][-1]["date"])
    day_shift = (dt.date.today() - dt.timedelta(days=1)) - last_day
    for day in history["daily"]:
        day["date"] = (dt.date.fromisoformat(day["date"]) + day_shift).isoformat()
    month_shift = (dt.date.today().year * 12 + dt.date.today().month) - (
        int(history["monthly"][-1]["month"][:4]) * 12 + int(history["monthly"][-1]["month"][5:])
    )
    for month in history["monthly"]:
        month["month"] = shift_months(month["month"], month_shift)
    for provider in data["limits"]["providers"]:
        for window in provider.get("windows", []):
            if "resetsAt" in window:
                hours = 3 if window.get("kind") == "session" else 24 * 5
                window["resetsAt"] = (now + dt.timedelta(hours=hours)).isoformat().replace("+00:00", "Z")
    return data


class Handler(BaseHTTPRequestHandler):
    def send_json(self, status: int, body: dict) -> None:
        raw = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self) -> None:
        path = self.path.split("?", 1)[0]
        if path == "/api/health":
            self.send_json(200, {"ok": True})
        elif path == "/api/stats":
            self.send_json(200, stats())
        elif path == "/api/stats/stream":
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.send_header("Cache-Control", "no-cache")
            self.end_headers()
            try:
                self.wfile.write(f"event: snapshot\ndata: {json.dumps({'stats': stats()})}\n\n".encode())
                self.wfile.flush()
                while True:
                    time.sleep(15)
                    self.wfile.write(b": keep-alive\n\n")
                    self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError):
                pass
        else:
            self.send_json(404, {"error": "not_found"})


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 17399
    print(f"Demo hub on http://127.0.0.1:{port} (emulator: http://10.0.2.2:{port})")
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
