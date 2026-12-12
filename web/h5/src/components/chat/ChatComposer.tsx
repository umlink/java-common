import { useRef } from "react";
import type { ChatInputs } from "@/hooks/useChatInputs";
import type { ChatApi } from "@/api/chat";
import { acceptedFiles, documentNotice, effortName } from "@/state/chatInputs";
import { ContextUsage } from "./ContextUsage";
import { Attachment } from "./Attachment";
import type { FormEvent, KeyboardEvent } from "react";
import { Menu } from "@base-ui/react/menu";
import { Select } from "@base-ui/react/select";
import { ArrowUp, Check, ChevronDown, ImagePlus, LoaderCircle, Paperclip, Plus, Square, X } from "lucide-react";
import { InputGroup, InputGroupAddon, InputGroupButton, InputGroupTextarea } from "@/components/ui/input-group";

interface Props {
  inputs: ChatInputs;
  api: ChatApi;
  sessionId: string | null;
  draft: string;
  onDraft: (value: string) => void;
  onSend: () => void;
  onStop: () => void;
  sending: boolean;
  active: boolean;
  stopping: boolean;
  retrySend: boolean;
  disabled: boolean;
}
const desktopKeyboard = "(min-width: 48rem) and (hover: hover) and (pointer: fine)";
function Picker({ label, options, current, onSelect, locked, inherited }: {
  label: string; options: { label: string; value: string }[]; current: string;
  onSelect: (value: string) => void; locked: boolean; inherited?: boolean;
}) {
  return (
    <Select.Root disabled={locked} value={inherited ? null : current} items={options}
      onValueChange={value => { if (value !== null) onSelect(value); }}>
      <Select.Trigger aria-label={label}
        render={<InputGroupButton variant="outline" size="sm" className="h-8 min-w-0 shrink gap-1 px-2 text-xs" />}>
        <Select.Value className="max-w-24 truncate" placeholder={options.find(o => o.value === current)?.label ?? "请重选"} />
        <Select.Icon><ChevronDown aria-hidden="true" className="size-3" /></Select.Icon>
      </Select.Trigger>
      <Select.Portal>
        <Select.Positioner side="top" sideOffset={6} align="start" alignItemWithTrigger={false} className="z-20">
          <Select.Popup className="min-w-32 max-w-[var(--available-width)] rounded-lg border border-border bg-popover p-1 text-sm text-popover-foreground shadow-md">
            {options.map(option => (
              <Select.Item key={option.value} value={option.value}
                className="flex min-h-11 cursor-default items-center justify-between gap-3 rounded-md px-2
                  outline-none data-highlighted:bg-accent data-highlighted:text-accent-foreground">
                <Select.ItemText className="min-w-0 [overflow-wrap:anywhere]">{option.label}</Select.ItemText>
                <Select.ItemIndicator><Check aria-hidden="true" className="size-4" /></Select.ItemIndicator>
              </Select.Item>
            ))}
          </Select.Popup>
        </Select.Positioner>
      </Select.Portal>
    </Select.Root>
  );
}

function ComposerActions({ inputs, locked, upload }: {
  inputs: ChatInputs; locked: boolean; upload?: () => void;
}) {
  if (inputs.imageMode) {
    return <InputGroupButton size="sm" variant="outline" disabled={locked} onClick={inputs.toggleImage}
      aria-label="退出生图">生图<X /></InputGroupButton>;
  }
  if (!inputs.imageModels.length) {
    return upload && <InputGroupButton variant="outline" size="icon-sm" aria-label="添加附件"
      disabled={locked || !!inputs.failed} onClick={upload}><Plus /></InputGroupButton>;
  }
  const item = "flex min-h-11 items-center gap-2 rounded-md px-3 outline-none data-highlighted:bg-accent data-disabled:opacity-50";
  return (
    <Menu.Root>
      <Menu.Trigger disabled={locked} aria-label="更多操作"
        render={<InputGroupButton variant="outline" size="icon-sm" />}><Plus /></Menu.Trigger>
      <Menu.Portal>
        <Menu.Positioner side="top" align="start" sideOffset={6} className="z-20">
          <Menu.Popup className="rounded-lg border bg-popover p-1 text-sm text-popover-foreground shadow-md">
            {upload && <Menu.Item className={item} disabled={!!inputs.failed} onClick={upload}>
              <Paperclip className="size-4" />添加附件</Menu.Item>}
            <Menu.Item className={item} onClick={inputs.toggleImage}>
              <ImagePlus className="size-4" />生成图片</Menu.Item>
          </Menu.Popup>
        </Menu.Positioner>
      </Menu.Portal>
    </Menu.Root>
  );
}

export function ChatComposer({ api, sessionId, inputs, draft, onDraft, onSend, onStop, sending, active, stopping, retrySend, disabled }: Props) {
  const picker = useRef<HTMLInputElement>(null);
  const { model, files, uploading } = inputs;
  const locked = sending || active || disabled || retrySend || uploading;
  const accept = acceptedFiles(model);
  const notice = documentNotice(model, files);
  const canSend = !sending && !active && !disabled && (retrySend ||
    (inputs.ready && inputs.sendOptions && Boolean(draft.trim() || files.length)));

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
    <form onSubmit={submit}
      onDragOver={e => e.preventDefault()}
      onDrop={e => {
        e.preventDefault();
        if (!locked) void inputs.upload(Array.from(e.dataTransfer.files));
      }} data-slot="chat-composer" className="pointer-events-auto mx-auto w-full max-w-3xl"
      aria-label="发送消息" aria-busy={sending}>
      {inputs.failed && <div role="alert" className="mb-2 flex items-center gap-2 text-sm">
        <span className="max-h-16 min-w-0 flex-1 overflow-y-auto [overflow-wrap:anywhere]">{inputs.failed}</span>
        <InputGroupButton variant="outline" size="sm" onClick={inputs.dismissFailed}>移除未上传项</InputGroupButton>
      </div>}
      {inputs.error && <div role="alert" className="mb-2 text-sm">{inputs.error}</div>}
      {!inputs.error && !retrySend && notice && (
        <div role="status" className="mb-2 text-sm text-muted-foreground [overflow-wrap:anywhere]">{notice}</div>
      )}
      <input type="file" hidden multiple ref={picker} accept={accept} disabled={!accept || locked || !!inputs.failed}
        onChange={e => {
          void inputs.upload(Array.from(e.target.files ?? []));
          e.target.value = "";
        }} />
      <InputGroup>
        {(files.length > 0 || uploading) && <InputGroupAddon align="block-start" className="min-w-0 overflow-x-auto">
          {files.map(file => <Attachment key={file.id} api={api} file={file}
            onRemove={locked ? undefined : () => inputs.remove(file.id)} />)}
          {uploading && <span role="status" className="shrink-0">上传中…</span>}
        </InputGroupAddon>}
        <InputGroupTextarea value={draft} onChange={event => onDraft(event.target.value)}
          onPaste={e => {
            if (!e.clipboardData.files.length) return;
            e.preventDefault();
            if (!locked) void inputs.upload(Array.from(e.clipboardData.files));
          }}
          onKeyDown={handleKey} aria-label="消息" placeholder={inputs.imageMode ? "描述要生成的图片（1 张）" : "输入消息"} enterKeyHint="enter" rows={1}
          className="min-h-12 max-h-28 overflow-y-auto overscroll-contain px-4 pt-3 pb-2"
          readOnly={retrySend || sending} disabled={disabled && !retrySend} />
        <InputGroupAddon align="block-end">
          <div className="mr-auto flex min-w-0 items-center gap-1">
            <ComposerActions inputs={inputs} locked={locked} upload={accept ? () => picker.current?.click() : undefined} />
            {inputs.models.length > 0 && <Picker label={inputs.imageMode ? "生图模型" : "模型"} inherited={inputs.inherited} current={model?.modelId ?? ""} locked={locked}
              options={inputs.models.map(m => ({ value: m.modelId, label: inputs.imageMode ? m.displayName + " · " + m.provider : m.displayName }))}
              onSelect={id => inputs.select(id, inputs.effort)} />}
            {model && model.reasoningEfforts.length > 0 && <Picker label="思考等级" inherited={inputs.inherited} current={inputs.effort} locked={locked}
              options={["", ...model.reasoningEfforts].map(value => ({ value, label: effortName(value) }))}
              onSelect={effort => inputs.select(model.modelId, effort)} />}
          </div>
          {sessionId && model && !inputs.imageMode && (
            <ContextUsage key={model.modelVersion} api={api} sessionId={sessionId} model={model} active={active} />
          )}
          {active
            ? <InputGroupButton type="button" variant="default" size="icon-sm"
                aria-label={stopping ? "正在停止" : "停止"} aria-busy={stopping} disabled={stopping}
                className="size-11" onClick={onStop}>
                {stopping ? <LoaderCircle aria-hidden="true" className="motion-safe:animate-spin" /> : <Square aria-hidden="true" />}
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
