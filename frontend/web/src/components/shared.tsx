import { useEffect, useRef, type ReactNode } from 'react'
import { ChevronLeft, ChevronRight, Inbox, X } from 'lucide-react'
import { Button } from './ui/button'

export function Notice({ error, retry }: { error?: string; retry?: () => void }) {
  if (!error) return <div className="skeleton" aria-label="正在加载" />
  return (
    <div className="notice" role="alert">
      {error}
      {retry && (
        <Button variant="outline" size="sm" onClick={retry}>
          重试
        </Button>
      )}
    </div>
  )
}

export function Empty({ text = '没有符合条件的记录' }: { text?: string }) {
  return (
    <div className="empty">
      <Inbox size={28} />
      {text}
    </div>
  )
}

export function Modal({
  title,
  close,
  children,
  locked = false,
}: {
  title: string
  close: () => void
  children: ReactNode
  locked?: boolean
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const el = dialog.current!
    el.showModal()
    return () => el.close()
  }, [])
  return (
    <dialog
      ref={dialog}
      aria-label={title}
      onCancel={(e) => {
        e.preventDefault()
        if (!locked) close()
      }}
    >
      <div className="modal-title">
        <h2>{title}</h2>
        <Button variant="ghost" size="icon-sm" aria-label="关闭" disabled={locked} onClick={close}>
          <X />
        </Button>
      </div>
      {children}
    </dialog>
  )
}

export function Pager({
  page,
  total,
  size = 20,
  change,
}: {
  page: number
  total: number
  size?: number
  change: (n: number) => void
}) {
  const pages = Math.max(1, Math.ceil(total / size))
  return (
    <div className="pager">
      <span>共 {total} 条</span>
      <Button
        size="icon-sm"
        variant="outline"
        disabled={page === 1}
        onClick={() => change(page - 1)}
        aria-label="上一页"
      >
        <ChevronLeft />
      </Button>
      <span>
        {page} / {pages}
      </span>
      <Button
        size="icon-sm"
        variant="outline"
        disabled={page >= pages}
        onClick={() => change(page + 1)}
        aria-label="下一页"
      >
        <ChevronRight />
      </Button>
    </div>
  )
}
