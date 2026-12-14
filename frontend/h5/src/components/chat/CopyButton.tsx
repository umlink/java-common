import { useLayoutEffect, useRef, useState } from "react";
import { Check, Copy } from "lucide-react";
import { Button } from "@/components/ui/button";

export function CopyButton({ text, code = false }: { text: string; code?: boolean }) {
  const [feedback, setFeedback] = useState("");
  const attempt = useRef<symbol | null>(null);
  const timer = useRef<number | undefined>(undefined);

  useLayoutEffect(() => {
    setFeedback("");
    return () => {
      attempt.current = null;
      window.clearTimeout(timer.current);
    };
  }, [text]);

  async function copy() {
    const id = Symbol();
    attempt.current = id;
    window.clearTimeout(timer.current);
    setFeedback("");
    try {
      await navigator.clipboard.writeText(text);
      if (attempt.current !== id) return;
      setFeedback("已复制");
      timer.current = window.setTimeout(() => setFeedback(""), 1500);
    } catch {
      if (attempt.current === id) setFeedback("复制失败，请长按或选中文本复制");
    }
  }

  const copied = feedback === "已复制";
  return (
    <>
      <Button type="button" variant="ghost" size="icon" className="size-11 shrink-0 active:bg-accent"
        aria-label={code ? "复制代码" : "复制 Markdown 原文"} onClick={() => void copy()}>
        {copied ? <Check className="size-4" /> : <Copy className="size-4" />}
      </Button>
      <span aria-live="polite" className={feedback && !copied ? "order-last basis-full text-xs text-destructive" : "sr-only"}>
        {feedback}
      </span>
    </>
  );
}
