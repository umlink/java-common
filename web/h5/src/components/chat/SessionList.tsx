import { Plus } from "lucide-react";
import { Button } from "@/components/ui/button";
import type { Session } from "@/types/chat";
import { groupSessions } from "./sessionGroups";

interface Props {
  items: Session[];
  selected: string | null;
  loading: boolean;
  hasMore: boolean;
  creating: boolean;
  create: () => void;
  select: (id: string) => void;
  more: () => void;
}

export function SessionList({ items, selected, loading, hasMore, creating, create, select, more }: Props) {
  return (
    <nav aria-label="会话列表" className="flex min-h-0 min-w-0 flex-1 flex-col gap-4">
      <Button className="min-h-11 justify-start" variant="outline"
        onClick={create} disabled={creating}>
        <Plus data-icon="inline-start" aria-hidden="true" /> 新建会话
      </Button>
      <div className="min-h-0 flex-1 overflow-y-auto overscroll-contain">
        {loading && <p role="status" className="px-2.5 text-sm text-muted-foreground">正在加载会话</p>}
        {groupSessions(items).map(group => (
          <section key={group.label ?? "all"} aria-label={group.label ?? undefined} className="not-first:mt-5">
            {group.label && <h3 className="mb-1.5 px-2.5 text-xs font-medium text-muted-foreground">{group.label}</h3>}
            <ul className="space-y-1">
              {group.items.map(item => (
                <li key={item.id}>
                  <Button variant={item.id === selected ? "secondary" : "ghost"}
                    aria-current={item.id === selected}
                    className="min-h-11 w-full justify-start"
                    onClick={() => select(item.id)}>
                    <span className="truncate">{item.title || "新会话"}</span>
                  </Button>
                </li>
              ))}
            </ul>
          </section>
        ))}
        {hasMore && <Button variant="ghost" className="mt-2 min-h-11 w-full" onClick={more}>
          加载更多会话
        </Button>}
      </div>
    </nav>
  );
}
