#!/usr/bin/env python3
"""Deterministic OpenAI-compatible endpoint for Android instrumentation tests."""
import json
import sys
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SCREENSHOTS = Path(sys.argv[2]).resolve() if len(sys.argv) > 2 else Path(".").resolve()

class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length)
        if self.path.startswith("/e2e/screenshots/"):
            target = (SCREENSHOTS / self.path.removeprefix("/e2e/screenshots/")).resolve()
            if SCREENSHOTS not in target.parents:
                self.send_error(400)
                return
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(body)
            response = b"{}"
            self.send_response(201)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(response)))
            self.end_headers()
            self.wfile.write(response)
            return
        if self.path == "/e2e/capture-ready":
            response = b"{}"
            self.send_response(201)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(response)))
            self.end_headers()
            self.wfile.write(response)
            return
        if self.path == "/v1/chat/completions":
            prompt = json.loads(body).get("messages", [])[-1].get("content", "")
            content = "- The party discovered the Moonstone Vault." if "Session excerpt:" in prompt else "## Summary\nThe party found the Moonstone Vault.\n## Scenes\nThe vault was discovered.\n## NPCs\nNone.\n## Locations\nMoonstone Vault.\n## Plot threads\nExplore the vault.\n## Decisions\nProceed cautiously.\n## Loot\nNone."
            response = {"choices": [{"message": {"content": content}}]}
        elif self.path == "/v1/audio/transcriptions":
            response = {"text": "The party discovered the Moonstone Vault."}
        else:
            self.send_error(404)
            return
        encoded = json.dumps(response).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(encoded)))
        self.end_headers()
        self.wfile.write(encoded)
    def log_message(self, fmt, *args):
        print("%s - %s" % (self.log_date_time_string(), fmt % args), flush=True)

port = int(sys.argv[1]) if len(sys.argv) > 1 else 0
server = ThreadingHTTPServer(("0.0.0.0", port), Handler)
print(f"mock server listening on {server.server_port}", flush=True)
server.serve_forever()
