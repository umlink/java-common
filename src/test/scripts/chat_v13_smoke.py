#!/usr/bin/env python3
"""Two-instance V1.3 smoke test against disposable loopback MySQL and Redis."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack, contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import base64
import json
import os
import re
import socket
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
NAMESPACE = "ittest-" + uuid.uuid4().hex
GATE = NAMESPACE + ":chat:v13:admission"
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
    headers.update(extra or {})
    if body is not None:
        headers["Content-Type"] = "application/json"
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
    image_gate = threading.Event()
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

    def do_POST(self):
        if self.path == "/v1/images/generations":
            payload = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            with self.lock:
                self.pictures.append((self.headers.get("Idempotency-Key"), payload))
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
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()
        try:
            prompt = payload["messages"][-1]["content"]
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
def packaged(root, label, upstream, redis_port=REDIS_PORT):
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
    if AUTH:
        env.update({
            "SPRING_PROFILES_ACTIVE": "chat,h5-auth",
            "AGENT_JWT_ISSUER": ADMIN_ISSUER,
            "AGENT_JWT_AUDIENCE": ADMIN_AUD,
            "AGENT_JWT_JWK_SET_URI": upstream + "/jwks",
            "H5_JWT_PRIVATE_KEY": (root / "h5-private.pem").as_uri(),
            "H5_JWT_PUBLIC_KEY": (root / "h5-public.pem").as_uri(),
        })
    if INPUTS:
        from chat_inputs_fixture import settings
        env.update(settings(root, upstream))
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
            yield until(address, bool, 60)
        finally:
            p.terminate()
            try:
                p.wait(timeout=10)
            except subprocess.TimeoutExpired:
                p.kill()
                p.wait()


def scenario(a, b, owner, stranger, stream_log):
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
        trace_id = reader.headers["X-Trace-Id"]
        assert trace_id and not access_logs(trace_id)
    running = state(b, rid)
    assert running["status"] == "RUNNING"
    Model.pause.set()
    with request(b, PREFIX + "/runs/" + rid + "/events", owner, accept="text/event-stream", cursor=1) as reader:
        if (second := frame(reader)) and second["event"] == "delta":
            assert second["id"] == "2" and second["data"]["text"] == "不是100元"
            second = frame(reader)
        assert second["event"] == "terminal" and "id" not in second
    done = until(lambda: state(a, rid), lambda v: v["status"] == "COMPLETED")
    assert done["text"] == "总价不是100元" and done["snapshotSeq"] == 2 and len(Model.requests) == 1
    logs = until(lambda: access_logs(trace_id), bool)
    assert len(logs) == 1 and logs[0]["endReason"] in {"completed", "disconnected"}

    Model.pause.clear()
    question = {"text": "停止测试", "clientRequestId": "two"}
    task = api(a, run_endpoint, owner, 202, question)
    rid = task["runId"]
    until(lambda: state(b, rid), lambda v: v["snapshotSeq"] == 1)
    cancel = PREFIX + "/runs/" + rid + "/cancel"
    assert api(b, cancel, owner, 200, method="POST")["status"] == "CANCELLED"
    assert api(a, cancel, owner, 200, method="POST")["text"] == "总价"
    Model.pause.set()
    retry = api(b, PREFIX + "/runs/" + rid + "/regenerate", owner, 202, {"clientRequestId": "three"})
    assert retry["userMessageId"] == task["userMessageId"] and retry["assistantMessageId"] != task["assistantMessageId"]
    until(lambda: state(a, retry["runId"]), lambda v: v["status"] == "COMPLETED")
    messages = api(b, PREFIX + "/sessions/" + session + "/messages", owner, 200)
    assert messages["activeRun"] is None and len(messages["messages"]) == 5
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
    for text, title in [("普通标题", "普通标题"), ("a" + "\u0301" * 120, "...")]:
        created = api(a, path, owner, 202, {"text": text, "clientRequestId": uuid.uuid4().hex})
        assert created["title"] == title and len(created["title"]) <= 120
        history = PREFIX + "/sessions/" + created["id"] + "/messages"
        rows = until(lambda: api(b, history, owner, 200), lambda value: value["activeRun"] is None)
        assert rows["messages"][0]["body"] == text
    print("First message: validation and closed admission leave no session, atomic cross-JAR replay, title, ownership.")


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
        assert api(degraded, path + "/cancel", owner, 200, method="POST")["status"] == "CANCELLED"
        assert api(degraded, send, owner, 503, {"text": "新请求", "clientRequestId": "new"}) == "SERVICE_UNAVAILABLE"
        assert len(Model.requests) == calls + 1
        print("Redis unavailable on serving node: ready, reads and cancels active run, rejects new generation.")
    finally:
        Model.pause.set()


def exercise_inputs(a, b, key, owner, stranger):
    admin = jwt(key, "models", ADMIN_ISSUER, ADMIN_AUD, "chat.model.write")
    path = "/api/chat/admin/models/vision"
    body = {"displayName": "视觉", "supportsMultimodal": True, "textFiles": True,
            "reasoningEfforts": ["low", "high"], "enabled": True}
    assert api(a, path, owner, 401, body, "PUT") == "UNAUTHENTICATED"
    limited = jwt(key, "limited", ADMIN_ISSUER, ADMIN_AUD, "user.write")
    assert api(a, path, limited, 403, body, "PUT") == "FORBIDDEN"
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
    data = {"text": "", "clientRequestId": "image", "modelId": "vision", "modelVersion": model["modelVersion"],
            "reasoningEffort": "high", "attachmentIds": [text, image]}
    calls = len(Model.requests)
    oversized = upload("long.txt", "text/plain", b"x" * 32768)
    # Roll back the first attachment binding and the provisional session on budget failure.
    assert api(a, start, owner, 400, {**data, "clientRequestId": "budget",
                                     "attachmentIds": [text, oversized]}) == "CONTEXT_LIMIT"
    api(a, start, stranger, 400, data)
    api(a, start, owner, 400, {**data, "reasoningEffort": "medium"})
    session = api(b, start, owner, 202, data)["id"]
    history = PREFIX + f"/sessions/{session}/messages"
    assert api(a, start, owner, 200, data)["id"] == session
    api(b, start, owner, 409, {**data, "attachmentIds": [image, text]})
    api(a, start, owner, 400, {**data, "clientRequestId": "another"})
    rows = until(lambda: api(a, history, owner, 200), lambda h: not h["activeRun"])["messages"]
    assert [f["id"] for f in rows[0]["attachments"]] == [text, image]
    assert rows[1]["modelName"] == "视觉" and rows[1]["status"] == "COMPLETED", rows
    assert len(Model.requests) == calls + 1
    sent = Model.requests[-1]
    assert sent["model"] == "test-vision" and sent["reasoning_effort"] == "high"
    assert "max_completion_tokens" in sent and "max_tokens" not in sent
    parts = sent["messages"][-1]["content"]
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
    print("Chat inputs: TLS RustFS preview, original, download, anonymous denial, typed upload, cross-node access, replay, model/effort, privacy, history.")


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
    assert len(Model.pictures) == before + 5
    api(b, path, admin, 200, {**settings, "enabled": False}, "PUT")
    api(b, start, owner, 400, {**data, "clientRequestId": "disabled-image"})
    assert api(a, start, owner, 200, data)["id"] == session
    api(b, path, admin, 200, settings, "PUT")
    print("Image: typed admission, idempotency, signed RustFS output, HTTP/SSE recovery, refusal, retry and cancel.")


def exercise_native_auth(a, b, key, stream_log):
    base = "/api/user/h5"
    admin = "/api/user/admin/users"
    privileged = jwt(key, "root", ADMIN_ISSUER, ADMIN_AUD, "user.write")
    limited = jwt(key, "limited", ADMIN_ISSUER, ADMIN_AUD, "agent.write")
    creds = [{"username": "h5-" + uuid.uuid4().hex, "password": uuid.uuid4().hex} for _ in range(2)]

    assert api(a, admin, limited, 403, creds[0]) == "FORBIDDEN"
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
    restored, _ = access(b, "/session", raw)
    assert owner["userId"] == restored["userId"]
    with request(a, "/chat/", None, accept="text/html") as page:
        html = page.read().decode()
        assert page.status == 200 and page.headers.get("Cache-Control") == "no-store"
        files = re.findall(r'(?:src|href)="(/chat/assets/[^"]+)"', html)
        assert len(files) >= 2
    for file in files:
        with request(b, file, None, accept="*/*") as asset:
            assert asset.status == 200 and "text/html" not in asset.headers.get("Content-Type", "")
    with request(a, PREFIX + "/not-a-route", owner["accessToken"]) as missing:
        assert missing.status == 404, missing.status
    assert api(a, admin, owner["accessToken"], 401, creds[0]) == "UNAUTHENTICATED"
    scenario(a, b, restored["accessToken"], stranger["accessToken"], stream_log)
    exercise_first_message(a, b, restored["accessToken"], stranger["accessToken"])
    if INPUTS:
        exercise_inputs(a, b, key, restored["accessToken"], stranger["accessToken"])
        exercise_generation(a, b, key, stranger["accessToken"], restored["accessToken"])
    _, cleared = access(b, "/logout", raw)
    assert cleared and "Max-Age=0" in cleared
    access(a, "/session", raw, status=401)
    print("Native auth: scoped admin creation, inaccessible registration, one login across JARs, cookie attributes and revocation, H5 assets.")
    if os.environ.get("CHAT_H5_PLAYWRIGHT"):
        browser_user = {"username": "h5-" + uuid.uuid4().hex, "password": uuid.uuid4().hex}
        api(a, admin, privileged, 201, browser_user)
        Model.pause.clear()
        start = len(Model.requests)
        image_count = len(Model.pictures)
        env = os.environ | {"CHAT_H5_SMOKE_USERNAME": browser_user["username"],
                            "CHAT_H5_SMOKE_PASSWORD": browser_user["password"]}
        script = Path(__file__).with_name("h5_browser_smoke.mjs")
        with subprocess.Popen(["node", str(script), a, b], env=env, stdout=subprocess.PIPE,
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
        assert len(Model.requests) == start + 1, "Reload or IME submitted an extra model request"
        if INPUTS:
            assert len(Model.pictures) == image_count + 1, "Exactly one explicit image request expected"
            assert Model.pictures[-1][1] == {"model": "test-image", "prompt": "画一座小屋", "n": 1}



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
                a = stack.enter_context(packaged(root, "a", url))
                b = stack.enter_context(packaged(root, "b", url))
                stream_log = root / "b" / "app.log"
                if AUTH:
                    exercise_native_auth(a, b, key, stream_log)
                else:
                    owner = jwt(key, "owner")
                    stranger = jwt(key, "stranger")
                    scenario(a, b, owner, stranger, stream_log)
                    exercise_first_message(a, b, owner, stranger)
                    exercise_empty_answers(a, b, jwt(key, "empty-answers"))
                    with packaged(root, "degraded", url, redis_port=1) as degraded:
                        exercise_degraded_readiness(a, degraded, owner)
        finally:
            Model.pause.set()
            provider.shutdown()
            redis("DEL", GATE)
