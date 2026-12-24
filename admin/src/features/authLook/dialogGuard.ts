import { useRef, type KeyboardEvent } from 'react';

/**
 * Keeps Enter from changing what a visitor sees by accident: it does not submit from a field, and a
 * held key does not press a button again. Only a press on the button itself saves.
 */
export function blockStrayEnter(event: KeyboardEvent<HTMLElement>): void {
  if (event.key === 'Enter' && (event.repeat || event.target instanceof HTMLInputElement)) {
    event.preventDefault();
  }
}

/** One request per action: claimed synchronously, before a re-render can disable the button. */
export function useSingleSend() {
  const sending = useRef(false);
  return {
    claim(): boolean {
      if (sending.current) return false;
      sending.current = true;
      return true;
    },
    release(): void {
      sending.current = false;
    },
  };
}
