import { useEffect, useRef, useState, type RefObject } from 'react';

type KeydownHandler = (event: KeyboardEvent) => void;

/**
 * Listens for key presses that bubble up to `target` through a native listener, so a container
 * that is not itself interactive needs no key attribute in its markup. The handler is the latest
 * one given; the listener is removed when the target goes away or the component unmounts.
 */
export function useKeydownListener(target: HTMLElement | null, handler: KeydownHandler) {
  const latest = useRef(handler);
  useEffect(() => {
    latest.current = handler;
  });
  useEffect(() => {
    if (!target) return;
    const listener: KeydownHandler = (event) => latest.current(event);
    target.addEventListener('keydown', listener);
    return () => target.removeEventListener('keydown', listener);
  }, [target]);
}

/** The same for a container that may mount later than its component (a page that renders it after loading); `ref` is the callback to put on it. */
export function useKeydownRef(handler: KeydownHandler) {
  const [node, setNode] = useState<HTMLElement | null>(null);
  useKeydownListener(node, handler);
  return setNode;
}

/** The same for a container held in a ref that is already mounted when the component first renders. */
export function useKeydownOnRef(ref: RefObject<HTMLElement>, handler: KeydownHandler) {
  const [node, setNode] = useState<HTMLElement | null>(null);
  useEffect(() => setNode(ref.current), [ref]);
  useKeydownListener(node, handler);
}
