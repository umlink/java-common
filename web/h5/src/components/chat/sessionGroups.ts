import type { Session } from "@/types/chat";

type Group = { label: string | null; items: Session[] };

const DAY_MS = 86_400_000;
const NO_OFFSET = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?$/;
const WITH_OFFSET = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?(?:Z|[+-]\d{2}:\d{2})$/;

function sessionDate(value: string): Date | null {
  // The ChatMapper writes updated_at with UTC_TIMESTAMP and exposes a LocalDateTime.
  const source = NO_OFFSET.test(value) ? value + "Z" : WITH_OFFSET.test(value) ? value : null;
  if (source === null || value.slice(11, 13) === "24") return null;
  const calendar = new Date(value.slice(0, 10) + "T00:00:00Z");
  if (!Number.isFinite(calendar.getTime()) || calendar.toISOString().slice(0, 10) !== value.slice(0, 10)) return null;
  const result = new Date(source);
  return Number.isFinite(result.getTime()) ? result : null;
}

function localCalendarDay(value: Date) {
  return Date.UTC(value.getFullYear(), value.getMonth(), value.getDate()) / DAY_MS;
}

function dateLabel(date: Date, days: number): string {
  if (days === 0) return "今天";
  if (days <= 6) return "7 天内";
  if (days <= 29) return "30 天内";
  return date.getFullYear() + " 年 " + (date.getMonth() + 1) + " 月";
}

export function groupSessions(items: Session[], now = new Date()): Group[] {
  const groups = new Map<string, Session[]>();
  const today = localCalendarDay(now);
  for (const item of items) {
    const date = sessionDate(item.updatedAt);
    if (!date) return [{ label: null, items }];
    const days = today - localCalendarDay(date);
    if (days < 0) return [{ label: null, items }];

    const label = dateLabel(date, days);
    const current = groups.get(label);
    if (current) current.push(item);
    else groups.set(label, [item]);
  }
  return Array.from(groups, ([label, items]) => ({ label, items }));
}

export function replyTime(value?: string | null, now = new Date()) {
  const date = value && sessionDate(value);
  if (!date) return null;
  const pad = (number: number) => String(number).padStart(2, "0");
  const clock = pad(date.getHours()) + ":" + pad(date.getMinutes());
  const day = pad(date.getMonth() + 1) + "-" + pad(date.getDate()) + " " + clock;
  const full = date.getFullYear() + "-" + day;
  const label = localCalendarDay(now) === localCalendarDay(date) ? clock
    : date.getFullYear() === now.getFullYear() ? day : full;
  return { label, full: full + ":" + pad(date.getSeconds()), iso: date.toISOString() };
}
