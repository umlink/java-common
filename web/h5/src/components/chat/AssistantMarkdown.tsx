import { createContext, memo, useContext, useLayoutEffect, useRef, useState } from "react";
import type { Nodes } from "mdast";
import { Block, defaultRemarkPlugins, parseMarkdownIntoBlocks } from "streamdown";
import type { BlockProps, Components, ExtraProps } from "streamdown";
import { CopyButton } from "./CopyButton";

const Source = createContext("");
const CopyAllowed = createContext(false);

function safeUrl(value: string) {
  const url = value.trim();
  if (/^[\\/]{2}/.test(url) || /\p{Cc}/u.test(url)) return "";
  return /^[^/?#]*:/.test(url) && !/^https?:\/\//i.test(url) ? "" : url;
}

function removeHtml() {
  function walk(node: Nodes) {
    if (!("children" in node)) return;
    for (let i = node.children.length - 1; i >= 0; i--) {
      const child = node.children[i];
      if (child.type === "html") node.children.splice(i, 1);
      else walk(child);
    }
  }
  return walk;
}

function codeForCopy(source: string, node: ExtraProps["node"], value: string) {
  // mdast-to-hast adds an LF. The parser has already stripped container indentation.
  const text = value.replace(/\n$/, "");
  if (!node?.position) return text;
  const { start, end } = node.position;
  const raw = source.slice(start.offset, end.offset);
  if (/^(`{3}|~{3})/.test(raw)) {
    // Only a real closing fence or trailing newline extends the source past the code lines.
    const lines = text.split(/\r\n?|\n/).length;
    if (end.line - start.line > lines) return text + (raw.match(/(\r\n?|\n)[^\r\n]*$/)?.[1] ?? "");
  }
  return text + (source.slice(end.offset).match(/^(\r\n?|\n)/)?.[0] ?? "");
}

function CodeBlock({ node, children }: React.ComponentProps<"pre"> & ExtraProps) {
  const source = useContext(Source);
  const allowed = useContext(CopyAllowed);
  const code = node?.children[0];
  const element = code?.type === "element" ? code : undefined;
  const child = element?.children[0];
  const classes = element?.properties.className;
  const language = Array.isArray(classes) && String(classes[0]).replace(/^language-/, "");
  const text = allowed && child?.type === "text" ? codeForCopy(source, node, child.value) : "";
  return (
    <div className="min-w-0 overflow-hidden rounded-xl bg-muted">
      <div data-code-toolbar="" className="flex min-h-11 flex-wrap items-center px-2 text-xs text-muted-foreground">
        <span className="min-w-0 flex-1 px-1">{language || "代码"}</span>
        {/\S/.test(text) && <CopyButton text={text} code />}
      </div>
      <pre tabIndex={0} className="overflow-x-auto overscroll-x-contain px-3 pb-3">{children}</pre>
    </div>
  );
}

const components: Components = {
  pre: CodeBlock,
  a: ({ href, children }) => href ? <a href={href}>{children}</a> : <>{children}</>,
};

// Block memoizes parsed output. Keep shared options stable across all stream frames.
const options: Partial<BlockProps> = {
  components, remarkPlugins: [defaultRemarkPlugins.gfm, removeHtml], rehypePlugins: [],
  skipHtml: true, disallowedElements: ["img"], urlTransform: safeUrl,
};

function markdownBlocks(text: string) {
  const blocks = parseMarkdownIntoBlocks(text);
  if (!text.includes("\r")) return blocks;
  if (blocks.length === 1) return [text];
  // Streamdown normalizes line endings. Restore them in order before parsing each block.
  const endings = /\r\n?|\n/g;
  return blocks.map(block => block.replace(/\n/g, () => endings.exec(text)?.[0] ?? "\n"));
}

const MarkdownBlocks = memo(function MarkdownBlocks({ text }: { text: string }) {
  return markdownBlocks(text).map((content, index) => (
    <Source.Provider value={content} key={index}>
      <Block {...options} content={content} index={index} isIncomplete={false}
        shouldParseIncompleteMarkdown={false} shouldNormalizeHtmlIndentation={false} />
    </Source.Provider>
  ));
});

const graphemes = typeof Intl.Segmenter === "function" ? new Intl.Segmenter() : null;

export function AssistantMarkdown({ text, streaming, final }: {
  text: string; streaming: boolean; final: boolean;
}) {
  const [visible, setVisible] = useState(text);
  const displayed = useRef(text);
  const previous = useRef(text);
  useLayoutEffect(() => {
    const prefix = displayed.current;
    const appended = text.startsWith(previous.current);
    previous.current = text;
    if (prefix === text) return;
    function show(value: string) {
      displayed.current = value;
      setVisible(value);
    }
    if (!streaming || !prefix || !appended || !graphemes || window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
      show(text);
      return;
    }
    // Spread an incoming batch over three paints. Superseding updates start at the visible prefix.
    const suffix = Array.from(graphemes.segment(text.slice(prefix.length)), part => part.segment);
    const step = Math.ceil(suffix.length / 3);
    let length = step;
    show(prefix + suffix.slice(0, length).join(""));
    if (length >= suffix.length) return;
    const timer = window.setInterval(() => {
      length += step;
      if (length >= suffix.length) {
        window.clearInterval(timer);
        show(text);
      } else {
        show(prefix + suffix.slice(0, length).join(""));
      }
    }, 24);
    return () => window.clearInterval(timer);
  }, [text, streaming]);
  return (
    <div data-slot="assistant-markdown" data-streaming={streaming || undefined}
      className="min-w-0 space-y-3 [overflow-wrap:anywhere]
        [&_h1]:text-lg [&_h2]:text-base [&_:is(h1,h2,h3,h4,h5,h6)]:font-semibold
        [&_blockquote]:border-s-2 [&_blockquote]:ps-3 [&_blockquote]:text-muted-foreground
        [&_a]:underline [&_ol]:list-decimal [&_ol]:ps-5 [&_ul]:list-disc [&_ul]:ps-5">
      <CopyAllowed.Provider value={final}>
        <MarkdownBlocks text={streaming ? visible : text} />
      </CopyAllowed.Provider>
    </div>
  );
}
