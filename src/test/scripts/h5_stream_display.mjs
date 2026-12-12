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
  await reply.evaluate(node => {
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
  assert.equal(await reply.innerText(), "最终正文");
  await page.emulateMedia({ reducedMotion: null });
}

export async function checkHistoryWindow(page) {
  const messages = Array.from({ length: 80 }, (_, index) => ({
    id: "history-" + index, messageSeq: index + 1, role: "assistant", body: `**历史消息 ${index}**\n\n短文段。`,
    createdAt: "2026-12-12T00:00:00", runId: null, status: null, snapshotSeq: null,
  }));
  await page.route("**/sessions/*/messages?*", route => {
    const before = Number(new URL(route.request().url()).searchParams.get("beforeMessageSeq") ?? 81);
    const end = before - 1;
    const start = Math.max(0, end - 20);
    return route.fulfill({ json: { code: "OK", data: {
      messages: messages.slice(start, end), activeRun: null, nextBeforeMessageSeq: start === 0 ? null : start + 1,
    } } });
  });
  await page.reload();
  await page.getByText("历史消息 79", { exact: true }).waitFor();
  const loadEarlier = page.getByRole("button", { name: "加载更早消息" });
  for (const count of [40, 60, 80]) {
    await loadEarlier.click();
    await page.waitForFunction(count => document.querySelectorAll('[data-message-id^="history-"]').length === count, count);
  }
  await page.getByRole("button", { name: "回到最新" }).click();
  await page.waitForFunction(() => {
    const first = document.querySelector('[data-message-id="history-0"]');
    return first.offsetHeight > 0 && !first.querySelector("strong");
  });
  const viewport = page.getByRole("region", { name: "消息记录" });
  await viewport.evaluate(node => { node.scrollTop = 0; });
  await page.getByText("历史消息 0", { exact: true }).waitFor();
}
