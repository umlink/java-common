import assert from "node:assert/strict";

export async function checkStreamDisplay(page) {
  const run = { runId: "display-run", assistantMessageId: "display-reply", userMessageId: "display-question" };
  const statePath = "/api/chat/h5/runs/" + run.runId;
  let finished = false;
  await page.route("**/sessions/*/runs", route => route.fulfill({ status: 202,
    json: { code: "OK", data: { ...run, status: "PENDING" } } }), { times: 1 });
  await page.route("**" + statePath, route => route.fulfill({ json: { code: "OK", data: {
    ...run, status: finished ? "COMPLETED" : "RUNNING", text: finished ? "最终正文" : "",
    snapshotSeq: finished ? 4 : 0, deliveryMode: "STREAM", errorCode: null,
  } } }));
  // Deliver each real SSE frame on demand so scrolling and incoming text can be interleaved.
  await page.evaluate(path => {
    const original = window.fetch;
    window.fetch = (input, init) => {
      if (input !== path) return original(input, init);
      window.fetch = original;
      return Promise.resolve(new Response(new ReadableStream({ start(controller) {
        const encoder = new TextEncoder();
        window.displayFrame = frame => controller.enqueue(encoder.encode(frame));
      } }), { headers: { "Content-Type": "text/event-stream" } }));
    };
  }, statePath + "/events");
  const sendFrame = frame => page.evaluate(value => window.displayFrame(value), frame);
  let seq = 0;
  async function append(chunk) {
    seq++;
    await sendFrame("id: " + seq + "\nevent: delta\ndata: " + JSON.stringify({ runId: run.runId, seq, text: chunk }) + "\n\n");
  }

  const viewport = page.getByRole("region", { name: "消息记录" });
  const reply = page.locator('[data-message-id="display-reply"]');
  const markdown = reply.locator('[data-slot="assistant-markdown"]');
  const footerActions = reply.locator('[data-slot="message-footer"]');
  let headReads = 0;
  const countHeadRead = request => {
    if (request.method() === "GET" && new URL(request.url()).pathname === "/api/chat/h5/sessions") headReads++;
  };
  page.on("request", countHeadRead);
  const atBottom = () => page.waitForFunction(() => {
    const node = document.querySelector('[aria-label="消息记录"]');
    return node.scrollHeight - node.clientHeight - node.scrollTop <= 1;
  });
  await page.getByRole("textbox", { name: "消息" }).fill("**用户原文**");
  await page.getByRole("button", { name: "发送", exact: true }).click();
  await page.waitForFunction(() => typeof window.displayFrame === "function");
  const readsDuringRun = headReads;
  await append("## 输出标题\n\n**重点**\n\n" + "- 第一段\n".repeat(65));
  await reply.getByRole("heading", { name: "输出标题" }).waitFor();
  assert.equal(await reply.locator("strong").textContent(), "重点");
  assert.equal(await page.locator('[data-message-id="display-question"]').innerText(), "**用户原文**");
  await atBottom();
  const footer = page.locator('[data-slot="chat-footer"]');
  const footerBox = await footer.boundingBox();
  const viewportBox = await viewport.boundingBox();
  const replyBox = await reply.boundingBox();
  assert.ok(viewportBox.y + viewportBox.height >= footerBox.y + footerBox.height,
    "Messages should scroll beneath the transparent footer");
  assert.ok(replyBox.y + replyBox.height <= footerBox.y, "The latest reply must be clear of the composer");

  await viewport.hover();
  await page.mouse.wheel(0, -450);
  await page.waitForFunction(() => {
    const node = document.querySelector('[aria-label="消息记录"]');
    return node.scrollHeight - node.clientHeight - node.scrollTop > 200;
  });
  const before = await viewport.evaluate(node => node.scrollTop);
  assert.equal(await markdown.getAttribute("data-streaming"), "true");
  assert.equal(await footerActions.count(), 0);
  await markdown.evaluate(node => {
    window.outputSizes = [];
    new MutationObserver(() => window.outputSizes.push(node.textContent.length))
      .observe(node, { subtree: true, childList: true, characterData: true });
  });
  await append("- 阅读中新增\n".repeat(24) + "\n第一批结束");
  await reply.getByText("第一批结束", { exact: true }).waitFor();
  assert.ok(await page.evaluate(() => new Set(window.outputSizes).size > 1), "New text appeared in a single step");
  assert.ok(Math.abs(await viewport.evaluate(node => node.scrollTop) - before) <= 1, "Manual reading position moved");

  await page.mouse.wheel(0, 12000);
  await atBottom();
  // A last wheel tick at the bottom has no scroll event when the offset is already clamped.
  await page.mouse.wheel(0, 300);
  await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
  await append("\n\n" + "- 继续输出\n".repeat(24) + "\n第二批结束");
  await reply.getByText("第二批结束", { exact: true }).waitFor();
  await atBottom();
  await page.emulateMedia({ reducedMotion: "reduce" });
  await viewport.evaluate(node => new Promise(resolve => {
    node.addEventListener("scrollend", resolve, { once: true });
    node.scrollTop -= 600;
  }));
  const latest = page.getByRole("button", { name: "回到最新" });
  await latest.waitFor();
  await page.waitForFunction(() => document.querySelector('[data-slot="message-scroller-button"]').dataset.active === "true");
  const latestBox = await latest.boundingBox();
  assert.ok(latestBox.y + latestBox.height <= footerBox.y, "Jump to latest must stay above the composer");
  const paused = await viewport.evaluate(node => node.scrollTop);
  await page.evaluate(() => { window.outputSizes = []; });
  await append("\n\n第三批结束");
  await reply.getByText("第三批结束", { exact: true }).waitFor();
  assert.equal(await page.evaluate(() => new Set(window.outputSizes).size), 1, "Reduced motion should show the batch at once");
  // Allow a few pixels of native scroll adjustment while requiring essentially the same reading position.
  assert.ok(Math.abs(await viewport.evaluate(node => node.scrollTop) - paused) <= 8,
    "A second manual scroll must suspend following again");
  await latest.click();
  await atBottom();
  assert.equal(headReads, readsDuringRun, "Streaming deltas must not refresh the sidebar");
  page.off("request", countHeadRead);

  finished = true;
  await sendFrame('event: terminal\ndata: {"runId":"display-run"}\n\n');
  await reply.getByText("最终正文", { exact: true }).waitFor();
  assert.equal(await markdown.innerText(), "最终正文");
  assert.equal(await markdown.getAttribute("data-streaming"), null);
  await footerActions.getByRole("button", { name: "复制 Markdown 原文" }).waitFor();
  assert.equal(await footerActions.locator("time").count(), 0, "No client-invented completion time");
  await page.emulateMedia({ reducedMotion: null });
}

export async function checkHistoryWindow(page) {
  const measure = process.env.CHAT_TEST_SCROLL === "1";
  const messages = Array.from({ length: 80 }, (_, index) => ({
    id: "history-" + index, messageSeq: index + 1, role: "assistant", body: `**历史消息 ${index}**\n\n短文段。`,
    createdAt: "2026-12-12T00:00:00", runId: null, status: null, snapshotSeq: null,
    ...(measure && index % 5 === 0 ? {
      attachments: [{ id: "file-" + index, fileName: "示例.txt", mimeType: "text/plain", byteSize: 512 }],
    } : {}),
  }));
  await page.route("**/sessions/*/messages?*", route => {
    const before = Number(new URL(route.request().url()).searchParams.get("beforeMessageSeq") ?? 81);
    const end = before - 1;
    const start = Math.max(0, end - 20);
    return route.fulfill({ json: { code: "OK", data: {
      messages: messages.slice(start, end), activeRun: null, nextBeforeMessageSeq: start === 0 ? null : start + 1,
    } } });
  });
  if (measure) {
    for (const row of messages) row.body += "\n\n" + "- **结构化内容** 与 `行内代码` 测量滚动。\n".repeat(5);
  }
  for (const width of measure ? [390, 1024] : [390]) {
    await page.setViewportSize({ width, height: 844 });
    await page.reload();
    await page.getByText("历史消息 79", { exact: true }).waitFor();
    await pageHistory(page, measure);
  }
}

async function pageHistory(page, measure) {
  const loadEarlier = page.getByRole("button", { name: "加载更早消息" });
  for (const count of [40, 60, 80]) {
    await loadEarlier.scrollIntoViewIfNeeded();
    const anchor = page.locator('[data-message-id="history-' + (100 - count) + '"]');
    const previous = await anchor.boundingBox();
    await loadEarlier.click();
    await page.waitForFunction(count => document.querySelectorAll('[data-message-id^="history-"]').length === count, count);
    if (measure) {
      await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
      const drift = (await anchor.boundingBox()).y - previous.y;
      console.log("Prepend", page.viewportSize().width, count, "drift_px", drift);
      assert.ok(Math.abs(drift) <= 1, "The visible message moved during pagination");
    }
  }
  await page.getByRole("button", { name: "回到最新" }).click();
  await page.waitForFunction(() => {
    const first = document.querySelector('[data-message-id="history-0"]');
    return first.offsetHeight > 0 && !first.querySelector("strong");
  });
  const viewport = page.getByRole("region", { name: "消息记录" });
  await viewport.evaluate(node => { node.scrollTop = 0; });
  await page.getByText("历史消息 0", { exact: true }).waitFor();
  if (measure) await measureScroll(viewport);
}

async function measureScroll(viewport) {
  const sample = await viewport.evaluate(async node => {
    const tasks = [];
    const observer = new PerformanceObserver(list => tasks.push(...list.getEntries()));
    observer.observe({ type: "longtask" });
    const intervals = [];
    const frame = () => new Promise(resolve => requestAnimationFrame(resolve));
    let last = await frame();
    let peak = 0;
    for (let i = 1; i <= 180; i++) {
      node.scrollTop = i / 180 * (node.scrollHeight - node.clientHeight);
      const now = await frame();
      intervals.push(now - last);
      last = now;
      if (i % 10 === 0) peak = Math.max(peak, Array.from(node.querySelectorAll("[data-message-id]")).filter(row => row.querySelector("strong")).length);
    }
    tasks.push(...observer.takeRecords());
    observer.disconnect();
    intervals.sort((a, b) => a - b);
    return { width: innerWidth, frames: intervals.length, over25ms: intervals.filter(n => n > 25).length,
      p95ms: intervals[170].toFixed(1), maxMs: intervals.at(-1).toFixed(1), longTasks: tasks.length,
      peak, bottomGap: node.scrollHeight - node.scrollTop - node.clientHeight };
  });
  console.log("Scroll", JSON.stringify(sample));
  assert.ok(sample.peak > 0 && sample.peak < 80);
  assert.ok(Math.abs(sample.bottomGap) <= 1);
}

export async function checkChatInputs(page) {
  const ok = (route, data, status = 200) => route.fulfill({ status, json: { code: "OK", data } });
  const row = i => ({
    id: "msg-" + i, body: "消息第" + i + "条", messageSeq: i, createdAt: "2026-12-12T00:00:00",
    role: i % 2 ? "user" : "assistant", runId: i % 2 ? null : "run-" + i, status: i % 2 ? null : "COMPLETED",
    snapshotSeq: i % 2 ? null : 1, modelId: "vision", provider: "provider-a",
  });
  let rows = [row(1), row(2)];
  let usageReads = 0;
  await page.route("**/runs/run-2", route => {
    usageReads++;
    return ok(route, { runId: "run-2", assistantMessageId: "msg-2", status: rows[1].status,
      text: rows[1].body, deliveryMode: "STREAM", snapshotSeq: 1, errorCode: null,
      usage: rows[1].status === "COMPLETED" ? { totalTokens: 24 } : null });
  });
  await page.route("**/h5/models?includeImage=true", route => ok(route, [{
    modelId: "vision", displayName: "长模型名称-Vision-Example-2026", modelVersion: "v2",
    provider: "provider-a", supportsMultimodal: true, textFiles: true, reasoningEfforts: ["low"],
    fileTypes: { images: ["jpg", "png"], text: ["txt", "md"], documents: ["pdf"] },
    inputBudget: { available: 14312, imageCost: 4096, textFileOverhead: 64, defaultPromptBytes: 36 },
  }, {
    modelId: "default", displayName: "默认模型", modelVersion: "v1", provider: "provider-b", reasoningEfforts: [],
  }]));
  await page.route("**/sessions/*/messages?*", route => {
    const before = new URL(route.request().url()).searchParams.get("beforeMessageSeq");
    const older = before ? rows.filter(row => row.messageSeq < Number(before)) : rows;
    const messages = older.slice(-20);
    return ok(route, { messages, activeRun: null, nextBeforeMessageSeq: older.length > 20 ? messages[0].messageSeq : null });
  });
  await page.reload();
  await page.getByText("消息第2条", { exact: true }).waitFor();
  await page.getByRole("button", { name: "添加附件" }).waitFor();
  const header = page.locator("main > header");
  await header.getByText("上次消耗 24 Token", { exact: true }).waitFor();
  let contextReads = 0;
  const intents = [];
  let jobReads = 0;
  await page.route("**/sessions/*/compact", route => {
    intents.push(route.request().postDataJSON());
    if (intents.length === 1) return route.fulfill({ json: { code: "BROKEN" } });
    if (intents.length === 2) return route.fulfill({ status: 429, json: { code: "SYSTEM_BUSY" } });
    return ok(route, { jobId: "summary-1" }, 202);
  });
  await page.route("**/sessions/*/context?*", route => {
    if (new URL(route.request().url()).searchParams.has("jobId")) {
      assert.ok(route.request().url().endsWith("jobId=summary-1"));
      jobReads++;
      return ok(route, { jobId: "summary-1", status: jobReads === 1 ? "RUNNING" : "COMPLETED",
        savedUnits: jobReads === 1 ? null : 256, reason: null });
    }
    contextReads++;
    return ok(route, { compaction: { automatic: false, canCompact: !jobReads, summarized: jobReads > 1, active: null },
      available: 12000, estimated: 6000, includedTurns: 1, coverage: "CAPACITY",
      lastUsage: { promptTokens: 13, completionTokens: null, totalTokens: 24 } });
  });
  const toolbar = page.locator('[data-slot="chat-composer"] [data-align="block-end"] button');
  for (const width of [320, 390, 430, 1024]) {
    await page.setViewportSize({ width, height: 844 });
    const boxes = await toolbar.evaluateAll(buttons => buttons.map(b => b.getBoundingClientRect().toJSON()));
    assert.equal(boxes.length, 5);
    assert.ok(boxes.every((box, i) => !i || boxes[i - 1].right <= box.left), "Overlapping controls at " + width);
    assert.ok(boxes[4].width >= 44 && boxes[4].right <= width);
  }
  await page.setViewportSize({ width: 390, height: 844 });

  const draft = page.getByRole("textbox", { name: "消息", exact: true });
  await draft.fill("只在本地编辑");
  assert.equal(usageReads, 1);
  assert.equal(contextReads, 0);
  await page.getByRole("button", { name: "上下文用量" }).click();
  await page.getByText("预计占用 50%").waitFor();
  await page.getByText(/输入 13.*输出 —.*总计 24/).waitFor();
  await page.keyboard.press("Escape");
  assert.equal(await draft.inputValue(), "只在本地编辑");
  assert.equal(contextReads, 1);

  const contextButton = page.getByRole("button", { name: "上下文用量" });
  await contextButton.click();
  const compact = page.getByRole("button", { name: "压缩上下文", exact: true });
  let warning;
  page.once("dialog", dialog => { warning = dialog.message(); return dialog.dismiss(); });
  await compact.click();
  assert.equal(warning, "将向 provider-a 发送较早的文字问答和已有摘要。原消息保留。确认继续？");
  assert.equal(intents.length, 0);
  page.once("dialog", dialog => dialog.accept());
  await compact.click();
  await page.getByText("压缩请求未确认").waitFor();
  await page.reload();
  await page.getByText("消息第2条", { exact: true }).waitFor();
  await draft.fill("核对任务时保留草稿");
  await contextButton.click();
  page.once("dialog", dialog => { warning = dialog.message(); return dialog.accept(); });
  await page.getByRole("button", { name: "核对压缩请求" }).click();
  assert.equal(warning, "将用原键核对。若此前未受理，会向 provider-a 发送较早的问答和摘要。确认继续？");
  await page.getByText("系统繁忙，请稍后重试").waitFor();
  page.once("dialog", dialog => dialog.accept());
  await page.getByRole("button", { name: "核对压缩请求" }).click();
  await page.getByText("已纳入早期摘要").waitFor();
  assert.equal(intents.length, 3);
  assert.deepEqual(intents[0], intents[2]);
  assert.deepEqual(intents[0], intents[1]);
  assert.equal(intents[1].modelId, "vision");
  assert.equal(intents[1].modelVersion, "v2");
  assert.equal(await draft.inputValue(), "核对任务时保留草稿");
  assert.equal(jobReads, 2);
  assert.equal(contextReads, 4);
  await page.keyboard.press("Escape");
  console.log("Browser: context on demand, recipient confirmation, replay after reload, bounded polling and draft preservation.");

  const pdf = { id: "doc", fileName: "报告.PDF", mimeType: "application/pdf", byteSize: 512 };
  rows = [{ ...row(1), attachments: [pdf] },
    { ...row(2), body: "", status: "INTERRUPTED", errorCode: "UNSUPPORTED_FILE" }];
  await page.reload();
  await page.getByText("文档解析失败，请检查文件格式或加密状态", { exact: true }).waitFor();
  assert.equal(await header.getByText(/Token/).count(), 0);
  let repeated = 0;
  await page.route("**/runs/run-2/regenerate", route => {
    repeated++;
    return route.fulfill({ json: { code: "INVALID_ENVELOPE" } });
  });
  page.once("dialog", dialog => { warning = dialog.message(); return dialog.dismiss(); });
  const regenerate = page.getByRole("button", { name: "重新生成", exact: true });
  await regenerate.click();
  assert.equal(warning, "将重新上传并解析原文档。确认继续？");
  assert.equal(repeated, 0);
  page.once("dialog", dialog => dialog.accept());
  await regenerate.click();
  await page.getByRole("button", { name: "重试发送", exact: true }).click();
  await page.getByText("操作结果未确认，请使用原请求重试", { exact: true }).waitFor();
  assert.equal(repeated, 2);
  await page.unroute("**/runs/run-2/regenerate");

  // Pre-catalog runs can have a known original recipient but no model ID. Both actions use today's default.
  rows = [row(1), { ...row(2), modelId: null, status: "INTERRUPTED", errorCode: "OUTPUT_LIMIT" }];
  await page.reload();
  const legacyRequests = [];
  await page.route("**/runs/run-2/*", route => {
    const request = route.request().postDataJSON();
    legacyRequests.push(request);
    return route.fulfill({ status: 400, json: { code: request.allowProviderChange ? "MODEL_CHANGED" : "CONFIRM_PROVIDER" } });
  });
  for (const name of ["重新生成", "继续生成"]) {
    const confirmation = page.waitForEvent("dialog");
    const clicking = page.getByRole("button", { name, exact: true }).click();
    const dialog = await confirmation;
    await dialog.dismiss();
    await clicking;
    assert.match(dialog.message(), /本次将向 provider-b 发送/);
  }
  assert.equal(legacyRequests.length, 2);
  assert.ok(legacyRequests.every(request => !request.allowProviderChange));
  page.once("dialog", dialog => dialog.accept());
  await regenerate.click();
  await page.getByText("模型或档位已变更，请刷新后重选").waitFor();
  assert.equal(legacyRequests.length, 4);
  assert.notEqual(legacyRequests[2].clientRequestId, legacyRequests[3].clientRequestId);
  assert.deepEqual(legacyRequests[3], { clientRequestId: legacyRequests[3].clientRequestId,
    allowProviderChange: true, modelId: "default", modelVersion: "v1" });
  page.once("dialog", dialog => dialog.accept());
  const pinned = page.waitForResponse(response => response.url().endsWith("/runs/run-2/continue")
    && response.request().postDataJSON().allowProviderChange === true);
  await page.getByRole("button", { name: "继续生成", exact: true }).click();
  const continuation = (await pinned).request().postDataJSON();
  assert.equal(legacyRequests.length, 6);
  assert.notEqual(legacyRequests[4].clientRequestId, continuation.clientRequestId);
  assert.deepEqual(continuation, { clientRequestId: continuation.clientRequestId,
    allowProviderChange: true, modelVersion: "v1" });
  await page.unroute("**/runs/run-2/*");
  console.log("Browser: legacy retry and continuation name the default recipient and pin its version.");

  // Both history reads fail after submitting a document on top of an earlier plain-text turn.
  rows = [row(1), row(2)];
  await page.reload();
  await page.getByText("消息第2条", { exact: true }).waitFor();
  const pending = { runId: "pdf-run", userMessageId: "doc-question", assistantMessageId: "doc-reply" };
  await page.route("**/h5/attachments", route => ok(route, pdf, 201), { times: 1 });
  await page.route("**/sessions/*/runs", route => {
    assert.deepEqual(route.request().postDataJSON().attachmentIds, [pdf.id]);
    return ok(route, { ...pending, status: "PENDING" }, 202);
  }, { times: 1 });
  await page.route("**/runs/pdf-run", route => ok(route, { ...pending, status: "INTERRUPTED", text: "截断的文档回答",
    errorCode: "OUTPUT_LIMIT", deliveryMode: "STREAM", snapshotSeq: 1 }));
  await page.route("**/sessions/*/messages?*", route => route.fulfill({ status: 503 }), { times: 2 });
  await page.route("**/runs/pdf-run/*", route => { repeated++; return route.abort(); });
  await page.locator('input[type=file]').setInputFiles({
    name: pdf.fileName, mimeType: pdf.mimeType, buffer: Buffer.from("%PDF-1.4"),
  });
  await page.getByRole("button", { name: "移除附件", exact: true }).waitFor();
  await page.getByRole("button", { name: "发送", exact: true }).click();
  await page.getByText("暂时无法加载对话", { exact: true }).waitFor();
  for (const name of ["重新生成", "继续生成"]) {
    warning = null;
    page.once("dialog", dialog => { warning = dialog.message(); return dialog.dismiss(); });
    await page.getByRole("button", { name, exact: true }).click();
    assert.equal(warning, "将重新上传并解析原文档。确认继续？");
    assert.equal(repeated, 2);
  }
  // Neither the saved history nor the current snapshot identifies this run's recipient.
  await page.route("**/runs/pdf-run/regenerate", route => {
    repeated++;
    return route.fulfill({ status: 400, json: { code: "CONFIRM_PROVIDER" } });
  });
  page.once("dialog", dialog => dialog.accept());
  await regenerate.click();
  await page.getByText("模型或档位已变更，请刷新后重选").waitFor();
  assert.equal(repeated, 3);
  console.log("Browser: failed history refresh preserves document confirmation for both retry actions.");

  // Keep the unsynced question, its file and the answer prefix while the continuation GET is delayed.
  const extension = { ...pending, runId: "doc-extension", assistantMessageId: "extended-reply" };
  await page.route("**/sessions/*/messages?*", route => route.fulfill({ status: 503 }), { times: 2 });
  await page.route("**/runs/pdf-run/continue", route => ok(route, { ...extension, status: "PENDING" }, 202));
  let release;
  const delayed = new Promise(resolve => { release = resolve; });
  await page.route("**/runs/doc-extension", async route => {
    await delayed;
    return ok(route, { ...extension, status: "COMPLETED", text: "截断的文档回答和后文",
      errorCode: null, deliveryMode: "STREAM", snapshotSeq: 1 });
  });
  page.once("dialog", dialog => dialog.accept());
  await page.getByRole("button", { name: "继续生成", exact: true }).click();
  const question = page.locator('[data-message-id="doc-question"]');
  const answer = page.locator('[data-message-id="extended-reply"]');
  await answer.getByText("截断的文档回答", { exact: true }).waitFor();
  assert.ok((await question.innerText()).includes(pdf.fileName));
  release();
  await answer.getByText("截断的文档回答和后文", { exact: true }).waitFor();
  assert.ok((await question.innerText()).includes(pdf.fileName));
  assert.equal(await page.locator('[data-message-id="doc-reply"]').count(), 0);
  console.log("Browser: continuation keeps the local question, attachment and prefix without a history refresh.");

  // A failed thumbnail must not replace the filename with broken alt text or disable the original.
  const file = { id: "photo", fileName: "很长的截图文件名称.png", mimeType: "image/png", byteSize: 512 };
  rows = [{ ...row(1), attachments: [file] },
    { ...row(2), body: "回答前缀", status: "INTERRUPTED", errorCode: "OUTPUT_LIMIT" }];
  let previews = 0;
  await page.route("**/attachments/photo/access?purpose=preview", route =>
    ok(route, { url: "https://files.example.test/preview-" + ++previews, expiresAt: "2099-01-01T00:00:00Z" }));
  await page.route("https://files.example.test/preview-1", route => route.abort());
  await page.route("https://files.example.test/preview-2", route => route.fulfill({ contentType: "image/png",
    body: Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=", "base64") }));
  await page.reload();
  const reload = page.getByRole("button", { name: "重新加载预览" });
  await reload.waitFor();
  assert.equal(await page.locator('[data-message-id="msg-1"] img').count(), 0);
  assert.equal(await page.getByText("附件不可用").count(), 0);
  assert.ok(await page.getByRole("button", { name: "下载原件" }).isEnabled());
  await reload.click();
  await page.waitForFunction(() => document.querySelector('[data-message-id="msg-1"] img')?.naturalWidth === 1);
  assert.equal(previews, 2);

  const resume = page.getByRole("button", { name: "继续生成", exact: true });
  await resume.waitFor();
  assert.equal((await resume.boundingBox()).height, 32);
  const continuations = [];
  const continued = { runId: "continued", assistantMessageId: "new-answer", userMessageId: "msg-1" };
  await page.route("**/runs/run-2/continue", route => {
    continuations.push(route.request().postDataJSON());
    if (continuations.length === 1) return route.abort();
    rows = [row(1), { ...row(2), id: "new-answer", messageSeq: 3, runId: "continued", body: "回答前缀和后文" }];
    return ok(route, { ...continued, status: "COMPLETED" });
  });
  let continuedReads = 0;
  await page.route("**/runs/continued", async route => {
    continuedReads++;
    // Let history win the race with the usage lookup on a terminal replay.
    await page.getByText("回答前缀和后文", { exact: true }).waitFor();
    return ok(route, { ...continued, text: "回答前缀和后文", usage: { totalTokens: 2784 },
      status: "COMPLETED", deliveryMode: "STREAM", snapshotSeq: 1, errorCode: null });
  });
  await resume.click();
  await page.getByRole("button", { name: "重试发送", exact: true }).click();
  await page.getByText("回答前缀和后文", { exact: true }).waitFor();
  await header.getByText("上次消耗 2,784 Token", { exact: true }).waitFor();
  assert.equal(continuedReads, 1);
  assert.equal(continuations.length, 2);
  assert.ok(continuations[0].clientRequestId);
  assert.deepEqual(continuations[0], continuations[1]);
  assert.equal(await page.getByText("回答前缀", { exact: true }).count(), 0);
  assert.equal(await resume.count(), 0);
  // The next first page starts with the merged answer. The original question belongs to the older page.
  rows = [row(1), { ...row(2), status: "INTERRUPTED", errorCode: "OUTPUT_LIMIT" }];
  await page.reload();
  await resume.waitFor();
  rows = [row(1), { ...row(2), id: "merged", runId: "continued", messageSeq: 3, body: "另一端续写" },
    { ...row(3), messageSeq: 4 }, { ...row(4), messageSeq: 5, status: "INTERRUPTED" },
    ...Array.from({ length: 17 }, (_, i) => row(i + 6))];
  await page.evaluate(() => window.dispatchEvent(new Event("pageshow")));
  await page.locator('[data-message-id="merged"]').waitFor({ state: "attached" });
  assert.equal(await page.locator('[data-message-id="msg-2"]').count(), 0);
  await page.getByRole("button", { name: "加载更早消息" }).click();
  await page.locator('[data-message-id="msg-1"]').waitFor({ state: "attached" });
  assert.equal(await page.locator('[data-message-id="msg-2"]').count(), 0);
  assert.equal(await page.locator('[data-message-id="merged"]').count(), 1);
  rows = [row(1), row(2)];
  await page.reload();
  await page.getByText("消息第2条", { exact: true }).waitFor();
  console.log("Browser: failed thumbnail reload, manual continuation with same-key retry and one reply.");

  let uploads = 0;
  await page.route("**/h5/attachments", route => {
    uploads++;
    if (uploads === 1) return ok(route, { id: "large", fileName: "large.txt", mimeType: "text/plain", byteSize: 16384 }, 201);
    if (uploads === 2) return ok(route, { id: "first", fileName: "A.txt", mimeType: "text/plain", byteSize: 1 }, 201);
    return route.fulfill({ status: 503, json: { code: "DEPENDENCY_UNAVAILABLE" } });
  });
  const send = page.getByRole("button", { name: "发送", exact: true });
  const input = page.getByRole("textbox", { name: "消息", exact: true });
  await input.fill("保留我的问题");
  await page.locator('input[type=file]').setInputFiles({
    name: "large.txt", mimeType: "text/plain", buffer: Buffer.alloc(16384, "x"),
  });
  const remove = page.getByRole("button", { name: "移除附件", exact: true });
  await remove.waitFor();
  await page.route("**/sessions/*/runs", route => {
    assert.deepEqual(route.request().postDataJSON().attachmentIds, ["large"]);
    return route.fulfill({ status: 400, json: { code: "CONTEXT_LIMIT" } });
  }, { times: 1 });
  await send.click();
  await page.getByText(/超出模型输入上限/).waitFor();
  assert.equal(uploads, 1);
  assert.equal(await input.inputValue(), "保留我的问题");
  await remove.click();
  await input.fill("");
  await page.locator('input[type=file]').setInputFiles(["A", "B", "C"].map(text => ({
    name: text + ".txt", mimeType: "text/plain", buffer: Buffer.from(text),
  })));
  await page.getByText(/上传未完成.*B.txt.*C.txt/).waitFor();
  assert.ok(await send.isDisabled());
  await page.getByRole("button", { name: "移除未上传项" }).click();
  const run = { runId: "run-4", assistantMessageId: "msg-4", userMessageId: "msg-3" };
  await page.route("**/sessions/*/runs", route => {
    assert.deepEqual(route.request().postDataJSON().attachmentIds, ["first"]);
    rows.push(row(3), row(4));
    return ok(route, { ...run, status: "PENDING" }, 202);
  });
  await page.route("**/runs/run-4", route => ok(route, { ...run, status: "COMPLETED", text: row(4).body,
    deliveryMode: "STREAM", snapshotSeq: 1, errorCode: null }));
  await send.click();
  await page.getByText("消息第4条", { exact: true }).waitFor();
  await page.getByRole("button", { name: "停止", exact: true }).waitFor({ state: "hidden" });
  rows = Array.from({ length: 28 }, (_, i) => row(i + 1));
  await page.evaluate(() => window.dispatchEvent(new Event("pageshow")));
  await page.getByText("消息第28条", { exact: true }).waitFor();
  const ids = () => page.locator('[data-message-id]').evaluateAll(nodes => nodes.map(n => n.dataset.messageId));
  assert.deepEqual(await ids(), rows.slice(-20).map(m => m.id));
  await page.getByRole("button", { name: "加载更早消息" }).click();
  await page.locator('[data-message-id="msg-1"]').waitFor({ state: "attached" });
  assert.deepEqual(await ids(), rows.map(m => m.id));

  rows = [row(1), { ...row(2), status: "INTERRUPTED", body: "", reasoningEffort: "high" }];
  await page.reload();
  await page.getByText("生成中断", { exact: true }).waitFor();
  const attempts = [];
  await page.route("**/runs/run-2/regenerate", route => {
    attempts.push(route.request().postDataJSON());
    return route.fulfill({ status: 400, json: { code: attempts.length === 1 ? "CONFIRM_PROVIDER" : "MODEL_CHANGED" } });
  });
  page.once("dialog", dialog => dialog.accept());
  const retry = page.getByRole("button", { name: "重新生成", exact: true });
  await retry.click();
  await page.getByText("模型或档位已变更，请刷新后重选").waitFor();
  assert.deepEqual(Object.keys(attempts[0]), ["clientRequestId"]);
  assert.deepEqual(attempts[1], { clientRequestId: attempts[1].clientRequestId, allowProviderChange: true });
  await page.getByRole("combobox", { name: "思考等级" }).click();
  await page.getByRole("option", { name: "模型默认" }).click();
  const override = page.waitForRequest("**/runs/run-2/regenerate");
  await retry.click();
  const body = (await override).postDataJSON();
  assert.deepEqual(body, { clientRequestId: body.clientRequestId, modelId: "vision", modelVersion: "v2" });

  // The first page contains only image turns. Fetching an older text turn cannot override the draft.
  rows = Array.from({ length: 22 }, (_, i) => {
    const message = row(i + 1);
    if (message.role === "user") return message;
    return i === 1 ? { ...message, modelId: "default" }
      : { ...message, outputType: "image", modelId: "studio", body: "", snapshotSeq: 0 };
  });
  await page.reload();
  await page.getByText("消息第21条", { exact: true }).waitFor();
  const picker = page.getByRole("combobox", { name: "模型", exact: true });
  await picker.click();
  await page.getByRole("option", { name: /长模型名称/ }).click();
  await page.getByRole("combobox", { name: "思考等级" }).click();
  await page.getByRole("option", { name: "低", exact: true }).click();
  await input.fill("保留本轮选择");
  await page.getByRole("button", { name: "加载更早消息" }).click();
  await page.locator('[data-message-id="msg-2"]').waitFor({ state: "attached" });
  assert.match(await picker.innerText(), /长模型名称/);
  assert.equal(await input.inputValue(), "保留本轮选择");
  await page.route("**/sessions/*/runs", route => route.fulfill({ status: 400, json: { code: "MODEL_CHANGED" } }));
  const submitted = page.waitForRequest("**/sessions/*/runs");
  await send.click();
  const sent = (await submitted).postDataJSON();
  assert.equal(sent.modelId, "vision");
  assert.equal(sent.modelVersion, "v2");
  assert.equal(sent.reasoningEffort, "low");
  assert.equal(sent.text, "保留本轮选择");
  console.log("Browser: context rejection preserves draft and file, explicit model/effort survive paging.");

  rows = [row(1), { ...row(2), outputType: "image", modelId: "studio", status: "INTERRUPTED", body: "" }];
  await page.route("**/h5/models?includeImage=true", route => ok(route, [
    { modelId: "default", displayName: "默认模型", modelVersion: "v1", provider: "provider-b", reasoningEfforts: [] },
    { modelId: "studio", displayName: "图片模型", modelVersion: "v3", provider: "provider-b",
      outputType: "image", reasoningEfforts: [] },
  ]));
  const imageAttempts = [];
  const imageRun = { runId: "image-retry", assistantMessageId: "retry-image", userMessageId: "msg-1" };
  await page.route("**/runs/run-2/regenerate", route => {
    imageAttempts.push(route.request().postDataJSON());
    if (imageAttempts.length === 1) return route.abort();
    return ok(route, { ...imageRun, status: "PENDING" });
  });
  await page.route("**/runs/image-retry", route => ok(route, { ...imageRun, outputType: "image",
    status: "INTERRUPTED", text: "", deliveryMode: "STREAM", snapshotSeq: 0, errorCode: "MODEL_TIMEOUT" }));
  await page.reload();
  await page.getByRole("button", { name: "更多操作" }).click();
  await page.getByRole("menuitem", { name: "生成图片" }).click();
  page.once("dialog", dialog => dialog.accept());
  await retry.click();
  await page.getByRole("button", { name: "重试发送", exact: true }).click();
  await page.getByText("模型响应超时", { exact: true }).waitFor();
  assert.equal(imageAttempts.length, 2);
  assert.equal(imageAttempts[0].outputType, "image");
  assert.ok(imageAttempts[0].clientRequestId);
  assert.deepEqual(imageAttempts[1], imageAttempts[0]);
  assert.ok(await picker.isVisible());
  assert.equal(await page.getByRole("button", { name: "退出生图" }).count(), 0);
  await input.fill("接下来是普通文字");
  const nextSend = page.waitForRequest("**/sessions/*/runs");
  await send.click();
  const nextBody = (await nextSend).postDataJSON();
  assert.equal(nextBody.modelId, "default");
  assert.equal(nextBody.outputType, undefined);
  console.log("Browser: an image retry replays the original request and returns to text mode on admission.");
}
