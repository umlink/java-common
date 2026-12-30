import { useState, type MouseEvent } from 'react'
import { BuiltinActionType, Renderer, type ActionEvent } from '@openuidev/react-lang'
import { OctagonX, Sparkles } from 'lucide-react'
import { Button } from '../components/ui/button'
import { OrderCard } from '../purchase/OrderDetail'
import { useWorkspace } from '../workspace'
import { defaultView, resultView } from './BusinessResults'
import { library, ViewContext } from './library'
import type { Turn } from './useConversation'

type AnswerProps = { turn: Turn; ask: (message: string) => void }

export default function Answer({ turn, ask }: AnswerProps) {
  const workspace = useWorkspace()
  const { latest, openOrder, notify } = workspace
  const [invalid, setInvalid] = useState(false)
  const streaming = turn.status === 'streaming'
  const start = turn.response.search(/root\s*=\s*/)
  const program = start < 0 ? '' : turn.response.slice(start).replace(/\x60{3}\s*$/, '')
  const fallback = invalid || (!streaming && !program)
  const interactive = turn.status === 'done' && !fallback

  function followUp(event: ActionEvent) {
    if (!interactive || event.type !== BuiltinActionType.ContinueConversation) return
    const fields = event.formName && event.formState?.[event.formName]
    const text = fields
      ? event.humanFriendlyMessage + '\n' + JSON.stringify(fields)
      : event.humanFriendlyMessage
    if (text.length > 2000) return notify('提交内容超过 2000 字，请精简后再试')
    ask(text)
  }

  // Portal events also pass through here. Generated links never navigate the workspace.
  function restrictClick(event: MouseEvent) {
    if (!interactive || (event.target instanceof Element && event.target.closest('a'))) {
      event.preventDefault()
      event.stopPropagation()
    }
  }

  return (
    <article className="turn">
      <div className="question">{turn.question}</div>
      <div className="answer">
        <div className="assistant-tag">
          <Sparkles size={16} />
          采序助手
        </div>
        {streaming && !program && (
          <div className="thinking" role="status">
            {start < 0 && turn.response && !turn.response.includes('root') ? turn.response : '正在查询…'}
          </div>
        )}
        <div
          inert={!interactive}
          className="rendered"
          onClickCapture={restrictClick}
          onAuxClickCapture={restrictClick}
        >
          {program && !invalid && (
            <ViewContext.Provider
              value={{
                render: (name, source, options) => {
                  const result = turn.results.find((r) => r.ref === source)
                  return result && resultView(name, result, workspace, options)
                },
                missing: streaming ? undefined : () => setInvalid(true),
              }}
            >
              <Renderer
                library={library}
                response={program}
                isStreaming={streaming}
                publishObservability={false}
                onAction={followUp}
                onError={(errors) => {
                  if (!streaming && errors.some((e) => e.severity !== 'warning')) setInvalid(true)
                }}
              />
            </ViewContext.Provider>
          )}
          {fallback && (
            <>
              {turn.response && !invalid ? (
                <p>{turn.response}</p>
              ) : (
                !turn.error && <p>未能生成完整界面，请在库存或采购单页核对。</p>
              )}
              {turn.results.map((result) => (
                <div key={result.ref}>{resultView(defaultView[result.kind], result, workspace)}</div>
              ))}
            </>
          )}
        </div>
        {(fallback || turn.error) && (
          <div className="recovery">
            {turn.recentOrder && (
              <button onClick={() => openOrder(turn.recentOrder!)}>查看最近操作的采购单</button>
            )}
            <a href="#inventory">查看库存</a>
            <a href="#orders">查看采购单</a>
          </div>
        )}
        {turn.error && (
          <p role="alert" className="notice">
            <OctagonX size={16} />
            {turn.error}
          </p>
        )}
        {turn.receipts.map((id) => (
          <div className="receipt" key={id}>
            <strong>系统回执 · 采购单已创建</strong>
            {latest[id] ? (
              <OrderCard data={latest[id]} compact />
            ) : (
              <Button variant="link" onClick={() => openOrder(id)}>
                查看单据 {id}
              </Button>
            )}
          </div>
        ))}
      </div>
    </article>
  )
}
