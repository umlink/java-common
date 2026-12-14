import assert from "node:assert/strict";
import test from "node:test";
import { initialRun, reduceRun } from "../src/state/chatRunReducer.ts";
import { addProvisional, displayMessages, missingImage, runStatus, savedMessages } from "../src/state/chatDisplay.ts";

const run = { ...initialRun({ runId: "turn", assistantMessageId: "msg", status: "RUNNING" }), connection: "live" };
const history = { id: "msg", role: "assistant", runId: "turn", status: "CANCELLED", body: "甲",
  snapshotSeq: 1, attachments: [], finishedAt: "2026-12-13T00:23:12" };

test("unknown output, text and image waits have one owner, live prefix is independent of output metadata", () => {
  const view = change => displayMessages([], { ...run, ...change }, false, false);
  assert.equal(view({}).items.length, 0);
  assert.equal(view({}).status, "正在生成");
  assert.equal(view({ text: "字" }).streamingId, "msg");
  assert.equal(view({ status: "PENDING" }).status, "排队中");
  assert.equal(view({ outputType: "text" }).items[0].waiting, "正在生成");
  assert.equal(view({ outputType: "image", status: "PENDING" }).items[0].waiting, "排队中");
  assert.equal(view({ outputType: "image", connection: "polling" }).items[0].waiting, "正在生成图片");
  const recovering = view({ outputType: "image", connection: "recovering" });
  assert.equal(recovering.status, "正在恢复对话");
  assert.ok(recovering.items[0].imageFrame && !recovering.items[0].waiting);
  for (const connection of ["polling", "recovering", "confirming"]) {
    assert.equal(view({ text: "字", connection }).streamingId, null);
  }
  for (const [blocked, stopping] of [[true, false], [false, true]]) {
    const paused = displayMessages([], { ...run, text: "前缀" }, blocked, stopping);
    assert.equal(paused.items[0].body, "前缀");
    assert.equal(paused.streamingId, null);
    assert.equal(paused.status, null);
  }
  const unavailable = view({ outputType: "image", status: "COMPLETED" }).items[0];
  assert.ok(missingImage(unavailable));
  assert.equal(unavailable.body, "");
  assert.equal(view({ outputType: "image", status: "FAILED" }).items.length, 0);
});

test("ahead history cannot certify active text, stale snapshots cannot restore cancelled content or files", () => {
  const active = { ...run, text: "甲乙", snapshotSeq: 2 };
  const before = displayMessages([history], active, false, false);
  assert.equal(before.streamingId, null);
  assert.equal(before.items[0].body, "甲乙");
  assert.equal(before.items[0].status, "RUNNING");
  assert.ok(!before.items[0].finishedAt);
  const newer = displayMessages([{ ...history, status: "RUNNING", body: "甲乙丙", snapshotSeq: 3 }], active, false, false);
  assert.equal(newer.items[0].body, "甲乙丙");
  const result = reduceRun(active, { kind: "snapshot", value: { ...active, status: "CANCELLED", text: "甲" } });
  const done = displayMessages([history], result, false, false);
  assert.equal(done.items[0].body, "甲");
  assert.equal(done.items[0].finishedAt, history.finishedAt);
  const empty = { ...result, text: "", attachments: [] };
  const saved = savedMessages([{ ...history, attachments: [{ id: "stale" }] }], [], new Map([["msg", empty]]));
  assert.deepEqual(displayMessages(saved, empty, false, false).items, []);
  assert.ok(!displayMessages([{ ...history, status: "FAILED" }], result, false, false).items[0].finishedAt);
});

test("a continuation replaces its predecessor and copies the merged reply without inheriting time", () => {
  const value = { runId: "next", assistantMessageId: "answer" };
  const result = { ...run, ...value, status: "COMPLETED", text: "甲乙" };
  const saved = savedMessages([history], [{ value, text: null, replaces: history.runId }], new Map([["answer", result]]));
  assert.deepEqual(saved.map(m => [m.id, m.body, m.finishedAt]), [["answer", "甲乙", null]]);
});

test("successive continuations retain the unsynced question and files, then reconcile once", () => {
  const value = { runId: "turn", userMessageId: "question", assistantMessageId: "msg" };
  const files = [{ id: "doc" }];
  let items = [{ value, text: "问题", files }];
  const first = { ...value, runId: "next", assistantMessageId: "second" };
  items = addProvisional(items, { value: first, text: null, replaces: "turn" });
  const last = { ...value, runId: "last", assistantMessageId: "third" };
  items = addProvisional(items, { value: last, text: null, replaces: "next" });
  const question = { id: "question", role: "user", body: "问题", attachments: files };
  assert.deepEqual(savedMessages([], items, new Map()), [question]);
  const result = { ...run, ...last, status: "COMPLETED", text: "甲乙丙" };
  const saved = savedMessages([question, history], items, new Map([["third", result]]));
  assert.deepEqual(saved.map(m => [m.id, m.body]), [["question", "问题"], ["third", "甲乙丙"]]);
});

test("interruption reasons match for current and historical replies", () => {
  for (const [errorCode, message] of [
    ["SYSTEM_BUSY", "系统繁忙，请稍后重试"],
    ["EXECUTOR_REJECTED", "系统繁忙，请稍后重试"],
    ["TOO_MANY_REQUESTS", "模型请求过多，请稍后重试"],
    ["MODEL_TIMEOUT", "模型响应超时"],
    ["STREAM_BROKEN", "模型响应中断"],
    ["LEASE_EXPIRED", "生成服务中断"],
  ]) {
    assert.equal(runStatus({ ...run, status: "INTERRUPTED", errorCode }), message);
    assert.equal(runStatus(null, { ...history, status: "INTERRUPTED", errorCode }), message);
  }
});
