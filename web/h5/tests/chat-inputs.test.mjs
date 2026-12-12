import test from "node:test";
import assert from "node:assert/strict";
import { checkFiles, optionsFor } from "../src/state/chatInputs.ts";
import { history, access } from "../src/api/decode.ts";
import { createChatApi } from "../src/api/chat.ts";

const model = { modelId: "vision", modelVersion: "v1", supportsMultimodal: true, textFiles: true, reasoningEfforts: ["high"] };
const image = { id: "img", fileName: "截图.PNG", mimeType: "image/png", byteSize: 1234 };
const txt = { id: "txt", fileName: "a.md", mimeType: "text/markdown", byteSize: 9 };

test("model capabilities, count and file limits disable incompatible drafts", () => {
  assert.equal(checkFiles(model, [image, txt]), null);
  assert.ok(checkFiles({ ...model, supportsMultimodal: false }, [image]));
  assert.ok(checkFiles(model, [{ ...txt, byteSize: 65537 }]));
  assert.ok(checkFiles(model, Array(5).fill(image)));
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

test("file admission uses the catalog budget before upload and counts the UTF-8 draft before sending", async t => {
  const inputBudget = { available: 14312, imageCost: 4096, textFileOverhead: 64, defaultPromptBytes: 36 };
  t.mock.method(globalThis, "fetch", async () => Response.json({ code: "OK",
    data: [{ ...model, displayName: "视觉", provider: "fixture", inputBudget }] }));
  const [current] = await createChatApi(async () => "fixture").models();
  assert.match(checkFiles(current, [{ ...txt, byteSize: 16384 }]), /精简文件/);
  assert.match(checkFiles(current, Array(4).fill(image)), /减少图片/);
  const files = [image, { ...txt, byteSize: 14312 - 4096 - 64 - 3 }];
  assert.equal(checkFiles(current, files), null);
  assert.equal(checkFiles(current, files, "猫"), null);
  assert.match(checkFiles(current, files, "猫a"), /缩短问题/);
  assert.match(checkFiles(current, files, ""), /减少附件/);
  assert.equal(checkFiles(model, files, "猫a"), null);
});
