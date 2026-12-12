import type { FormEvent, KeyboardEvent } from "react";
import { Select } from "@base-ui/react/select";
import { ArrowUp, Check, ChevronDown, Plus, Square } from "lucide-react";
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
const modelOptions = ["Flash", "Pro", "Lite"];
const reasoningOptions = ["推理 · 低", "推理 · 中", "推理 · 高"];

function PreviewSelect({ label, options, initial }: { label: string; options: string[]; initial: string }) {
  return (
    <Select.Root defaultValue={initial} items={options.map(value => ({ value, label: value }))}>
      <Select.Trigger aria-label={label}
        render={<InputGroupButton variant="outline" size="sm" className="h-8 gap-1 px-2 text-xs" />}>
        <Select.Value />
        <Select.Icon><ChevronDown aria-hidden="true" className="size-3" /></Select.Icon>
      </Select.Trigger>
      <Select.Portal>
        <Select.Positioner side="top" sideOffset={6} align="start" alignItemWithTrigger={false} className="z-20">
          <Select.Popup className="min-w-32 rounded-lg border border-border bg-popover p-1 text-sm text-popover-foreground shadow-md">
            {options.map(option => (
              <Select.Item key={option} value={option}
                className="flex min-h-11 cursor-default items-center justify-between gap-3 rounded-md px-2
                  outline-none data-highlighted:bg-accent data-highlighted:text-accent-foreground">
                <Select.ItemText>{option}</Select.ItemText>
                <Select.ItemIndicator><Check aria-hidden="true" className="size-4" /></Select.ItemIndicator>
              </Select.Item>
            ))}
          </Select.Popup>
        </Select.Positioner>
      </Select.Portal>
    </Select.Root>
  );
}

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
    <form onSubmit={submit} data-slot="chat-composer" className="pointer-events-auto mx-auto w-full max-w-3xl"
      aria-label="发送消息" aria-busy={sending}>
      <InputGroup>
        <InputGroupTextarea value={draft} onChange={event => onDraft(event.target.value)}
          onKeyDown={handleKey} aria-label="消息" placeholder="输入消息" enterKeyHint="enter" rows={1}
          className="min-h-12 max-h-28 overflow-y-auto overscroll-contain px-4 pt-3 pb-2"
          readOnly={retrySend || sending} disabled={disabled && !retrySend} />
        <InputGroupAddon align="block-end">
          <div className="mr-auto flex items-center gap-1">
            <InputGroupButton variant="outline" size="icon-sm" aria-label="添加附件" disabled><Plus /></InputGroupButton>
            <PreviewSelect label="模型预览" options={modelOptions} initial="Flash" />
            <PreviewSelect label="推理强度预览" options={reasoningOptions} initial="推理 · 中" />
          </div>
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
