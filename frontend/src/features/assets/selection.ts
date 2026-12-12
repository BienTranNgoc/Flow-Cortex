import { useCallback, useEffect, useState } from 'react';
import { MAX_SELECTION } from './assetsApi';

export interface SelectionState {
  readonly ids: ReadonlySet<string>;
  /** The last tile toggled by a plain click: where a Shift-click range starts. */
  readonly anchor: string | null;
  /** The last change hit the cap, so the page explains the limit. */
  readonly capped: boolean;
}

export const EMPTY_SELECTION: SelectionState = { ids: new Set(), anchor: null, capped: false };

/** Adds ids in order until the selection holds {@link MAX_SELECTION}; reports whether any was left out. */
function addUpToCap(base: ReadonlySet<string>, ids: readonly string[]) {
  const next = new Set(base);
  let capped = false;
  for (const id of ids) {
    if (next.has(id)) continue;
    if (next.size >= MAX_SELECTION) {
      capped = true;
      break;
    }
    next.add(id);
  }
  return { next, capped };
}

/**
 * Toggles one tile. With `range` and an anchor still on screen, selects every tile between the
 * anchor and this one instead. A 201st asset is refused and `capped` says so.
 */
export function toggleSelection(
  state: SelectionState,
  id: string,
  ordered: readonly string[],
  range: boolean,
): SelectionState {
  const anchorAt = state.anchor === null ? -1 : ordered.indexOf(state.anchor);
  const at = ordered.indexOf(id);
  if (range && anchorAt >= 0 && at >= 0 && state.anchor !== id) {
    const [from, to] = anchorAt < at ? [anchorAt, at] : [at, anchorAt];
    const { next, capped } = addUpToCap(state.ids, ordered.slice(from, to + 1));
    return { ids: next, anchor: id, capped };
  }
  if (state.ids.has(id)) {
    const next = new Set(state.ids);
    next.delete(id);
    return { ids: next, anchor: id, capped: false };
  }
  const { next, capped } = addUpToCap(state.ids, [id]);
  return { ids: next, anchor: capped ? state.anchor : id, capped };
}

/** Selects every loaded tile, up to the cap. */
export function selectAll(state: SelectionState, ordered: readonly string[]): SelectionState {
  const { next, capped } = addUpToCap(state.ids, ordered);
  return { ids: next, anchor: state.anchor, capped };
}

/** The selection of the library page: drops ids that left the list and resets when the filters change. */
export function useAssetSelection(orderedIds: readonly string[], resetKey: string) {
  const [state, setState] = useState<SelectionState>(EMPTY_SELECTION);

  useEffect(() => {
    setState(EMPTY_SELECTION);
  }, [resetKey]);

  // An asset that is no longer in the loaded list (trashed, filtered out) cannot stay selected.
  const orderedKey = orderedIds.join(',');
  useEffect(() => {
    setState((current) => {
      const present = new Set(orderedIds);
      const kept = [...current.ids].filter((id) => present.has(id));
      return kept.length === current.ids.size ? current : { ...current, ids: new Set(kept) };
    });
    // `orderedKey` stands for `orderedIds`, which changes identity on every render.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [orderedKey]);

  const toggle = useCallback(
    (id: string, range: boolean) =>
      setState((current) => toggleSelection(current, id, orderedIds, range)),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [orderedKey],
  );
  const selectAllLoaded = useCallback(
    () => setState((current) => selectAll(current, orderedIds)),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [orderedKey],
  );
  const clear = useCallback(() => setState(EMPTY_SELECTION), []);

  return {
    selected: state.ids,
    count: state.ids.size,
    capped: state.capped,
    toggle,
    selectAllLoaded,
    clear,
  };
}
