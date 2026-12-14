import assert from "node:assert/strict";
import { getEventListeners } from "node:events";
import test from "node:test";
import { restoreSession } from "../src/api/auth.ts";
import { requestSignal } from "../src/api/http.ts";

test("session restore and cancellation work without AbortSignal.any", async t => {
  const any = AbortSignal.any;
  t.after(() => { AbortSignal.any = any; });
  AbortSignal.any = undefined;

  const session = { userId: "demo", accessToken: "fixture" };
  const fetch = t.mock.method(globalThis, "fetch", async () => Response.json({ code: "OK", data: session }));
  const owner = new AbortController();
  assert.deepEqual(await restoreSession(owner.signal), session);
  const [url, init] = fetch.mock.calls[0].arguments;
  assert.equal(url, "/api/user/h5/session");
  assert.equal(init.signal.aborted, false);
  owner.abort();
  assert.equal(init.signal.reason, owner.signal.reason);
  assert.equal(requestSignal(owner.signal).reason, owner.signal.reason);

  const active = new AbortController();
  const deadline = new AbortController();
  t.mock.method(AbortSignal, "timeout", () => deadline.signal);
  const combined = requestSignal(active.signal);
  deadline.abort(new DOMException("expired", "TimeoutError"));
  assert.equal(combined.reason, deadline.signal.reason);
  assert.equal(active.signal.aborted, false);
  assert.equal(getEventListeners(active.signal, "abort").length, 0);
});
