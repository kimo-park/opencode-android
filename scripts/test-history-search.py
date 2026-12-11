#!/usr/bin/env python3
"""Exercise a staged OpenCode JS runtime with a fake local model and disposable data.

Usage: python3 scripts/test-history-search.py --bun /path/to/host/bun \
       --entry /path/to/assets/runtime/server/index.js

This does not use Android, a real model, a user's HOME, or their OpenCode database.
It verifies the bundled server's search/read tools, not recall quality or phone behavior.
"""

import argparse
import base64
import json
import os
from pathlib import Path
import queue
import socket
import sqlite3
import subprocess
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.request import Request, urlopen


class Fixture:
    target = ""

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            messages = body.get("messages", [])
            user_indices = [i for i, msg in enumerate(messages) if msg.get("role") == "user"]
            start = user_indices[-1] if user_indices else -1
            last = json.dumps(messages[start].get("content", "")) if start >= 0 else ""
            tool_ran = any(msg.get("role") == "tool" for msg in messages[start + 1 :])
            command = None
            if "DISCOVER_FIXTURE" in last and not tool_ran:
                command = 'return search({query:"session search",namespace:"opencode.session"})'
            if "SEARCH_FIXTURE" in last and not tool_ran:
                command = 'return await tools.opencode.session.search({query:"emberglow"})'
            if "READ_FIXTURE" in last and not tool_ran:
                command = "return await tools.opencode.session.read({sessionID:" + json.dumps(Fixture.target) + "})"
            base = {"id": "chatcmpl-local", "object": "chat.completion.chunk", "created": 1700000000, "model": "fixture"}
            if command:
                delta = {"role": "assistant", "tool_calls": [{"index": 0, "id": "call_fixture", "type": "function", "function": {"name": "execute", "arguments": json.dumps({"code": command})}}]}
                reason = "tool_calls"
            else:
                # Deliberately omit the keyword from the summary: retrieval must
                # find the original text rather than merely echo a checkpoint.
                summary = "## Objective\n- Continue the project."
                content = summary if "Summarize only what the user and the assistant said" in last else "Fixture complete."
                delta, reason = {"role": "assistant", "content": content}, "stop"
            first = {**base, "choices": [{"index": 0, "delta": delta, "finish_reason": None}]}
            last_chunk = {**base, "choices": [{"index": 0, "delta": {}, "finish_reason": reason}]}
            data = ("data: " + json.dumps(first) + "\n\ndata: " + json.dumps(last_chunk) + "\n\ndata: [DONE]\n\n").encode()
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def log_message(self, *_args):
            pass

    def __enter__(self):
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), self.Handler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        return self.server.server_port

    def __exit__(self, *_):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join()


def unused_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


class Server:
    def __init__(self, bun, entry, root, enabled, extended=False):
        self.port = unused_port()
        self.logs = []
        self.lines = queue.Queue()
        home, project = root / "home", root / "project"
        env = {"PATH": os.defpath, "HOME": str(home), "XDG_CONFIG_HOME": str(home / ".config"),
               "XDG_DATA_HOME": str(home / ".local/share"), "XDG_CACHE_HOME": str(home / ".cache"),
               "XDG_STATE_HOME": str(home / ".local/state"), "TMPDIR": str(root),
               "OPENCODE_PASSWORD": "disposable-test-password", "LOCAL_TEST_KEY": "fixture-only",
               "OPENCODE_DISABLE_MODELS_FETCH": "true"}
        if enabled:
            env["OPENCODE_FLAGS"] = "sqlite_fts"
        if extended:
            env["OPENCODE_CONFIG_CONTENT"] = json.dumps({"compaction": {"keep": {"tokens": 30000}}})
        self.process = subprocess.Popen([str(bun), str(entry), "serve", "--hostname", "127.0.0.1", "--port", str(self.port), "--print-logs"],
                                        cwd=project, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                        text=True, bufsize=1)
        def collect():
            for line in self.process.stdout:
                self.logs.append(line.rstrip())
                self.lines.put(line)
        self.thread = threading.Thread(target=collect, daemon=True)
        self.thread.start()
        try:
            self.wait_log("server listening", 30)
        except BaseException:
            self.close()
            raise

    def wait_log(self, message, timeout):
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            try:
                line = self.lines.get(timeout=max(0.01, end - time.monotonic()))
            except queue.Empty:
                break
            if message in line:
                return
        raise RuntimeError("Server did not report " + message + "\n" + "\n".join(self.logs[-30:]))

    def request(self, path, body=None):
        auth = base64.b64encode(b"opencode:disposable-test-password").decode()
        request = Request(f"http://127.0.0.1:{self.port}" + path,
                          data=None if body is None else json.dumps(body).encode(),
                          headers={"Authorization": "Basic " + auth, "Content-Type": "application/json"})
        with urlopen(request, timeout=45) as response:
            data = response.read()
            return json.loads(data) if data else None

    def session(self, title):
        return self.request("/api/session", {"title": title})["data"]["id"]

    def prompt(self, session, text):
        path = "/api/session/" + session
        self.request(path + "/prompt", {"text": text})
        self.request("/api/experimental/session/" + session + "/wait", {})
        return self.request(path + "/message")["data"]

    def close(self):
        self.process.terminate()
        try:
            self.process.wait(timeout=15)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait(timeout=5)
        self.thread.join(timeout=5)
        self.process.stdout.close()


def tool_state(messages):
    calls = [part for msg in messages if msg.get("type") == "assistant"
             for part in msg.get("content", []) if part.get("type") == "tool" and part.get("name") == "execute"]
    if len(calls) != 1:
        raise AssertionError(f"Expected one execute call; received {len(calls)}")
    return calls[0]["state"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bun", type=Path, required=True)
    parser.add_argument("--entry", type=Path, required=True)
    args = parser.parse_args()
    bun, entry = args.bun.resolve(strict=True), args.entry.resolve(strict=True)
    with tempfile.TemporaryDirectory(prefix="opencode-history-test-") as directory, Fixture() as mock_port:
        root = Path(directory)
        home, project = root / "home", root / "project"
        config_dir = home / ".config/opencode"
        config_dir.mkdir(parents=True)
        project.mkdir()
        config = {"model": "test/fixture", "providers": {"test": {"name": "Local fixture", "env": ["LOCAL_TEST_KEY"],
                  "package": "@opencode/ai/providers/openai-compatible", "settings": {"baseURL": f"http://127.0.0.1:{mock_port}/v1"},
                  "models": {"fixture": {"name": "Fixture", "capabilities": {"tools": True, "input": ["text"], "output": ["text"]},
                                         "limit": {"context": 64000, "output": 4096}}}}}}
        (config_dir / "opencode.json").write_text(json.dumps(config))
        server = Server(bun, entry, root, enabled=True)
        try:
            Fixture.target = server.session("Earlier project decisions")
            server.prompt(Fixture.target, "For the release, the unique identifier is emberglow and the answer is 42.")
            server.request("/api/session/" + Fixture.target + "/compact", {})
            server.request("/api/experimental/session/" + Fixture.target + "/wait", {})
            context = server.request("/api/session/" + Fixture.target + "/context")["data"]
            assert any(item.get("type") == "compaction" for item in context), context
            assert "emberglow" not in json.dumps(context), context
            server.wait_log("session search build finished", 30)
            discovery = tool_state(server.prompt(server.session("Discovery experiment"), "DISCOVER_FIXTURE"))
            assert not discovery.get("metadata", {}).get("error"), discovery
            catalog = json.loads(discovery["content"][0]["text"])
            assert any(item["path"] == "tools.opencode.session.search" for item in catalog["items"]), catalog
            search = tool_state(server.prompt(server.session("Search experiment"), "SEARCH_FIXTURE"))
            assert not search.get("metadata", {}).get("error"), search
            results = json.loads(search["content"][0]["text"])["results"]
            assert any(item["sessionID"] == Fixture.target and any("emberglow" in match.get("snippet", "") for match in item["matches"]) for item in results), results
            read = tool_state(server.prompt(server.session("Read experiment"), "READ_FIXTURE"))
            assert not read.get("metadata", {}).get("error"), read
            result = json.loads(read["content"][0]["text"])
            assert result["session"]["sessionID"] == Fixture.target
            assert any("emberglow" in msg.get("text", "") and "42" in msg.get("text", "") for msg in result["messages"])
            print("PASS: agent discovers, searches and reads original text after compaction")
        finally:
            server.close()
        server = Server(bun, entry, root, enabled=False)
        try:
            disabled = tool_state(server.prompt(server.session("Opt-out experiment"), "SEARCH_FIXTURE"))
            assert disabled.get("metadata", {}).get("error") is True and "Unknown tool" in disabled["content"][0]["text"], disabled
            marker = server.session("Opt-out zebra marker")
            db = home / ".local/share/opencode/opencode.db"
            with sqlite3.connect(db) as conn:
                rows = conn.execute("SELECT d.session_id FROM session_search JOIN session_search_document d ON d.id = session_search.rowid WHERE session_search MATCH ?", ("zebra",)).fetchall()
            assert rows == [(marker,)], rows
            print("PASS: opt-out removes the tool but index triggers continue, as disclosed")
            # Each 25,000-character user message is ~6,250 estimated tokens.
            # Six messages exceed both tail budgets, so a larger keep budget
            # should retain more whole recent messages after manual compaction.
            baseline_id, longer_id = server.session("Normal tail"), server.session("Longer tail")
            for session in (baseline_id, longer_id):
                for i in range(6):
                    server.prompt(session, f"TAILMARKER_{i}_" + ("x" * 25000))
            server.request("/api/session/" + baseline_id + "/compact", {})
            server.request("/api/experimental/session/" + baseline_id + "/wait", {})
            baseline_context = json.dumps(server.request("/api/session/" + baseline_id + "/context")["data"])
            baseline_count = sum(f"TAILMARKER_{i}_" in baseline_context for i in range(6))
        finally:
            server.close()
        server = Server(bun, entry, root, enabled=False, extended=True)
        try:
            server.request("/api/session/" + longer_id + "/compact", {})
            server.request("/api/experimental/session/" + longer_id + "/wait", {})
            longer_context = json.dumps(server.request("/api/session/" + longer_id + "/context")["data"])
            longer_count = sum(f"TAILMARKER_{i}_" in longer_context for i in range(6))
            assert longer_count > baseline_count, (baseline_count, longer_count)
            print(f"PASS: extended tail retained {longer_count} marked messages vs {baseline_count} by default")
        finally:
            server.close()


if __name__ == "__main__":
    main()
