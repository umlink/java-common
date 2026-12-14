import assert from "node:assert/strict";

export async function checkSessionOrdering(page) {
  const now = Date.now();
  const date = days => new Date(now - days * 86_400_000).toISOString();
  const sessions = ["A", "B", "C", "D"].map((tag, index) => ({
    id: tag, title: "排序会话 " + tag, createdAt: date(45), updatedAt: date([2, 9, 31, 40][index]),
  }));
  let remoteUpdated = false;
  let localUpdated = false;
  let headReads = 0;
  await page.route(url => url.pathname === "/api/chat/h5/sessions", route => {
    const cursor = new URL(route.request().url()).searchParams.get("beforeId");
    const [a, b, c, d] = sessions;
    let pageData;
    if (cursor === "B") pageData = { sessions: [c], next: c };
    else if (cursor === "C") pageData = { sessions: [d], next: null };
    else {
      headReads++;
      const newestB = remoteUpdated ? { ...b, updatedAt: date(0) } : b;
      const latestA = localUpdated ? { ...a, updatedAt: new Date(now + 1).toISOString() } : a;
      pageData = remoteUpdated && !localUpdated
        ? { sessions: [newestB, a], next: a }
        : { sessions: [latestA, newestB], next: newestB };
    }
    return route.fulfill({ json: { code: "OK", data: { sessions: pageData.sessions,
      nextBeforeId: pageData.next?.id ?? null, nextBeforeUpdatedAt: pageData.next?.updatedAt ?? null } } });
  });
  await page.route("**/sessions/*/messages?*", route => {
    const id = new URL(route.request().url()).pathname.split("/").at(-2);
    const body = id === "B" && remoteUpdated ? "B 在另一端收到的新正文" : id + " 的正文";
    return route.fulfill({ json: { code: "OK", data: { messages: [{
      id: id + "-reply", role: "assistant", body, messageSeq: 1, createdAt: date(2), runId: null,
      status: null, snapshotSeq: null,
    }], activeRun: null, nextBeforeMessageSeq: null } } });
  });

  await page.setViewportSize({ width: 1024, height: 844 });
  await page.reload();
  const list = page.getByRole("navigation", { name: "会话列表" });
  const row = tag => list.getByRole("button", { name: "排序会话 " + tag, exact: true });
  await page.getByText("A 的正文", { exact: true }).waitFor();
  await list.getByRole("button", { name: "加载更多会话" }).click();
  await row("C").waitFor();
  await row("B").click();
  await page.getByText("B 的正文", { exact: true }).waitFor();

  remoteUpdated = true;
  await page.evaluate(() => window.dispatchEvent(new Event("pageshow")));
  await page.getByText("B 在另一端收到的新正文", { exact: true }).waitFor();
  await list.getByRole("region", { name: "今天", exact: true }).getByText("排序会话 B").waitFor();
  assert.deepEqual(await list.locator("li").allTextContents(), ["排序会话 B", "排序会话 A", "排序会话 C"]);
  assert.equal(await row("B").getAttribute("aria-current"), "true");
  await list.getByRole("button", { name: "加载更多会话" }).click();
  await row("D").waitFor();

  await row("A").click();
  await page.getByText("A 的正文", { exact: true }).waitFor();
  const accepted = { runId: "reordered-write", userMessageId: "write-user", assistantMessageId: "write-reply" };
  await page.route("**/sessions/A/runs", route => {
    localUpdated = true;
    return route.fulfill({ status: 202, json: { code: "OK", data: { ...accepted, status: "PENDING" } } });
  });
  await page.route("**/runs/reordered-write", route => route.fulfill({ json: { code: "OK", data: {
    ...accepted, status: "COMPLETED", text: "A 的新正文", deliveryMode: "STREAM", snapshotSeq: 1, errorCode: null,
  } } }));
  const readsBefore = headReads;
  await page.getByRole("textbox", { name: "消息" }).fill("本地排序检查");
  await page.getByRole("button", { name: "发送", exact: true }).click();
  await page.getByText("A 的新正文", { exact: true }).waitFor();
  await list.getByRole("region", { name: "今天", exact: true }).getByText("排序会话 A").waitFor();
  assert.deepEqual(await list.locator("li").allTextContents(),
    ["排序会话 A", "排序会话 B", "排序会话 C", "排序会话 D"]);
  assert.ok(headReads > readsBefore);
  await page.route("**/sessions/B/rename", route => {
    const { title } = route.request().postDataJSON();
    assert.equal(title, "新的会话名称");
    return route.fulfill({ json: { code: "OK", data: { ...sessions[1], title } } });
  });
  await page.route("**/sessions/B/delete", route => route.fulfill({ json: { code: "OK", data: null } }));
  await list.getByRole("button", { name: "管理会话 排序会话 B" }).click();
  await page.getByRole("menuitem", { name: "重命名" }).click();
  await page.getByRole("textbox", { name: "会话名称" }).fill("新的会话名称");
  await page.getByRole("button", { name: "保存", exact: true }).click();
  await list.getByRole("button", { name: "管理会话 新的会话名称" }).click();
  await page.getByRole("menuitem", { name: "删除" }).click();
  await page.getByRole("button", { name: "确认删除" }).click();
  await list.getByText("新的会话名称", { exact: true }).waitFor({ state: "hidden" });
  assert.equal(await row("A").getAttribute("aria-current"), "true");
  console.log("Browser: rename and delete preserve the other selected session.");
  // A remote burst may replace an entire page after all older pages were loaded.
  const incoming = ["E", "F", "G"].map((id, i) => ({
    id, title: "排序会话 " + id, createdAt: date(4), updatedAt: date(i - 4),
  }));
  await page.route(url => url.pathname === "/api/chat/h5/sessions", route => {
    const more = new URL(route.request().url()).searchParams.get("beforeId") === "F";
    const rows = more ? [incoming[2], { ...sessions[0], updatedAt: new Date(now + 1).toISOString() }] : incoming.slice(0, 2);
    return route.fulfill({ json: { code: "OK", data: { sessions: rows,
      nextBeforeId: rows[1].id, nextBeforeUpdatedAt: rows[1].updatedAt } } });
  });
  await page.evaluate(() => window.dispatchEvent(new Event("pageshow")));
  await row("E").waitFor();
  const load = list.getByRole("button", { name: "加载更多会话" });
  assert.equal(await load.count(), 1, "A fresh first page must reopen pagination when history has a gap");
  await load.click();
  await row("G").waitFor();
  assert.equal(await row("A").getAttribute("aria-current"), "true");
  assert.equal(await row("D").count(), 1);
  console.log("Browser: a new remote page restores the cursor without losing older loaded sessions.");

  // Page with the old cursor during a refresh, then deliver the obsolete last page after the new head.
  const head = Promise.withResolvers();
  const tail = Promise.withResolvers();
  const newest = ["H", "I", "J"].map((id, i) => ({
    id, title: "排序会话 " + id, createdAt: date(4), updatedAt: date(i - 7),
  }));
  await page.route(url => url.pathname === "/api/chat/h5/sessions", async route => {
    const cursor = new URL(route.request().url()).searchParams.get("beforeId");
    if (!cursor) await head.promise;
    if (cursor === "A") await tail.promise;
    let rows = newest.slice(0, 2);
    if (cursor === "A") rows = sessions.slice(2);
    if (cursor === "I") rows = [newest[2], incoming[0]];
    const next = cursor === "A" ? null : rows[1];
    return route.fulfill({ json: { code: "OK", data: { sessions: rows,
      nextBeforeId: next?.id ?? null, nextBeforeUpdatedAt: next?.updatedAt ?? null } } });
  });
  const refreshing = page.waitForRequest("**/h5/sessions?size=20");
  await page.evaluate(() => window.dispatchEvent(new Event("pageshow")));
  await refreshing;
  const late = page.waitForRequest("**/h5/sessions?*beforeId=A");
  await load.click();
  const olderRequest = await late;
  head.resolve();
  await row("H").waitFor();
  tail.resolve();
  await (await olderRequest.response()).finished();
  await load.click();
  await row("J").waitFor();
  assert.equal(await row("E").count(), 1);
  console.log("Browser: a late last page cannot discard the replacement cursor.");

  await page.route("**/sessions/A/messages?*", route => route.fulfill({ status: 404, json: { code: "NOT_FOUND" } }));
  await page.route(url => url.pathname === "/api/chat/h5/sessions", route => route.fulfill({
    json: { code: "OK", data: { sessions: sessions.slice(2), nextBeforeId: null, nextBeforeUpdatedAt: null } },
  }));
  await page.getByRole("textbox", { name: "消息" }).fill("跨端删除前的本地草稿");
  await page.evaluate(() => window.dispatchEvent(new Event("pageshow")));
  await page.getByText("会话已删除或不可用").waitFor();
  await row("A").waitFor({ state: "hidden" });
  await page.getByText("跨端删除前的本地草稿").waitFor();
  assert.equal(await page.getByText("A 的新正文", { exact: true }).count(), 0);
  await row("C").click();
  await page.getByText("C 的正文").waitFor();
  console.log("Browser: remote deletion drops cached reply but preserves local draft.");
  await page.setViewportSize({ width: 390, height: 844 });
}
