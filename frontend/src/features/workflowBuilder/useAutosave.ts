import { useCallback, useEffect, useRef, useState } from 'react';

export const AUTOSAVE_DELAY_MS = 1500;

/** `rejected`: the server named a field to fix; `failed`: nothing about the text was wrong (network, session). */
export type SaveOutcome = 'ok' | 'rejected' | 'failed';

export type AutosaveStatus = 'saved' | 'pending' | 'saving' | 'invalid' | 'failed';

interface AutosaveOptions {
  /** The typed values differ from the stored ones. */
  readonly dirty: boolean;
  /** The typed values pass every client check; an invalid value is never sent. */
  readonly valid: boolean;
  /** Changes on every edit, so a pause after a failure lasts only until the next change. */
  readonly signature: string;
  /** Sends the changed keys of the current values. */
  readonly send: () => Promise<SaveOutcome>;
  /** Sends the last body again. */
  readonly resend: () => Promise<SaveOutcome>;
  /** Told of the follow-up write a closing panel chains behind its request in flight. */
  readonly onDetached?: ((done: Promise<unknown>) => void) | undefined;
  /**
   * Told what the closing panel leaves behind once its last request is answered: `behind` when typed
   * values will never be sent (invalid, paused after a failure, a lost session), `clean` when
   * nothing typed differs from what is stored.
   */
  readonly onLeave?: ((state: 'behind' | 'clean') => void) | undefined;
  readonly delay?: number;
}

/**
 * Saves typed fields `delay` ms after the last change, one request in flight at a time. A change
 * made during a request is sent once, with the newest values, when the answer is in. A failed
 * save pauses autosave until the next change or an explicit save.
 */
export function useAutosave({
  dirty,
  valid,
  signature,
  send,
  resend,
  onDetached,
  onLeave,
  delay = AUTOSAVE_DELAY_MS,
}: Readonly<AutosaveOptions>) {
  const [saving, setSaving] = useState(false);
  // The last failed save and the values it carried, for the status line.
  const [failure, setFailure] = useState<{ outcome: SaveOutcome; signature: string } | null>(null);
  const latest = useRef({
    dirty,
    valid,
    signature,
    send,
    resend,
    onDetached,
    onLeave,
  });
  const timer = useRef<number | undefined>(undefined);
  const inflight = useRef(false);
  const queued = useRef(false);
  const sentSignature = useRef<string | null>(null);
  const pausedSignature = useRef<string | null>(null);

  useEffect(() => {
    latest.current = { dirty, valid, signature, send, resend, onDetached, onLeave };
  });

  // The request now out, so a caller that must not go on before it settles can wait for it.
  const running = useRef<Promise<SaveOutcome> | null>(null);

  const submit = useCallback(async (job: () => Promise<SaveOutcome>) => {
    inflight.current = true;
    setSaving(true);
    const sent = latest.current.signature;
    const run = job();
    running.current = run;
    const result = await run;
    running.current = null;
    inflight.current = false;
    if (result === 'ok') sentSignature.current = sent;
    else pausedSignature.current = sent;
    setFailure(result === 'ok' ? null : { outcome: result, signature: sent });
    setSaving(false);
  }, []);

  /** `manual` is a press of Save now or Ctrl+S: it goes through even while autosave is paused. */
  const flush = useCallback(
    (manual = false) => {
      window.clearTimeout(timer.current);
      const { dirty: isDirty, valid: isValid, signature: current, send: sendNow } = latest.current;
      if (!isDirty || !isValid) return;
      if (inflight.current) {
        queued.current = true;
        return;
      }
      if (current === sentSignature.current) return;
      if (!manual && current === pausedSignature.current) return;
      void submit(sendNow);
    },
    [submit],
  );

  /**
   * Sends whatever is pending and resolves once nothing is waiting; rejects when a request was
   * refused or failed, or when the typed values are not valid, so the caller can stop.
   */
  const settle = useCallback(async () => {
    const failed = () => new Error('Pending changes were not saved');
    // Each request must be answered before the next is looked at, so the await in the loop is the point.
    while (running.current) {
      if ((await running.current) !== 'ok') throw failed();
    }
    const { dirty: isDirty, valid: isValid, signature: current } = latest.current;
    if (!isDirty) return;
    if (!isValid) throw failed();
    if (current === sentSignature.current) return;
    window.clearTimeout(timer.current);
    void submit(latest.current.send);
    if (running.current && (await running.current) !== 'ok') throw failed();
  }, [submit]);

  const retry = useCallback(() => {
    void submit(latest.current.resend);
  }, [submit]);

  useEffect(() => {
    if (!dirty || !valid || signature === pausedSignature.current) return;
    timer.current = window.setTimeout(flush, delay);
    return () => window.clearTimeout(timer.current);
  }, [signature, dirty, valid, delay, flush]);

  useEffect(() => {
    if (saving || !queued.current) return;
    queued.current = false;
    flush();
  }, [saving, flush]);

  // Leaving the panel (another step, another page) sends what is still waiting. While a request is
  // out, the effect above can no longer run, so the follow-up is chained on that request and handed
  // to `onDetached`, which lets the owner wait for a write nobody else is holding.
  useEffect(() => {
    const leave = () => {
      const {
        dirty: isDirty,
        valid: isValid,
        signature: current,
        onLeave: report,
      } = latest.current;
      const sendable = isValid && current !== pausedSignature.current;
      if (!isDirty) report?.('clean');
      else if (current !== sentSignature.current && !sendable) report?.('behind');
      flush();
    };
    return () => {
      const out = running.current;
      if (!out) {
        leave();
        return;
      }
      const followUp = async () => {
        await out;
        leave();
        await running.current;
      };
      latest.current.onDetached?.(followUp());
    };
  }, [flush]);

  const failedNow = failure?.signature === signature ? failure.outcome : null;
  let status: AutosaveStatus = 'saved';
  if (saving) status = 'saving';
  else if (dirty && failedNow === 'failed') status = 'failed';
  else if (dirty && (!valid || failedNow === 'rejected')) status = 'invalid';
  else if (dirty) status = 'pending';

  return { status, saving, flush, settle, submit, retry };
}
