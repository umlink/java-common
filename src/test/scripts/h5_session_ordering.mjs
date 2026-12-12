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
  await page.setViewportSize({ width: 390, height: 844 });
}
