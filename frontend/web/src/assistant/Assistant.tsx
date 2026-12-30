import { useEffect, useRef, useState, lazy, Suspense } from 'react'
import {
  ArrowUp,
  ArrowUpRight,
  Boxes,
  ChartPie,
  CircleAlert,
  ClipboardList,
  Eraser,
  PackagePlus,
  Square,
} from 'lucide-react'
import { Button } from '../components/ui/button'
import { inventory } from '../api'
import type { Overview } from '../domain'
import { useData, useWorkspace } from '../workspace'
import type { useConversation } from './useConversation'

const Answer = lazy(() => import('./Answer'))

const prompts = [
  { title: '库存概况', text: '查看库存概况和分类占比', icon: ChartPie, color: 'mint' },
  { title: '缺货预警', text: '库存预警（含缺货），分标签看折线图和明细', icon: CircleAlert, color: 'sand' },
  { title: '补货建议', text: '按供应商生成补货计划和金额', icon: PackagePlus, color: 'sky' },
  { title: '待入库单', text: '查看我的待入库采购单', icon: ClipboardList, color: 'iris' },
]

function Welcome({ ask }: { ask: (msg: string) => void }) {
  const { data } = useData<Overview>(inventory + '/overview')
  return (
    <section className="welcome">
      <div className="welcome-icon">
        <Boxes size={32} strokeWidth={1.7} />
      </div>
      <h1>今天需要采购什么？</h1>
      {data && (
        <p>
          仓库共有 <b>{data.total}</b> 种商品，<b>{data.low + data.out}</b> 种低于安全库存
        </p>
      )}
      <div className="quick">
        {prompts.map((p) => (
          <button key={p.title} onClick={() => ask(p.text)}>
            <span className={'icon ' + p.color}>
              <p.icon size={20} />
            </span>
            <span>
              {p.title}
              <small>{p.text}</small>
            </span>
            <ArrowUpRight size={16} />
          </button>
        ))}
      </div>
    </section>
  )
}

export function Assistant({
  chat,
  clearChat,
}: {
  chat: ReturnType<typeof useConversation>
  clearChat: () => void
}) {
  const [input, setInput] = useState('')
  const scroller = useRef<HTMLDivElement>(null)
  const follow = useRef(true)
  const { latest } = useWorkspace()
  const { turns, busy, stop } = chat
  useEffect(() => {
    if (follow.current && scroller.current) scroller.current.scrollTop = scroller.current.scrollHeight
  }, [turns, latest])
  function ask(message: string) {
    follow.current = true
    void chat.ask(message)
  }
  function send() {
    if (!input.trim() || busy) return
    ask(input)
    setInput('')
  }
  return (
    <div className="assistant-page">
      <div
        className="messages"
        ref={scroller}
        onScroll={(e) => {
          const el = e.currentTarget
          follow.current = el.scrollHeight - el.scrollTop - el.clientHeight < 100
        }}
      >
        {!turns.length ? (
          <Welcome ask={ask} />
        ) : (
          <div className="thread">
            {turns.map((t, i) => (
              <Suspense key={i} fallback={<p role="status">正在查询…</p>}>
                <Answer turn={t} ask={ask} />
              </Suspense>
            ))}
          </div>
        )}
      </div>
      <div className="composer">
        <div className="compose-box">
          <textarea
            value={input}
            maxLength={2000}
            rows={2}
            aria-label="向助手提问"
            placeholder="查询库存、分析补货需求，或告诉我想采购的商品…"
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
                e.preventDefault()
                send()
              }
            }}
          />
          <div>
            <span className="composer-tip">{busy ? '正在生成' : 'Enter 发送 · Shift + Enter 换行'}</span>
            {turns.length > 0 && (
              <Button
                size="icon-sm"
                variant="ghost"
                aria-label="清空对话"
                title="清空对话"
                onClick={clearChat}
              >
                <Eraser />
              </Button>
            )}
            <Button
              size="icon"
              aria-label={busy ? '停止生成' : '发送'}
              disabled={!busy && !input.trim()}
              onClick={busy ? stop : send}
            >
              {busy ? <Square fill="currentColor" /> : <ArrowUp />}
            </Button>
          </div>
        </div>
        <p className="disclaimer">采购、取消和入库均需你确认后执行</p>
      </div>
    </div>
  )
}
