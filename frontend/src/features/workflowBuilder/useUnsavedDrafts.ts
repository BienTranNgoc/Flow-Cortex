import { useRef, useState } from 'react';
import type { StepEditBody } from './builderApi';
import type { Refusal } from './builderErrors';
import { parseConfigText } from './stepConfigText';

/** What was typed into one step and no write has carried: the name, the reference and the settings text. */
export interface DraftValues {
  name?: string;
  inputRef?: string;
  config?: string;
}

export interface StepDraft {
  readonly values: DraftValues;
  /** The refusal the failed write got, shown again when the panel reopens. */
  readonly refusal: Refusal | null;
  /** The step's name when the draft was kept, for the line that names it once the step has moved. */
  readonly label: string;
}

const FIELDS = ['name', 'inputRef', 'config'] as const;

/** A draft whose settings text is not a JSON object cannot be sent as it is. */
export const draftIsInvalid = (draft: StepDraft) =>
  draft.values.config !== undefined && !parseConfigText(draft.values.config).ok;

const storageKey = (workflowId: string) => `wb-unsaved-drafts:${workflowId}`;

/** The drafts the tab kept for this workflow, so leaving the builder in-app does not lose them. */
function loadDrafts(workflowId: string): Map<string, StepDraft> {
  try {
    const raw = window.sessionStorage.getItem(storageKey(workflowId));
    return new Map(raw ? (JSON.parse(raw) as [string, StepDraft][]) : []);
  } catch {
    return new Map();
  }
}

function saveDrafts(workflowId: string, drafts: ReadonlyMap<string, StepDraft>) {
  try {
    if (drafts.size === 0) window.sessionStorage.removeItem(storageKey(workflowId));
    else window.sessionStorage.setItem(storageKey(workflowId), JSON.stringify([...drafts]));
  } catch {
    // shortcut: a full or blocked storage keeps the drafts in memory only, so in-app navigation loses them again.
  }
}

/**
 * The page's unsaved-draft store, keyed by the first id of a step: the typed values no write has
 * carried, per field, so a closed panel, a failed save or an invalid entry never loses text. A
 * field leaves the store when a write carries it; a step leaves it when it is deleted.
 */
export function useUnsavedDrafts(workflowId: string) {
  const [initial] = useState(() => loadDrafts(workflowId));
  const store = useRef(initial);
  const [count, setCount] = useState(initial.size);
  const sync = () => {
    saveDrafts(workflowId, store.current);
    setCount(store.current.size);
  };

  return {
    /** How many steps hold a draft, so a render can guard leaving the page. */
    count,
    get: (root: string) => store.current.get(root),
    entries: () => [...store.current.entries()],

    /** Keeps `values` for the step; fields kept earlier stay unless `values` names them again. */
    keep(root: string, values: DraftValues, label: string, refusal: Refusal | null = null) {
      const previous = store.current.get(root);
      store.current.set(root, {
        values: { ...previous?.values, ...values },
        refusal: refusal ?? previous?.refusal ?? null,
        label,
      });
      sync();
    },

    /**
     * A write the server took: it replaces every field it names, so a kept field it does not name stays
     * (a connect that sets the input reference does not save a failed name).
     */
    written(root: string, body: StepEditBody) {
      const draft = store.current.get(root);
      if (!draft) return;
      const values = { ...draft.values };
      for (const field of FIELDS) if (body[field] !== undefined) delete values[field];
      if (Object.keys(values).length === 0) store.current.delete(root);
      else store.current.set(root, { ...draft, values });
      sync();
    },

    /** Drops the drafts of steps the server no longer has: nothing can save them. */
    prune(isLive: (root: string) => boolean) {
      for (const root of [...store.current.keys()]) if (!isLive(root)) store.current.delete(root);
      sync();
    },

    drop(root: string) {
      if (store.current.delete(root)) sync();
    },

    clear() {
      store.current.clear();
      sync();
    },
  };
}
