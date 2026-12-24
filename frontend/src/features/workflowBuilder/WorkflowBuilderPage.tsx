import type { TFunction } from 'i18next';
import { lazy, Suspense, useEffect, useId, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useParams } from 'react-router-dom';
import { useQueryClient } from '@tanstack/react-query';
import { ApiError } from '@flow-cortex/api-client';
import type { WorkflowResponse, WorkflowStepResponse } from '@flow-cortex/api-client';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { ConfirmDialog } from '../drive/shared/ConfirmDialog';
import { ShareWorkflowButton } from '../workflow/sharing/ShareWorkflowButton';
import { AddStepDialog } from './AddStepDialog';
import { slotsOf } from './fileRefs';
import {
  builderUpdateWorkflow,
  stepRevertBody,
  storedConfig,
  type StepConfig,
  type StepCreateBody,
  type StepEditBody,
} from './builderApi';
import { mapRefusal, type Refusal } from './builderErrors';
import { builderKeys, invalidateWorkflow } from './builderKeys';
import { isTypingTarget, shortcutOf } from './builderShortcuts';
import { InputFormDialog } from './InputFormDialog';
import { ReadersDialog } from './ReadersDialog';
import { ReadsFromDialog } from './ReadsFromDialog';
import { referenceText } from './referenceText';
import { RefusalLine } from './RefusalLine';
import { stepDisplayName } from './stepCatalog';
import { WorkflowTotal } from './EstimateText';
import { PublishControl } from './PublishDialog';
import { UnsavedEditsError } from './UnsavedEditsList';
import { ReadinessChecklist } from './ReadinessChecklist';
import { SaveVersionDialog } from './SaveVersionDialog';
import { StatusLine } from './StatusLine';
import { StepList } from './StepList';
import { StepPalette } from './StepPalette';
import { ShortcutsDialog } from './ShortcutsDialog';
import { StepPanel } from './StepPanel';
import { findReaders, type StepReader } from './stepReaders';
import { UnsavedTextBlock } from './UnsavedTextBlock';
import { HistoryReplayError, useBuilderHistory } from './useBuilderHistory';
import { useBuilderSteps } from './useBuilderSteps';
import { useKeydownRef } from './useKeydownListener';
import { useBuilderWorkflow, useReloadBuilder } from './useBuilderWorkflow';
import { configText } from './stepConfigText';
import { draftIsInvalid, useUnsavedDrafts, type DraftValues } from './useUnsavedDrafts';
import { useBeforeUnloadGuard } from './useBeforeUnloadGuard';
import { useReadiness } from './useReadiness';
import { useStepTypes } from './useStepTypes';
import { useWorkflowGraph } from './useWorkflowGraph';
import { WorkflowSettings } from './WorkflowSettings';
import './WorkflowBuilderPage.css';

// The canvas library stays out of the list view's bundle: it is requested when Canvas is first shown.
const BuilderCanvas = lazy(() => import('./BuilderCanvas'));

/** Where focus goes after a change: the new step's name, an Add step button, or a row's or node's button. */
type FocusTarget = 'name' | 'add' | `edit:${string}` | `node:${string}`;

type View = 'list' | 'canvas';

const WIDE_QUERY = '(min-width: 768px)';

/** Canvas where it has room to be useful; List below 768 px and wherever `matchMedia` is missing. */
const defaultView = (): View =>
  typeof window.matchMedia === 'function' && window.matchMedia(WIDE_QUERY).matches
    ? 'canvas'
    : 'list';

const KEY = 'workflowBuilder.errors.';

/** Appended to the name of a copied step; the whole name stays within the server's 255. */
const COPY_SUFFIX = ' (copy)';

const refusalText = (t: TFunction, r: Refusal) =>
  [t(r.key, r.params), r.serverLine].filter(Boolean).join(' ');

const isForbidden = (error: unknown) => error instanceof ApiError && error.status === 403;

/** A delete the server refused because other steps read the step, with those readers. */
interface BlockedDelete {
  readonly step: WorkflowStepResponse;
  readonly serverLine: string | undefined;
  readonly readers: readonly StepReader[];
  readonly refusal: Refusal | null;
  /** Repeats what the dialog's Retry should repeat when that is not the delete (an undo). */
  readonly retry?: () => void;
}

interface BuilderEditorProps {
  readonly workflow: WorkflowResponse;
}

function BuilderEditor({ workflow }: Readonly<BuilderEditorProps>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const workflowId = workflow.id ?? '';
  const refetch = useReloadBuilder(workflowId);
  const { add, edit, remove, reorder, optimisticIds, enqueue } = useBuilderSteps(workflowId);
  const history = useBuilderHistory();
  const readiness = useReadiness(workflowId);
  /** Every reload replaces the steps from the server, so undo and redo entries naming old ids or orders are dropped. */
  const reload = async () => {
    history.clear();
    const result = await refetch();
    // Typed text survives a reload; only a draft of a step the server no longer has cannot be saved.
    const live = queryClient.getQueryData<WorkflowResponse>(builderKeys.workflow(workflowId));
    const ids = new Set((live?.steps ?? []).map((step) => step.id));
    drafts.prune((root) => ids.has(aliveAs(root)));
    return result;
  };
  // The store lives in sessionStorage too, so in-app navigation (the app's router cannot block it) and a reload keep the text.
  const drafts = useUnsavedDrafts(workflowId);
  // Drafts kept by an earlier visit name steps by id; the ones the server no longer has are dropped on arrival.
  useEffect(() => {
    const ids = new Set((workflow.steps ?? []).map((step) => step.id));
    drafts.prune((root) => ids.has(root));
    // Only the arrival: later changes of the step list are pruned by a reload or by a delete.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  // sessionStorage ends with the tab, so closing it still asks first.
  useBeforeUnloadGuard(drafts.count > 0);
  const [shortcutsOpen, setShortcutsOpen] = useState(false);
  const flushRef = useRef<(() => Promise<void>) | null>(null);
  const panelDirtyRef = useRef(false);

  // Ctrl/Cmd+S is the one shortcut that works anywhere on the page, and the browser's save dialog never opens.
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (shortcutOf(event) !== 'save') return;
      event.preventDefault();
      // A refused or failed save already shows in the panel's status line.
      flushRef.current?.().catch(() => undefined);
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, []);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [paletteOpen, setPaletteOpen] = useState(false);
  /** The type chosen in the palette that asks for its required fields first. */
  const [pendingAdd, setPendingAdd] = useState<{ type: string; name: string | undefined } | null>(
    null,
  );
  const [addRefusal, setAddRefusal] = useState<Refusal | null>(null);
  /** The order the next added step takes; null appends. */
  const [insertAt, setInsertAt] = useState<number | null>(null);
  const [listRefusal, setListRefusal] = useState<Refusal | null>(null);
  const [blocked, setBlocked] = useState<BlockedDelete | null>(null);
  // Set once any write answers 403: the typed text that was not saved (may be empty).
  const [ownerOnlyText, setOwnerOnlyText] = useState<string | null>(null);
  const [view, setView] = useState<View>(defaultView);
  const [readsFromId, setReadsFromId] = useState<string | null>(null);
  const [connectRefusal, setConnectRefusal] = useState<Refusal | null>(null);
  const retryReorder = useRef<(() => void) | null>(null);
  const retryConnect = useRef<(() => void) | null>(null);
  /**
   * A step re-created by a redone add gets a new id. `rootOf` maps every id such an add produced to the
   * first one, and `liveId` maps that first id to the id now alive, so an edit entry follows the step.
   */
  const rootOf = useRef(new Map<string, string>());
  const liveId = useRef(new Map<string, string>());
  /** Reads the id `stepId` has when the request goes, so a history entry follows a re-created step. */
  const follow = (stepId: string) => {
    const root = rootOf.current.get(stepId) ?? stepId;
    return () => liveId.current.get(root) ?? stepId;
  };
  /** The id the step first known as `root` has now. Every history entry resolves its target here, never from a closure. */
  const aliveAs = (root: string) => liveId.current.get(root) ?? root;
  /** Records that the step first known as `root` was re-created under `id`. */
  const recreatedAs = (root: string, id: string | undefined) => {
    if (!id) return;
    rootOf.current.set(id, root);
    liveId.current.set(root, id);
  };
  const lastAdd = useRef<{
    type: string;
    name: string | undefined;
    config: StepConfig | undefined;
  } | null>(null);
  // One read per page load: the palette, the add dialog and the step panel share it.
  const stepTypes = useStepTypes();
  const [deleting, setDeleting] = useState<WorkflowStepResponse | null>(null);
  const [deleteRefusal, setDeleteRefusal] = useState<Refusal | null>(null);
  const [announcement, setAnnouncement] = useState('');
  const [pendingFocus, setPendingFocus] = useState<FocusTarget | null>(null);
  const rootRef = useRef<HTMLDivElement>(null);
  const emptyRef = useRef<HTMLDivElement>(null);
  const headingId = useId();

  const served = workflow.steps;
  const ordered = useMemo(() => {
    const byOrder = [...(served ?? [])].sort((a, b) => (a.stepOrder ?? 0) - (b.stepOrder ?? 0));
    if (!optimisticIds) return byOrder;
    return optimisticIds.flatMap((id) => byOrder.find((step) => step.id === id) ?? []);
  }, [served, optimisticIds]);

  // The target mounts after a refetch, so the effect retries on every list change until it exists.
  useEffect(() => {
    if (!pendingFocus) return;
    let target: HTMLElement | null | undefined;
    if (pendingFocus === 'name') target = rootRef.current?.querySelector('[data-panel-name]');
    else if (pendingFocus === 'add') {
      // Only the empty state's button: the header one unmounts as the last row leaves.
      target = emptyRef.current?.querySelector('button');
    } else {
      const canvasNode = pendingFocus.startsWith('node:');
      const stepId = pendingFocus.slice(canvasNode ? 'node:'.length : 'edit:'.length);
      const attribute = canvasNode ? 'nodeFor' : 'editFor';
      target = Array.from(
        rootRef.current?.querySelectorAll<HTMLElement>(
          canvasNode ? '[data-node-for]' : '[data-edit-for]',
        ) ?? [],
      ).find((button) => button.dataset[attribute] === stepId);
    }
    if (!target) return;
    target.focus();
    setPendingFocus(null);
  }, [pendingFocus, ordered]);

  // A step that vanished (deleted in another window) must not leave its panel or node selected.
  // A step just added is selected before the refetch that lists it lands, so only an id that was
  // listed and then left counts as vanished.
  const listedSelection = useRef<string | null>(null);
  useEffect(() => {
    if (selectedId === null) {
      listedSelection.current = null;
      return;
    }
    if (ordered.some((step) => step.id === selectedId)) {
      listedSelection.current = selectedId;
      return;
    }
    if (listedSelection.current !== selectedId) return;
    listedSelection.current = null;
    setSelectedId(null);
    if (view === 'canvas')
      rootRef.current?.querySelector<HTMLElement>('[data-canvas-heading]')?.focus();
  }, [selectedId, ordered, view]);

  // The graph read is shared with the canvas through one query key; a failed read shows no problem lines.
  const graph = useWorkflowGraph(workflowId);
  const graphProblems = graph.data?.problems ?? [];
  const pickerSteps = ordered.flatMap((step, index) =>
    step.id
      ? [
          {
            id: step.id,
            order: index + 1,
            name: step.name,
            type: step.type,
            problems: graphProblems.flatMap((p) => (p.stepId === step.id ? p.kind : [])),
          },
        ]
      : [],
  );

  const selected = ordered.find((step) => step.id === selectedId);
  const selectedOrder = selected ? ordered.indexOf(selected) + 1 : 0;

  const openPalette = () => {
    setAddRefusal(null);
    setInsertAt(null);
    setPaletteOpen(true);
  };

  /** Opens the palette for a step that will take `position`; the server renumbers the later steps. */
  const openPaletteAt = (position: number) => {
    setAddRefusal(null);
    setInsertAt(position);
    setPaletteOpen(true);
  };

  /** History entry for a step the server just created from `body`: undo deletes it wherever it lives now. */
  const recordCreated = (label: string, root: string | undefined, body: StepCreateBody) => {
    if (!root) return;
    history.record({
      label,
      operation: 'deleteStep',
      stepId: () => aliveAs(root),
      undo: () => removeStep(aliveAs(root)),
      redo: async () => recreatedAs(root, (await add.mutateAsync(body)).id),
    });
  };

  /** The declared top-level fields a type needs before it can be added; none when its schema is unknown. */
  const requiredFieldsOf = (type: string) => {
    const schema = stepTypes.lookup(type)?.schema;
    if (!schema?.declared) return [];
    return schema.fields.filter((field) => field.required && field.key !== 'outputInputs');
  };

  /** Adds at once, or asks for required fields or file references first. */
  const chooseType = (type: string, name: string | undefined) => {
    const hasFileSlots = slotsOf(stepTypes.lookup(type)?.files).length > 0;
    if (requiredFieldsOf(type).length === 0 && !hasFileSlots) return void addStep(type, name);
    setAddRefusal(null);
    setPendingAdd({ type, name });
    setPaletteOpen(false);
  };

  const cancelPendingAdd = () => {
    setPendingAdd(null);
    setAddRefusal(null);
    setPaletteOpen(true);
  };

  const addStep = async (type: string, name: string | undefined, config?: StepConfig) => {
    lastAdd.current = { type, name, config };
    setAddRefusal(null);
    try {
      const hasConfig = config !== undefined && Object.keys(config).length > 0;
      const base: StepCreateBody = {
        type,
        ...(name ? { name } : {}),
        ...(hasConfig ? { config } : {}),
      };
      const body = insertAt === null ? base : { ...base, position: insertAt };
      const created = await add.mutateAsync(body);
      recordCreated(t('workflowBuilder.history.labels.add'), created.id, body);
      setPaletteOpen(false);
      setPendingAdd(null);
      setInsertAt(null);
      setSelectedId(created.id ?? null);
      setPendingFocus('name');
    } catch (error) {
      if (isForbidden(error)) {
        setPaletteOpen(false);
        setPendingAdd(null);
        setOwnerOnlyText('');
        return;
      }
      setAddRefusal(mapRefusal('addStep', error, { max: ordered.length + 1 }));
      // A refused position means the list moved under the owner: read what is there now.
      if (insertAt !== null) void invalidateWorkflow(queryClient, workflowId);
    }
  };

  /** One new step that copies `step`, placed right after it and selected. */
  const duplicateStep = async (step: WorkflowStepResponse) => {
    const index = ordered.findIndex((entry) => entry.id === step.id);
    if (index < 0) return;
    const config = storedConfig(step);
    const body: StepCreateBody = {
      type: step.type ?? '',
      position: index + 2,
      ...(step.name
        ? { name: `${step.name.slice(0, 255 - COPY_SUFFIX.length)}${COPY_SUFFIX}` }
        : {}),
      ...(step.inputRef ? { inputRef: step.inputRef } : {}),
      ...(config ? { config } : {}),
    };
    try {
      const created = await add.mutateAsync(body);
      recordCreated(t('workflowBuilder.history.labels.duplicate'), created.id, body);
      setSelectedId(created.id ?? null);
      setAnnouncement(t('workflowBuilder.list.duplicated', { name: stepDisplayName(t, step) }));
      setPendingFocus('name');
    } catch (error) {
      if (isForbidden(error)) setOwnerOnlyText('');
      else setListRefusal(mapRefusal('addStep', error, { max: ordered.length + 1 }));
    }
  };

  const retryAdd = () => {
    const last = lastAdd.current;
    if (last) void addStep(last.type, last.name, last.config);
  };

  const reloadSteps = async () => {
    await reload();
    setListRefusal(null);
  };

  /** Sends a sequence; true when the server took it. A refusal shows above the steps. */
  const sendOrder = async (ids: string[], retry: () => void): Promise<boolean> => {
    retryReorder.current = retry;
    setListRefusal(null);
    const previous = ordered.flatMap((entry) => entry.id ?? []);
    try {
      await reorder.mutateAsync(ids);
      const previousIds = previous.map(follow);
      const nextIds = ids.map(follow);
      history.record({
        label: t('workflowBuilder.history.labels.reorder'),
        operation: 'reorderSteps',
        undo: () => reorder.mutateAsync(previousIds.map((id) => id())),
        redo: () => reorder.mutateAsync(nextIds.map((id) => id())),
      });
      return true;
    } catch (error) {
      if (isForbidden(error)) setOwnerOnlyText('');
      else setListRefusal(mapRefusal('reorderSteps', error));
      return false;
    }
  };

  const moveStep = async (index: number, direction: -1 | 1) => {
    const step = ordered[index];
    const ids = ordered.flatMap((entry) => entry.id ?? []);
    const target = index + direction;
    if (!step || target < 0 || target >= ids.length) return;
    [ids[index], ids[target]] = [ids[target] as string, ids[index] as string];
    const sent = await sendOrder(ids, () => void moveStep(index, direction));
    if (!sent) return;
    setAnnouncement(
      t('workflowBuilder.list.moved', {
        name: stepDisplayName(t, step),
        position: target + 1,
        total: ids.length,
      }),
    );
  };

  /** The sequence a drag on the canvas ended on. */
  const dragOrder = (ids: string[]) => {
    void sendOrder(ids, () => dragOrder(ids));
  };

  const retryMove = () => retryReorder.current?.();

  /** One step edit; once the server took it, the way back and the way forward join the history. */
  const editStep = async (stepId: string, body: StepEditBody) => {
    // Read from the cache, not the render: a write queued behind one in flight (a closing panel's) starts
    // with the page it was rendered for, so its way back must start from what the first write saved.
    const cached = queryClient.getQueryData<WorkflowResponse>(builderKeys.workflow(workflowId));
    const before =
      cached?.steps?.find((entry) => entry.id === stepId) ??
      ordered.find((entry) => entry.id === stepId);
    const result = await writeEdit(stepId, body);
    if (before) {
      const back = stepRevertBody(before, body);
      // The step may be one an undone and redone add re-created, so the id is read when the request goes.
      const currentId = follow(stepId);
      history.record({
        label: t('workflowBuilder.history.labels.edit'),
        // A name change is worded as a rename (409: other steps read the name), as in the panel.
        operation: body.name === undefined ? 'editStep' : 'renameStep',
        stepId: currentId,
        undo: () => writeEdit(currentId(), back),
        redo: () => writeEdit(currentId(), body),
      });
    }
    return result;
  };

  const rootFor = (stepId: string) => rootOf.current.get(stepId) ?? stepId;
  /** Panel saves still out, so publish can wait for one a closed panel sent. */
  const panelSaves = useRef(new Set<Promise<unknown>>());
  const trackPanelSave = (run: Promise<unknown>) => {
    panelSaves.current.add(run);
    const forget = () => panelSaves.current.delete(run);
    run.then(forget, forget);
  };

  /** The edit request itself: the fields a write the server took names leave the unsaved-draft store, the others stay. */
  const writeEdit = async (stepId: string, body: StepEditBody) => {
    const result = await edit.mutateAsync({ stepId, body });
    drafts.written(rootFor(stepId), body);
    return result;
  };

  /** The delete request itself: a deleted step has no edit left to lose. */
  const removeStep = async (stepId: string) => {
    const result = await remove.mutateAsync(stepId);
    drafts.drop(rootFor(stepId));
    return result;
  };

  /** The typed text a closed or failing panel leaves behind, kept so it can be restored and publish can name it. */
  const keepDraft = (stepId: string, values: DraftValues, refusal: Refusal | null = null) => {
    const step = ordered.find((entry) => entry.id === stepId);
    drafts.keep(
      rootFor(stepId),
      values,
      step ? stepDisplayName(t, step) : (values.name ?? ''),
      refusal,
    );
  };

  const savePanelEdit = (stepId: string, body: StepEditBody) => {
    const run = (async () => {
      try {
        return await editStep(stepId, body);
      } catch (error) {
        const refusal = mapRefusal(body.name === undefined ? 'editStep' : 'renameStep', error);
        keepDraft(
          stepId,
          {
            ...(body.name !== undefined && { name: body.name }),
            ...(body.inputRef !== undefined && { inputRef: body.inputRef }),
            ...(body.config !== undefined && {
              config: typeof body.config === 'object' ? configText(body.config) : '',
            }),
          },
          refusal,
        );
        throw error;
      }
    })();
    trackPanelSave(run);
    return run;
  };

  /** One line per step that holds text no write has carried: the step and why it was not saved. */
  const unsavedLines = () =>
    drafts.entries().map(([root, draft]) => {
      const step = ordered.find((entry) => entry.id === aliveAs(root));
      const unsentKey = draftIsInvalid(draft)
        ? 'workflowBuilder.publish.draftInvalid'
        : 'workflowBuilder.publish.draftUnsent';
      const reason = draft.refusal ? refusalText(t, draft.refusal) : t(unsentKey);
      return { id: root, text: `${step ? stepDisplayName(t, step) : draft.label}: ${reason}` };
    });

  /**
   * Resolves once every pending panel write has been answered, and rejects when one failed: the open
   * panel's own, or one the closing panel queued, whose failure only this set remembers (WB-611).
   */
  const settlePanelEdits = async () => {
    let unsaved: unknown;
    await flushRef.current?.().catch((error: unknown) => {
      unsaved = error;
    });
    await Promise.allSettled(panelSaves.current);
    await enqueue(() => Promise.resolve());
    const lines = unsavedLines();
    if (lines.length > 0) throw new UnsavedEditsError(lines);
    if (unsaved) throw unsaved;
  };

  /** Makes `targetId` read `sourceId` through its input reference, written as the text of `referenceText`. */
  const connect = async (sourceId: string, targetId: string) => {
    const source = ordered.findIndex((step) => step.id === sourceId) + 1;
    const target = ordered.findIndex((step) => step.id === targetId) + 1;
    if (source < 1 || target < 1) return;
    const inputRef = referenceText(source, ordered);
    retryConnect.current = () => void connect(sourceId, targetId);
    setConnectRefusal(null);
    if (ordered[target - 1]?.inputRef?.trim() === inputRef) return;
    try {
      await editStep(targetId, { inputRef });
      setAnnouncement(t('workflowBuilder.canvas.connected', { target, source }));
    } catch (error) {
      if (isForbidden(error)) setOwnerOnlyText('');
      else setConnectRefusal(mapRefusal('editStep', error));
    }
  };

  const readsFromTarget = ordered.findIndex((step) => step.id === readsFromId);
  const readsFromOptions = ordered.slice(0, Math.max(readsFromTarget, 0)).flatMap((step, index) =>
    step.id
      ? [
          {
            id: step.id,
            order: index + 1,
            name: stepDisplayName(t, step),
            current:
              ordered[readsFromTarget]?.inputRef?.trim() === referenceText(index + 1, ordered),
          },
        ]
      : [],
  );

  const deleteStep = async (step: WorkflowStepResponse | null) => {
    if (!step?.id) return;
    const index = ordered.findIndex((entry) => entry.id === step.id);
    const neighbour = ordered[index + 1] ?? ordered[index - 1];
    setDeleteRefusal(null);
    try {
      const deletedId = step.id;
      const config = storedConfig(step);
      const recreate: StepCreateBody = {
        type: step.type ?? '',
        position: index + 1,
        ...(step.name ? { name: step.name } : {}),
        ...(step.inputRef ? { inputRef: step.inputRef } : {}),
        ...(config ? { config } : {}),
      };
      await removeStep(deletedId);
      // The step comes back under a new id: every entry follows it through the id maps,
      // keyed by the first id the step ever had, so an entry recorded before an earlier re-creation still finds it.
      const root = rootOf.current.get(deletedId) ?? deletedId;
      history.record({
        label: t('workflowBuilder.history.labels.delete'),
        operation: 'addStep',
        redoOperation: 'deleteStep',
        stepId: () => aliveAs(root),
        undo: async () => recreatedAs(root, (await add.mutateAsync(recreate)).id),
        redo: () => removeStep(aliveAs(root)),
      });
      setDeleting(null);
      setBlocked(null);
      if (selectedId === step.id) setSelectedId(null);
      setAnnouncement(t('workflowBuilder.list.removed', { name: stepDisplayName(t, step) }));
      const kind = view === 'canvas' ? 'node' : 'edit';
      setPendingFocus(neighbour?.id ? `${kind}:${neighbour.id}` : 'add');
    } catch (error) {
      if (isForbidden(error)) {
        setDeleting(null);
        setBlocked(null);
        setOwnerOnlyText('');
        return;
      }
      const refusal = mapRefusal('deleteStep', error);
      if (refusal.key === `${KEY}referenced`) {
        const readers = await findReaders(queryClient, workflowId, step.id);
        setDeleting(null);
        setBlocked({ step, serverLine: refusal.serverLine, readers, refusal: null });
      } else if (blocked) setBlocked({ ...blocked, refusal });
      else setDeleteRefusal(refusal);
    }
  };

  const renameWorkflow = (to: string) =>
    enqueue(() => builderUpdateWorkflow(workflowId, { name: to })).then(() =>
      invalidateWorkflow(queryClient, workflowId),
    );

  const recordRename = (from: string, to: string) =>
    history.record({
      label: t('workflowBuilder.history.labels.rename'),
      operation: 'renameWorkflow',
      undo: () => renameWorkflow(from),
      redo: () => renameWorkflow(to),
    });

  /** Replays the newest undo or redo; a refusal leaves the history as it was and is shown where the owner works. */
  const runHistory = async (direction: 'undo' | 'redo') => {
    setListRefusal(null);
    retryReorder.current = () => void runHistory(direction);
    try {
      const entry = await history[direction]();
      if (!entry) return;
      setAnnouncement(
        t(
          direction === 'undo'
            ? 'workflowBuilder.history.undone'
            : 'workflowBuilder.history.redone',
          {
            label: entry.label,
          },
        ),
      );
    } catch (error) {
      if (!(error instanceof HistoryReplayError)) throw error;
      if (isForbidden(error.cause)) {
        setOwnerOnlyText('');
        return;
      }
      const operation =
        direction === 'redo'
          ? (error.entry.redoOperation ?? error.entry.operation)
          : error.entry.operation;
      const refusal = mapRefusal(operation, error.cause);
      const blockedStep = ordered.find((step) => step.id === error.entry.stepId?.());
      if (refusal.key === `${KEY}referenced` && blockedStep?.id) {
        const readers = await findReaders(queryClient, workflowId, blockedStep.id);
        setBlocked({
          step: blockedStep,
          serverLine: refusal.serverLine,
          readers,
          refusal: null,
          retry: () => void runHistory(direction),
        });
      } else setListRefusal(refusal);
    }
  };

  /** Keys that act on the steps; they run only while focus is inside the builder and outside a field or dialog. */
  const onBuilderKeyDown = (event: KeyboardEvent) => {
    if (event.defaultPrevented || isTypingTarget(event.target)) return;
    const action = shortcutOf(event);
    const selectedIndex = ordered.findIndex((step) => step.id === selectedId);
    if (!action || action === 'save') return;
    if (
      action === 'delete' ||
      action === 'duplicate' ||
      action === 'moveUp' ||
      action === 'moveDown'
    ) {
      if (selectedIndex < 0) return;
    }
    event.preventDefault();
    if (action === 'add') openPalette();
    else if (action === 'duplicate')
      void duplicateStep(ordered[selectedIndex] as WorkflowStepResponse);
    else if (action === 'help') setShortcutsOpen(true);
    else if (action === 'undo' || action === 'redo') void runHistory(action);
    else if (action === 'delete') {
      setDeleteRefusal(null);
      setDeleting(ordered[selectedIndex] ?? null);
    } else void moveStep(selectedIndex, action === 'moveUp' ? -1 : 1);
  };
  // A native listener keeps the layout free of a key attribute; the layout mounts after the page has loaded.
  const layoutRef = useKeydownRef(onBuilderKeyDown);

  if (ownerOnlyText !== null) {
    return (
      <>
        <StatusBlock
          kind="empty"
          message={t('workflowBuilder.errors.ownerOnly')}
          action={{ label: t('workflowBuilder.page.toDetail'), to: `/workflows/${workflowId}` }}
        />
        <UnsavedTextBlock text={ownerOnlyText} />
      </>
    );
  }

  const stepList = (
    <StepList
      steps={ordered}
      selectedId={selectedId}
      onSelect={setSelectedId}
      onMove={(index, direction) => void moveStep(index, direction)}
      onDelete={(step) => {
        setDeleteRefusal(null);
        setDeleting(step);
      }}
      onDuplicate={(step) => void duplicateStep(step)}
      onAdd={openPalette}
      emptyRef={emptyRef}
    />
  );

  return (
    <div className="wb-page" ref={rootRef}>
      <PageHeading
        title={workflow.name ?? ''}
        actions={
          <>
            <ShareWorkflowButton workflow={workflow} />
            <WorkflowSettings
              workflowId={workflowId}
              name={workflow.name ?? ''}
              onRenamed={recordRename}
              enqueue={enqueue}
            />
          </>
        }
      />
      <div className="wb-toolbar">
        <StatusLine workflow={workflow} />
        <WorkflowTotal workflowId={workflowId} />
        <InputFormDialog
          workflowId={workflowId}
          fields={workflow.inputFields ?? []}
          enqueue={enqueue}
        />
        <SaveVersionDialog workflowId={workflowId} flush={settlePanelEdits} enqueue={enqueue} />
        <PublishControl
          workflow={workflow}
          readiness={readiness}
          flush={settlePanelEdits}
          enqueue={enqueue}
          hasPendingEdits={() => panelDirtyRef.current || drafts.count > 0}
        />
      </div>
      <ReadinessChecklist
        workflowId={workflowId}
        steps={ordered}
        onGoToStep={setSelectedId}
        onAddStep={openPalette}
      />
      <div className="wb-layout" ref={layoutRef}>
        <section className="wb-list" aria-labelledby={headingId}>
          <div className="wb-list__head">
            <h2 id={headingId} className="wb-list__title">
              {t('workflowBuilder.page.stepsHeading')}
            </h2>
            <fieldset className="wb-view">
              <legend className="visually-hidden">{t('workflowBuilder.view.label')}</legend>
              <button type="button" aria-pressed={view === 'list'} onClick={() => setView('list')}>
                {t('workflowBuilder.view.list')}
              </button>
              <button
                type="button"
                aria-pressed={view === 'canvas'}
                onClick={() => setView('canvas')}
              >
                {t('workflowBuilder.view.canvas')}
              </button>
            </fieldset>
            <fieldset className="wb-history">
              <legend className="visually-hidden">{t('workflowBuilder.history.group')}</legend>
              <button
                type="button"
                aria-disabled={!history.canUndo || undefined}
                onClick={() => history.canUndo && void runHistory('undo')}
              >
                {t('workflowBuilder.history.undo')}
              </button>
              <button
                type="button"
                aria-disabled={!history.canRedo || undefined}
                onClick={() => history.canRedo && void runHistory('redo')}
              >
                {t('workflowBuilder.history.redo')}
              </button>
              <button type="button" onClick={() => setShortcutsOpen(true)}>
                {t('workflowBuilder.shortcuts.open')}
              </button>
            </fieldset>
            {ordered.length > 0 && (
              <button type="button" onClick={openPalette}>
                {t('workflowBuilder.list.addStep')}
              </button>
            )}
          </div>
          {listRefusal?.key === `${KEY}orderStale` ? (
            <StatusBlock
              kind="error"
              message={t(listRefusal.key, listRefusal.params)}
              action={{
                label: t('workflowBuilder.recovery.reloadSteps'),
                onClick: () => void reloadSteps(),
              }}
            />
          ) : (
            <RefusalLine
              refusal={listRefusal}
              onRetry={retryMove}
              onReload={() => void reloadSteps()}
            />
          )}
          {view === 'canvas' && ordered.length > 0 && (
            <>
              <RefusalLine
                refusal={connectRefusal}
                onRetry={() => retryConnect.current?.()}
                onReload={() => void reload()}
              />
              <Suspense
                fallback={
                  <BusyRegion label={t('workflowBuilder.canvas.loading')}>
                    <Skeleton shape="card" count={1} />
                  </BusyRegion>
                }
              >
                <BuilderCanvas
                  workflowId={workflowId}
                  orderIds={optimisticIds}
                  selectedId={selectedId}
                  onSelect={setSelectedId}
                  onMove={moveStep}
                  onDeleteStep={(stepId) => {
                    const step = ordered.find((entry) => entry.id === stepId);
                    if (!step) return;
                    setDeleteRefusal(null);
                    setDeleting(step);
                  }}
                  onReadsFrom={setReadsFromId}
                  onConnect={(source, target) => void connect(source, target)}
                  onReorder={dragOrder}
                  onInsert={openPaletteAt}
                  onDuplicateStep={(stepId) => {
                    const step = ordered.find((entry) => entry.id === stepId);
                    if (step) void duplicateStep(step);
                  }}
                />
              </Suspense>
            </>
          )}
          {/* In Canvas view the list stays one press away, folded under its count. */}
          {view === 'canvas' && ordered.length > 0 ? (
            <details className="wb-list__fold">
              <summary>
                {t('workflowBuilder.canvas.listSummary', { count: ordered.length })}
              </summary>
              {stepList}
            </details>
          ) : (
            stepList
          )}
        </section>
        {selected && (
          <StepPanel
            key={selected.id}
            step={selected}
            workflowId={workflowId}
            order={selectedOrder}
            onSave={savePanelEdit}
            flushRef={flushRef}
            dirtyRef={panelDirtyRef}
            onDetached={trackPanelSave}
            draft={drafts.get(rootFor(selected.id ?? ''))}
            onLeave={(stepId, values) =>
              values ? keepDraft(stepId, values) : drafts.drop(rootFor(stepId))
            }
            onClose={() => setSelectedId(null)}
            onDuplicate={() => void duplicateStep(selected)}
            onSelectStep={setSelectedId}
            onReload={() => void reload()}
            onForbidden={setOwnerOnlyText}
            readersOf={(stepId) => findReaders(queryClient, workflowId, stepId)}
            steps={pickerSteps}
            inputFields={workflow.inputFields}
            problems={graphProblems.flatMap((p) => (p.stepId === selected.id ? p.kind : []))}
            onFocusStepName={(stepId) => {
              setSelectedId(stepId);
              setPendingFocus('name');
            }}
          />
        )}
      </div>
      <ReadsFromDialog
        open={readsFromId !== null && readsFromTarget >= 0}
        order={readsFromTarget + 1}
        options={readsFromOptions}
        onChoose={(sourceId) => {
          const targetId = readsFromId;
          setReadsFromId(null);
          if (targetId) void connect(sourceId, targetId);
        }}
        onClose={() => setReadsFromId(null)}
      />
      <StepPalette
        open={paletteOpen}
        busy={add.isPending}
        refusal={addRefusal}
        unavailable={readiness.data?.unavailableTypes}
        onClose={() => setPaletteOpen(false)}
        onChoose={chooseType}
        onRetry={retryAdd}
        onReload={() => void reload()}
      />
      <AddStepDialog
        open={pendingAdd !== null}
        type={pendingAdd?.type ?? ''}
        fields={pendingAdd ? requiredFieldsOf(pendingAdd.type) : []}
        busy={add.isPending}
        refusal={addRefusal}
        order={insertAt ?? ordered.length + 1}
        steps={ordered
          .slice(0, insertAt === null ? ordered.length : insertAt - 1)
          .map((step, index) => ({ order: index + 1, name: step.name, type: step.type }))}
        files={pendingAdd ? stepTypes.lookup(pendingAdd.type)?.files : undefined}
        filesOf={(type) => stepTypes.lookup(type)?.files}
        onConfirm={(config) => {
          if (pendingAdd) void addStep(pendingAdd.type, pendingAdd.name, config);
        }}
        onCancel={cancelPendingAdd}
        onRetry={retryAdd}
        onReload={() => void reload()}
      />
      <ConfirmDialog
        open={deleting !== null}
        title={t('workflowBuilder.list.deleteTitle')}
        message={t('workflowBuilder.list.deleteMessage', {
          name: deleting ? stepDisplayName(t, deleting) : '',
        })}
        confirmLabel={t('workflowBuilder.list.deleteConfirm')}
        busyLabel={t('workflowBuilder.list.deleting')}
        error={deleteRefusal ? refusalText(t, deleteRefusal) : null}
        busy={remove.isPending}
        onCancel={() => setDeleting(null)}
        onConfirm={() => void deleteStep(deleting)}
      />
      <ReadersDialog
        open={blocked !== null}
        serverLine={blocked?.serverLine}
        readers={blocked?.readers ?? []}
        busy={remove.isPending}
        refusal={blocked?.refusal ?? null}
        onEdit={(stepId) => {
          setBlocked(null);
          setSelectedId(stepId);
          setPendingFocus('name');
        }}
        onRetry={() => (blocked?.retry ? blocked.retry() : void deleteStep(blocked?.step ?? null))}
        onReload={() => {
          setBlocked(null);
          void reload();
        }}
        onClose={() => setBlocked(null)}
      />
      <ShortcutsDialog open={shortcutsOpen} onClose={() => setShortcutsOpen(false)} />
      <p role="status" aria-live="polite" className="visually-hidden">
        {announcement}
      </p>
    </div>
  );
}

/** The owner-only editor at `/workflows/:id/edit`: loads the workflow and refuses everyone else. */
export function WorkflowBuilderPage() {
  const { t } = useTranslation();
  const { id = '' } = useParams();
  const query = useBuilderWorkflow(id);

  if (query.isPending) {
    return (
      <BusyRegion label={t('workflowBuilder.page.loading')}>
        <Skeleton shape="row" count={3} />
      </BusyRegion>
    );
  }
  if (query.isError) {
    const status = query.error instanceof ApiError ? query.error.status : undefined;
    if (status === 404) {
      return (
        <StatusBlock
          kind="empty"
          message={t('workflowBuilder.errors.notFound')}
          action={{ label: t('workflowBuilder.page.toList'), to: '/workflows' }}
        />
      );
    }
    if (status === 403) {
      return (
        <StatusBlock
          kind="empty"
          message={t('workflowBuilder.errors.ownerOnly')}
          action={{ label: t('workflowBuilder.page.toDetail'), to: `/workflows/${id}` }}
        />
      );
    }
    return (
      <StatusBlock
        kind="error"
        message={t('workflowBuilder.page.loadFailed')}
        action={{ label: t('workflowBuilder.page.retry'), onClick: () => void query.refetch() }}
      />
    );
  }
  if (!query.data.owned) {
    return (
      <StatusBlock
        kind="empty"
        message={t('workflowBuilder.errors.ownerOnly')}
        action={{ label: t('workflowBuilder.page.toDetail'), to: `/workflows/${id}` }}
      />
    );
  }
  return <BuilderEditor workflow={query.data} />;
}
