import assert from "node:assert/strict";
import { createRequire } from "node:module";
import { pathToFileURL } from "node:url";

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
  await button.waitFor();
  const { width, height, radius } = await button.evaluate(element => {
    const { width, height } = element.getBoundingClientRect();
    return { width, height, radius: getComputedStyle(element).borderTopLeftRadius };
  });
  assert.equal(width, height, "The action must remain a circle in both run states");
  assert.ok(width >= 44 && (/infinity/i.test(radius) || parseFloat(radius) >= width / 2), radius);
}

try {
  const context = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });
  const page = await context.newPage();
  page.setDefaultTimeout(16_000);
  const operations = [];
  const errors = [];
  const sessionsPath = "/api/chat/h5/sessions";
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
    if (req.method() === "POST" && /\/sessions\/[^/]+\/runs$/.test(new URL(req.url()).pathname)) {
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
  await page.getByRole("button", { name: "登录", exact: true }).click();
  await listRequested;
  await firstList.promise;
  const menu = page.getByRole("button", { name: "会话", exact: true });
  const drawer = page.getByRole("dialog");
  await menu.click();
  await drawer.getByRole("button", { name: "新建会话", exact: true }).click();
  const input = page.getByRole("textbox", { name: "消息", exact: true });
  await input.waitFor();
  await menu.click();
  const delivered = page.waitForResponse(res => res.request().method() === "GET"
    && new URL(res.url()).pathname === sessionsPath);
  releaseList.resolve();
  await delivered;
  await drawer.getByText("正在加载会话", { exact: true }).waitFor({ state: "hidden" });
  await drawer.getByRole("button", { name: "新会话", exact: true }).waitFor();
  await page.keyboard.press("Escape");
  await drawer.waitFor({ state: "hidden" });
  await input.fill("你好");
  await input.dispatchEvent("keydown", { key: "Enter", isComposing: true, keyCode: 229 });
  await input.press("End");
  await input.press("Enter");
  assert.match(await input.inputValue(), /\n/);
  assert.equal(operations.length, 0, "IME and native newline must not submit");
  const send = page.getByRole("button", { name: "发送", exact: true });
  await roundAction(send);
  await send.click();
  await roundAction(page.getByRole("button", { name: "停止", exact: true }));
  await page.getByText("总价", { exact: true }).waitFor();
  assert.equal(operations.length, 1);
  assert.ok(operations[0].clientRequestId);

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
  assert.equal(operations.length, 1, "switching JARs resumes, never resubmits");
  await menu.click();
  await drawer.waitFor();
  await drawer.getByRole("button", { name: "退出登录", exact: true }).click();
  await page.getByRole("heading", { name: "登录" }).waitFor();
  await page.reload();
  await page.getByRole("heading", { name: "登录" }).waitFor();
  assert.deepEqual(errors, []);
  console.log("Browser: login, delayed list, circular send/stop, IME, one tap/one run, cross-JAR and idle-page resume, logout.");
} finally {
  await browser.close();
}
