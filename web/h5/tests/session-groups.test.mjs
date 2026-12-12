import assert from "node:assert/strict";
import test from "node:test";
import { groupSessions, replyTime } from "../src/components/chat/sessionGroups.ts";

const make = (id, updatedAt) => ({ id, updatedAt, createdAt: updatedAt, title: id });
const labels = (items, now) => groupSessions(items, now).map(g => [g.label, ...g.items.map(v => v.id)]);
const local = (day) => new Date(2026, 11, day, 12).toISOString();

test("groups by device calendar bounds without changing supplied cursor or group ordering", () => {
  const now = new Date(2026, 11, 31, 20);
  const items = [
    make("today", local(31)), make("w1", local(30)), make("w6", local(25)),
    make("d7", local(24)), make("d29", local(2)), make("older", local(1)),
  ];
  assert.deepEqual(labels(items, now), [
    ["今天", "today"], ["7 天内", "w1", "w6"], ["30 天内", "d7", "d29"], ["2026 年 12 月", "older"],
  ]);
  assert.equal(items[0].updatedAt, local(31));
});

test("mapper LocalDateTime is explicitly UTC, not interpreted as the browser time zone", () => {
  const point = new Date("2026-12-12T00:30:00Z");
  assert.deepEqual(labels([make("offsetless", "2026-12-12T00:30:00"),
    make("explicit", "2026-12-12T08:30:00+08:00")], point),
  [["今天", "offsetless", "explicit"]]);
});

test("unreadable and future timestamps fall back to one honest list", () => {
  const point = new Date(2026, 11, 31, 20);
  for (const invalid of ["2026-12-31", "not-a-date", local(32)]) {
    assert.deepEqual(labels([make("real", local(31)), make("fallback", invalid)], point),
      [[null, "real", "fallback"]]);
  }
  assert.deepEqual(groupSessions([], point), []);
});

test("reply time uses the device calendar, rejects impossible dates and reads old UTC values", () => {
  const now = new Date(2026, 11, 12, 23, 15);
  const iso = new Date(2026, 11, 12, 23, 13, 8).toISOString();
  assert.equal(replyTime(iso.slice(0, -1), now).label, "23:13");
  assert.equal(replyTime(iso, now).full, "2026-12-12 23:13:08");
  assert.equal(replyTime(new Date(2026, 11, 11, 23, 13).toISOString(), now).label, "12-11 23:13");
  assert.equal(replyTime(new Date(2025, 11, 11, 23, 13).toISOString(), now).label, "2025-12-11 23:13");
  assert.equal(replyTime("2026-12-13T07:13:08+08:00").iso, "2026-12-12T23:13:08.000Z");
  for (const bad of [undefined, null, "invalid", "2026-02-30T12:12:12", "2026-02-29T00:00:00Z", "2026-12-11T24:00:00"]) {
    assert.equal(replyTime(bad), null);
  }
});
