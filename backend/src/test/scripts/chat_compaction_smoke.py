"""Isolated summary acceptance, publication and fallback against three packaged instances."""
from concurrent.futures import ThreadPoolExecutor
import time
import uuid


def exercise(a, b, disabled, owner, other, api, until, model, prefix, gate, node_a):
    model.pause.set()
    selected = api(a, prefix + "/models", owner, 200)[0]
    data = {"modelId": "default", "modelVersion": selected["modelVersion"], "clientRequestId": "manual-key"}

    def start():
        return prefix + "/sessions/" + api(a, prefix + "/sessions", owner, 201, {})["id"]

    def send(path, text, node=a, expected="COMPLETED"):
        reply = api(node, path + "/runs", owner, 202, {"text": text, "clientRequestId": uuid.uuid4().hex})
        run = prefix + "/runs/" + reply["runId"]
        until(lambda: api(b, run, owner, 200), lambda r: r["status"] == expected)
        return run

    def inspect(path, node=a):
        return api(node, path + "/context", owner, 200)

    def wait(url, expected):
        status = until(lambda: api(b, url, owner, 200), lambda s: s["status"] not in ("PENDING", "RUNNING"))
        assert status["status"] == expected, status
        return status

    path = start()
    compact = path + "/compact"
    assert inspect(path, disabled)["compaction"] is None
    api(disabled, compact, owner, 404, data)
    api(a, compact, other, 404, data)
    api(a, compact, owner, 400, dict(data, modelVersion="wrong"))
    short = start()
    send(short, "x" * 900)
    send(short, "recent")
    assert not inspect(short)["compaction"]["canCompact"]
    # Expiring an empty range in one session must not block insertion in the other.
    with ThreadPoolExecutor(max_workers=2) as clients:
        empty = clients.submit(api, a, compact, owner, 202, dict(data, clientRequestId="empty"))
        skipped_short = api(b, short + "/compact", owner, 202, data)
        skipped = empty.result()
    wait(skipped["statusUrl"], "SKIPPED")
    assert wait(skipped_short["statusUrl"], "SKIPPED")["reason"] == "NO_SAVINGS"
    assert api(b, short + "/compact", owner, 202, data) == skipped_short
    assert not model.summaries and inspect(short)["includedTurns"] == 2
    old = "已确认编号 42。" + "x" * 1200
    send(path, old)
    send(path, "近期原文" + "y" * 1000)
    assert inspect(path)["compaction"]["canCompact"]
    assert api(b, compact, owner, 202, dict(data, clientRequestId="empty")) == skipped
    assert not model.summaries
    gate("PAUSED")
    api(a, compact, owner, 503, data)
    gate("OPEN")
    with ThreadPoolExecutor(max_workers=2) as clients:
        first, second = clients.map(lambda server: api(server, compact, owner, 202, data), [a, b])
    assert first == second
    job = first["jobId"]
    url = first["statusUrl"]
    assert url == path + "/context?jobId=" + job
    api(a, url, other, 404)
    api(a, start() + "/context?jobId=" + job, owner, 404)
    assert api(a, compact, owner, 409, dict(data, allowProviderChange=True)) == "KEY_CONFLICT"
    assert api(b, compact, owner, 409, dict(data, clientRequestId="busy")) == "SESSION_BUSY"
    until(lambda: len(model.summaries), bool)
    assert inspect(path)["compaction"]["active"]["jobId"] == job
    key, payload = model.summaries[0]
    assert job == key and payload["messages"][1]["content"] == old and len(payload["messages"]) == 4
    assert 0 < payload["max_tokens"] < 1200
    send(path, "during")
    model.summary_gate.set()
    result = wait(url, "COMPLETED")
    assert result["savedUnits"] > 0 and not result["automatic"] and "body" not in result
    assert api(b, compact, owner, 202, data) == first and len(model.summaries) == 1
    report = inspect(path)
    assert report["compaction"]["summarized"] and report["includedTurns"] == 2 and "42。" not in str(report)
    send(path, "next")
    messages = model.requests[-1]["messages"]
    assert messages[0]["role"] == "assistant" and "已确认编号 42。" in messages[0]["content"]
    assert messages[1]["content"].startswith("近期原文") and all(m["content"] != old for m in messages)
    send(path, "fallback", disabled)
    assert model.requests[-1]["messages"][0]["content"] == old
    assert api(a, path + "/messages", owner, 200)["messages"][0]["body"] == old

    def attempt(key, result, reason, expected):
        model.summary_result = (result, reason)
        accepted = api(a, compact, owner, 202, dict(data, clientRequestId=key))
        state = wait(accepted["statusUrl"], expected)
        assert state["jobId"] == accepted["jobId"]
        assert inspect(path)["includedTurns"] == 4
        return state

    assert attempt("blank", "  ", "stop", "FAILED")["reason"] == "MODEL_ERROR"
    assert attempt("partial", "不完整", "length", "FAILED")["reason"] == "OUTPUT_LIMIT"
    assert attempt("oversize", "x" * 6000, "stop", "SKIPPED")["reason"] == "NO_SAVINGS"
    assert wait(url, "COMPLETED") == result
    model.summary_result = ("第二次摘要，保留编号 42。", "stop")
    updated = api(a, compact, owner, 202, dict(data, clientRequestId="advance"))
    wait(updated["statusUrl"], "COMPLETED")
    second = model.summaries[-1][1]["messages"]
    assert "已确认编号 42。" in second[1]["content"] and second[2]["content"].startswith("近期原文")
    assert all(m["content"] != old for m in second) and inspect(path)["includedTurns"] == 1
    print("Compaction: replay across instances, authorization, admission, concurrent send, incremental boundary, disabled fallback and failed output.")

    def fill_to_trigger(session, offset):
        first = "a" * 11000
        send(session, first, b)
        report = inspect(session, b)
        trigger = (report["available"] * 85 + 99) // 100
        # Both turns get the same fixture answer and message overhead.
        overhead = report["estimated"] - len(first)
        send(session, "b" * (trigger + offset - report["estimated"] - overhead), b)
        assert inspect(session, b)["estimated"] == trigger + offset

    before = len(model.summaries)
    model.summary_gate.clear()
    below = start()
    fill_to_trigger(below, -1)
    auto = start()
    fill_to_trigger(auto, 0)
    until(lambda: len(model.summaries), lambda n: n == before + 1)
    active = inspect(auto, b)["compaction"]["active"]
    assert active["automatic"]
    status = auto + "/context?jobId=" + active["jobId"]
    assert wait(status, "FAILED")["reason"] == "MODEL_TIMEOUT"
    model.summary_gate.set()
    send(auto, "still-recent", b)
    time.sleep(.5)
    assert not inspect(auto)["compaction"]["summarized"] and len(model.summaries) == before + 1
    automatic = start()
    send(automatic, "a" * 12500, b)
    send(automatic, "latest", b)
    until(lambda: inspect(automatic), lambda x: x["compaction"]["summarized"])
    assert len(model.summaries) == before + 2
    assert not inspect(below)["compaction"]["summarized"]
    print("Automatic trigger: below 85% stays raw, reaching 85% starts a job, above 85% publishes.")
    # A 14k question fits with the actual output cap. A 68 KiB reply still blocks the whole prefix.
    for first in ("x" * 14000, "long-answer"):
        window = start()
        send(window, first)
        send(window, "shorter" * 200)
        send(window, "recent")
        calls = len(model.summaries)
        fits = first != "long-answer"
        assert inspect(window)["compaction"]["canCompact"] == fits
        receipt = api(a, window + "/compact", owner, 202, data)
        if fits:
            wait(receipt["statusUrl"], "COMPLETED")
            assert len(model.summaries) == calls + 1
            batch = model.summaries[-1][1]["messages"]
            assert [m["content"] for m in batch[1:-1]] == [first, "总价不是100元"]
        else:
            assert wait(receipt["statusUrl"], "SKIPPED")["reason"] == "NO_FITTING_HISTORY"
            assert len(model.summaries) == calls

    # The last 100 cannot reveal where the first summary should start.
    history = start()
    for i in range(101):
        send(history, f"q{i}-" + "x" * 45)
        if i == 99:
            assert inspect(history)["coverage"] == "COMPLETE"
    assert inspect(history)["coverage"] == "SCAN_LIMIT"
    receipt = api(b, history + "/compact", owner, 202, data)
    wait(receipt["statusUrl"], "COMPLETED")
    first_batch = model.summaries[-1][1]["messages"]
    turns = [int(m["content"].split("-")[0][1:]) for m in first_batch[1:-1] if m["role"] == "user"]
    assert turns == list(range(len(turns))) and 1 < len(turns) < 100
    send(history, "boundary")
    raw = [m["content"] for m in model.requests[-1]["messages"] if m["role"] == "user"]
    assert raw[0].startswith(f"q{len(turns)}-") and raw[-2].startswith("q100-")
    assert inspect(history)["coverage"] == "COMPLETE"
    print("Long history: exact 100/101 boundary, continuous prefix, next raw question and oversized blocker.")

    api(a, path + "/delete", owner, 200, {})
    api(b, url, owner, 404)
    api(b, compact, owner, 404, data)
    mixed = start()
    send(mixed, old)
    send(mixed, "empty-case-role", expected="FAILED")
    interrupted = send(mixed, "truncate", expected="INTERRUPTED")
    resumed = api(b, interrupted + "/continue", owner, 202, {"clientRequestId": "continue"})
    until(lambda: api(a, prefix + "/runs/" + resumed["runId"], owner, 200), lambda r: r["status"] == "COMPLETED")
    send(mixed, "latest")
    receipt = api(a, mixed + "/compact", owner, 202, data)
    wait(receipt["statusUrl"], "COMPLETED")
    batch = model.summaries[-1][1]["messages"]
    assert [m["content"] for m in batch[1:-1]] == [old, "总价不是100元", "truncate", "上半段总价不是100元"]
    print("Summary input: failed reply excluded, completed continuation included once, recent turn kept raw.")

    # Remove visibility while the model is still holding a response.
    hidden = start()
    send(hidden, old)
    send(hidden, "latest")
    model.summary_gate.clear()
    calls = len(model.summaries)
    receipt = api(a, hidden + "/compact", owner, 202, dict(data, clientRequestId="delete-in-flight"))
    until(lambda: len(model.summaries), lambda count: count == calls + 1)
    api(b, hidden + "/delete", owner, 200, {})
    model.summary_gate.set()
    api(a, receipt["statusUrl"], owner, 404)
    api(b, hidden + "/context", owner, 404)

    # Stop only this script's temporary worker after the provider has received the request.
    crash = start()
    send(crash, old)
    send(crash, "latest")
    queued = start()
    send(queued, old)
    send(queued, "latest")
    model.summary_gate.clear()
    calls = len(model.summaries)
    lost = api(a, crash + "/compact", owner, 202, data)
    until(lambda: len(model.summaries), lambda count: count == calls + 1)
    waiting = api(a, queued + "/compact", owner, 202, data)
    assert api(a, queued + "/compact", owner, 202, data) == waiting
    assert api(a, start() + "/compact", owner, 429, data) == "SYSTEM_BUSY"
    node_a.kill()
    node_a.wait(timeout=10)
    model.summary_gate.set()
    assert wait(lost["statusUrl"], "FAILED")["reason"] == "MODEL_TIMEOUT"
    wait(waiting["statusUrl"], "FAILED")
    assert api(b, crash + "/compact", owner, 202, data) == lost
    assert len(model.summaries) == calls + 1 and not inspect(crash, b)["compaction"]["summarized"]
    print("Worker exit after dispatch: original key resolves the expired job without takeover.")
    print("Automatic: timeout, no repeated charge for unchanged range, successful publication and hidden session.")
