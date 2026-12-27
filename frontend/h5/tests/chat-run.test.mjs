import assert from "node:assert/strict";
import test from "node:test";
import { createSseParser, readEvents } from "../src/api/chatStream.ts";
import { createChatApi } from "../src/api/chat.ts";
import { DELIVERY, EVENT, RUN } from "../src/constants/chat.ts";
import { initialRun, reduceRun } from "../src/state/chatRunReducer.ts";
import { followChatRun } from "../src/hooks/followChatRun.ts";

const runId = "r7";
const assistantMessageId = "m8";
const running = () => initialRun({ runId, assistantMessageId, status: RUN.running });
const delta = (seq, text, id = runId) => ({ kind: "delta", value: { kind: EVENT.delta, runId: id, seq, text } });
const snapshot = (snapshotSeq, text, status = RUN.running, deliveryMode = DELIVERY.stream) => ({
  kind: "snapshot", value: { runId, assistantMessageId, snapshotSeq, text, deliveryMode, status, errorCode: null },
});

test("gap stops append until an authoritative snapshot covers the missing segment", () => {
  let s = reduceRun(running(), delta(1, "总价"));
  s = reduceRun(s, delta(3, "100元"));
  assert.equal(s.missing, 2);
  s = reduceRun(s, delta(2, "不是"));
  assert.equal(s.text, "总价");
  s = reduceRun(s, snapshot(1, "总价"));
  assert.equal(s.missing, 2);
  s = reduceRun(s, snapshot(2, "总价不是"));
  assert.equal(s.missing, null);
  s = reduceRun(s, delta(3, "100元"));
  assert.equal(s.text, "总价不是100元");
});

test("duplicate or stale run deltas and stale snapshots do not regress the visible prefix", () => {
  let s = reduceRun(running(), delta(1, "新"));
  s = reduceRun(s, delta(1, "重复"));
  s = reduceRun(s, delta(2, "旧任务", "r1"));
  s = reduceRun(s, snapshot(0, ""));
  assert.equal(s.text, "新");
  assert.equal(s.snapshotSeq, 1);
});

test("same-seq degradation is irreversible for that active run", () => {
  let s = reduceRun(running(), delta(1, "前缀"));
  s = reduceRun(s, snapshot(1, "前缀", RUN.running, DELIVERY.snapshot));
  s = reduceRun(s, snapshot(1, "前缀"));
  s = reduceRun(s, delta(2, "迟到"));
  assert.equal(s.deliveryMode, DELIVERY.snapshot);
  assert.equal(s.text, "前缀");
});

test("terminal response may shorten the body and permanently rejects stale updates", () => {
  let s = reduceRun(running(), delta(1, "已显示的内容"));
  s = reduceRun(s, snapshot(0, "", RUN.cancelled));
  assert.equal(s.text, "");
  assert.equal(s.connection, "closed");
  assert.equal(reduceRun(s, { kind: "snapshot", value: { ...snapshot(2, "迟到的停止", RUN.cancelled).value,
    assistantMessageId: "m9" } }), s);
  assert.equal(reduceRun(s, snapshot(1, "旧快照")), s);
  assert.equal(reduceRun(s, delta(2, "迟到")), s);
});

test("UTF-8 characters, CRLF, and multiline data survive arbitrary byte splitting", async () => {
  const body = "id: 1\r\nevent: delta\r\ndata: {\"runId\":\"r7\",\r\ndata: \"seq\":1,\"text\":\"你好\"}\r\n\r\n"
    + ":heartbeat\r\r" + "event: terminal\ndata: {\"runId\":\"r7\"}\n\n";
  const bytes = new TextEncoder().encode(body);
  const stream = new ReadableStream({ start(c) {
    for (const v of bytes) c.enqueue(Uint8Array.of(v));
    c.close();
  } });
  const events = [];
  for await (const value of readEvents(new Response(stream, { headers: { "Content-Type": "text/event-stream" } }))) events.push(value);
  assert.deepEqual(events, [
    { kind: "delta", runId, seq: 1, text: "你好" }, { kind: "terminal", runId },
  ]);
});

test("raw Redis IDs and ids on terminal are rejected, EOF discards an incomplete event", () => {
  const parse = createSseParser();
  assert.throws(() => parse("id: 1-0\nevent: delta\ndata: {\"runId\":\"r7\",\"seq\":1,\"text\":\"a\"}\n\n"));
  assert.throws(() => createSseParser()("id: 3\nevent: terminal\ndata: {\"runId\":\"r7\"}\n\n"));
  assert.deepEqual(createSseParser()("event: terminal\ndata: {\"runId\":\"r7\"}", true), []);
});

test("terminal only notifies; follower fetches final body without sending another run", async () => {
  const events = new Response("id: 1\nevent: delta\ndata: {\"runId\":\"r7\",\"seq\":1,\"text\":\"即将取消\"}\n\n"
    + "event: terminal\ndata: {\"runId\":\"r7\"}\n\n", { headers: { "Content-Type": "text/event-stream" } });
  const seen = [];
  let state = running();
  let reads = 0;
  await followChatRun({
    api: {
      events: async (id, cursor) => { seen.push([id, cursor]); return events; },
      state: async () => (++reads === 1 ? snapshot(0, "").value : snapshot(0, "", RUN.cancelled).value),
    },
    signal: new AbortController().signal, state: () => state,
    apply: action => { state = reduceRun(state, action); }, blocked: assert.fail,
  });
  assert.deepEqual(seen, [[runId, 0]]);
  assert.equal(reads, 2);
  assert.equal(state.status, RUN.cancelled);
  assert.equal(state.text, "");
});

test("401 reauthentication retries the exact same mutation and request key once", async t => {
  const observed = [];
  t.mock.method(globalThis, "fetch", async (url, init) => {
    observed.push({ url, body: init.body, auth: init.headers.get("Authorization") });
    return observed.length === 1 ? new Response(null, { status: 401 })
      : Response.json({ code: "OK", data: { runId, assistantMessageId, userMessageId: "m7", status: RUN.pending } }, { status: 202 });
  });
  const api = createChatApi(async reload => reload ? "new-token" : "old-token");
  assert.equal((await api.send("s1", "仍是同一操作", "same-key")).runId, runId);
  assert.deepEqual(observed.map(x => x.auth), ["Bearer old-token", "Bearer new-token"]);
  assert.equal(observed[0].body, observed[1].body);
  assert.equal(JSON.parse(observed[1].body).clientRequestId, "same-key");
});

test("SSE admission refreshes an expired token once and recovers a 503 by reading the same run", async t => {
  let state = running();
  const calls = [];
  let refreshes = 0;
  const api = createChatApi(async reload => {
    if (reload) refreshes++;
    return refreshes ? "new" : "old";
  });
  t.mock.method(globalThis, "fetch", async (url, init) => {
    assert.equal(init.method ?? "GET", "GET");
    calls.push([url, init.headers.get("Authorization")]);
    if (url.endsWith("/events")) return new Response(null, { status: refreshes ? 503 : 401 });
    const value = refreshes ? snapshot(2, "完整正文", RUN.completed).value : snapshot(1, "完整").value;
    return Response.json({ code: "OK", data: value });
  });
  await followChatRun({ api, signal: AbortSignal.timeout(4000), state: () => state,
    apply: action => { state = reduceRun(state, action); }, blocked: assert.fail });
  const path = "/api/chat/h5/runs/" + runId;
  assert.deepEqual(calls, [[path, "Bearer old"], [path + "/events", "Bearer old"],
    [path + "/events", "Bearer new"], [path, "Bearer new"]]);
  assert.equal(refreshes, 1);
  assert.equal(state.text, "完整正文");
  assert.equal(state.status, RUN.completed);
});

test("invalid successful reads stop recovery and preserve the continuous prefix", async t => {
  let response;
  t.mock.method(globalThis, "fetch", async () => response);
  for (response of [
    Response.json({ code: "OK", data: { runId } }),
    Response.json({ code: "OK", data: { ...snapshot(3, "wrong").value, runId: "other" } }),
    Response.json({ code: "OK", data: { ...snapshot(3, "错配正文", RUN.completed).value, assistantMessageId: "m9" } }),
    Response.json({ code: "UNEXPECTED", data: null }),
    new Response("{"),
  ]) {
    let state = reduceRun(running(), delta(1, "原文"));
    let reads = 0;
    let blocked = 0;
    const api = createChatApi(async () => "fixture");
    await followChatRun({
      api: { events: assert.fail, state: (...args) => { assert.equal(++reads, 1); return api.state(...args); } },
      state: () => state, apply: action => { state = reduceRun(state, action); },
      signal: AbortSignal.timeout(1500), blocked: () => { blocked++; },
    });
    assert.equal(reads, 1);
    assert.equal(blocked, 1);
    assert.equal(state.text, "原文");
    assert.equal(state.snapshotSeq, 1);
    assert.equal(state.assistantMessageId, assistantMessageId);
    assert.equal(state.status, RUN.running);
  }
});

test("network and throttled reads recover using the same run", async t => {
  let calls = 0;
  t.mock.method(globalThis, "fetch", async () => {
    calls++;
    if (calls === 1) throw new TypeError("network interrupted");
    if (calls === 2) return new Response(null, { status: 429, headers: { "Retry-After": "1" } });
    return Response.json({ code: "OK", data: snapshot(1, "完成", RUN.completed).value });
  });
  let state = running();
  await followChatRun({ api: createChatApi(async () => "fixture"), signal: AbortSignal.timeout(6000),
    state: () => state, apply: action => { state = reduceRun(state, action); }, blocked: assert.fail });
  assert.equal(calls, 3);
  assert.equal(state.text, "完成");
});

test("a sequence-zero image snapshot survives an empty body and stale refresh", async t => {
  const file = { id: "img", fileName: "image.png", mimeType: "image/png", byteSize: 128 };
  const result = { ...snapshot(0, "", RUN.completed).value, outputType: "image", attachments: [file] };
  t.mock.method(globalThis, "fetch", async () =>
    Response.json({ code: "OK", data: { ...result, attachments: [{ ...file, url: "must-not-survive" }] } }));
  const value = await createChatApi(async () => "example").state(runId);
  const done = reduceRun(running(), { kind: "snapshot", value });
  assert.equal(done.outputType, "image");
  assert.equal(done.status, RUN.completed);
  assert.deepEqual(done.attachments, [file]);
  assert.equal(reduceRun(done, snapshot(0, "")), done);
});

test("image heartbeats keep one subscription and a bounded HTTP check recovers a missing terminal", async t => {
  let now = 0;
  t.mock.method(performance, "now", () => now);
  let state = running();
  let reads = 0;
  let streams = 0;
  const connections = [];
  const file = { id: "image", fileName: "image.png", mimeType: "image/png", byteSize: 100 };
  await followChatRun({
    api: {
      state: async () => {
        const done = ++reads === 3;
        return { ...snapshot(0, "", done ? RUN.completed : RUN.running).value,
          outputType: "image", attachments: done ? [file] : [] };
      },
      events: async () => {
        assert.equal(++streams, 1);
        return new Response(new ReadableStream({
          pull(controller) {
            now += 15000;
            if (now > 60000) return controller.close();
            controller.enqueue(new TextEncoder().encode(":heartbeat\n\n"));
          },
        }, { highWaterMark: 0 }), { headers: { "Content-Type": "text/event-stream" } });
      },
    },
    signal: AbortSignal.timeout(2000), state: () => state, blocked: assert.fail,
    apply: action => {
      if (action.kind === "connection") connections.push(action.value);
      state = reduceRun(state, action);
    },
  });
  assert.equal(reads, 3);
  assert.equal(streams, 1);
  assert.equal(now, 60000);
  assert.deepEqual(connections, ["live"]);
  assert.equal(state.status, RUN.completed);
  assert.deepEqual(state.attachments, [file]);
});

test("204 and SNAPSHOT_ONLY poll without a recovery notice and never reconnect after a poll failure", async t => {
  const original = setTimeout;
  t.mock.method(globalThis, "setTimeout", fn => original(fn, 0));
  for (const mode of [DELIVERY.stream, DELIVERY.snapshot]) {
    let state = running();
    let streams = 0;
    let reads = 0;
    const connections = [];
    await followChatRun({
      api: {
        state: async () => {
          if (++reads === 2) throw new TypeError("offline");
          assert.ok(reads <= 4);
          return snapshot(1, "回答", reads === 4 ? RUN.completed : RUN.running, reads === 1 ? mode : DELIVERY.stream).value;
        },
        events: async () => {
          streams++;
          return new Response(null, { status: 204 });
        },
      },
      signal: AbortSignal.timeout(2000), state: () => state, blocked: assert.fail,
      apply: action => {
        state = reduceRun(state, action);
        if (action.kind === "connection") connections.push(state.connection);
      },
    });
    assert.equal(streams, mode === DELIVERY.stream ? 1 : 0);
    assert.deepEqual(connections, ["polling", "recovering", "polling"]);
    assert.equal(state.status, RUN.completed);
  }
});

test("terminal notice stops live rendering until the authoritative query resolves", async () => {
  let state = running();
  let reads = 0;
  const connections = [];
  await followChatRun({
    api: {
      state: async () => {
        if (++reads === 1) return snapshot(2, "甲乙").value;
        assert.equal(state.connection, "confirming");
        assert.equal(state.status, RUN.running);
        return snapshot(1, "甲", RUN.cancelled).value;
      },
      events: async () => new Response('event: terminal\ndata: {"runId":"r7"}\n\n',
        { headers: { "Content-Type": "text/event-stream" } }),
    },
    signal: AbortSignal.timeout(2000), state: () => state, blocked: assert.fail,
    apply: action => {
      state = reduceRun(state, action);
      if (action.kind === "connection") connections.push(state.connection);
    },
  });
  assert.deepEqual(connections, ["live", "confirming"]);
  assert.equal(state.text, "甲");
  assert.equal(state.connection, "closed");
});

test("request keys remain available without secure-context randomUUID", async () => {
  const { newRequestId } = await import("../src/api/http.ts");
  const keys = Array.from({ length: 128 }, newRequestId);
  assert.equal(new Set(keys).size, keys.length);
  for (const key of keys) assert.match(key, /^[a-f0-9]{32}$/);
});
