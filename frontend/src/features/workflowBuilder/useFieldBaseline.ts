import { useEffect, useState } from 'react';

export interface FieldBaseline {
  /** The stored value another window moved to while this field holds different unsaved text. */
  readonly conflict: string | null;
  /** Treats the typed text as intended: the stored value becomes the new baseline. */
  readonly keepMine: () => void;
  /** Replaces the typed text with the stored value. */
  readonly useTheirs: () => void;
}

/**
 * Remembers the stored value a field was loaded with and compares it on every refetch. An untouched
 * field follows the stored value quietly; a field with unsaved text that disagrees with a moved
 * stored value is a conflict the owner settles, never overwritten either way.
 */
export function useFieldBaseline(
  stored: string,
  typed: string,
  setTyped: (value: string) => void,
): FieldBaseline {
  const [baseline, setBaseline] = useState(stored);
  const moved = stored !== baseline;
  const dirty = typed !== baseline;

  useEffect(() => {
    if (!moved) return;
    if (!dirty) {
      setTyped(stored);
      setBaseline(stored);
    } else if (typed === stored) {
      setBaseline(stored);
    }
  }, [moved, dirty, typed, stored, setTyped]);

  return {
    conflict: moved && dirty && typed !== stored ? stored : null,
    keepMine: () => setBaseline(stored),
    useTheirs: () => {
      setTyped(stored);
      setBaseline(stored);
    },
  };
}
