import { useEffect, useRef } from "react";

export function useComposerViewport() {
  const root = useRef<HTMLDivElement | null>(null);
  useEffect(() => {
    const view = window.visualViewport;
    const element = root.current;
    if (!view || !element) return;
    const update = () => {
      const focused = document.activeElement;
      const composing = focused instanceof HTMLTextAreaElement && element.contains(focused);
      if (composing && view.scale === 1 && window.innerHeight - view.height > 100) {
        element.style.setProperty("--chat-viewport", Math.round(view.height) + "px");
      } else {
        element.style.removeProperty("--chat-viewport");
      }
    };
    view.addEventListener("resize", update, { passive: true });
    element.addEventListener("focusin", update);
    element.addEventListener("focusout", update);
    return () => {
      view.removeEventListener("resize", update);
      element.removeEventListener("focusin", update);
      element.removeEventListener("focusout", update);
    };
  }, []);
  return root;
}
