import { useCallback, useRef, useState } from 'react';
import type { BuilderOperation } from './builderErrors';

export const HISTORY_LIMIT = 50;

/** An undo or redo the server refused: the entry stays where it was and the cause is kept. */
export class HistoryReplayError extends Error {
  constructor(
    readonly entry: HistoryEntry,
    override readonly cause: unknown,
  ) {
    super('History replay refused');
  }
}

/** One successful write and the two requests that take it back and put it again. */
export interface HistoryEntry {
  readonly label: string;
  /** What the replayed requests are, so a refusal is worded as that operation's. */
  readonly operation: BuilderOperation;
  /** What the redo is, when it differs from the undo (deleting a step is undone by adding it back). */
  readonly redoOperation?: BuilderOperation;
  readonly undo: () => Promise<unknown>;
  readonly redo: () => Promise<unknown>;
  /** The step a refused undo or redo concerns, for the readers dialog. */
  readonly stepId?: () => string | undefined;
}

export interface BuilderHistory {
  readonly canUndo: boolean;
  readonly canRedo: boolean;
  /** Notes a write that succeeded: the redo side is dropped and the oldest entry past 50 leaves. */
  readonly record: (entry: HistoryEntry) => void;
  /** Resolves with the entry once its request answered; a refused request rejects and changes nothing. */
  readonly undo: () => Promise<HistoryEntry | null>;
  readonly redo: () => Promise<HistoryEntry | null>;
  /** Forgets every entry: the steps were replaced from the server, so the closures name stale ids and orders. */
  readonly clear: () => void;
}

/** In-memory undo and redo over closures; it lives and dies with the page. */
export function useBuilderHistory(): BuilderHistory {
  const past = useRef<HistoryEntry[]>([]);
  const future = useRef<HistoryEntry[]>([]);
  // One replay at a time: a second press during a request would pop the same entry twice.
  const replaying = useRef(false);
  // Bumped by clear: a replay that started before it answers for ids and orders that no longer exist.
  const generation = useRef(0);
  // Counts record calls, so a replay can tell that a write landed while its request was in flight.
  const recorded = useRef(0);
  const [sizes, setSizes] = useState({ past: 0, future: 0 });
  const render = useCallback(
    () => setSizes({ past: past.current.length, future: future.current.length }),
    [],
  );

  const record = useCallback(
    (entry: HistoryEntry) => {
      recorded.current += 1;
      past.current = [...past.current, entry].slice(-HISTORY_LIMIT);
      future.current = [];
      render();
    },
    [render],
  );

  const clear = useCallback(() => {
    generation.current += 1;
    past.current = [];
    future.current = [];
    render();
  }, [render]);

  const replay = useCallback(
    async (from: 'undo' | 'redo') => {
      const source = from === 'undo' ? past : future;
      const target = from === 'undo' ? future : past;
      const entry = source.current.at(-1);
      if (!entry || replaying.current) return null;
      replaying.current = true;
      const startedIn = generation.current;
      const recordedAtStart = recorded.current;
      try {
        try {
          await (from === 'undo' ? entry.undo() : entry.redo());
        } catch (error) {
          // A refusal for an entry that clear already dropped has nothing left to show.
          if (startedIn !== generation.current) return null;
          throw new HistoryReplayError(entry, error);
        }
        // clear ran while the request was in flight: the entry must not come back.
        if (startedIn !== generation.current) return null;
        // A write recorded meanwhile may sit on top of `source`, so the entry leaves by identity, not by position.
        const at = source.current.lastIndexOf(entry);
        if (at >= 0) source.current = source.current.filter((_, index) => index !== at);
        // A fresh write emptied the redo side; an undone entry must not put it back.
        const wroteMeanwhile = recorded.current !== recordedAtStart;
        // Either stack stays within the limit, also when a redone entry lands behind a write recorded meanwhile.
        if (!(from === 'undo' && wroteMeanwhile)) {
          target.current = [...target.current, entry].slice(-HISTORY_LIMIT);
        }
        render();
        return entry;
      } finally {
        replaying.current = false;
      }
    },
    [render],
  );

  const undo = useCallback(() => replay('undo'), [replay]);
  const redo = useCallback(() => replay('redo'), [replay]);

  return {
    canUndo: sizes.past > 0,
    canRedo: sizes.future > 0,
    record,
    undo,
    redo,
    clear,
  };
}
