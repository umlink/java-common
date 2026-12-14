import test from "node:test";
import assert from "node:assert/strict";
import { acceptedFiles, checkFiles, documentNotice, hasPagedDocument, optionsFor } from "../src/state/chatInputs.ts";
import { history, access, choices, snapshot } from "../src/api/decode.ts";
import { createChatApi } from "../src/api/chat.ts";

const model = { modelId: "vision", modelVersion: "v1", supportsMultimodal: true, textFiles: true, reasoningEfforts: ["high"] };
const image = { id: "img", fileName: "截图.PNG", mimeType: "image/png", byteSize: 1234 };
const txt = { id: "txt", fileName: "a.md", mimeType: "text/markdown", byteSize: 9 };

test("the picker names the document recipient and identifies paged documents for resubmission", () => {
  const catalog = { ...model, provider: "DeepSeek", fileTypes: {
    images: ["gif", "webp"], text: ["md"], documents: ["pdf", "docx", "xlsx", "epub"],
  } };
  const pdf = { ...txt, fileName: "计划.PDF" };
  const excel = { ...txt, fileName: "汇总.xlsx" };
  assert.equal(acceptedFiles(catalog), "image/gif,image/webp,.gif,.webp,.md,.pdf,.docx,.xlsx,.epub");
  assert.equal(checkFiles(catalog, [pdf, excel]), null);
  assert.ok(checkFiles(model, [pdf]));
  assert.equal(documentNotice(catalog, [pdf, excel]), "发送时将向 DeepSeek 上传文档原件");
  assert.equal(hasPagedDocument([pdf, excel]), true);
  assert.equal(hasPagedDocument([excel]), false);
  assert.equal(documentNotice(catalog, [excel]), "发送时将向 DeepSeek 上传文档原件");
  assert.equal(documentNotice(catalog, [txt]), null);
});

test("terminal history retains business error codes and accepts older responses", () => {
  const item = { id: "a", role: "assistant", messageSeq: 2, createdAt: "now", body: "",
    runId: "run", status: "INTERRUPTED", snapshotSeq: 0 };
  const decode = message => history({ messages: [message], activeRun: null, nextBeforeMessageSeq: null }).messages[0];
  assert.equal(decode({ ...item, errorCode: "DOCUMENT_TIMEOUT" }).errorCode, "DOCUMENT_TIMEOUT");
  assert.equal(decode(item).errorCode, null);
  assert.equal(decode(item).outputType, undefined);
  assert.equal(decode(item).finishedAt, null);
  assert.equal(decode({ ...item, finishedAt: 123 }).finishedAt, null);
  const finishedAt = "2026-12-12T15:13:08.123";
  assert.equal(decode({ ...item, finishedAt }).finishedAt, finishedAt);
  assert.equal(snapshot({ ...item, assistantMessageId: "a", text: "", deliveryMode: "STREAM", errorCode: null }).outputType, undefined);
  assert.equal(choices([{ ...model, displayName: "旧模型", provider: "local" }])[0].outputType, "text");
  assert.throws(() => decode({ ...item, errorCode: 123 }));
});

test("model capabilities and byte limits disable incompatible drafts", () => {
  assert.equal(checkFiles(model, [image, txt]), null);
  assert.ok(checkFiles({ ...model, supportsMultimodal: false }, [image]));
  assert.ok(checkFiles(model, [{ ...txt, byteSize: 65537 }]));
  const files = Array.from({ length: 6 }, (_, i) => ({ ...image, id: String(i) }));
  assert.equal(checkFiles(model, files), null);
  assert.deepEqual(optionsFor(model, "medium", files).attachmentIds, files.map(file => file.id));
  assert.ok(checkFiles(model, Array(3).fill({ ...image, byteSize: 4 * 1024 * 1024 })));
  assert.equal(optionsFor(model, "medium").reasoningEffort, undefined);
});

test("an attachment-only history item survives decoding without an external URL", () => {
  const data = history({ messages: [{ id: "m", messageSeq: 1, role: "user", createdAt: "today",
    runId: null, snapshotSeq: null, status: null, body: "", attachments: [{ ...image, url: "ignored" }] }],
    activeRun: null, nextBeforeMessageSeq: null });
  assert.deepEqual(data.messages[0].attachments, [image]);
  assert.throws(() => access({ url: "javascript:void(0)", expiresAt: "soon" }));
});

test("send replay preserves ordered IDs and effort, regenerate cannot replace the inputs", async t => {
  const requests = [];
  t.mock.method(globalThis, "fetch", async (_url, init) => {
    requests.push(JSON.parse(init.body));
    return Response.json({ code: "OK", data: { runId: "r", status: "PENDING", userMessageId: "u", assistantMessageId: "a" } });
  });
  const api = createChatApi(async () => "example");
  const draft = [txt, image];
  const options = optionsFor(model, "high", draft);
  await api.send("s", "", "k", undefined, options);
  draft.reverse();
  await api.send("s", "", "k", undefined, options);
  await api.regenerate("r", "new", undefined, optionsFor(model, ""));
  assert.deepEqual(requests[0], requests[1]);
  assert.deepEqual(requests[0].attachmentIds, ["txt", "img"]);
  assert.equal(requests[0].reasoningEffort, "high");
  assert.deepEqual(requests[2], { clientRequestId: "new", modelId: "vision", modelVersion: "v1" });
});

test("legacy models stay text-only and image requests omit files and chat effort", async t => {
  const legacy = { ...model, displayName: "文字", provider: "example" };
  const studio = { ...legacy, modelId: "studio", outputType: "image", displayName: "画室",
    reasoningEfforts: [], supportsMultimodal: false, textFiles: false };
  const requests = [];
  t.mock.method(globalThis, "fetch", async (url, init) => {
    if (!init.body) {
      assert.ok(url.endsWith("/models?includeImage=true"));
      return Response.json({ code: "OK", data: [legacy, studio] });
    }
    requests.push(JSON.parse(init.body));
    return Response.json({ code: "OK", data: { runId: "r", status: "PENDING", userMessageId: "u", assistantMessageId: "a" } });
  });
  const api = createChatApi(async () => "example");
  const [text, imageModel] = await api.models(new AbortController().signal);
  assert.equal(text.outputType, "text");
  assert.equal(imageModel.outputType, "image");
  await api.send("s", "小屋", "key", undefined, optionsFor(imageModel, "", []));
  await api.regenerate("r", "retry", undefined, { outputType: "image" });
  assert.deepEqual(requests[0], { modelId: "studio", modelVersion: "v1", outputType: "image", text: "小屋", clientRequestId: "key" });
  assert.deepEqual(requests[1], { clientRequestId: "retry", outputType: "image" });
});

test("H5 ignores older catalog estimates and still validates attachment constraints", async t => {
  const inputBudget = { available: 14312, imageCost: 4096, textFileOverhead: 64, defaultPromptBytes: 36 };
  t.mock.method(globalThis, "fetch", async () => Response.json({ code: "OK",
    data: [{ ...model, displayName: "视觉", provider: "fixture", inputBudget }] }));
  const [current] = await createChatApi(async () => "fixture").models();
  assert.equal(checkFiles(current, [{ ...txt, byteSize: 16384 }]), null);
  assert.equal(checkFiles(current, Array(4).fill(image)), null);
  assert.equal(checkFiles(current, [image, { ...txt, byteSize: 65536 }]), null);
  assert.match(checkFiles(current, [{ ...txt, byteSize: 65537 }]), /64 KiB/);
  assert.equal(checkFiles(current, Array(5).fill(image)), null);
  assert.match(checkFiles(current, [{ ...image, fileName: "x.exe" }]), /不支持/);
});

test("only local development maps signed file links to the pinned proxy without altering the signature", t => {
  const path = "/chat-files/chat/uploads/abc.preview.png?X-Amz-Signature=a%2Fb&response-cache-control=no-store";
  const url = "https://localhost:9443" + path;
  const link = { url, expiresAt: "2026-12-12T00:00:00Z" };
  assert.equal(access(link).url, url);
  globalThis.__LOCAL_FILES__ = true;
  t.after(() => { delete globalThis.__LOCAL_FILES__; });
  assert.equal(access(link).url, path);
  for (const other of ["https://files.example.com" + path, "https://localhost:9443/other"]) {
    assert.equal(access({ ...link, url: other }).url, other);
  }
  assert.throws(() => access({ ...link, url: "http://localhost:9443" + path }));
});

test("same-host signed files use the page transport and preserve signature bytes", t => {
  globalThis.location = { origin: "http://101.34.52.229:8088" };
  t.after(() => { delete globalThis.location; });
  const path = "/chat-files/chat/uploads/abc?X-Amz-Signature=a%2Fb";
  assert.equal(access({ url: "http://101.34.52.229:8088" + path, expiresAt: "2026-12-13T00:00:00Z" }).url, path);
  assert.equal(access({ url: "https://files.example.com" + path, expiresAt: "2026-12-13T00:00:00Z" }).url, "https://files.example.com" + path);
  assert.throws(() => access({ url: "http://other.invalid" + path, expiresAt: "2026-12-13T00:00:00Z" }));
});

test("the photo picker explicitly advertises only supported image MIME types", () => {
  const accept = acceptedFiles(model).split(",");
  assert.deepEqual(accept.slice(0, 2), ["image/jpeg", "image/png"]);
  assert.equal(accept.filter(value => value === "image/jpeg").length, 1);
  assert.ok(accept.includes(".jpg") && accept.includes(".jpeg"));
  assert.ok(!accept.includes("image/*") && !accept.includes("image/heic"));
  assert.ok(!acceptedFiles({ ...model, supportsMultimodal: false }).includes("image/"));
});
