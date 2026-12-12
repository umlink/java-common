import type { Session } from "@/types/chat";

type Group = { label: string | null; items: Session[] };

const DAY_MS = 86_400_000;
const NO_OFFSET = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?$/;
const WITH_OFFSET = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?(?:Z|[+-]\d{2}:\d{2})$/;

function sessionDate(value: string): Date | null {
  // The ChatMapper writes updated_at with UTC_TIMESTAMP and exposes a LocalDateTime.
  const source = NO_OFFSET.test(value) ? value + "Z" : WITH_OFFSET.test(value) ? value : null;
  if (source === null) return null;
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
