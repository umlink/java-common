import assert from "node:assert/strict";
import { createRequire } from "node:module";
import { pathToFileURL } from "node:url";
import { checkChatInputs, checkHistoryWindow, checkStreamDisplay } from "./h5_stream_display.mjs";
import { checkReplies } from "./h5_reply_rendering.mjs";
import { checkSessionOrdering } from "./h5_session_ordering.mjs";

const require = createRequire(import.meta.url);
const { chromium } = require(process.env.CHAT_H5_PLAYWRIGHT);
const [primary, secondary] = process.argv.slice(2);
for (const destination of [primary, secondary]) {
  assert.match(destination, /^http:\/\/127\.0\.0\.1:\d+$/);
}
const runtime = process.env.CHAT_H5_CHROMIUM_MODULE
  ? (await import(pathToFileURL(process.env.CHAT_H5_CHROMIUM_MODULE))).default
  : null;
const browser = await chromium.launch(runtime
  ? { headless: true, executablePath: await runtime.executablePath(), args: runtime.args }
  : { headless: true });

async function roundAction(button) {
  await button.click({ trial: true }); // Wait for the button to settle after the retry label changes.
  const { width, height, radius } = await button.evaluate(element => {
    const { width, height } = element.getBoundingClientRect();
    return { width, height, radius: getComputedStyle(element).borderTopLeftRadius };
  });
  assert.equal(width, height, "The action must remain a circle in both run states");
  assert.ok(width >= 44 && (/infinity/i.test(radius) || parseFloat(radius) >= width / 2), radius);
}

async function checkCompaction(page) {
  await page.unrouteAll({ behavior: "wait" });
  await page.goto(primary + "/chat/");
  await page.getByRole("button", { name: "新建会话", exact: true }).click();
  const input = page.getByRole("textbox", { name: "消息", exact: true });
  const send = page.getByRole("button", { name: "发送", exact: true });
  const old = "已确认编号 42。" + "历史记录".repeat(100);
  async function ask(text, count) {
    await input.fill(text);
    await send.click();
    await page.getByText("总价不是100元", { exact: true }).nth(count - 1).waitFor();
  }
  await ask(old, 1);
  await ask("保留最新原文", 2);
  await page.getByRole("button", { name: "上下文用量" }).click();
  await page.getByText("自动压缩已关闭").waitFor();
  // A change of recipient needs explicit consent and a fresh key. A lost reply must keep that key.
  const compact = page.getByRole("button", { name: "压缩上下文", exact: true });
  const attempts = [];
  const endpoint = "**/sessions/*/compact";
  await page.route(endpoint, route => {
    const intent = route.request().postDataJSON();
    attempts.push(intent);
    if (!intent.allowProviderChange) return route.fulfill({ status: 400, json: { code: "CONFIRM_PROVIDER" } });
    if (attempts.length === 3) return route.fulfill({ status: 503, json: { code: "SERVICE_UNAVAILABLE" } });
    return route.fulfill({ status: 400, json: { code: "PROVIDER_BLOCKED" } });
  });
  let approved = false;
  const decide = dialog => dialog.message().includes("其他服务商") && !approved ? dialog.dismiss() : dialog.accept();
  page.on("dialog", decide);
  const declined = page.waitForEvent("dialog", dialog => dialog.message().includes("其他服务商"));
  await compact.click();
  await declined;
  await compact.waitFor();
  assert.equal(attempts.length, 1);
  approved = true;
  await compact.click();
  await page.getByText("压缩请求未确认", { exact: true }).waitFor();
  assert.equal(attempts.length, 3);
  assert.notEqual(attempts[1].clientRequestId, attempts[2].clientRequestId);
  assert.equal(attempts[2].allowProviderChange, true);
  await page.getByRole("button", { name: "核对压缩请求" }).click();
  await page.getByText("当前禁止跨服务商压缩", { exact: true }).waitFor();
  assert.equal(attempts.length, 4);
  assert.deepEqual(attempts[3], attempts[2]);
  page.off("dialog", decide);
  await page.unroute(endpoint);
  page.once("dialog", dialog => dialog.accept());
  const receipt = page.waitForResponse("**/sessions/*/compact");
  await page.getByRole("button", { name: "压缩上下文", exact: true }).click();
  assert.equal((await receipt).status(), 202);
  await page.getByText("已纳入早期摘要").waitFor();
  await page.keyboard.press("Escape");
  await page.goto(secondary + "/chat/");
  await page.getByText(old, { exact: true }).waitFor();
  await ask("继续核对编号", 3);
  console.log("Browser: confirmed manual compaction, original history and next reply on a second JAR.");
}

async function checkGeneratedImage(page, primary, secondary) {
  await page.unrouteAll({ behavior: "wait" });
  await page.goto(primary + "/chat/");
  await page.getByRole("button", { name: "新建会话", exact: true }).click();
  const actions = page.getByRole("button", { name: "更多操作" });
  const input = page.getByRole("textbox", { name: "消息", exact: true });
  const send = page.getByRole("button", { name: "发送", exact: true });
  await actions.click();
  await page.getByRole("menuitem", { name: "生成图片" }).click();
  assert.ok(await send.isDisabled());
  assert.equal(await page.getByRole("combobox", { name: "思考等级" }).count(), 0);
  await input.fill("画一座小屋");
  await input.evaluate(el => {
    const dataTransfer = new DataTransfer();
    dataTransfer.items.add(new File(["draft"], "draft.txt", { type: "text/plain" }));
    el.dispatchEvent(new DragEvent("drop", { dataTransfer, bubbles: true, cancelable: true }));
  });
  await page.getByText(/本轮仅支持文字描述/).waitFor();
  assert.ok(await send.isDisabled());
  await page.getByRole("button", { name: "退出生图" }).click();
  assert.equal(await input.inputValue(), "画一座小屋");
  await actions.click();
  await page.getByRole("menuitem", { name: "生成图片" }).click();
  const submitted = page.waitForRequest("**/sessions/start");
  await send.click();
  const data = (await submitted).postDataJSON();
  assert.equal(data.outputType, "image");
  assert.equal(data.modelId, "studio");
  assert.ok(!data.reasoningEffort && !data.attachmentIds);
  for (const origin of [primary, secondary]) {
    if (origin === secondary) await page.goto(secondary + "/chat/");
    await page.getByRole("button", { name: "查看生成图片" }).waitFor();
    await page.waitForFunction(() => document.querySelector('img[alt="生成的图片"]')?.naturalWidth > 0);
    assert.equal(await page.getByRole("combobox", { name: "模型" }).innerText(), "controlled-fake");
    assert.equal(await page.getByRole("button", { name: "再次引用" }).count(), 0);
  }
  const download = page.waitForResponse(res => res.url().endsWith("/access?purpose=download"));
  await page.getByRole("button", { name: "下载原图" }).click();
  assert.equal((await download).status(), 200);
  console.log("Browser: explicit image mode, private thumbnail, chat restoration, cross-JAR history and download.");
}

async function checkRetryAcrossDevices(page) {
  const turns = [{ runId: "remote-run", status: "INTERRUPTED", body: "另一设备中断" }];
  await page.route("**/sessions/*/messages?*", async route => {
    const response = await route.fetch();
    const body = await response.json();
    for (const turn of turns) {
      const previous = body.data.messages.at(-1);
      body.data.messages.push({ ...previous, ...turn, id: turn.runId + "-reply", messageSeq: previous.messageSeq + 1 });
    }
    if (turns.at(-1).status === "RUNNING") body.data.activeRun = turns.at(-1);
    await route.fulfill({ response, json: body });
  });
  const restore = () => page.evaluate(() => window.dispatchEvent(new Event("pageshow")));
  const retry = page.getByRole("button", { name: "重新生成", exact: true });
  await restore();
  await page.getByText("另一设备中断", { exact: true }).waitFor();
  assert.equal((await retry.boundingBox())?.height, 32, "Regenerate uses the compact action size");

  const local = { runId: "local-retry", assistantMessageId: "local-retry-reply", status: "INTERRUPTED" };
  let validSnapshot = false;
  await page.route("**/runs/local-retry", route => route.fulfill({ json: { code: "OK", data: validSnapshot
    ? { ...local, text: "本次重试中断", deliveryMode: "STREAM", snapshotSeq: 1, errorCode: "STREAM_BROKEN" }
    : { runId: local.runId } } }));
  await page.route("**/runs/*/regenerate", async route => {
    assert.ok(route.request().url().endsWith("/runs/remote-run/regenerate"));
    turns.push({ ...local, status: "RUNNING", finishedAt: null, body: "本次重试前缀" });
    await route.fulfill({ status: 202, json: { code: "OK", data: { ...local, status: "PENDING", userMessageId: "user" } } });
  });
  await retry.click();
  const readError = page.getByText("暂时无法读取当前任务", { exact: true });
  await readError.waitFor();
  await page.route("**/runs/local-retry/cancel", route => route.fulfill({ json: { code: "OK", data: {
    ...local, assistantMessageId: "remote-run-reply", status: "CANCELLED", text: "错配的停止正文",
    deliveryMode: "STREAM", snapshotSeq: 2, errorCode: null,
  } } }));
  const reread = page.waitForResponse(res => res.url().endsWith("/runs/local-retry"));
  await page.getByRole("button", { name: "停止", exact: true }).click();
  await reread;
  await page.getByText("本次重试前缀", { exact: true }).waitFor();
  await page.getByText("另一设备中断", { exact: true }).waitFor();
  assert.equal(await page.getByText("错配的停止正文", { exact: true }).count(), 0);
  validSnapshot = true;
  await restore();
  await page.getByText("本次重试中断", { exact: true }).waitFor();
  assert.equal(await readError.count(), 0, "A valid snapshot clears the previous read error");
  await page.getByText("模型响应中断", { exact: true }).waitFor();
  await retry.waitFor();

  turns.push({ runId: "remote-complete", status: "COMPLETED", body: "另一设备已完成" });
  await restore();
  await page.getByText("另一设备已完成", { exact: true }).waitFor();
  assert.equal(await retry.count(), 0, "A locally interrupted turn is superseded by a newer completed reply");
}

async function checkUnconfirmedSendAfterRestore(page) {
  const attempts = [];
  await page.route("**/sessions/*/runs", route => {
    attempts.push(route.request().postDataJSON());
    return route.fulfill({ json: { code: "INVALID_ENVELOPE" } });
  });
  await page.getByRole("textbox", { name: "消息" }).fill("原键恢复");
  await page.getByRole("button", { name: "发送", exact: true }).click();
  const unconfirmed = page.getByText("操作结果未确认，请使用原请求重试", { exact: true });
  await unconfirmed.waitFor();
  let leaveWarning;
  page.once("dialog", dialog => {
    leaveWarning = dialog.message();
    return dialog.dismiss();
  });
  await page.getByRole("button", { name: "新建会话", exact: true }).click();
  assert.match(leaveWarning, /原请求/);
  assert.equal(attempts.length, 1);
  assert.ok(await unconfirmed.isVisible());

  const activeRun = { runId: "restored-send", assistantMessageId: "restored-reply", status: "RUNNING" };
  await page.route("**/sessions/*/messages?*", async route => {
    const response = await route.fetch();
    const body = await response.json();
    body.data.activeRun = activeRun;
    await route.fulfill({ response, json: body });
  }, { times: 1 });
  await page.route("**/runs/restored-send", route => route.fulfill({ json: { code: "OK", data: {
    ...activeRun, status: "COMPLETED", text: "恢复的回复", snapshotSeq: 1, errorCode: null, deliveryMode: "STREAM",
  } } }));
  await page.evaluate(() => window.dispatchEvent(new Event("online")));
  await page.getByText("恢复的回复", { exact: true }).waitFor();
  assert.equal(await unconfirmed.count(), 1);
  await page.getByRole("button", { name: "重试发送", exact: true }).click();
  await unconfirmed.waitFor();
  assert.equal(attempts.length, 2);
  assert.ok(attempts[0].clientRequestId);
  assert.deepEqual(attempts[0], attempts[1]);
}

try {
  // Only the disposable loopback RustFS fixture uses a self-signed certificate.
  const context = await browser.newContext({ ignoreHTTPSErrors: process.env.CHAT_TEST_INPUTS === "1", viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });
  const page = await context.newPage();
  page.setDefaultTimeout(16_000);
  const operations = [];
  const errors = [];
  const sessionsPath = "/api/chat/h5/sessions";
  const startPath = sessionsPath + "/start";
  const firstList = Promise.withResolvers();
  const releaseList = Promise.withResolvers();
  let delayFirstList = true;
  await page.route(url => url.pathname === sessionsPath, async route => {
    if (!delayFirstList || route.request().method() !== "GET") return route.continue();
    delayFirstList = false;
    try {
      const beforeCreate = await route.fetch({ timeout: 8_000 });
      assert.equal(beforeCreate.status(), 200);
      assert.deepEqual((await beforeCreate.json()).data.sessions, []);
      firstList.resolve();
      await releaseList.promise;
      return route.fulfill({ response: beforeCreate });
    } catch (error) {
      firstList.reject(error);
      throw error;
    }
  });
  page.on("pageerror", error => errors.push(error.message));
  page.on("request", req => {
    const path = new URL(req.url()).pathname;
    if (req.method() === "POST" && (path === sessionsPath || path === startPath || /\/sessions\/[^/]+\/runs$/.test(path))) {
      operations.push(req.postDataJSON());
    }
  });
  await page.goto(primary + "/chat/");
  await page.getByRole("heading", { name: "登录" }).waitFor();
  assert.equal(await page.getByRole("link", { name: "注册" }).count(), 0);
  await page.getByLabel("用户名").fill(process.env.CHAT_H5_SMOKE_USERNAME);
  const password = page.getByLabel("密码", { exact: true });
  await password.fill(process.env.CHAT_H5_SMOKE_PASSWORD);
  await page.getByRole("button", { name: "显示密码", exact: true }).click();
  assert.equal(await password.getAttribute("type"), "text");
  await page.getByRole("button", { name: "隐藏密码", exact: true }).click();
  assert.equal(await password.getAttribute("type"), "password");
  const listRequested = page.waitForRequest(req => req.method() === "GET"
    && new URL(req.url()).pathname === sessionsPath);
  await page.route("**/assets/ChatPage-*.js", route => route.fulfill({ status: 404 }), { times: 1 });
  await page.getByRole("button", { name: "登录", exact: true }).click();
  await page.getByRole("button", { name: "刷新页面" }).click();
  await listRequested;
  await firstList.promise;
  const toolbar = page.locator("main > header");
  const menu = toolbar.getByRole("button", { name: "会话", exact: true });
  const newChat = toolbar.getByRole("button", { name: "新建会话", exact: true });
  assert.deepEqual(await toolbar.getByRole("button").evaluateAll(buttons => buttons.map(b => b.getAttribute("aria-label"))),
    ["会话", "新建会话"]);
  assert.match(await toolbar.evaluate(node => getComputedStyle(node).backdropFilter), /blur\([1-9]/);
  await roundAction(menu);
  await roundAction(newChat);
  const title = await toolbar.getByRole("heading", { level: 1, name: "新会话" }).boundingBox();
  const bar = await toolbar.boundingBox();
  assert.ok(title && title.height > 1 && Math.abs(title.x + title.width / 2 - bar.x - bar.width / 2) < 1);
  assert.ok((await menu.boundingBox()).y >= 8);
  await page.setViewportSize({ width: 1024, height: 844 });
  const sidebar = page.getByRole("complementary", { name: "会话历史" });
  await sidebar.waitFor();
  assert.equal(await toolbar.getByRole("button").count(), 2);
  await menu.click();
  await sidebar.waitFor({ state: "hidden" });
  assert.equal(await menu.getAttribute("aria-expanded"), "false");
  await menu.click();
  await sidebar.waitFor();
  await page.setViewportSize({ width: 390, height: 844 });
  const drawer = page.getByRole("dialog");
  await menu.click();
  await drawer.getByRole("button", { name: "新建会话", exact: true }).waitFor();
  await page.keyboard.press("Escape");
  await drawer.waitFor({ state: "hidden" });
  await newChat.click();
  const input = page.getByRole("textbox", { name: "消息", exact: true });
  await input.waitFor();
  await page.getByText("今天想聊些什么？", { exact: true }).waitFor();
  const modelPicker = page.getByRole("combobox", { name: "模型" });
  await modelPicker.waitFor();
  assert.equal(await modelPicker.innerText(), "controlled-fake");
  assert.equal(await page.getByRole("button", { name: "添加附件" }).count(), 0);
  if (process.env.CHAT_TEST_INPUTS === "1") {
    await modelPicker.click();
    await page.getByRole("option", { name: "视觉", exact: true }).click();
    const reasoning = page.getByRole("combobox", { name: "思考等级" });
    await reasoning.click();
    await page.getByRole("option", { name: "高", exact: true }).click();
    assert.equal(await reasoning.innerText(), "高");
    await page.locator('input[type="file"]').setInputFiles({
      name: "hello.txt", mimeType: "text/plain", buffer: Buffer.from("browser sample"),
    });
    await page.getByRole("button", { name: "移除附件" }).waitFor();
    assert.ok(await page.getByRole("button", { name: "发送", exact: true }).isEnabled());
    await modelPicker.click();
    await page.getByRole("option", { name: "controlled-fake", exact: true }).click();
    assert.equal(await reasoning.count(), 0);
    await page.getByText("当前模型不支持该文件格式，请移除附件或切换模型").waitFor();
    await page.getByRole("button", { name: "移除附件" }).click();
  }
  const footerStyle = await page.locator('[data-slot="chat-footer"]').evaluate(node => {
    const style = getComputedStyle(node);
    return [style.backgroundColor, style.backdropFilter];
  });
  assert.deepEqual(footerStyle, ["rgba(0, 0, 0, 0)", "none"]);
  const toolbarBox = await toolbar.boundingBox();
  const messagesBox = await page.getByRole("region", { name: "消息记录" }).boundingBox();
  assert.equal(messagesBox.y, toolbarBox.y, "Messages should scroll behind the transparent toolbar");
  await menu.click();
  assert.equal(await drawer.getByRole("button", { name: "新会话", exact: true }).count(), 0);
  await page.keyboard.press("Escape");
  await drawer.waitFor({ state: "hidden" });
  await input.fill("一二三四五六七八九十甲乙丙丁");
  await input.dispatchEvent("keydown", { key: "Enter", isComposing: true, keyCode: 229 });
  await input.press("End");
  await input.press("Enter");
  assert.match(await input.inputValue(), /\n/);
  assert.equal(operations.length, 0, "IME and native newline must not submit");
  const send = page.getByRole("button", { name: "发送", exact: true });
  await roundAction(send);
  // The server accepted the write, but the success envelope reaching the browser is invalid.
  await page.route("**/sessions/start", async route => {
    const response = await route.fetch();
    assert.equal(response.status(), 202);
    await route.fulfill({ response, json: { code: "INVALID_ENVELOPE", data: null } });
  }, { times: 1 });
  await send.click();
  await page.getByText("操作结果未确认，请使用原请求重试", { exact: true }).waitFor();
  const retrySend = page.getByRole("button", { name: "重试发送", exact: true });
  await page.route("**/sessions/start", route => route.fulfill({
    status: 429, json: { code: "TOO_MANY_REQUESTS", data: null },
  }), { times: 1 });
  await retrySend.click();
  await page.getByText("操作太频繁，请稍后再试", { exact: true }).waitFor();
  // Once accepted, a throttled first history read must recover without another write.
  const historyReads = [];
  const recordHistory = req => {
    if (new URL(req.url()).pathname.endsWith("/messages")) historyReads.push({ url: req.url(), time: performance.now() });
  };
  page.on("request", recordHistory);
  await page.route("**/sessions/*/messages?*", route => route.fulfill({
    status: 429, headers: { "Retry-After": "1" }, json: { code: "SYSTEM_BUSY" },
  }), { times: 1 });
  await retrySend.click();
  await roundAction(page.getByRole("button", { name: "停止", exact: true }));
  await page.getByText("总价", { exact: true }).waitFor();
  page.off("request", recordHistory);
  assert.equal(historyReads.length, 2);
  assert.equal(historyReads[1].url, historyReads[0].url);
  assert.ok(historyReads[1].time - historyReads[0].time >= 990);
  assert.equal(operations.length, 3);
  assert.deepEqual(operations, Array(3).fill(operations[0]));
  assert.ok(operations[0].clientRequestId);
  await menu.click();
  const delivered = page.waitForResponse(res => res.request().method() === "GET"
    && new URL(res.url()).pathname === sessionsPath);
  releaseList.resolve();
  await delivered;
  await drawer.getByText("正在加载会话", { exact: true }).waitFor({ state: "hidden" });
  await drawer.getByRole("button", { name: "一二三四五六七八九十甲乙...", exact: true }).waitFor();
  await page.keyboard.press("Escape");
  await drawer.waitFor({ state: "hidden" });

  await page.goto(secondary + "/chat/");
  await page.getByText("总价", { exact: true }).waitFor();
  const isHistory = res => /\/sessions\/[^/]+\/messages$/.test(new URL(res.url()).pathname);
  const settledHistory = page.waitForResponse(isHistory);
  console.log("BROWSER_PARTIAL");
  await page.getByText("总价不是100元", { exact: true }).waitFor();
  await settledHistory;
  const resumedHistory = page.waitForResponse(isHistory);
  await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent("pageshow", { persisted: true })));
  assert.equal((await resumedHistory).status(), 200, "An idle restored page must re-read server history");
  assert.equal(operations.length, 3, "switching JARs resumes, never resubmits");
  await checkRetryAcrossDevices(page);
  await checkStreamDisplay(page);
  await checkUnconfirmedSendAfterRestore(page);
  await checkHistoryWindow(page);
  await checkSessionOrdering(page);
  await checkChatInputs(page);
  if (process.env.CHAT_TEST_INPUTS === "1") {
    await checkCompaction(page);
    await checkGeneratedImage(page, primary, secondary);
  }
  const peer = await context.newPage();
  peer.on("pageerror", error => errors.push(error.message));
  await peer.goto(page.url());
  const reply = peer.locator("[data-message-id]").first();
  await reply.waitFor({ state: "attached" });
  // Simulate a suspended tab that missed a change of identity. Never send its cached bearer.
  await peer.route("**/user/h5/session", route => route.fulfill({
    json: { code: "OK", data: { userId: "different-user", accessToken: "different-token" } },
  }), { times: 1 });
  let staleReads = 0;
  const countReads = req => { if (new URL(req.url()).pathname.startsWith(sessionsPath)) staleReads++; };
  peer.on("request", countReads);
  await peer.evaluate(() => window.dispatchEvent(new PageTransitionEvent("pageshow", { persisted: true })));
  await peer.getByRole("heading", { name: "登录" }).waitFor();
  peer.off("request", countReads);
  assert.equal(staleReads, 0);
  assert.equal(await reply.count(), 0);
  await peer.reload();
  await reply.waitFor({ state: "attached" });
  await menu.click();
  await drawer.waitFor();
  const signedOut = page.waitForResponse("**/user/h5/logout");
  await drawer.getByRole("button", { name: "退出登录", exact: true }).click();
  assert.equal((await signedOut).status(), 200);
  await peer.getByRole("heading", { name: "登录" }).waitFor();
  assert.equal(await reply.count(), 0);
  await peer.close();
  console.log("Browser: logout clears a second tab, restored tabs verify identity before reading history.");
  await page.getByRole("heading", { name: "登录" }).waitFor();
  await page.reload();
  await page.getByRole("heading", { name: "登录" }).waitFor();
  const replies = await browser.newPage({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });
  replies.setDefaultTimeout(16000);
  replies.on("pageerror", error => errors.push(error.message));
  await checkReplies(replies, primary);
  await replies.close();
  assert.deepEqual(errors, []);
  console.log("Browser: login, delayed list, circular send/stop, IME, ambiguous send replay, latest retry target, cross-JAR and idle-page resume, logout.");
} finally {
  await browser.close();
}
