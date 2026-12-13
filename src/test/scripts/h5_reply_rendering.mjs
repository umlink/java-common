import assert from "node:assert/strict";

const ok = (route, data) => route.fulfill({ json: { code: "OK", data } });
const date = "2026-12-11T23:13:08.123";
const message = (id, body, extra = {}) => ({
  id, body, role: "assistant", status: "COMPLETED", runId: null, snapshotSeq: 1, messageSeq: 1,
  createdAt: "2026-12-11T23:12:59", finishedAt: date, ...extra,
});
const history = (messages, activeRun = null, nextBeforeMessageSeq = null) => ({
  messages: messages.map((m, index) => ({ ...m, messageSeq: index + 1 })), activeRun, nextBeforeMessageSeq,
});
const row = (page, id) => page.locator('[data-message-id="' + id + '"]');
const copyReply = node => node.getByRole("button", { name: "复制 Markdown 原文" });
const settle = page => page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));

export async function checkReplies(page, origin) {
  const unexpected = [];
  const model = { modelId: "default", displayName: "测试", modelVersion: "v1",
    provider: "fixture", supportsMultimodal: true, reasoningEfforts: [] };
  await page.route("**/api/**", route => {
    const path = new URL(route.request().url()).pathname;
    if (path.endsWith("/session")) return ok(route, { userId: "viewer", accessToken: "fixture" });
    if (path.endsWith("/models")) return ok(route, [model]);
    if (path.endsWith("/sessions")) return ok(route, { sessions: [{ id: "demo", title: "演示", createdAt: date, updatedAt: date }],
      nextBeforeId: null, nextBeforeUpdatedAt: null });
    unexpected.push(path);
    return route.abort();
  });
  await page.route("https://blocked.invalid/**", route => {
    unexpected.push("external image");
    return route.abort();
  });
  await page.addInitScript(() => {
    window.copied = [];
    Object.defineProperty(navigator, "clipboard", { configurable: true, value: {
      writeText(text) {
        window.copied.push(text);
        if (window.deny) return Promise.reject(new Error("denied"));
        if (window.delay) return new Promise(resolve => { window.completeCopy = resolve; });
        return Promise.resolve();
      },
    } });
  });

  const table = "| A | B | C | D | E | F | G | H | I | J | K |\n"
    + "|:---|:---:|---:" + "|---".repeat(8) + "|\n" + "| 单元格 ".repeat(11) + "|";
  const code = "  const 说明 = '🙂';" + "长代码".repeat(100) + "\r\n\r\n";
  const rich = "### 示例\r\n\r\n~~~js\r\n" + code + "~~~\r\n\r\n" + table + "\n\n"
    + "- [x] 完成\n- [ ] 待办\n\n~~旧~~ https://example.org [安全](/chat/) [引用][id]\n\n"
    + "[x](javascript:alert) [y](//blocked.invalid/x) [z](data:text/html,bad) [w](mailto:a@b.cn)\n\n"
    + "![远程](https://blocked.invalid/fake) <img src='https://blocked.invalid/raw'>\n\n[id]: https://example.org/ref\n";
  const codeSamples = [
    ["indent", "~~~\nexample\n    ~~~", "example\n    ~~~"],
    ["marker", "~~~\na\n> ~~~", "a\n> ~~~"],
    ["quoted", "> ~~~\n> a\n> ~~~", "a\n"],
    ["mixed", "开头\r\n\r\n~~~\r\na\r\nb\nc\r\n~~~\n\n结尾", "a\r\nb\nc\r\n"],
  ];
  const rows = [message("raw", rich),
    ...codeSamples.map(([id, body]) => message(id, body)),
    message("short", "| 时段 | 内容 | 时长 |\n| --- | --- | --- |\n| 上午 | 散文 | 30 分钟 |"),
    message("long", "| 编号 | 阅读摘要 |\n| --- | --- |\n| 1 | " + "一段需要换行的中文摘要。".repeat(6) + " |"),
    message("empty", "<!--隐藏-->\n\n![禁用](data:image/gif;base64,AA)"),
    message("blank", "   "), message("old", "旧回复", { status: null }), message("invalid", "无效日期", { finishedAt: "2026-02-30T10:10:10" }),
    message("code", "~~~\n  x\n~~~\n\n~~~py\n  y"), message("user", "**用户原文**", { role: "user" })];
  await page.route("**/sessions/*/messages?*", route => ok(route, history(rows)));
  await page.goto(origin + "/chat/");
  const first = row(page, "raw");
  const whole = copyReply(first);
  await whole.waitFor();
  for (const id of ["empty", "blank", "old", "user"]) {
    assert.equal(await row(page, id).locator("button, time").count(), 0);
  }
  assert.equal(await row(page, "invalid").locator("time").count(), 0);
  assert.equal(await copyReply(row(page, "invalid")).count(), 1);
  assert.equal(await first.locator("time").getAttribute("datetime"), date + "Z");
  assert.equal(await first.locator("del").innerText(), "旧");
  assert.equal(await first.locator('input[type="checkbox"]:disabled').count(), 2);
  assert.equal(await page.locator("img").count(), 0);
  assert.deepEqual(await first.locator("a").evaluateAll(links => links.map(a => a.getAttribute("href"))),
    ["https://example.org", "/chat/", "https://example.org/ref"]);
  const block = first.getByRole("button", { name: "复制代码" });
  const pre = first.locator("pre");
  const wide = first.getByRole("table");
  const headers = [..."ABCDEFGHIJK"];
  assert.deepEqual(await wide.locator("thead th").allTextContents(), headers);
  // Playwright infers "cell" for a scope-less th. Check Chromium's own computed roles.
  const cdp = await page.context().newCDPSession(page);
  const { nodes } = await cdp.send("Accessibility.getFullAXTree");
  await cdp.detach();
  assert.deepEqual(nodes.filter(n => n.role.value === "columnheader").map(n => n.name.value),
    [...headers, "时段", "内容", "时长", "编号", "阅读摘要"]);
  for (const tag of ["th", "td"]) {
    assert.deepEqual(await wide.locator(tag).evaluateAll(cells =>
      cells.slice(0, 3).map(cell => getComputedStyle(cell).textAlign)), ["left", "center", "right"]);
  }
  for (const width of [320, 390, 430, 1024]) {
    await page.setViewportSize({ width, height: 844 });
    await settle(page);
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    assert.ok(await row(page, "short").getByRole("table").evaluate(t => {
      const start = cell => {
        const range = document.createRange();
        range.selectNodeContents(cell);
        return range.getBoundingClientRect().left;
      };
      return t.scrollWidth === t.clientWidth
        && Math.abs(t.rows[0].offsetWidth - t.closest('[data-slot="message-content"]').clientWidth) <= 2
        && [...t.rows[0].cells].every((th, i) => Math.abs(start(th) - start(t.rows[1].cells[i])) <= 1);
    }), "Short table should fill the reply and align header text with the cells");
    assert.ok(await row(page, "long").getByRole("table").evaluate(t => {
      const [id, summary] = t.rows[1].cells;
      return summary.offsetWidth > id.offsetWidth && t.scrollWidth === t.clientWidth
        && summary.offsetHeight > t.rows[0].offsetHeight;
    }), "Long text should use the remaining width and wrap within its cell");
    assert.ok(await wide.evaluate(t => t.scrollWidth > t.clientWidth && getComputedStyle(t).overflowX === "auto"));
    for (const node of [pre, wide]) assert.equal(await node.evaluate(n => (n.scrollLeft = 137, n.scrollLeft)), 137);
    for (const action of [whole, block]) {
      const box = await action.boundingBox();
      assert.ok(box.width >= 44 && box.height >= 44 && box.x + box.width <= width);
    }
  }
  await page.setViewportSize({ width: 390, height: 844 });
  await whole.click();
  await first.getByText("已复制", { exact: true }).waitFor({ state: "attached" });
  assert.equal(await whole.evaluate(n => document.activeElement === n), true);
  await first.getByText("已复制", { exact: true }).waitFor({ state: "detached" });
  await block.click();
  assert.equal(await pre.evaluate(n => n.scrollLeft), 137);
  const blocks = row(page, "code").getByRole("button", { name: "复制代码" });
  await blocks.first().click();
  await blocks.last().click();
  assert.deepEqual(await page.evaluate(() => window.copied), [rich, code, "  x\n", "  y"]);
  for (const [id, , expected] of codeSamples) {
    await row(page, id).getByRole("button", { name: "复制代码" }).click();
    assert.equal(await page.evaluate(() => window.copied.at(-1)), expected, id);
  }
  await page.evaluate(() => { window.delay = true; });
  await whole.click();
  await page.evaluate(() => { window.deny = true; });
  await whole.click();
  await page.evaluate(() => window.completeCopy());
  await first.getByText("复制失败，请长按或选中文本复制").waitFor();
  assert.equal(await first.locator('[data-slot="message-footer"]').getByText("已复制").count(), 0);
  await page.evaluate(() => Object.defineProperty(navigator, "clipboard", { value: undefined }));
  await whole.click();
  await first.getByText("复制失败，请长按或选中文本复制").waitFor();
  await checkPreview(page, model);
  await checkMixedHistory(page, table);
  await checkActiveReplies(page, table);
  await checkFollowDuringPaging(page);
  await checkTerminalHistory(page);
  await checkReplacedHistory(page);
  await checkStopRaces(page);
  if (process.env.CHAT_TEST_RENDER === "1") await sampleLongReplies(page);
  assert.deepEqual(unexpected, []);
  console.log("Browser: GFM, URL and image filtering, CRLF copy, no trailing newline, denied and stale clipboard callbacks.");
}

async function checkPreview(page, model) {
  const file = { id: "image", mimeType: "image/png", fileName: "样图.png", byteSize: 222 };
  const turns = [message("unavailable", "", { outputType: "image", attachments: [{ ...file, id: "gone", byteSize: 0 }] }),
    message("missing", "", { outputType: "image" }), message("picture", "", { outputType: "image", attachments: [file] })];
  await page.route("**/sessions/*/messages?*", route => ok(route, history(turns)));
  const signed = Promise.withResolvers();
  const image = Promise.withResolvers();
  const calls = [];
  let attempts = 0;
  let originals = 0;
  await page.route("**/attachments/image/access?*", async route => {
    const purpose = new URL(route.request().url()).searchParams.get("purpose");
    calls.push(purpose);
    if (purpose === "original" && ++originals > 1) return ok(route, {
      url: "https://preview.invalid/original", expiresAt: new Date(Date.now() + 60000).toISOString(),
    });
    if (purpose !== "preview" || ++attempts === 3) return route.fulfill({ status: 503 });
    if (attempts === 1) await signed.promise;
    return ok(route, { url: "https://preview.invalid/" + attempts,
      expiresAt: new Date(Date.now() + (attempts < 3 ? -1000 : 60000)).toISOString() });
  });
  await page.route("https://preview.invalid/**", async route => {
    if (route.request().url().endsWith("/1")) await image.promise;
    if (route.request().url().endsWith("/1") || route.request().url().endsWith("/2")) return route.abort();
    const [w, h] = attempts === 4 ? [100, 200] : [200, 100];
    return route.fulfill({ contentType: "image/svg+xml",
      body: '<svg xmlns="http://www.w3.org/2000/svg" width="' + w + '" height="' + h + '"><rect width="100%" height="100%"/></svg>' });
  });
  await page.reload();
  const picture = row(page, "picture");
  const preview = picture.getByRole("button", { name: "查看生成图片" });
  const skeleton = picture.locator('[data-slot="skeleton"]');
  await skeleton.waitFor();
  assert.equal(await page.getByText("图片暂不可用").count(), 2);
  assert.equal(await page.locator('[data-message-id] [aria-label^="复制"]').count(), 0);
  const box = await preview.boundingBox();
  assert.equal(box.height, box.width);
  assert.ok(await preview.isDisabled());
  signed.resolve();
  await preview.locator("img").waitFor({ state: "attached" });
  assert.ok(await preview.isDisabled() && await skeleton.isVisible());
  await picture.getByRole("button", { name: "下载原图" }).click();
  await picture.getByText("下载失败，请重试").waitFor();
  assert.deepEqual(calls, ["preview", "download"]);
  image.resolve();
  const retry = picture.getByRole("button", { name: "重新加载预览" });
  await retry.waitFor();
  assert.equal(attempts, 2);
  await retry.click();
  await retry.waitFor();
  assert.equal(attempts, 3);
  await retry.click();
  await preview.waitFor();
  await skeleton.waitFor({ state: "detached" });
  assert.ok(await preview.isEnabled());
  assert.equal((await preview.boundingBox()).height, box.height);
  assert.equal(await preview.locator("img").evaluate(n => getComputedStyle(n).objectFit), "contain");
  await preview.click();
  const viewer = page.getByRole("dialog", { name: file.fileName });
  await viewer.getByText("查看原图失败，请关闭后重试").waitFor();
  await viewer.getByRole("button", { name: "关闭图片预览" }).click();
  await viewer.waitFor({ state: "detached" });
  await picture.getByRole("button", { name: "再次引用" }).waitFor();
  assert.deepEqual(calls, ["preview", "download", "preview", "preview", "preview", "original"]);
  const pages = page.context().pages().length;
  const location = page.url();
  for (const width of [390, 1024]) {
    await page.setViewportSize({ width, height: 844 });
    await preview.click();
    await viewer.locator("img").waitFor();
    await page.waitForFunction(() => {
      const img = document.querySelector('[role="dialog"] img');
      return img?.complete && img.naturalWidth > 0;
    });
    const fullscreen = await viewer.boundingBox();
    assert.equal(fullscreen.width, page.viewportSize().width);
    assert.equal(fullscreen.height, page.viewportSize().height);
    assert.equal(await viewer.locator("img").evaluate(n => getComputedStyle(n).objectFit), "contain");
    await page.keyboard.press("Escape");
    await viewer.waitFor({ state: "detached" });
    await page.waitForFunction(() => document.activeElement?.getAttribute("aria-label") === "查看生成图片");
  }
  await page.setViewportSize({ width: 390, height: 844 });
  assert.equal(page.context().pages().length, pages, "Image preview must not open a new page");
  assert.equal(page.url(), location);
  model.supportsMultimodal = false;
  await page.reload();
  await preview.waitFor();
  await skeleton.waitFor({ state: "detached" });
  assert.equal(await picture.getByRole("button", { name: "再次引用" }).count(), 0);
  assert.ok(await picture.getByRole("button", { name: "下载原图" }).isEnabled());
  assert.equal(await picture.locator("time").count(), 1);
  assert.equal((await preview.boundingBox()).height, box.height);
  assert.equal(attempts, 5);
  console.log("Browser: delayed preview, bounded renewal, signature retry, portrait and landscape, independent image actions.");
}

async function checkActiveReplies(page, table) {
  const active = { runId: "current", assistantMessageId: "answer", status: "RUNNING" };
  const draft = page.getByRole("textbox", { name: "消息", exact: true });
  const answer = row(page, "answer");
  const stop = page.getByRole("button", { name: "停止", exact: true });
  const viewport = page.getByRole("region", { name: "消息记录" });
  const prior = Array.from({ length: 28 }, (_, i) => message("prior" + i, "阅读锚点 " + i + "\n\n第二段"));
  const turn = message("answer", "", { runId: active.runId, outputType: "text", status: active.status, snapshotSeq: 0, finishedAt: null });
  const snapshot = { ...active, outputType: "text", snapshotSeq: 0, text: "", deliveryMode: "STREAM", errorCode: null };
  const requests = { cancels: 0, reads: 0, pages: 0 };
  const earlier = Promise.withResolvers();
  const release = Promise.withResolvers();
  let result;
  await page.route("**/sessions/*/messages?*", async route => {
    requests.pages++;
    const all = history([...prior, turn], result ? null : active, 9);
    if (new URL(route.request().url()).searchParams.has("beforeMessageSeq")) {
      await earlier.promise;
      return ok(route, { ...all, messages: all.messages.slice(0, 8), nextBeforeMessageSeq: null });
    }
    return ok(route, { ...all, messages: all.messages.slice(8) });
  });
  await page.route("**/runs/current", route => {
    requests.reads++;
    return ok(route, result ?? snapshot);
  });
  await page.route("**/runs/current/cancel", async route => {
    requests.cancels++;
    await release.promise;
    return ok(route, result);
  });
  await page.addInitScript(() => {
    const original = window.fetch;
    window.streams = 0;
    window.peak = 0;
    window.fetch = (input, init) => {
      if (input !== "/api/chat/h5/runs/current/events") return original(input, init);
      window.peak = Math.max(window.peak, ++window.streams);
      return Promise.resolve(new Response(new ReadableStream({
        start(controller) {
          const encoder = new TextEncoder();
          let seq = 0;
          window.finish = () => controller.enqueue(encoder.encode('event: terminal\ndata: {"runId":"current"}\n\n'));
          window.send = text => {
            const data = { runId: "current", seq: ++seq, text };
            controller.enqueue(encoder.encode("id: " + seq + "\nevent: delta\ndata: " + JSON.stringify(data) + "\n\n"));
          };
          init.signal.addEventListener("abort", () => { window.streams--; if (controller.desiredSize > 0) controller.close(); }, { once: true });
        },
      }), { headers: { "Content-Type": "text/event-stream" } }));
    };
  });
  await page.reload();
  await answer.getByRole("status").waitFor();
  assert.equal(await page.getByText("正在生成").count(), 1);
  await page.waitForFunction(() => !!window.send);
  const prefix = "示例 [文档][ref]\n\n- 第一项\n  - 子项\n\n~~~text\n" + "long ".repeat(13000);
  const suffix = "\n~~~\n\n" + table + "\n\n[ref]: https://example.org\n\n";
  await page.evaluate(({ prefix, suffix }) => {
    window.send(prefix);
    for (const chunk of suffix.split("\n")) window.send(chunk + "\n");
    for (let i = 0; i < 100; i++) window.send("片段" + i + "。");
  }, { prefix, suffix });
  await answer.getByText(/片段99。/).waitFor();
  assert.equal(await answer.locator("p").last().innerText(), Array.from({ length: 100 }, (_, i) => "片段" + i + "。").join(""));
  assert.equal(await answer.locator("li li").innerText(), "子项");
  assert.equal(await answer.locator("a").getAttribute("href"), "https://example.org");
  assert.equal(await answer.locator("pre code").textContent(), "long ".repeat(13000) + "\n");
  await viewport.evaluate(n => { n.scrollTop = 0; });
  await page.getByRole("button", { name: "加载更早消息" }).click();
  // Resume following, then reclaim the reading position while the same page is in flight.
  // Disable native anchoring so it cannot mask a missing application anchor.
  await viewport.evaluate(n => { n.style.overflowAnchor = "none"; n.scrollTop = n.scrollHeight; });
  await settle(page);
  await viewport.evaluate(n => { n.scrollTop = 240; });
  await settle(page);
  const position = async () => (await row(page, "prior11").boundingBox()).y;
  const before = await position();
  await page.evaluate(() => { for (let i = 0; i < 8; i++) window.send("\n\n增量" + i); });
  await answer.getByText("增量7", { exact: true }).waitFor();
  earlier.resolve();
  await row(page, "prior0").waitFor();
  await settle(page);
  assert.ok(Math.abs(await position() - before) <= 1, "Concurrent prepend displaced the user's latest anchor");
  await draft.fill("下一条草稿");
  await answer.locator("pre").evaluate(pre => {
    pre.scrollLeft = 137;
    pre.focus();
    const selection = getSelection();
    selection.setBaseAndExtent(pre.firstChild.firstChild, 1, pre.firstChild.firstChild, 12);
  });
  await answer.getByRole("table").evaluate(t => { t.scrollLeft = 137; });
  const latency = await stop.evaluate(button => new Promise(resolve => {
    const start = performance.now();
    button.click();
    button.click();
    requestAnimationFrame(() => resolve(performance.now() - start));
  }));
  await page.getByRole("button", { name: "正在停止", exact: true }).waitFor();
  assert.equal(await copyReply(answer).count(), 0);
  assert.equal(await answer.locator("[data-streaming]").count(), 0);
  assert.equal(await page.getByText("已停止").count(), 0);
  const final = prefix + suffix + "\n" + Array.from({ length: 100 }, (_, i) => "片段" + i + "。").join("")
    + Array.from({ length: 8 }, (_, i) => "\n\n增量" + i).join("");
  Object.assign(turn, { body: final, status: "CANCELLED", finishedAt: date });
  result = { ...snapshot, text: final, status: turn.status };
  release.resolve();
  await answer.locator("time").waitFor();
  assert.equal(await draft.inputValue(), "下一条草稿");
  assert.equal(await answer.locator("pre").evaluate(n => n.scrollLeft), 137);
  assert.equal(await answer.getByRole("table").evaluate(n => n.scrollLeft), 137);
  assert.equal(await page.evaluate(() => getSelection().toString()), "ong long lo");
  await copyReply(answer).click();
  assert.deepEqual(await page.evaluate(() => window.copied), [final]);
  assert.deepEqual(requests, { cancels: 1, reads: 1, pages: 3 });
  assert.equal(await page.evaluate(() => window.peak), 1);
  console.log("Browser: 65k code, burst SSE, concurrent paging, selection, single cancellation and draft. Stop frame ms", latency);
}

async function checkFollowDuringPaging(page) {
  const active = { runId: "current", assistantMessageId: "answer", status: "RUNNING" };
  const prior = Array.from({ length: 31 }, (_, i) => message("older" + i, "历史消息 " + i));
  const all = history([...prior, message("answer", "", { ...active, snapshotSeq: 0, finishedAt: null })], active);
  const viewport = page.getByRole("region", { name: "消息记录" });
  const expectBottom = async step => {
    await settle(page);
    const gap = await viewport.evaluate(n => n.scrollHeight - n.clientHeight - n.scrollTop);
    assert.ok(gap <= 1, step + ": gap " + gap + "px");
  };
  const append = async marker => {
    await page.evaluate(text => window.send("\r\n\r\n" + "追加内容\n\n".repeat(8) + text), marker);
    await row(page, "answer").getByText(marker, { exact: true }).waitFor();
    await expectBottom(marker);
  };
  await page.route("**/runs/current", route => ok(route, { ...active, snapshotSeq: 0, text: "", deliveryMode: "STREAM", errorCode: null }));
  for (const action of ["button", "scroll"]) {
    const release = Promise.withResolvers();
    await page.route("**/sessions/*/messages?*", async route => {
      if (!new URL(route.request().url()).searchParams.has("beforeMessageSeq")) {
        return ok(route, { ...all, messages: all.messages.slice(12), nextBeforeMessageSeq: 13 });
      }
      await release.promise;
      return ok(route, { ...all, messages: all.messages.slice(0, 12) });
    });
    await page.reload();
    await page.waitForFunction(() => !!window.send);
    // Start with a visible prefix so the next delta is animated across multiple paints.
    await append("首段");
    await viewport.evaluate(n => { n.scrollTop = 0; });
    await page.getByRole("button", { name: "加载更早消息" }).click();
    if (action === "button") await page.getByRole("button", { name: "回到最新" }).click();
    else await viewport.evaluate(n => { n.scrollTop = n.scrollHeight; });
    await expectBottom(action);
    await append("分页中");
    release.resolve();
    await row(page, "older0").waitFor();
    await expectBottom("Prepend must not restore an abandoned anchor");
    await append("分页后");
  }
}

async function checkTerminalHistory(page) {
  const active = { runId: "current", assistantMessageId: "answer", status: "RUNNING" };
  let finished = false;
  await page.route("**/sessions/*/messages?*", route => ok(route, finished
    ? history([message("answer", "历史中的完整回复", { runId: active.runId, snapshotSeq: 2 })])
    : history([message("answer", "旧前缀", { ...active, finishedAt: null })], active)));
  await page.route("**/runs/current", route => ok(route, finished ? { runId: active.runId }
    : { ...active, text: "旧前缀", snapshotSeq: 1, deliveryMode: "STREAM", errorCode: null }));
  await page.reload();
  await page.waitForFunction(() => window.streams === 1);
  await page.getByRole("textbox", { name: "消息", exact: true }).fill("保留草稿");
  finished = true;
  await page.evaluate(() => window.dispatchEvent(new Event("online")));
  await page.getByText("历史中的完整回复", { exact: true }).waitFor();
  await settle(page);
  assert.equal(await page.getByText("暂时无法读取当前任务").count(), 0);
  assert.ok(await page.getByRole("button", { name: "发送", exact: true }).isEnabled());
  assert.equal(await page.evaluate(() => window.streams), 0);
}

async function checkReplacedHistory(page) {
  const active = { runId: "current", assistantMessageId: "answer", status: "RUNNING" };
  const old = history([message("answer", "旧前缀", { ...active, finishedAt: null })], active);
  const fresh = { messages: [message("new", "另一端的最新回复", { messageSeq: 42 })], activeRun: null, nextBeforeMessageSeq: 42 };
  let replaced = false;
  await page.route("**/sessions/*/messages?*", route => ok(route, replaced ? fresh : old));
  await page.route("**/runs/current", route => ok(route, { runId: active.runId }));
  await page.reload();
  const error = page.getByText("暂时无法读取当前任务", { exact: true });
  await error.waitFor();
  replaced = true;
  await page.evaluate(() => window.dispatchEvent(new Event("pageshow")));
  await page.getByText("另一端的最新回复", { exact: true }).waitFor();
  assert.equal(await row(page, "answer").count(), 0);
  assert.equal(await error.count(), 0, "Discard the read error with the obsolete task");
}

async function checkStopRaces(page) {
  const active = { runId: "current", assistantMessageId: "answer", status: "RUNNING" };
  const snapshot = { ...active, outputType: "text", snapshotSeq: 2, text: "甲乙", deliveryMode: "STREAM", errorCode: null };
  const answer = row(page, "answer");
  const draft = page.getByRole("textbox", { name: "消息", exact: true });
  const events = answer.locator("[data-streaming]");
  for (const scenario of ["natural", "offline", "empty"]) {
    const done = { ...snapshot, status: scenario === "natural" ? "COMPLETED" : "CANCELLED",
      text: scenario === "natural" ? "自然完成" : scenario === "empty" ? "" : "甲" };
    let finished = false;
    let cancels = 0;
    let reads = 0;
    const release = Promise.withResolvers();
    const cancel = Promise.withResolvers();

    await page.route("**/sessions/*/messages?*", route => {
      const state = finished ? done : snapshot;
      return ok(route, history([message("answer", state.text, { outputType: "text", status: state.status, runId: active.runId,
        finishedAt: finished ? date : null, snapshotSeq: state.snapshotSeq })], finished ? null : active));
    });
    await page.route("**/runs/current", async route => {
      reads++;
      if (!finished) return ok(route, snapshot);
      await release.promise;
      return ok(route, done);
    });
    await page.route("**/runs/current/cancel", async route => {
      cancels++;
      if (scenario === "natural") {
        await cancel.promise;
        return ok(route, { ...done, status: "CANCELLED", text: "迟到的取消" });
      }
      finished = true;
      return route.abort();
    });
    await page.reload();
    await events.waitFor();
    if (scenario === "offline") {
      await page.evaluate(() => {
        window.dispatchEvent(new PageTransitionEvent("pagehide", { persisted: true }));
        window.dispatchEvent(new PageTransitionEvent("pageshow", { persisted: true }));
        window.dispatchEvent(new Event("online"));
      });
      await page.waitForFunction(() => window.streams === 1);
      await settle(page);
      assert.equal(await page.evaluate(() => window.peak), 1);
    }
    await draft.fill("保留草稿");
    const read = page.waitForRequest("**/runs/current");
    await page.getByRole("button", { name: "停止", exact: true }).click();
    if (scenario === "natural") {
      finished = true;
      await page.evaluate(() => window.finish());
    }
    await read;
    await settle(page);
    assert.equal(await copyReply(answer).count(), 0);
    assert.equal(await answer.locator("time").count(), 0);
    assert.equal(await events.count(), 0);
    assert.equal(await answer.locator('[data-slot="assistant-markdown"]').innerText(), "甲乙");
    release.resolve();
    if (done.text) {
      await answer.locator("time").waitFor();
      await copyReply(answer).click();
      assert.deepEqual(await page.evaluate(() => window.copied), [done.text]);
    } else {
      await page.getByText("已停止", { exact: true }).waitFor();
      assert.equal(await answer.count(), 0);
      assert.equal(await page.getByText("今天想聊些什么？").count(), 0);
    }
    cancel.resolve();
    await settle(page);
    assert.equal(await draft.inputValue(), "保留草稿");
    assert.equal(await page.getByText("迟到的取消").count(), 0);
    assert.equal(cancels, 1);
    assert.equal(reads, scenario === "offline" ? 3 : 2);
    assert.equal(await page.evaluate(() => window.streams), 0);
  }
  console.log("Browser: page restore, offline cancellation, natural completion race and authoritative empty result.");
}

// Optional same-machine replay. Time delivery to DOM mutation, excluding network and paint.
async function sampleLongReplies(page) {
  const run = { runId: "current", assistantMessageId: "answer", status: "RUNNING" };
  await page.route("**/sessions/*/messages?*", route => ok(route, history([], run)));
  await page.route("**/runs/current", route => ok(route, { ...run, snapshotSeq: 0, text: "", deliveryMode: "STREAM", errorCode: null }));
  const paragraph = "## 部署检查\n\n请确认 **任务状态** 和应用日志。建议检查服务版本、会话列表和历史记录。\n\n- 读取配置\n- 查看 `status` 字段\n\n";
  const samples = [4096, 16384, 65536].map(size =>
    paragraph.repeat(Math.floor(size / Buffer.byteLength(paragraph))) + "开始记录");
  samples.push(samples.at(-1).replace("\n", "\r\n"));
  for (const motion of ["no-preference", "reduce", "reduce", "no-preference"]) {
    await page.emulateMedia({ reducedMotion: motion });
    for (const payload of samples) {
      await page.reload();
      await page.waitForFunction(() => !!window.send);
      await page.evaluate(text => window.send(text), payload);
      await row(page, "answer").getByText("开始记录", { exact: true }).waitFor();
      const sample = await page.evaluate(async () => {
        const node = document.querySelector('[data-message-id="answer"] [data-slot="assistant-markdown"]');
        const out = [], tasks = [], frames = [];
        const observer = new PerformanceObserver(list => tasks.push(...list.getEntries()));
        observer.observe({ type: "longtask" });
        let last, frame;
        function record(time) {
          if (last) frames.push(time - last);
          last = time;
          frame = requestAnimationFrame(record);
        }
        frame = requestAnimationFrame(record);
        for (let i = 2; i <= 11; i++) {
          const marker = "END" + i + "!";
          const start = performance.now();
          const visible = new Promise((resolve, reject) => {
            const timer = setTimeout(() => reject(new Error("Missing streamed marker")), 5000);
            const mutations = new MutationObserver(() => {
              if (!node.textContent.includes(marker)) return;
              clearTimeout(timer);
              mutations.disconnect();
              resolve(Math.round(performance.now() - start));
            });
            mutations.observe(node, { childList: true, subtree: true, characterData: true });
          });
          window.send("\n\n新增正文，继续检查会话状态与回复是否一致。" + marker);
          out.push(await visible);
          await new Promise(resolve => setTimeout(resolve, 100));
        }
        cancelAnimationFrame(frame);
        tasks.push(...observer.takeRecords());
        observer.disconnect();
        frames.sort((a, b) => a - b);
        return { out, longTasks: tasks.length, frameP95: frames[Math.ceil(frames.length * 0.95) - 1]?.toFixed(1) };
      });
      console.log("Reply sample", JSON.stringify({ motion, bytes: Buffer.byteLength(payload), crlf: payload.includes("\r"), ...sample }));
    }
  }
}

async function checkMixedHistory(page, table) {
  const file = { id: "late", fileName: "图片.png", mimeType: "image/png", byteSize: 512 };
  const turns = Array.from({ length: 41 }, (_, i) => message("mixed" + i,
    i === 2 ? "" : i % 2 ? table : "~~~txt\n" + "内容 ".repeat(50) + "\n~~~",
    i === 2 ? { outputType: "image", attachments: [file] } : {}));
  const release = Promise.withResolvers();
  const delayed = Promise.withResolvers();
  await page.route("**/attachments/late/access?*", route => ok(route, { url: "https://preview.invalid/late",
    expiresAt: new Date(Date.now() + 60000).toISOString() }));
  await page.route("https://preview.invalid/late", async route => {
    await delayed.promise;
    return route.fulfill({ contentType: "image/svg+xml", body: '<svg xmlns="http://www.w3.org/2000/svg" width="100" height="50"/>' });
  });
  await page.route("**/sessions/*/messages?*", async route => {
    const end = (Number(new URL(route.request().url()).searchParams.get("beforeMessageSeq")) || 42) - 1;
    const start = Math.max(0, end - 20);
    if (end === 1) await release.promise;
    const value = history(turns, null, start === 0 ? null : start + 1);
    return ok(route, { ...value, messages: value.messages.slice(start, end) });
  });
  await page.reload();
  const earlier = page.getByRole("button", { name: "加载更早消息" });
  const viewport = page.getByRole("region", { name: "消息记录" });
  await earlier.click();
  const rows = page.locator('[data-message-id^="mixed"]');
  const first = row(page, "mixed1");
  await first.waitFor();
  assert.equal(await rows.count(), 40);
  await viewport.evaluate(n => { n.scrollTop = 0; });
  await row(page, "mixed2").locator("img").waitFor({ state: "attached" });
  await earlier.click();
  const y = async () => (await first.boundingBox()).y;
  const before = await y();
  delayed.resolve();
  await row(page, "mixed2").locator('[data-slot="skeleton"]').waitFor({ state: "detached" });
  release.resolve();
  await row(page, "mixed0").waitFor();
  await settle(page);
  assert.equal(await rows.count(), 41);
  assert.ok(Math.abs(await y() - before) <= 1, "Late image changed the prepend anchor");
  await page.getByRole("button", { name: "回到最新" }).click();
  await row(page, "mixed40").locator("time").waitFor();
  if (await page.evaluate(() => typeof ContentVisibilityAutoStateChangeEvent !== "undefined")) {
    await first.locator("table").waitFor({ state: "detached" });
  }
  await viewport.evaluate(n => { n.scrollTop = 0; });
  await first.locator("table").waitFor();
  await first.locator("time").waitFor();
  assert.equal(await copyReply(first).count(), 1);
  console.log("Browser: mixed 40 to 41, delayed image, prepend anchor and remounted footer.");
}
