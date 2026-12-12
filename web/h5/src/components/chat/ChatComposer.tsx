import type { FormEvent, KeyboardEvent } from "react";
import { ArrowUp, Square } from "lucide-react";
import { InputGroup, InputGroupAddon, InputGroupButton, InputGroupTextarea } from "@/components/ui/input-group";

interface Props {
  draft: string;
  onDraft: (value: string) => void;
  onSend: () => void;
  onStop: () => void;
  sending: boolean;
  active: boolean;
  retrySend: boolean;
  disabled: boolean;
}
const desktopKeyboard = "(min-width: 48rem) and (hover: hover) and (pointer: fine)";

export function ChatComposer({ draft, onDraft, onSend, onStop, sending, active, retrySend, disabled }: Props) {
  const canSend = !sending && !active && !disabled && draft.trim() !== "";

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (canSend) onSend();
  }

  function handleKey(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key !== "Enter" || event.shiftKey || event.nativeEvent.isComposing
        || event.nativeEvent.keyCode === 229 || !window.matchMedia(desktopKeyboard).matches) return;
    event.preventDefault();
    if (canSend) onSend();
  }

  return (
    <form onSubmit={submit} className="mx-auto w-full max-w-3xl"
      aria-label="发送消息" aria-busy={sending}>
      <InputGroup>
        <InputGroupTextarea value={draft} onChange={event => onDraft(event.target.value)}
          onKeyDown={handleKey} aria-label="消息" placeholder="输入消息" enterKeyHint="enter" rows={1}
          className="max-h-28 overflow-y-auto overscroll-contain p-3"
          readOnly={retrySend || sending} disabled={disabled && !retrySend} />
        <InputGroupAddon align="block-end" className="justify-end">
          {active
            ? <InputGroupButton type="button" variant="default" size="icon-sm"
                aria-label="停止" className="size-11" onClick={onStop}>
                <Square aria-hidden="true" />
              </InputGroupButton>
            : <InputGroupButton type="submit" variant="default" size={retrySend ? "sm" : "icon-sm"}
                aria-label={retrySend ? "重试发送" : "发送"}
                className={retrySend ? "min-h-11" : "size-11"} disabled={!canSend}>
                {retrySend ? "重试发送" : <ArrowUp aria-hidden="true" />}
              </InputGroupButton>}
        </InputGroupAddon>
      </InputGroup>
    </form>
  );
}
