#!/usr/bin/env python3
"""Two-instance V1.3 smoke test against disposable loopback MySQL and Redis."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack, contextmanager
from datetime import datetime
from email.parser import BytesParser
from email.policy import default
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from io import BytesIO
from pathlib import Path
from zipfile import ZipFile
import base64
import hashlib
import json
import os
import re
import socket
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request
import uuid

DB_URL = os.environ["AGENT_TEST_DB_URL"]
if not re.fullmatch(r"jdbc:mysql://127\.0\.0\.1:\d+/[a-zA-Z0-9_]+_test", DB_URL):
    raise SystemExit("Provide a disposable loopback MySQL database with an _test suffix.")
REDIS_PORT = int(os.environ["CHAT_TEST_REDIS_PORT"])
JAR = str(Path(sys.argv[1]).resolve(strict=True))
JAVA = str(Path(os.environ["JAVA_HOME"]) / "bin/java") if "JAVA_HOME" in os.environ else "java"
NAMESPACE = "ittest-" + uuid.uuid4().hex + ":chat_demo"
CHAT_KEYS = NAMESPACE + ":chat:v13:"
GATE = CHAT_KEYS + "admission"
ISSUER = "https://chat-it.example.test"
AUD = "chat-integration"
PREFIX = "/api/chat/h5"
INPUTS = os.environ.get("CHAT_TEST_INPUTS") == "1"
AUTH = os.environ.get("CHAT_TEST_LOCAL_AUTH") == "1"
ADMIN_ISSUER = "https://admin-it.example.test"
ADMIN_AUD = "admin-integration"
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def redis(*parts):
    wire = b"*%d\r\n" % len(parts)
    for part in parts:
        text = str(part).encode()
        wire += b"$%d\r\n" % len(text) + text + b"\r\n"
    with socket.create_connection(("127.0.0.1", REDIS_PORT), 3) as conn:
        conn.sendall(wire)
        data = conn.recv(1024)
        assert data[:1] in (b"+", b":"), data
        return data


def account_keys(subject):
    fields = (ISSUER.encode(), subject.encode())
    owner = hashlib.sha256(b"".join(len(x).to_bytes(4, "big") + x for x in fields)).hexdigest()
    return CHAT_KEYS + "account:{" + owner + "}:"


def check_temporary_key(key, kind):
    assert redis("TYPE", key) == b"+" + kind.encode() + b"\r\n", key
    assert int(redis("PTTL", key)[1:]) > 0, key


def b64(value):
    return base64.urlsafe_b64encode(value).decode().rstrip("=")


def jwt(key, subject, issuer=ISSUER, audience=AUD, scope=None):
    now = int(time.time())
    parts = [{"alg": "RS256", "typ": "JWT", "kid": "it"},
             {"iss": issuer, "aud": audience, "sub": subject, "iat": now, "exp": now + 600}]
    if scope:
        parts[1]["scope"] = scope
    data = ".".join(b64(json.dumps(x).encode()) for x in parts)
    sig = subprocess.check_output(["openssl", "dgst", "-sha256", "-sign", str(key)], input=data.encode())
    return data + "." + b64(sig)


def request(base, path, token, body=None, *, method=None, accept="application/json", cursor=None, extra=None):
    headers = {"Accept": accept}
    if token:
        headers["Authorization"] = "Bearer " + token
    if body is not None:
        headers["Content-Type"] = "application/json"
    headers.update(extra or {})
    if cursor is not None:
        headers["Last-Event-ID"] = str(cursor)
    req = urllib.request.Request(base + path, data=json.dumps(body).encode() if body is not None else None,
                                 headers=headers, method=method)
    try:
        return OPENER.open(req, timeout=20)
    except urllib.error.HTTPError as exc:
        return exc


def api(base, path, token, expected, body=None, method=None):
    with request(base, path, token, body, method=method) as response:
        result = json.load(response)
        assert response.status == expected, (path, expected, response.status, result.get("code"))
        return result["data"] if expected < 400 else result["code"]


def until(read, predicate, timeout=20):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        value = read()
        if predicate(value):
            return value
        time.sleep(.15)
    raise AssertionError("timed out waiting for backend state")


def frame(stream):
    items = {}
    for raw in iter(stream.readline, b""):
        line = raw.decode("utf-8").rstrip("\r\n")
        if not line and "event" in items:
            items["data"] = json.loads(items["data"])
            return items
        if not line or line.startswith(":"):
            continue
        field, _, value = line.partition(":")
        items[field] = value.removeprefix(" ")
    return None


class Model(BaseHTTPRequestHandler):
    keyset = b""
    pause = threading.Event()
    requests = []
    pictures = []
    uploads = []
    deleted = []
    image_gate = threading.Event()
    summary_gate = threading.Event()
    summaries = []
    summary_result = ("已确认编号 42。", "stop")
    png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    lock = threading.Lock()

    def do_GET(self):
        if self.path != "/jwks":
            self.send_error(404)
            return
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(self.keyset)))
        self.end_headers()
        self.wfile.write(self.keyset)

    def do_DELETE(self):
        if not self.path.startswith("/v1/files/file-"):
            return self.send_error(404)
        self.deleted.append(self.path.split("/")[-1])
        # A deferred deletion must not turn a successful reply into a failure.
        self.send_response(503 if self.path.endswith("file-1") else 204)
        self.end_headers()

    def do_POST(self):
        if self.path == "/v1/files":
            body = self.rfile.read(int(self.headers["Content-Length"]))
            form = BytesParser(policy=default).parsebytes(
                ("Content-Type: " + self.headers["Content-Type"] + "\r\n\r\n").encode() + body)
            fields = {p.get_param("name", header="content-disposition"): p.get_payload(decode=True)
                      for p in form.iter_parts()}
            self.uploads.append(fields)
            if b"reject-fixture" in fields["file"]:
                return self.send_error(422)
            if b"timeout-fixture" in fields["file"]:
                return self.send_error(504)
            data = json.dumps({"id": f"file-{len(self.uploads)}"}).encode()
            self.send_response(201)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
            return
        if self.path == "/v1/images/generations":
            payload = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            with self.lock:
                self.pictures.append((self.headers.get("Idempotency-Key"), payload))
            if payload["prompt"] in ("image-429", "image-504"):
                return self.send_error(int(payload["prompt"][-3:]))
            if payload["prompt"] == "slow":
                self.image_gate.wait(15)
            result = {"data": [{"b64_json": self.png}]}
            if payload["prompt"] == "refuse":
                result = {"error": {"code": "content_policy_violation"}}
            if payload["prompt"] == "invalid":
                result = {"data": [{"b64_json": "bm90LXBuZw=="}]}
            data = json.dumps(result).encode()
            self.send_response(400 if "error" in result else 200)
            self.send_header("Content-Type", "application/json")
            self.send_header("x-request-id", "image-fixture")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            try:
                self.wfile.write(data)
            except OSError:
                pass
            return
        if self.path != "/v1/chat/completions":
            self.send_error(404)
            return
        payload = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        with self.lock:
            self.requests.append(payload)
        prompt = payload["messages"][-1]["content"]
        if prompt in ("fault-429", "fault-408", "fault-504"):
            self.send_error(int(prompt[-3:]))
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        lost_tail = prompt in ("fault-stop", "fault-length")
        if lost_tail:
            self.send_header("Content-Length", "4096")  # Cut the connection in the usage frame.
        self.end_headers()
        try:
            if lost_tail:
                self.emit({"choices": [{"delta": {"content": "总价"}}]})
                self.emit({"choices": [{"delta": {"content": "不是100元"}, "finish_reason": prompt[6:]}]})
                self.wfile.write(b'data: {"usage":')
                return
            if isinstance(prompt, str) and prompt.startswith("capacity-"):
                self.emit({"choices": [{"delta": {"content": prompt}}]})
                self.pause.wait(60)
                self.emit({"choices": [{"delta": {"content": "!"}, "finish_reason": "stop"}]})
                return
            if prompt in ("fault-idle", "fault-eof"):
                self.emit({"choices": [{"delta": {"content": "已收到"}}], "usage": {"prompt_tokens": 7}})
                if prompt == "fault-idle":
                    time.sleep(5)
                return
            if prompt == "请按要求汇总以上记录。":
                result, reason = self.summary_result
                self.summaries.append((self.headers["Idempotency-Key"], payload))
                self.summary_gate.wait(10)
                self.emit({"choices": [{"delta": {"content": result}, "finish_reason": reason}],
                           "usage": {"prompt_tokens": 301, "completion_tokens": 9, "total_tokens": 310}})
                self.wfile.write(b"data: [DONE]\n\n")
                return
            if prompt in ("probe-short", "probe-long"):
                for _ in range(1 if prompt == "probe-short" else 32):
                    self.emit({"choices": [{"delta": {"content": "x" * 4096}}]})
                    time.sleep(.015)
                self.pause.wait(18)
                self.emit({"choices": [{"delta": {"content": "!"}, "finish_reason": "stop"}]})
                self.wfile.write(b"data: [DONE]\n\n")
                return
            if prompt == "问" * 2000:
                self.emit({"choices": [{"delta": {"content": "答" * 20}, "finish_reason": "stop"}],
                           "usage": {"prompt_tokens": 3001, "completion_tokens": 20, "total_tokens": 3021}})
                return
            if prompt == "token-check":
                self.emit({"choices": [{"delta": {"content": "答" * 100}, "finish_reason": "stop"}]})
                self.emit({"choices": [], "usage": {"prompt_tokens": 42, "completion_tokens": 12, "total_tokens": 54,
                                                    "completion_tokens_details": {"reasoning_tokens": 2}}})
                self.wfile.write(b"data: [DONE]\n\n")
                return
            if prompt in ("long-answer", "over-limit-answer"):
                for _ in range(17 if prompt == "long-answer" else 64):
                    self.emit({"choices": [{"delta": {"content": "x" * 4096}}]})
                if prompt == "long-answer":
                    self.emit({"choices": [], "usage": {"prompt_tokens": 42, "completion_tokens": 9, "total_tokens": 51}})
                    self.emit({"choices": [], "usage": {"prompt_tokens": 42, "completion_tokens": 17408, "total_tokens": 17450}})
                if prompt == "over-limit-answer":
                    self.emit({"choices": [{"delta": {"content": "超"}}],
                               "usage": {"prompt_tokens": 7, "completion_tokens": 65537, "total_tokens": 65544}})
                self.emit({"choices": [{"delta": {}, "finish_reason": "stop"}]})
                self.wfile.write(b"data: [DONE]\n\n")
                return
            if prompt == "truncate":
                self.emit({"choices": [{"delta": {"content": "上半段"}, "finish_reason": "length"}],
                           "usage": {"completion_tokens": 3}})
                return
            if isinstance(prompt, str) and prompt.startswith("empty-case-"):
                delta = {"empty-case-role": {"role": "assistant"},
                         "empty-case-reasoning": {"reasoning_content": "activity"},
                         "empty-case-space": {"content": " \n\t"}}[prompt]
                self.emit({"choices": [{"delta": delta}]})
                self.emit({"choices": [{"delta": {}, "finish_reason": "stop"}]})
                self.wfile.write(b"data: [DONE]\n\n")
                return
            self.emit({"choices": [{"delta": {"content": "总价"}}]})
            self.pause.wait(15)
            self.emit({"choices": [{"delta": {"content": "不是100元"}, "finish_reason": "stop"}]})
            self.wfile.write(b"data: [DONE]\n\n")
            self.wfile.flush()
        except OSError:
            pass  # a cancelled generation closes the fake upstream

    def emit(self, data):
        self.wfile.write(b"data: " + json.dumps(data, ensure_ascii=False).encode() + b"\r\n\r\n")
        self.wfile.flush()

    def log_message(self, *_):
        pass


@contextmanager
def packaged(root, label, upstream, redis_port=REDIS_PORT, processes=None):
    work = root / label
    work.mkdir()
    env = os.environ | {
        "SPRING_PROFILES_ACTIVE": "chat",
        "SPRING_DATASOURCE_URL": DB_URL,
        "SPRING_DATASOURCE_USERNAME": os.environ["AGENT_TEST_DB_USERNAME"],
        "SPRING_DATASOURCE_PASSWORD": os.environ["AGENT_TEST_DB_PASSWORD"],
        "SPRING_DATA_REDIS_HOST": "127.0.0.1",
        "SPRING_DATA_REDIS_PORT": str(redis_port),
        "CHAT_REDIS_NAMESPACE": NAMESPACE,
        "CHAT_MODEL": "controlled-fake",
        "CHAT_MODEL_URL": upstream + "/v1/chat/completions",
        "CHAT_MODEL_API_KEY": "",
        "CHAT_JWT_ISSUER": ISSUER,
        "CHAT_JWT_AUDIENCE": AUD,
        "CHAT_JWT_JWK_SET_URI": upstream + "/jwks",
    }
    if os.environ.get("CHAT_TEST_CAPACITY"):
        env.update(CHAT_GENERATIONSLOTS="128", CHAT_SUBSCRIBERS="512", CHAT_RECOVERYREADERS="32",
                   CHAT_MODELIDLE="70s")
    if label == "faults":
        env["CHAT_MODELIDLE"] = "2s"
    if os.environ.get("CHAT_TEST_WORKER_EXIT"):
        env.update({"CHAT_GENERATIONSLOTS": "1", "CHAT_PENDINGSLOTS": "2", "CHAT_PEROWNERRUNS": "1",
                    "CHAT_GENERATIONTIMEOUT": "45s", "CHAT_QUEUESECONDS": "10"})
    if os.environ.get("CHAT_TEST_COMPACTION"):
        env.update({"CHAT_COMPACTION_ENABLED": str(label in ("a", "b")).lower(),
                    "CHAT_COMPACTION_AUTOMATIC": str(label == "b").lower(),
                    "CHAT_REQUESTSPERMINUTE": "250", "CHAT_COMPACTION_TIMEOUT": "4s"})
    if AUTH:
        env.update({
            "SPRING_PROFILES_ACTIVE": "chat,h5-auth",
            "SERVER_FORWARD_HEADERS_STRATEGY": "native",
            "AGENT_JWT_ISSUER": ADMIN_ISSUER,
            "AGENT_JWT_AUDIENCE": ADMIN_AUD,
            "AGENT_JWT_JWK_SET_URI": upstream + "/jwks",
            "H5_JWT_PRIVATE_KEY": (root / "h5-private.pem").as_uri(),
            "H5_JWT_PUBLIC_KEY": (root / "h5-public.pem").as_uri(),
        })
    if INPUTS:
        from chat_inputs_fixture import settings
        env.update(settings(root, upstream))
        env["CHAT_ATTACHMENTSLOTS"] = "1"
        env.update({"CHAT_COMPACTION_ENABLED": "true", "CHAT_COMPACTION_AUTOMATIC": str(label == "b").lower(),
                    "CHAT_REQUESTSPERMINUTE": "50"})
        env["SPRING_PROFILES_ACTIVE"] += ",docs"
    log = work / "app.log"
    with log.open("wb") as out:
        p = subprocess.Popen([JAVA, "-jar", JAR, "--server.address=127.0.0.1", "--server.port=0"],
                             cwd=work, env=env, stdout=out, stderr=subprocess.STDOUT)
        try:
            def address():
                content = log.read_text(errors="replace")
                if p.poll() is not None:
                    raise RuntimeError(content[-4500:])
                match = re.search(r"Tomcat started on port (\d+)", content)
                if match and "Started PlatformApplication in" in content:
                    return "http://127.0.0.1:" + match.group(1)
                return None
            base = until(address, bool, 60)
            if processes is not None:
                processes[label] = p
            yield base
        finally:
            p.terminate()
            try:
                p.wait(timeout=10)
            except subprocess.TimeoutExpired:
                p.kill()
                p.wait()


def utc_time(value):
    # Jackson omits trailing fractional zeros. Python 3.9 fromisoformat only accepts 3 or 6 digits.
    return datetime.strptime(value, "%Y-%m-%dT%H:%M:%S" + (".%f" if "." in value else ""))


def scenario(a, b, owner, stranger, stream_log, account):
    def state(base, rid, token=owner, status=200):
        return api(base, PREFIX + "/runs/" + rid, token, status)

    def access_logs(trace_id):
        return [json.loads(line) for line in stream_log.read_text().splitlines()
                if line.startswith("{") and trace_id in line and '"HTTP request completed"' in line]

    session = api(a, PREFIX + "/sessions", owner, 201, {"title": "测试"})["id"]
    run_endpoint = PREFIX + "/sessions/" + session + "/runs"
    question = {"text": "总价测试", "clientRequestId": "one"}
    def send(base):
        with request(base, run_endpoint, owner, question) as assigned:
            body = json.load(assigned)
            assert assigned.status in (200, 202), body
            return assigned.status, body["data"]

    with ThreadPoolExecutor(max_workers=2) as both:
        assigned = list(both.map(send, [a, b]))
    assert sorted(x[0] for x in assigned) == [200, 202]
    rid = assigned[0][1]["runId"]
    assert assigned[1][1]["runId"] == rid
    assert api(b, run_endpoint, owner, 409, {**question, "text": "另一问题"}) == "KEY_CONFLICT"
    assert api(b, run_endpoint, owner, 409, {**question, "clientRequestId": "busy"}) == "SESSION_BUSY"
    assert state(b, rid, stranger, 404) == "NOT_FOUND"
    with request(b, PREFIX + "/runs/" + rid + "/events", stranger, accept="text/event-stream") as denied:
        assert denied.status == 404
    with request(b, PREFIX + "/runs/" + rid + "/events", owner, accept="text/event-stream") as reader:
        assert reader.status == 200
        initial = frame(reader)
        assert initial["event"] == "delta" and initial["id"] == "1" and initial["data"]["text"] == "总价"
        check_temporary_key(CHAT_KEYS + "run:" + rid, "stream")
        for suffix in ("generation", "rate", "subscription"):
            check_temporary_key(account + suffix, "zset")
        trace_id = reader.headers["X-Trace-Id"]
        assert trace_id and not access_logs(trace_id)
    running = state(b, rid)
    assert running["status"] == "RUNNING"
    history_path = PREFIX + "/sessions/" + session + "/messages"
    assert api(b, history_path, stranger, 404) == "NOT_FOUND"
    pending_rows = api(b, history_path, owner, 200)["messages"]
    assert len(pending_rows) == 2 and all(row["finishedAt"] is None for row in pending_rows)
    assert api(a, PREFIX + "/sessions/" + session + "/delete", owner, 409, {}) == "SESSION_BUSY"
    Model.pause.set()
    with request(b, PREFIX + "/runs/" + rid + "/events", owner, accept="text/event-stream", cursor=1) as reader:
        if (second := frame(reader)) and second["event"] == "delta":
            assert second["id"] == "2" and second["data"]["text"] == "不是100元"
            second = frame(reader)
        assert second["event"] == "terminal" and "id" not in second
    done = until(lambda: state(a, rid), lambda v: v["status"] == "COMPLETED")
    assert "finishedAt" not in done
    first_reply = api(b, history_path + "?size=1", owner, 200)["messages"][0]
    assert first_reply["runId"] == rid
    assert utc_time(first_reply["finishedAt"]) >= utc_time(first_reply["createdAt"])
    assert done["text"] == "总价不是100元" and done["snapshotSeq"] == 2 and len(Model.requests) == 1
    logs = until(lambda: access_logs(trace_id), bool)
    assert len(logs) == 1 and logs[0]["endReason"] in {"completed", "disconnected"}, [row.get("endReason") for row in logs]

    Model.pause.clear()
    question = {"text": "停止测试", "clientRequestId": "two"}
    task = api(a, run_endpoint, owner, 202, question)
    rid = task["runId"]
    until(lambda: state(b, rid), lambda v: v["snapshotSeq"] == 1)
    cancel = PREFIX + "/runs/" + rid + "/cancel"
    cancelled = api(b, cancel, owner, 200, method="POST")
    assert cancelled["status"] == "CANCELLED" and cancelled["usage"] is None
    assert api(a, cancel, owner, 200, method="POST")["text"] == "总价"
    Model.pause.set()
    retry = api(b, PREFIX + "/runs/" + rid + "/regenerate", owner, 202, {"clientRequestId": "three"})
    assert retry["userMessageId"] == task["userMessageId"] and retry["assistantMessageId"] != task["assistantMessageId"]
    until(lambda: state(a, retry["runId"]), lambda v: v["status"] == "COMPLETED")
    messages = api(b, PREFIX + "/sessions/" + session + "/messages", owner, 200)
    assert messages["activeRun"] is None and len(messages["messages"]) == 5
    assert messages["messages"][1]["finishedAt"] == first_reply["finishedAt"]
    for row in messages["messages"]:
        assert (row["finishedAt"] is None) == (row["role"] == "user")
    assert len(Model.requests) == 3
    assert [m["content"] for m in Model.requests[-1]["messages"]] == ["总价测试", "总价不是100元", "停止测试"]
    print("Two real JARs: idempotent send, cross-instance SSE and resume, terminal GET, ownership, cancellation, retry, context.")


def exercise_first_message(a, b, owner, stranger):
    path = PREFIX + "/sessions/start"
    key = uuid.uuid4().hex
    before = api(a, PREFIX + "/sessions", owner, 200)["sessions"]
    assert api(a, path, owner, 400, {"text": " ", "clientRequestId": key}) == "VALIDATION_FAILED"
    assert api(a, PREFIX + "/sessions", owner, 200)["sessions"] == before
    question = {"text": "一二三四五六七八九十甲乙丙丁\n正文", "clientRequestId": key}
    calls = len(Model.requests)
    for accept in ("application/json;q=0", "*/*, application/json;q=0"):
        with request(a, path, owner, question, accept=accept) as rejected:
            assert rejected.status == 406 and not rejected.read() and rejected.headers["X-Trace-Id"]
    with request(a, path, owner, question, extra={"Content-Type": "text/plain"}) as rejected:
        assert rejected.status == 415
        error = json.load(rejected)
        assert error["code"] == "UNSUPPORTED_MEDIA_TYPE" and error["data"] is None
        assert error["traceId"] == rejected.headers["X-Trace-Id"]
    assert len(Model.requests) == calls and api(a, PREFIX + "/sessions", owner, 200)["sessions"] == before
    assert redis("SET", GATE, "PAUSED", "EX", "300") == b"+OK\r\n"
    try:
        assert api(a, path, owner, 503, question) == "SERVICE_UNAVAILABLE"
        assert api(a, PREFIX + "/sessions", owner, 200)["sessions"] == before
    finally:
        redis("SET", GATE, "OPEN", "EX", "300")

    def start(base):
        with request(base, path, owner, question) as response:
            return response.status, json.load(response)["data"]

    with ThreadPoolExecutor(max_workers=2) as both:
        results = list(both.map(start, [a, b]))
    assert sorted(code for code, _ in results) == [200, 202]
    session = results[0][1]
    assert session["id"] == results[1][1]["id"]
    assert session["title"] == "一二三四五六七八九十甲乙..."
    assert api(b, path, owner, 409, {**question, "text": "changed"}) == "KEY_CONFLICT"
    history = PREFIX + "/sessions/" + session["id"] + "/messages"
    assert api(b, history, stranger, 404) == "NOT_FOUND"
    rows = until(lambda: api(b, history, owner, 200), lambda value: value["activeRun"] is None)
    assert len(rows["messages"]) == 2 and rows["messages"][0]["body"] == question["text"]
    assert len(Model.requests) == calls + 1
    # Different sessions on separate nodes must not contend on missing request keys.
    titles = [("普通标题", "普通标题"), ("a" + "\u0301" * 120, "...")]
    with ThreadPoolExecutor(max_workers=2) as both:
        starts = [both.submit(api, node, path, owner, 202, {"text": text, "clientRequestId": uuid.uuid4().hex})
                  for node, (text, _) in zip((a, b), titles)]
    for (text, title), future in zip(titles, starts):
        created = future.result()
        assert created["title"] == title and len(created["title"]) <= 120
        history = PREFIX + "/sessions/" + created["id"] + "/messages"
        rows = until(lambda: api(b, history, owner, 200), lambda value: value["activeRun"] is None)
        assert rows["messages"][0]["body"] == text
    assert len(Model.requests) == calls + 3
    path = PREFIX + "/sessions/" + session["id"]
    api(a, path + "/rename", stranger, 404, {"title": "denied"})
    api(b, path + "/rename", owner, 400, {"title": " "})
    api(b, path + "/rename", owner, 400, {"title": "问" * 121})
    assert api(a, path + "/rename", owner, 200, {"title": "  新名字 "})["title"] == "新名字"
    assert any(s["id"] == session["id"] and s["title"] == "新名字"
               for s in api(b, PREFIX + "/sessions", owner, 200)["sessions"])
    run = api(a, path + "/messages", owner, 200)["messages"][-1]["runId"]
    api(a, path + "/delete", stranger, 404, {})
    api(b, path + "/delete", owner, 200, {})
    api(a, path + "/delete", owner, 200, {})
    api(b, path + "/rename", owner, 404, {"title": "renamed"})
    assert all(s["id"] != session["id"] for s in api(a, PREFIX + "/sessions", owner, 200)["sessions"])
    api(a, path + "/messages", owner, 404)
    api(b, path + "/context", owner, 404)
    api(b, PREFIX + "/runs/" + run, owner, 404)
    api(b, PREFIX + "/sessions/start", owner, 404, question)
    with request(a, PREFIX + "/runs/" + run + "/events", owner, accept="text/event-stream") as denied:
        assert denied.status == 404
    print("Session: rename, logical deletion, cross-owner denial, replay and stream visibility.")
    print("First message: validation and closed admission leave no session, atomic cross-JAR replay, title, ownership.")


def exercise_automatic_context(a, b, owner, stranger):
    path = PREFIX + "/sessions/start"
    before = len(Model.requests)
    assert api(a, path, owner, 400, {"text": "x" * 65537, "clientRequestId": "oversize"}) == "VALIDATION_FAILED"
    question = "问" * 4000
    session = api(a, path, owner, 202, {"text": question, "clientRequestId": uuid.uuid4().hex})
    path = PREFIX + "/sessions/" + session["id"]
    rows = until(lambda: api(b, path + "/messages", owner, 200), lambda r: r["activeRun"] is None)
    assert rows["messages"][0]["body"] == question
    assert Model.requests[-1]["messages"][-1]["content"] == question
    context = path + "/context?modelId=default"
    api(a, context, stranger, 404)
    report = api(b, context, owner, 200)
    assert report["coverage"] == "COMPLETE" and report["includedTurns"] == 1 and report["lastUsage"] is None, report
    assert report["estimated"] == 12000 + len(rows["messages"][-1]["body"].encode()) + 16
    reply = api(b, path + "/runs", owner, 202, {"text": "long-answer", "clientRequestId": "long-output"})
    state = until(lambda: api(a, PREFIX + "/runs/" + reply["runId"], owner, 200), lambda r: r["status"] == "COMPLETED")
    assert state["text"] == "x" * (17 * 4096)
    assert not ({"max_tokens", "max_completion_tokens"} & Model.requests[-1].keys())
    report = api(a, context, owner, 200)
    assert report["coverage"] == "TURN_TOO_LARGE" and report["includedTurns"] == 0, report
    assert report["lastUsage"] == state["usage"] == {"promptTokens": 42, "completionTokens": 17408, "totalTokens": 17450}, report
    capped = api(a, path + "/runs", owner, 202, {"text": "over-limit-answer", "clientRequestId": "cap"})
    state = until(lambda: api(b, PREFIX + "/runs/" + capped["runId"], owner, 200), lambda r: r["status"] == "INTERRUPTED")
    assert state["errorCode"] == "OUTPUT_LIMIT" and state["text"] == "x" * 262144
    assert state["usage"] == {"promptTokens": 7, "completionTokens": 65537, "totalTokens": 65544}, state["usage"]
    assert [m["content"] for m in Model.requests[-1]["messages"]] == ["over-limit-answer"]
    assert len(Model.requests) == before + 3
    measured = api(a, PREFIX + "/sessions/start", owner, 202,
                   {"text": "token-check", "clientRequestId": uuid.uuid4().hex})
    measured_path = PREFIX + "/sessions/" + measured["id"]
    until(lambda: api(b, measured_path + "/messages", owner, 200), lambda r: r["activeRun"] is None)
    report = api(b, measured_path + "/context?modelId=default", owner, 200)
    assert report["lastUsage"] == {"promptTokens": 42, "completionTokens": 12, "totalTokens": 54}, report
    assert report["estimated"] == len("token-check") + 16 + 10, report
    print("Automatic context: full 12,000-byte input and 68 KiB answer, bounded history, 256 KiB safety cap.")

    # The first pair has no usage and costs 3000 bytes with framing. Subtracting it from
    # the second prompt's 3001 tokens would nearly erase the cost of the 6000-byte question.
    first = "x" * (3000 - 16 - len("总价不是100元".encode()))
    mixed = api(a, PREFIX + "/sessions/start", owner, 202, {"text": first, "clientRequestId": "mixed"})
    path = PREFIX + "/sessions/" + mixed["id"]
    until(lambda: api(b, path + "/messages", owner, 200), lambda r: r["activeRun"] is None)
    api(b, path + "/runs", owner, 202, {"text": "问" * 2000, "clientRequestId": "mixed-second"})
    until(lambda: api(a, path + "/messages", owner, 200), lambda r: r["activeRun"] is None)
    report = api(a, path + "/context?modelId=default", owner, 200)
    assert report["estimated"] == 3000 + 3001 + 16 + 20 and report["lastUsage"]["totalTokens"] == 3021, report
    large = "y" * 14000
    api(a, path + "/runs", owner, 202, {"text": large, "clientRequestId": "mixed-third"})
    until(lambda: api(b, path + "/messages", owner, 200), lambda r: r["activeRun"] is None)
    assert [m["content"] for m in Model.requests[-1]["messages"]] == [large]
    print("Mixed history: the current question retains its budget when earlier byte estimates leave the window.")


def exercise_continuation(a, b, owner, stranger):
    session = api(a, PREFIX + "/sessions", owner, 201, {})["id"]
    path = PREFIX + "/sessions/" + session
    before = len(Model.requests)
    first = api(a, path + "/runs", owner, 202, {"text": "truncate", "clientRequestId": "first"})
    source = PREFIX + "/runs/" + first["runId"]
    state = until(lambda: api(b, source, owner, 200), lambda r: r["status"] == "INTERRUPTED")
    assert (state["errorCode"], state["text"]) == ("OUTPUT_LIMIT", "上半段")
    assert state["usage"] == {"completionTokens": 3, "promptTokens": None, "totalTokens": None}
    assert not ({"max_tokens", "max_completion_tokens"} & Model.requests[-1].keys())
    assert len(Model.requests) == before + 1
    assert api(b, path + "/messages", owner, 200)["messages"][-1]["errorCode"] == "OUTPUT_LIMIT"
    intent = {"clientRequestId": "continue-once"}
    assert api(b, source + "/continue", stranger, 404, intent) == "NOT_FOUND"
    changed = dict(intent, modelVersion="obsolete")
    assert api(b, source + "/continue", owner, 400, changed) == "MODEL_CHANGED"
    assert api(a, source + "/regenerate", owner, 400,
               dict(intent, attachmentIds=[str(uuid.uuid4())])) == "VALIDATION_FAILED"
    assert len(Model.requests) == before + 1
    Model.pause.clear()
    try:
        def submit(base):
            with request(base, source + "/continue", owner, intent) as response:
                return response.status, json.load(response)["data"]
        with ThreadPoolExecutor(max_workers=2) as both:
            results = list(both.map(submit, [a, b]))
        assert sorted(code for code, _ in results) == [200, 202]
        job = results[0][1]
        assert results[1][1]["runId"] == job["runId"] and job["userMessageId"] == first["userMessageId"]
        assert api(a, source + "/regenerate", owner, 409, intent) == "KEY_CONFLICT"
        assert api(b, source + "/continue", owner, 409, changed) == "KEY_CONFLICT"
        resumed = PREFIX + "/runs/" + job["runId"]
        with request(b, resumed + "/events", owner, accept="text/event-stream") as stream:
            delta = frame(stream)
            assert delta["id"] == "1" and delta["data"]["text"] == "总价"
        parts = Model.requests[-1]["messages"]
        assert [m["role"] for m in parts] == ["user", "assistant", "user"]
        assert [m["content"] for m in parts[:2]] == ["truncate", "上半段"]
        assert "续写" in parts[-1]["content"]
    finally:
        Model.pause.set()
    final = until(lambda: api(a, resumed, owner, 200), lambda r: r["status"] == "COMPLETED")
    assert final["text"] == "上半段总价不是100元"
    assert api(a, source, owner, 200) == state
    assert api(b, source + "/continue", owner, 200, intent)["runId"] == job["runId"]
    for target in (source, resumed):
        assert api(a, target + "/continue", owner, 409, {"clientRequestId": "stale"}) == "RETRY_NOT_ALLOWED"
    history = api(b, path + "/messages", owner, 200)["messages"]
    assert [m["body"] for m in history] == ["truncate", final["text"]]
    later = api(a, path + "/runs", owner, 202, {"text": "next", "clientRequestId": "next"})
    until(lambda: api(b, PREFIX + "/runs/" + later["runId"], owner, 200), lambda r: r["status"] == "COMPLETED")
    assert [m["content"] for m in Model.requests[-1]["messages"]] == ["truncate", final["text"], "next"]
    assert len(Model.requests) == before + 3
    print("Continuation: concurrent replay, permission, immutable source, suffix-only SSE, merged history and context.")


def exercise_capacity(a, b, key, worker):
    def start(name):
        token = jwt(key, name)
        session = PREFIX + "/sessions/" + api(a, PREFIX + "/sessions", token, 201, {})["id"]
        body = {"text": name, "clientRequestId": name}
        run = api(a, session + "/runs", token, 202, body)["runId"]
        assert api(b, session + "/runs", token, 200, body)["runId"] == run
        return token, PREFIX + "/runs/" + run, name

    def subscribe(item):
        token, path, name = item
        stream = request(a, path + "/events", token, accept="text/event-stream")
        assert stream.status == 200, stream.status
        first = frame(stream)
        assert first["event"] == "delta" and first["data"]["text"] == name, first
        assert first["data"]["runId"] == path.rsplit("/", 1)[1], first
        return stream

    def check(item):
        token, path, name = item
        result = api(b, path, token, 200)
        assert (result["status"], result["text"]) == ("COMPLETED", name + "!"), result

    with ThreadPoolExecutor(max_workers=12) as pool:
        for count in (10, 30, 50, 100, 128):
            Model.pause.clear()
            before = len(Model.requests)
            started = time.monotonic()
            batch = list(pool.map(start, [f"capacity-{count}-{i}" for i in range(count)]))
            try:
                streams = list(pool.map(subscribe, batch * 4))
                print("active", count, "streams", len(streams), "setup_s", round(time.monotonic()-started, 2),
                      "pid", worker.pid, flush=True)
                if count == 128:
                    token, path, name = batch[0]
                    def rejected(base, code):
                        with request(base, path + "/events", token, accept="text/event-stream") as extra:
                            assert extra.status == 429 and extra.headers["Retry-After"] == "2"
                            actual = json.load(extra)["code"]
                            assert actual == code, (actual, code)

                    rejected(a, "SYSTEM_BUSY")
                    # A rejected local admission must leave the fifth account slot free on B.
                    with request(b, path + "/events", token, accept="text/event-stream") as fifth:
                        assert fifth.status == 200 and frame(fifth)["data"]["text"] == name
                        rejected(b, "TOO_MANY_REQUESTS")
                time.sleep(4)
            finally:
                Model.pause.set()
            completed = 0
            for stream, (_, path, _) in zip(streams, batch * 4):
                with stream:
                    delta = frame(stream)
                    if delta is None:
                        continue
                    end = delta
                    if delta["event"] == "delta":
                        assert delta["data"]["text"] == "!", delta
                        end = frame(stream)
                    if end is not None:
                        assert end["event"] == "terminal" and end["data"]["status"] == "COMPLETED", end
                        assert end["data"]["runId"] == path.rsplit("/", 1)[1], end
                        completed += 1
            print("terminal", completed, "eof", len(streams) - completed, flush=True)
            list(pool.map(check, batch))
            assert len(Model.requests) == before + count
            assert completed == len(streams)
            until(lambda: redis("ZCARD", account_keys(batch[0][2]) + "subscription"), lambda n: int(n[1:]) == 0)
            print("verified", count, flush=True)


def exercise_model_faults(a, b, owner):
    session = api(a, PREFIX + "/sessions", owner, 201, {})["id"]
    endpoint = PREFIX + "/sessions/" + session + "/runs"
    before = len(Model.requests)
    for case, reason in [("429", "TOO_MANY_REQUESTS"), ("408", "MODEL_TIMEOUT"), ("504", "MODEL_TIMEOUT"),
                         ("idle", "MODEL_TIMEOUT"), ("eof", "STREAM_BROKEN")]:
        data = {"text": "fault-" + case, "clientRequestId": case}
        run = api(a, endpoint, owner, 202, data)
        path = PREFIX + "/runs/" + run["runId"]
        state = until(lambda: api(b, path, owner, 200), lambda r: r["status"] not in ("PENDING", "RUNNING"))
        assert (state["status"], state["errorCode"]) == ("INTERRUPTED", reason), state
        if case in ("idle", "eof"):
            assert (state["snapshotSeq"], state["text"]) == (1, "已收到"), state
            assert state["usage"] == {"promptTokens": 7, "completionTokens": None, "totalTokens": None}, state["usage"]
        assert api(b, endpoint, owner, 200, data)["runId"] == run["runId"]
    assert len(Model.requests) == before + 5
    print("Model faults: 429, 408, 504, idle timeout and premature EOF classified without replay.")

    for case, status, error in [("stop", "COMPLETED", None), ("length", "INTERRUPTED", "OUTPUT_LIMIT")]:
        data = {"text": "fault-" + case, "clientRequestId": case}
        run = api(a, endpoint, owner, 202, data)
        path = PREFIX + "/runs/" + run["runId"]
        state = until(lambda: api(b, path, owner, 200), lambda r: r["status"] not in ("PENDING", "RUNNING"))
        assert (state["status"], state["errorCode"], state["text"]) == (status, error, "总价不是100元"), state
        assert api(b, endpoint, owner, 200, data)["runId"] == run["runId"]
    assert len(Model.requests) == before + 7
    continued = api(b, path + "/continue", owner, 202, {"clientRequestId": "resume-after-length"})
    final = until(lambda: api(a, PREFIX + "/runs/" + continued["runId"], owner, 200),
                  lambda r: r["status"] == "COMPLETED")
    assert final["text"] == "总价不是100元" * 2 and len(Model.requests) == before + 8, final
    print("Lost usage tail: complete answers retained, only length continued, one call per accepted request.")


def exercise_empty_answers(a, b, owner):
    session = api(a, PREFIX + "/sessions", owner, 201, {})["id"]
    endpoint = PREFIX + "/sessions/" + session + "/runs"
    before = len(Model.requests)
    for case in ("role", "reasoning", "space"):
        prompt = "empty-case-" + case
        run = api(a, endpoint, owner, 202, {"text": prompt, "clientRequestId": case})
        path = PREFIX + "/runs/" + run["runId"]
        state = until(lambda: api(b, path, owner, 200), lambda r: r["status"] not in ("PENDING", "RUNNING"))
        assert (state["status"], state["errorCode"]) == ("FAILED", "MODEL_ERROR"), state
        assert [m["content"] for m in Model.requests[-1]["messages"]] == [prompt]
    assert len(Model.requests) == before + 3
    retry = api(b, path + "/regenerate", owner, 202, {"clientRequestId": "manual"})
    assert retry["userMessageId"] == run["userMessageId"]
    until(lambda: api(a, PREFIX + "/runs/" + retry["runId"], owner, 200), lambda r: r["status"] == "FAILED")
    assert len(Model.requests) == before + 4
    print("Empty text: role-only, reasoning-only and whitespace fail without automatic replay or context pollution.")


def exercise_worker_exit(a, b, key, worker):
    def submit(user, base=a):
        token = jwt(key, user)
        path = PREFIX + "/sessions/" + api(base, PREFIX + "/sessions", token, 201, {})["id"]
        data = {"clientRequestId": user, "text": user}
        run_id = api(base, path + "/runs", token, 202, data)["runId"]
        return token, path, data, run_id

    def state(item):
        return api(b, PREFIX + "/runs/" + item[3], item[0], 200)

    running = submit("running")
    started = time.monotonic()
    until(lambda: state(running), lambda s: s["snapshotSeq"] == 1)
    queued = submit("queued")
    assert state(queued)["status"] == "PENDING"
    cancelled = submit("cancelled")
    assert state(cancelled)["status"] == "PENDING"
    token, path, data, run_id = queued
    assert api(a, path + "/runs", token, 200, data)["runId"] == run_id
    overflow = jwt(key, "overflow")
    assert api(a, PREFIX + "/sessions/start", overflow, 429,
               {"text": "busy", "clientRequestId": "busy"}) == "SYSTEM_BUSY"
    assert api(a, PREFIX + "/sessions", overflow, 200)["sessions"] == []
    assert api(a, PREFIX + "/runs/" + cancelled[3] + "/cancel", cancelled[0], 200, method="POST")["status"] == "CANCELLED"
    replacement = submit("replacement")
    assert state(replacement)["status"] == "PENDING"
    # Stop this fixture's only worker before the pending task is claimed.
    worker.kill()
    worker.wait(timeout=10)
    Model.pause.set()
    stopped = api(b, PREFIX + "/runs/" + replacement[3] + "/cancel", replacement[0], 200, method="POST")
    assert stopped["status"] == "CANCELLED"
    for item, reason, text in [(queued, "QUEUE_TIMEOUT", ""), (running, "LEASE_EXPIRED", "总价")]:
        token, path, data, run_id = item
        result = until(lambda: state(item), lambda s: s["status"] == "INTERRUPTED", 25 if reason == "QUEUE_TIMEOUT" else 50)
        assert (result["errorCode"], result["text"], result["usage"]) == (reason, text, None), result
        assert api(b, path + "/messages", token, 200)["activeRun"] is None
        assert api(b, path + "/runs", token, 200, data)["runId"] == run_id
    assert len(Model.requests) == 1
    print("Worker exit: rejected and queued requests never dispatched, only the committed prefix recovered, no replay.")
    # Confirm that a never-started request no longer occupies the only slot on the other node.
    for token, path, _, _ in (queued, replacement, cancelled):
        fresh = api(b, path + "/runs", token, 202, {"clientRequestId": "fresh", "text": "new"})
        until(lambda: api(b, PREFIX + "/runs/" + fresh["runId"], token, 200), lambda s: s["status"] == "COMPLETED")
    assert len(Model.requests) == 4
    print("Worker exit: queued and cancelled users can send on the surviving node.")
    # The live call's reservation must survive loss of its lease. Its worker cannot acknowledge exit.
    token, path, _, _ = running
    next_turn = {"text": "after expiry", "clientRequestId": "next"}
    assert api(b, path + "/runs", token, 429, next_turn) == "TOO_MANY_REQUESTS"
    time.sleep(max(0, started + 72 - time.monotonic()))  # queue 10 s + generation 45 s + margin 15 s
    fresh = api(b, path + "/runs", token, 202, next_turn)
    until(lambda: api(b, PREFIX + "/runs/" + fresh["runId"], token, 200), lambda s: s["status"] == "COMPLETED")
    assert len(Model.requests) == 5
    print("Worker exit: running quota held until expiry, new request succeeds afterwards without redispatch.")

    # Lose only the queued task's reservation while the deployment gate stays open.
    Model.pause.clear()
    try:
        occupied = submit("occupied", b)
        until(lambda: len(Model.requests), lambda n: n == 6)
        queued = submit("lost-slot", b)
        assert state(queued)["status"] == "PENDING"
        slot = account_keys("lost-slot") + "generation"
        assert redis("ZREM", slot, queued[3]) == b":1\r\n"
    finally:
        Model.pause.set()
    until(lambda: state(occupied), lambda s: s["status"] == "COMPLETED")
    lost = until(lambda: state(queued), lambda s: s["status"] not in ("PENDING", "RUNNING"))
    assert (lost["status"], lost["errorCode"]) == ("INTERRUPTED", "GENERATION_PAUSED"), lost
    assert len(Model.requests) == 6
    print("Quota loss: queued task without a reservation never reached the model.")
    return running


def exercise_degraded_readiness(healthy, degraded, owner):
    with request(degraded, "/actuator/health/readiness", None) as response:
        assert response.status == 200 and json.load(response)["status"] == "UP"
    sid = api(healthy, PREFIX + "/sessions", owner, 201, {})["id"]
    send = PREFIX + "/sessions/" + sid + "/runs"
    Model.pause.clear()
    calls = len(Model.requests)
    try:
        run = api(healthy, send, owner, 202, {"text": "降级验收", "clientRequestId": "accepted"})
        path = PREFIX + "/runs/" + run["runId"]
        until(lambda: api(degraded, path, owner, 200), lambda state: state["snapshotSeq"] == 1)
        # Cancellation commits on a node that cannot publish to Redis. Periodic SQL must end the reader.
        with request(healthy, path + "/events", owner, accept="text/event-stream") as reader:
            assert frame(reader)["event"] == "delta"
            assert api(degraded, path + "/cancel", owner, 200, method="POST")["status"] == "CANCELLED"
            terminal = frame(reader)
            assert terminal["event"] == "terminal" and terminal["data"]["status"] == "CANCELLED", terminal
            assert api(healthy, path, owner, 200)["text"] == "总价"
        assert api(degraded, send, owner, 503, {"text": "新请求", "clientRequestId": "new"}) == "SERVICE_UNAVAILABLE"
        assert len(Model.requests) == calls + 1
        print("Redis unavailable on serving node: cancellation without notification recovered by subscriber SQL probe.")

        # Only replace this fixture's own short-lived stream, simulating a failed delta write.
        run = api(healthy, send, owner, 202, {"text": "快照回退", "clientRequestId": "snapshot"})
        path = PREFIX + "/runs/" + run["runId"]
        until(lambda: api(healthy, path, owner, 200), lambda state: state["snapshotSeq"] == 1)
        redis("SET", CHAT_KEYS + "run:" + run["runId"], "fixture", "EX", "15")
        Model.pause.set()
        state = until(lambda: api(degraded, path, owner, 200), lambda value: value["status"] == "COMPLETED")
        assert state["deliveryMode"] == "SNAPSHOT_ONLY" and state["text"] == "总价不是100元", state
        print("Redis stream write failure: snapshot-only delivery with full HTTP body.")
    finally:
        Model.pause.set()


def exercise_inputs(a, b, key, owner, stranger, account):
    with request(a, "/v3/api-docs", None) as response:
        assert response.status == 200
        spec = json.load(response)
    paths = spec["paths"]
    schemas = spec["components"]["schemas"]
    for name, required in {
        "Credentials": {"username", "password"}, "CreateUser": {"username", "password"},
        "Send": {"text", "clientRequestId"}, "Regenerate": {"clientRequestId"},
        "ContinueReply": {"clientRequestId"}, "Compact": {"clientRequestId", "modelId", "modelVersion"},
        "Registration": {"displayName", "reasoningEfforts"}, "RenameSession": {"title"},
        "CreateSession": set(),
    }.items():
        assert set(schemas[name].get("required", [])) == required, name
    assert "attachmentIds" in schemas["Send"]["properties"]
    assert "attachmentIds" not in schemas["Regenerate"]["properties"]
    assert "modelVersion" in schemas["ContinueReply"]["properties"]
    assert {"post", "put"} <= set(paths["/api/chat/admin/models/{id}"])
    assert spec["components"]["securitySchemes"]["bearerAuth"]["scheme"] == "bearer"
    for path in (PREFIX + "/sessions", "/api/chat/admin/models/{id}", "/api/user/admin/users"):
        assert all({"bearerAuth": []} in op["security"] for op in paths[path].values()), path
    for action in ("login", "session", "logout"):
        operation = paths["/api/user/h5/" + action]["post"]
        assert not operation.get("security"), action
        responses = operation["responses"]
        assert "403" in responses and "503" in responses and "content" not in responses["406"]
        assert ("429" in responses) == (action == "login")
        if action == "login":
            assert "INVALID_CREDENTIALS" in responses["401"]["description"]
            assert "Retry-After" in responses["429"]["headers"]
        elif action == "session":
            assert "SESSION_EXPIRED" in responses["401"]["description"]
        else:
            assert "401" not in responses
        if action != "login":
            body = operation["requestBody"]["content"]["application/json"]["schema"]
            assert body["type"] == "object" and body["example"] == {}, action
        header = next(p for p in operation["parameters"] if p["name"] == "X-H5-Client")
        assert header["in"] == "header" and header["required"] and header["schema"]["enum"] == ["web"]
    for path in (PREFIX + "/sessions", PREFIX + "/attachments", "/api/user/admin/users"):
        responses = paths[path]["post"]["responses"]
        assert "201" in responses and "200" not in responses, path
    for suffix in ("/sessions/start", "/sessions/{id}/runs", "/runs/{id}/regenerate", "/runs/{id}/continue"):
        responses = paths[PREFIX + suffix]["post"]["responses"]
        schema = responses["202"]["content"]["application/json"]["schema"]
        assert schema and schema == responses["200"]["content"]["application/json"]["schema"], suffix
        for status in ("400", "401", "404", "409", "429", "503"):
            error = responses[status]["content"]["application/json"]["schema"]
            assert error["$ref"] == "#/components/schemas/ApiFailureSchema", (suffix, status)
        assert "Retry-After" in responses["429"]["headers"]
        assert all(code in responses["409"]["description"] for code in ("SESSION_BUSY", "KEY_CONFLICT"))
        assert ("RETRY_NOT_ALLOWED" in responses["409"]["description"]) == suffix.startswith("/runs/")
        assert all(code in responses["400"]["description"] for code in ("MODEL_CHANGED", "CONFIRM_PROVIDER"))
        assert "content" not in responses["406"]
    assert "USER_EXISTS" in paths["/api/user/admin/users"]["post"]["responses"]["409"]["description"]
    assert "429" not in paths[PREFIX + "/models"]["get"]["responses"]
    failure = schemas["ApiFailureSchema"]
    assert "data" in failure["required"] and failure["properties"]["data"]["type"] == "null"
    events = paths[PREFIX + "/runs/{id}/events"]["get"]["responses"]
    assert "text/event-stream" in events["200"]["content"] and "content" not in events["204"]
    assert "Retry-After" in events["429"]["headers"] and "415" not in events
    assert events["404"]["content"]["application/json"]["schema"]["$ref"].endswith("/ApiFailureSchema")
    sessions = PREFIX + "/sessions/{id}/"
    context = spec["paths"][sessions + "context"]["get"]
    assert {p["name"] for p in context["parameters"] if p.get("required")} == {"id"}, context
    assert {p["name"] for p in context["parameters"]} == {"id", "jobId", "modelId"}
    schema = context["responses"]["200"]["content"]["application/json"]["schema"]
    assert {s["$ref"].split("/")[-1] for s in schema["oneOf"]} == {"ApiResponseDetails", "ApiResponseStatus"}
    for endpoint, code in (("compact", "202"), ("delete", "200"), ("rename", "200")):
        operation = spec["paths"][sessions + endpoint]["post"]
        assert code in operation["responses"], operation
    history_fields = schemas["MessageResult"]["properties"]
    assert "errorCode" in history_fields and "providerRequestId" not in history_fields
    public_fields = {"id", "messageSeq", "role", "body", "createdAt", "runId", "status", "snapshotSeq",
                     "errorCode", "modelId", "modelName", "provider", "reasoningEffort", "outputType",
                     "attachments", "finishedAt"}
    assert set(history_fields) == public_fields, set(history_fields)
    finished = history_fields["finishedAt"]
    assert set(finished["type"]) == {"string", "null"} or (
        finished["type"] == "string" and finished.get("nullable") is True), finished
    admin = jwt(key, "models", ADMIN_ISSUER, ADMIN_AUD, "chat.model.write")
    path = "/api/chat/admin/models/vision"
    body = {"displayName": "视觉", "supportsMultimodal": True, "textFiles": True,
            "reasoningEfforts": ["low", "high"], "enabled": True}
    assert api(a, path, owner, 401, body, "PUT") == "UNAUTHENTICATED"
    limited = jwt(key, "limited", ADMIN_ISSUER, ADMIN_AUD, "user.write")
    assert api(a, path, limited, 403, body, "PUT") == "FORBIDDEN"
    assert api(a, path, limited, 403, body) == "FORBIDDEN"
    for token, status in ((limited, 403), (admin, 406)):
        with request(a, path, token, body, method="PUT", accept="application/json;q=0") as rejected:
            assert rejected.status == status
    api(a, path, admin, 200, body)
    api(a, path, admin, 400, {**body, "reasoningEfforts": ["medium"]}, "PUT")
    api(a, path, admin, 200, body, "PUT")
    model = next(m for m in api(b, PREFIX + "/models", owner, 200) if m["modelId"] == "vision")
    assert model["supportsMultimodal"] and model["reasoningEfforts"] == ["low", "high"]
    assert "url" not in model and "apiKey" not in model
    budget = model["inputBudget"]
    assert budget["imageCost"] == 1024 and 0 < budget["available"] < 16384
    assert budget["textFileOverhead"] == 64 and budget["defaultPromptBytes"] > 0

    def upload(name, mime, data):
        payload = (f'--fixture\r\nContent-Disposition: form-data; name="file"; filename="{name}"\r\n'
                   f'Content-Type: {mime}\r\n\r\n').encode() + data + b"\r\n--fixture--\r\n"
        req = urllib.request.Request(a + PREFIX + "/attachments", data=payload, headers={
            "Authorization": "Bearer " + owner, "Content-Type": "multipart/form-data; boundary=fixture"})
        with OPENER.open(req, timeout=20) as result:
            assert result.status == 201
            return json.load(result)["data"]["id"]

    for name, mime, content in [("fake.png", "image/png", b"not a png"),
                                ("fake.pdf", "application/pdf", b"invalid"),
                                ("fake.docx", "application/octet-stream", b"not a zip"),
                                ("bad.txt", "text/plain", bytes([255])),
                                ("large.md", "text/markdown", b"x" * 65537)]:
        try:
            upload(name, mime, content)
        except urllib.error.HTTPError as exc:
            with exc:
                assert exc.code == 400 and json.load(exc)["code"] == "UNSUPPORTED_FILE"
        else:
            raise AssertionError("invalid upload accepted")
    text = upload("hello.txt", "text/plain", b"fixture-value")
    check_temporary_key(account + "upload", "zset")
    source = base64.b64decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")
    image = upload("test.png", "image/png", source)
    access = PREFIX + f"/attachments/{image}/access?purpose=preview"
    assert api(b, access, stranger, 404) == "NOT_FOUND"
    url = api(b, access, owner, 200)["url"]
    original = api(a, PREFIX + f"/attachments/{image}/access?purpose=original", owner, 200)["url"]
    download = api(b, PREFIX + f"/attachments/{text}/access?purpose=download", owner, 200)["url"]
    from chat_inputs_fixture import verify_links
    verify_links(url, original, download, source)
    api(a, PREFIX + f"/attachments/{text}/access?purpose=original", owner, 400)
    start = PREFIX + "/sessions/start"
    ids = [text, image] + [upload(f"extra-{i}.txt", "text/plain", f"extra-value-{i}".encode()) for i in range(4)]
    data = {"text": "", "clientRequestId": "image", "modelId": "vision", "modelVersion": model["modelVersion"],
            "reasoningEffort": "high", "attachmentIds": ids}
    calls = len(Model.requests)
    oversized = upload("long.txt", "text/plain", b"x" * 32768)
    # Roll back the first attachment binding and the provisional session on budget failure.
    assert api(a, start, owner, 400, {**data, "clientRequestId": "budget",
                                     "attachmentIds": [text, oversized]}) == "CONTEXT_LIMIT"
    api(a, start, stranger, 400, data)
    api(a, start, owner, 400, {**data, "reasoningEffort": "medium"})
    Model.pause.clear()
    try:
        session = api(b, start, owner, 202, data)["id"]
        until(lambda: len(Model.requests), lambda n: n == calls + 1)
        extra = upload("busy.txt", "text/plain", b"busy")
        busy = api(b, start, owner, 202, {**data, "clientRequestId": "busy-file", "attachmentIds": [extra]})
        busy_path = PREFIX + "/sessions/" + busy["id"] + "/messages"
        reply = until(lambda: api(a, busy_path, owner, 200), lambda h: not h["activeRun"])["messages"][-1]
        assert (reply["status"], reply["errorCode"]) == ("INTERRUPTED", "SYSTEM_BUSY"), reply
    finally:
        Model.pause.set()
    history = PREFIX + f"/sessions/{session}/messages"
    assert api(a, start, owner, 200, data)["id"] == session
    api(b, start, owner, 409, {**data, "attachmentIds": [image, text, *ids[2:]]})
    api(a, start, owner, 400, {**data, "clientRequestId": "another"})
    rows = until(lambda: api(a, history, owner, 200), lambda h: not h["activeRun"])["messages"]
    assert [f["id"] for f in rows[0]["attachments"]] == ids
    assert all(set(row) == public_fields for row in rows)
    assert rows[0]["finishedAt"] is None and utc_time(rows[1]["finishedAt"]) >= utc_time(rows[1]["createdAt"])
    assert all(set(f) == {"id", "fileName", "mimeType", "byteSize"} for f in rows[0]["attachments"])
    assert rows[1]["modelName"] == "视觉" and rows[1]["status"] == "COMPLETED", rows
    assert len(Model.requests) == calls + 1
    sent = Model.requests[-1]
    assert sent["model"] == "test-vision" and sent["reasoning_effort"] == "high"
    assert sent["max_completion_tokens"] == 4096 and "max_tokens" not in sent
    parts = sent["messages"][-1]["content"]
    assert len(parts) == 1 + len(ids)
    assert all(f"extra-value-{i}" in parts[i + 3]["text"] for i in range(4))
    assert "fixture-value" in parts[1]["text"] and parts[2]["image_url"]["url"].startswith("data:image/png;base64,")
    send = PREFIX + f"/sessions/{session}/runs"
    switch = {"text": "继续", "clientRequestId": "switch"}
    assert api(a, send, owner, 400, switch) == "CONFIRM_PROVIDER"
    api(a, send, owner, 202, {**switch, "allowProviderChange": True})
    until(lambda: api(b, history, owner, 200), lambda h: not h["activeRun"])
    assert "fixture-value" not in str(Model.requests[-1]) and "base64," not in str(Model.requests[-1])
    api(a, path, admin, 200, {**body, "enabled": False}, "PUT")
    assert api(b, start, owner, 400, {**data, "clientRequestId": "disabled"}) == "MODEL_CHANGED"
    assert api(b, start, owner, 200, data)["id"] == session
    api(a, path, admin, 200, body, "PUT")
    exercise_documents(a, b, model, owner, stranger, upload, account)
    api(b, PREFIX + f"/sessions/{session}/delete", owner, 200, {})
    api(a, access, owner, 404)
    api(b, PREFIX + f"/attachments/{text}/access?purpose=download", owner, 404)
    verify_links(url, original, download, source, generated=False)
    print("Chat inputs: TLS RustFS preview, original, download, anonymous denial, typed upload, cross-node access, replay, model/effort, privacy, history.")
    return url, original, download


def exercise_documents(a, b, model, owner, stranger, upload, account):
    assert {"pdf", "docx", "xlsx", "epub"} <= set(model["fileTypes"]["documents"])
    pdf = b"%PDF-1.4\nfixture\n%%EOF"
    package = BytesIO()
    with ZipFile(package, "w") as archive:
        archive.writestr("xl/workbook.xml", "<workbook/>")
    ids = [upload("report.pdf", "application/pdf", pdf),
           upload("sheet.xlsx", "application/octet-stream", package.getvalue())]
    for ext, data in [("gif", "R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw=="),
                      ("webp", "UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==")]:
        ids.append(upload("test." + ext, "image/" + ext, base64.b64decode(data)))
    start = PREFIX + "/sessions/start"
    data = {"text": "read" + "z" * 1500, "modelId": model["modelId"], "modelVersion": model["modelVersion"],
            "clientRequestId": "files", "attachmentIds": ids}
    api(a, start, stranger, 400, data)
    assert not Model.uploads

    def send(payload):
        sid = api(a, start, owner, 202, payload)["id"]
        assert api(b, start, owner, 200, payload)["id"] == sid
        history = PREFIX + "/sessions/" + sid + "/messages"
        return until(lambda: api(b, history, owner, 200), lambda h: not h["activeRun"])["messages"][-1]

    calls = len(Model.requests)
    result = send(data)
    assert result["status"] == "COMPLETED" and result["errorCode"] is None
    assert len(Model.requests) == calls + 1 and len(Model.uploads) == 2
    for fields, purpose, raw in zip(Model.uploads, [b"rich_layout_recognition", b"user_data"], [pdf, package.getvalue()]):
        assert list(fields)[-1] == "file" and fields["purpose"] == purpose and fields["file"] == raw
        assert fields["expires_after[anchor]"] == b"created_at" and fields["expires_after[seconds]"] == b"3600"
    parts = Model.requests[-1]["messages"][-1]["content"]
    assert parts[1:3] == [{"type": "file", "file_id": "file-1"}, {"type": "file", "file_id": "file-2"}]
    assert len(parts) == 5 and all(p["image_url"]["url"].startswith("data:image/png;base64,iVBOR") for p in parts[3:])
    until(lambda: sorted(Model.deleted), lambda deleted: deleted == ["file-1", "file-2"])
    for marker, error in [("reject-fixture", "UNSUPPORTED_FILE"), ("timeout-fixture", "DOCUMENT_TIMEOUT")]:
        first = upload("first.pdf", "application/pdf", pdf)
        second = upload("bad.pdf", "application/pdf", pdf.replace(b"fixture", marker.encode()))
        expected_id = f"file-{len(Model.uploads) + 1}"
        result = send({**data, "clientRequestId": marker, "attachmentIds": [first, second]})
        assert (result["status"], result["errorCode"]) == ("INTERRUPTED", error), result
        until(lambda: Model.deleted, lambda deleted: expected_id in deleted)
        assert len(Model.requests) == calls + 1
    session = api(b, start, owner, 200, data)["id"]
    path = PREFIX + "/sessions/" + session
    default = api(a, PREFIX + "/models", owner, 200)[0]
    switch = {"text": "y" * 11000, "clientRequestId": "switch", "allowProviderChange": True}
    api(b, path + "/runs", owner, 202, switch)
    until(lambda: api(b, path + "/messages", owner, 200), lambda r: not r["activeRun"])
    compact = {"clientRequestId": "docs", "modelId": "default", "modelVersion": default["modelVersion"]}
    assert api(a, path + "/compact", owner, 400, compact) == "CONFIRM_PROVIDER"
    assert not Model.summaries
    uploads = len(Model.uploads)
    receipt = api(a, path + "/compact", owner, 202, dict(compact, allowProviderChange=True))
    try:
        check_temporary_key(account + "compaction", "zset")
        check_temporary_key(account + "compaction-rate", "zset")
    finally:
        Model.summary_gate.set()
    until(lambda: api(b, receipt["statusUrl"], owner, 200), lambda r: r["status"] == "COMPLETED")
    assert len(Model.summaries) == 1 and len(Model.uploads) == uploads
    summary_input = Model.summaries[-1][1]["messages"]
    assert summary_input[1]["content"] == data["text"] + "（历史附件未重发）"
    assert "file_id" not in str(summary_input) and "base64," not in str(summary_input)
    print("Summary: authorized cross-provider history only, no automatic transfer or re-upload.")
    print("Documents: send-only, ordered file references, one upload per original, partial failure, expiry, GIF/WebP.")


def exercise_generation(a, b, key, owner, other):
    from chat_inputs_fixture import verify_links
    admin = jwt(key, "models", ADMIN_ISSUER, ADMIN_AUD, "chat.model.write")
    path = "/api/chat/admin/models/studio"
    settings = {"displayName": "画室", "outputType": "image", "supportsMultimodal": False,
                "textFiles": False, "reasoningEfforts": [], "enabled": True}
    api(a, path, admin, 400, {**settings, "outputType": "text"}, "PUT")
    api(a, path, admin, 200, settings, "PUT")
    assert all(m["modelId"] != "studio" for m in api(b, PREFIX + "/models", owner, 200))
    models = api(b, PREFIX + "/models?includeImage=true", owner, 200)
    image = next(m for m in models if m["modelId"] == "studio")
    assert image["outputType"] == "image" and not image["supportsMultimodal"]
    start = PREFIX + "/sessions/start"
    data = {"text": "studio-test", "outputType": "image", "modelId": "studio",
            "modelVersion": image["modelVersion"], "clientRequestId": "paint-one"}
    before = len(Model.pictures)
    for change in ({"outputType": "text"}, {"modelId": "default"}, {"text": " "},
                   {"reasoningEffort": "high"}, {"attachmentIds": [str(uuid.uuid4())]}):
        api(a, start, owner, 400, {**data, **change})
    session = api(a, start, owner, 202, data)["id"]
    assert api(b, start, owner, 200, data)["id"] == session
    api(b, start, owner, 409, {**data, "outputType": "text"})
    base = PREFIX + "/sessions/" + session
    history = base + "/messages"
    def last():
        return until(lambda: api(b, history, owner, 200), lambda h: not h["activeRun"])["messages"][-1]
    row = last()
    assert row["status"] == "COMPLETED" and row["outputType"] == "image" and not row["body"], row
    assert utc_time(row["finishedAt"]) >= utc_time(row["createdAt"])
    run = PREFIX + "/runs/" + row["runId"]
    assert Model.pictures[before:] == [(row["runId"], {"model": "test-image", "prompt": "studio-test", "n": 1})]
    result = api(b, run, owner, 200)
    assert result["snapshotSeq"] == 0 and result["text"] == "" and result["attachments"] == row["attachments"]
    with request(b, run + "/events", owner, accept="text/event-stream", cursor=0) as stream:
        assert frame(stream)["event"] == "terminal"
    access = PREFIX + "/attachments/" + result["attachments"][0]["id"] + "/access?purpose="
    api(b, access + "preview", other, 404)
    urls = [api(a, access + purpose, owner, 200)["url"] for purpose in ("preview", "original", "download")]
    verify_links(*urls, base64.b64decode(Model.png), generated=True)
    api(b, base + "/runs", owner, 202, {"text": "普通问题", "clientRequestId": "chat-after-image"})
    assert last()["status"] == "COMPLETED"
    assert "studio-test" not in str(Model.requests[-1]) and "base64" not in str(Model.requests[-1])
    for prompt, code in (("image-429", "TOO_MANY_REQUESTS"), ("image-504", "MODEL_TIMEOUT")):
        api(a, base + "/runs", owner, 202, {**data, "text": prompt, "clientRequestId": prompt})
        reply = last()
        assert (reply["status"], reply["errorCode"]) == ("INTERRUPTED", code), reply
    for prompt, code in (("refuse", "MODEL_REFUSED"), ("invalid", "MODEL_ERROR")):
        job = api(a, base + "/runs", owner, 202, {**data, "text": prompt, "clientRequestId": prompt})
        assert last()["status"] == "FAILED"
        failed = api(b, PREFIX + "/runs/" + job["runId"], owner, 200)
        assert failed["errorCode"] == code and not failed["attachments"]
    retry = PREFIX + "/runs/" + job["runId"] + "/regenerate"
    api(b, retry, owner, 400, {"clientRequestId": "wrong-type"})
    api(b, retry, owner, 202, {"clientRequestId": "retry-image", "outputType": "image"})
    assert last()["status"] == "FAILED"
    assert Model.pictures[-1][1]["prompt"] == "invalid"
    slow = api(a, base + "/runs", owner, 202, {**data, "text": "slow", "clientRequestId": "wait"})
    until(lambda: Model.pictures[-1][0], lambda value: value == slow["runId"])
    try:
        api(a, start, other, 429, {**data, "clientRequestId": "limited"})
        cancel = PREFIX + "/runs/" + slow["runId"] + "/cancel"
        assert api(b, cancel, owner, 200, method="POST")["status"] == "CANCELLED"
    finally:
        Model.image_gate.set()
    assert last()["status"] == "CANCELLED" and not last()["attachments"]
    assert len(Model.pictures) == before + 7
    api(b, path, admin, 200, {**settings, "enabled": False}, "PUT")
    api(b, start, owner, 400, {**data, "clientRequestId": "disabled-image"})
    assert api(a, start, owner, 200, data)["id"] == session
    api(b, path, admin, 200, settings, "PUT")
    print("Image: typed admission, idempotency, signed RustFS output, HTTP/SSE recovery, refusal, retry and cancel.")


@contextmanager
def h5_gateway(root, label, backend):
    """Run the deployed H5 routes against one pinned API instance."""
    repo = Path(__file__).resolve().parents[4]
    templates = repo / "deploy/nginx"
    work = root.resolve() / ("gateway-" + label)
    (work / "logs").mkdir(parents=True)
    site = work / "html/chat"
    shutil.copytree(repo / "frontend/h5/dist", site)
    store = work / "releases"
    store.mkdir()
    routes = {
        "PLATFORM_API_PREFIX": "/api", "PLATFORM_API_MODULES_CHAT": "chat",
        "PLATFORM_API_MODULES_USER": "user", "API_UPSTREAM": backend.removeprefix("http://"),
    }
    env = os.environ | routes | {
        "H5_TEMPLATE": (repo / "frontend/h5/dist/index.html").as_posix(),
        "H5_INDEX": (site / "index.html").as_posix(),
        "H5_ASSET_STORE": store.as_posix(),
        "H5_PROXY_FILE": (work / "trusted.conf").as_posix(),
        "H5_TRUSTED_PROXY": "127.0.0.1" if label == "a" else "",
    }
    install = ["sh", (templates / "15-h5-routes.sh").as_posix()]
    invalid = subprocess.run(install, env=env | {"H5_TRUSTED_PROXY": "a.b.c.d"}, capture_output=True)
    assert invalid.returncode != 0 and b"trusted proxy IP" in invalid.stderr
    old = site / "assets/previous-release.js"
    old.write_text("/* old build */", encoding="utf-8")
    old_template = work / "previous.html"
    old_template.write_text("<html data-h5-routes></html>", encoding="utf-8")
    subprocess.run(install, env=env | {"H5_TEMPLATE": old_template.as_posix()}, check=True)
    old.unlink()
    incomplete = store / "next/chat/assets/interrupted.js"
    incomplete.parent.mkdir(parents=True)
    incomplete.touch()
    subprocess.run(install, env=env, check=True)
    assert not (store / "current/chat/assets/interrupted.js").exists()
    subprocess.run(install, env=env, check=True)  # Restart with the same build.
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    server = (templates / "h5.conf.template").read_text(encoding="utf-8")
    for name, value in routes.items():
        server = server.replace("${" + name + "}", value)
    server = server.replace("listen 80;", f"listen 127.0.0.1:{port};").replace("/usr/share/nginx/html", "html")
    server = server.replace("/etc/nginx/h5-trusted-proxy.conf", "trusted.conf").replace("/var/lib/h5", "releases")
    config = """worker_processes 1;
pid logs/nginx.pid;
error_log logs/error.log;
events { worker_connections 256; }
http {
    access_log off;
    types { text/html html; text/css css; application/javascript js; font/woff2 woff2; }
    client_body_temp_path body;
    proxy_temp_path proxy;
    fastcgi_temp_path fastcgi;
    uwsgi_temp_path uwsgi;
    scgi_temp_path scgi;
""" + server + "}\n"
    (work / "nginx.conf").write_text(config, encoding="utf-8")
    cmd = ["nginx", "-p", work.as_posix() + "/", "-c", "nginx.conf", "-e", "logs/error.log"]
    process = subprocess.Popen(cmd + ["-g", "daemon off;"], cwd=work)
    try:
        def ready():
            if process.poll() is not None:
                raise RuntimeError((work / "logs/error.log").read_text(errors="replace"))
            with socket.socket() as probe:
                return probe.connect_ex(("127.0.0.1", port)) == 0
        until(ready, bool, 10)
        assert int((work / "logs/nginx.pid").read_text()) == process.pid
        yield f"http://127.0.0.1:{port}"
    finally:
        if process.poll() is None:
            subprocess.run(cmd + ["-s", "stop"], cwd=work, check=True)
            process.wait(timeout=10)


def exercise_native_auth(a, b, key, stream_log, primary, secondary):
    base = "/api/user/h5"
    admin = "/api/user/admin/users"
    privileged = jwt(key, "root", ADMIN_ISSUER, ADMIN_AUD, "user.write")
    limited = jwt(key, "limited", ADMIN_ISSUER, ADMIN_AUD, "agent.write")
    creds = [{"username": "h5-" + uuid.uuid4().hex, "password": uuid.uuid4().hex} for _ in range(2)]

    assert api(a, admin, limited, 403, creds[0]) == "FORBIDDEN"
    with request(a, admin, privileged, creds[0], accept="application/json;q=0") as rejected:
        assert rejected.status == 406
    assert api(a, admin, privileged, 201, creds[0])["username"] == creds[0]["username"]
    assert api(b, admin, privileged, 409, creds[0]) == "USER_EXISTS"
    assert api(b, admin, privileged, 201, creds[1])["username"] == creds[1]["username"]
    with request(a, base + "/register", None, creds[0]) as denied:
        assert denied.status >= 400
    with request(a, base + "/login", None, creds[0]) as denied:
        assert denied.status == 403

    def access(server, path, raw=None, payload=None, status=200):
        headers = {"X-H5-Client": "web", "Sec-Fetch-Site": "same-origin"}
        if raw:
            headers["Cookie"] = raw
        with request(server, base + path, None, {} if payload is None else payload, extra=headers) as response:
            assert response.status == status, (path, status, response.status, response.read())
            result = json.load(response)
            return result.get("data"), response.headers.get("Set-Cookie")

    access(a, "/login", payload={**creds[0], "password": "wrong-secret"}, status=401)
    owner, cookie = access(a, "/login", payload=creds[0])
    stranger, _ = access(b, "/login", payload=creds[1])
    assert cookie and all(part.lower() in cookie.lower() for part in ("HttpOnly", "Secure", "SameSite=Strict", "Path=/api/user/h5"))
    assert privileged not in cookie and owner["accessToken"] not in cookie
    raw = cookie.split(";", 1)[0]
    auth = NAMESPACE + ":h5:auth:"
    session_key = auth + "session:" + hashlib.sha256(b"session\0" + raw.split("=", 1)[1].encode()).hexdigest()
    check_temporary_key(session_key, "string")
    check_temporary_key(auth + "limit:" + hashlib.sha256(b"address\0" + b"127.0.0.1").hexdigest(), "string")
    # Only the trusted gateway accepts a client address from its immediate upstream.
    for gateway, address in ((primary, "192.0.2.1"), (primary, "192.0.2.2"), (secondary, "192.0.2.3")):
        headers = {"X-H5-Client": "web", "X-Forwarded-For": address}
        with request(gateway, base + "/login", None, {**creds[0], "password": "invalid"}, extra=headers) as denied:
            assert denied.status == 401
        limit = auth + "limit:" + hashlib.sha256(b"address\0" + address.encode()).hexdigest()
        assert redis("EXISTS", limit) == (b":1\r\n" if gateway == primary else b":0\r\n")
    restored, _ = access(b, "/session", raw)
    assert owner["userId"] == restored["userId"]
    with request(primary, "/chat/", None, accept="text/html") as page:
        html = page.read().decode()
        assert page.status == 200 and page.headers.get("Cache-Control") == "no-store"
        assert f'data-chat-api="{PREFIX}"' in html and f'data-auth-api="{base}"' in html
        files = re.findall(r'(?:src|href)="(/chat/assets/[^"]+)"', html)
        assert len(files) >= 2
    for blocked in ("/api/chat/admin/models", "/api/user/admin/users", "/actuator/health", "/chat/assets/missing.js"):
        with request(primary, blocked, None) as result:
            assert result.status == 404, (blocked, result.status)
    for file in [*files, "/chat/assets/previous-release.js"]:
        with request(secondary, file, None, accept="*/*") as asset:
            assert asset.status == 200 and "text/html" not in asset.headers.get("Content-Type", "")
            assert "immutable" in asset.headers["Cache-Control"]
    with request(primary, PREFIX + "/not-a-route", owner["accessToken"]) as missing:
        assert missing.status == 404, missing.status
    assert api(a, admin, owner["accessToken"], 401, creds[0]) == "UNAUTHENTICATED"
    account = account_keys(restored["userId"])
    scenario(a, b, restored["accessToken"], stranger["accessToken"], stream_log, account)
    exercise_first_message(a, b, restored["accessToken"], stranger["accessToken"])
    if INPUTS:
        issued = exercise_inputs(a, b, key, restored["accessToken"], stranger["accessToken"], account)
        exercise_generation(a, b, key, stranger["accessToken"], restored["accessToken"])
    _, cleared = access(b, "/logout", raw)
    assert redis("EXISTS", session_key) == b":0\r\n"
    assert cleared and "Max-Age=0" in cleared
    access(a, "/session", raw, status=401)
    print("Native auth: scoped admin creation, inaccessible registration, one login across JARs, cookie attributes and revocation, H5 assets.")
    if os.environ.get("CHAT_H5_PLAYWRIGHT"):
        browser_user = {"username": "h5-" + uuid.uuid4().hex, "password": uuid.uuid4().hex}
        api(a, admin, privileged, 201, browser_user)
        Model.pause.clear()
        start = len(Model.requests)
        image_count = len(Model.pictures)
        summaries = len(Model.summaries)
        env = os.environ | {"CHAT_H5_SMOKE_USERNAME": browser_user["username"],
                            "CHAT_H5_SMOKE_PASSWORD": browser_user["password"]}
        script = Path(__file__).with_name("h5_browser_smoke.mjs")
        with subprocess.Popen(["node", str(script), primary, secondary], env=env, stdout=subprocess.PIPE,
                              text=True) as browser:
            try:
                for line in browser.stdout:
                    if line.strip() == "BROWSER_PARTIAL":
                        Model.pause.set()
                    else:
                        print(line.rstrip())
                assert browser.wait(timeout=15) == 0, "H5 browser smoke failed"
            finally:
                Model.pause.set()
                if browser.poll() is None:
                    browser.kill()
        # One initial reply, plus three questions and a summary in the full browser scenario.
        assert len(Model.requests) == start + (5 if INPUTS else 1), "Unexpected number of browser requests"
        if INPUTS:
            assert len(Model.summaries) == summaries + 1
            messages = Model.requests[-1]["messages"]
            assert messages[0]["role"] == "assistant" and "已确认编号 42。" in messages[0]["content"]
            assert [m["content"] for m in messages[1:]] == ["保留最新原文", "总价不是100元", "继续核对编号"]
            assert len(Model.pictures) == image_count + 1, "Exactly one explicit image request expected"
            assert Model.pictures[-1][1] == {"model": "test-image", "prompt": "画一座小屋", "n": 1}
    if INPUTS and os.environ.get("CHAT_TEST_LINK_EXPIRY") == "1":
        from chat_inputs_fixture import verify_expiry
        verify_expiry(issued)



with tempfile.TemporaryDirectory(prefix="java-chat-it-") as tmp:
    root = Path(tmp)
    key = root / "test-key.pem"
    subprocess.run(["openssl", "genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048",
                    "-out", str(key)], check=True, stderr=subprocess.DEVNULL)
    if AUTH:
        h5key = root / "h5-private.pem"
        subprocess.run(["openssl", "genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048",
                        "-out", str(h5key)], check=True, stderr=subprocess.DEVNULL)
        subprocess.run(["openssl", "pkey", "-in", str(h5key), "-pubout", "-out", str(root / "h5-public.pem")], check=True)
    mod = subprocess.check_output(["openssl", "rsa", "-in", str(key), "-modulus", "-noout"], text=True)
    Model.keyset = json.dumps({"keys": [{"kty": "RSA", "kid": "it", "use": "sig", "alg": "RS256",
                                         "n": b64(bytes.fromhex(mod.strip().partition("=")[2])), "e": "AQAB"}]}).encode()
    if os.environ.get("CHAT_TEST_CAPACITY"):
        ThreadingHTTPServer.request_queue_size = 256
    with ThreadingHTTPServer(("127.0.0.1", 0), Model) as provider:
        server = threading.Thread(target=provider.serve_forever, daemon=True)
        server.start()
        try:
            redis("SET", GATE, "OPEN", "EX", "300")
            with ExitStack() as stack:
                if INPUTS:
                    assert AUTH
                    from chat_inputs_fixture import serve
                    serve(root, stack)
                url = f"http://127.0.0.1:{provider.server_port}"
                processes = {}
                a = stack.enter_context(packaged(root, "a", url, processes=processes))
                b = stack.enter_context(packaged(root, "b", url))
                stream_log = root / "b" / "app.log"
                if os.environ.get("CHAT_TEST_CAPACITY"):
                    exercise_capacity(a, b, key, processes["a"])
                elif os.environ.get("CHAT_TEST_SSE_LOAD"):
                    from chat_sse_load import measure
                    measure(a, b, jwt(key, "probe"), Model.pause, api, request, frame, until, DB_URL, PREFIX)
                elif os.environ.get("CHAT_TEST_WORKER_EXIT"):
                    token, path, data, run_id = exercise_worker_exit(a, b, key, processes["a"])
                    with packaged(root, "restarted", url) as restarted:
                        state = api(restarted, PREFIX + "/runs/" + run_id, token, 200)
                        assert (state["status"], state["errorCode"], state["text"]) == ("INTERRUPTED", "LEASE_EXPIRED", "总价")
                        assert api(restarted, path + "/runs", token, 200, data)["runId"] == run_id
                        assert len(Model.requests) == 6
                        print("Restart: committed text retained and same-key replay did not dispatch.")
                elif os.environ.get("CHAT_TEST_COMPACTION"):
                    from chat_compaction_smoke import exercise
                    disabled = stack.enter_context(packaged(root, "off", url))
                    exercise(a, b, disabled, jwt(key, "compress"), jwt(key, "other"), api, until, Model, PREFIX,
                             lambda gate: redis("SET", GATE, gate, "EX", "300"), processes["a"])
                elif AUTH:
                    primary = stack.enter_context(h5_gateway(root, "a", a))
                    secondary = stack.enter_context(h5_gateway(root, "b", b))
                    exercise_native_auth(a, b, key, stream_log, primary, secondary)
                else:
                    owner = jwt(key, "owner")
                    stranger = jwt(key, "stranger")
                    scenario(a, b, owner, stranger, stream_log, account_keys("owner"))
                    exercise_first_message(a, b, owner, stranger)
                    exercise_automatic_context(a, b, jwt(key, "auto-context"), stranger)
                    exercise_continuation(a, b, jwt(key, "continuation"), stranger)
                    exercise_empty_answers(a, b, jwt(key, "empty-answers"))
                    with packaged(root, "faults", url) as faults:
                        exercise_model_faults(faults, b, jwt(key, "model-faults"))
                    with packaged(root, "degraded", url, redis_port=1) as degraded:
                        exercise_degraded_readiness(a, degraded, owner)
        finally:
            Model.pause.set()
            provider.shutdown()
            redis("DEL", GATE)
