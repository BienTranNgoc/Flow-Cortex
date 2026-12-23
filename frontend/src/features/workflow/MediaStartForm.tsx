import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useRef, useState, type ChangeEvent, type FormEvent } from 'react';
import type { SalesRequest, StartRunRequest } from '@flow-cortex/api-client';
import { useTransitionNavigate } from '../../app/useTransitionNavigate';
import { CreditsRefusal } from '../credits/CreditsRefusal';
import { invalidateBalance } from '../credits/useBalance';
import { DUB_SWITCHED_OFF, SAVE_FIRST } from './dubWorkflow';
import { startProblem, type IncompleteWorkflow } from './startProblem';
import {
  mediaFileProblem,
  NO_FILE,
  PRICE_PROBLEM,
  priceSchema,
  SALES_TEXT_MAX,
  voiceSchema,
  type FileProblem,
  type SalesField,
  type Voice,
} from './startRunSchema';
import { createStartWithUpload, StartStageError, type StartPhase } from './startWithUpload';
import { uploadFile } from './uploadFile';
import { useCreateUploadMutation, useStartRunMutation } from './useWorkflows';

const NEXT_ACTION = 'Try again later, or go back to the Workflows list.';

const VOICES: readonly { value: Voice; label: string }[] = [
  { value: 'female', label: 'Nữ' },
  { value: 'male', label: 'Nam' },
];

const SALES_FIELDS: readonly { name: SalesField; label: string }[] = [
  { name: 'product', label: 'Product name' },
  { name: 'price', label: 'Price (VND)' },
  { name: 'offer', label: 'Offer' },
];

/** The `sales` option for what was typed, or `undefined` when every field is blank. */
function salesOption(typed: Record<SalesField, string>): SalesRequest | undefined {
  const product = typed.product.trim();
  const price = priceSchema.safeParse(typed.price).data;
  const offer = typed.offer.trim();
  return product || price || offer
    ? { ...(product && { product }), ...(price && { price }), ...(offer && { offer }) }
    : undefined;
}

type Failure =
  | { kind: 'upload' }
  | { kind: 'alert'; message: string }
  | { kind: 'credits'; message: string; resend: StartRunRequest | null };

function startButtonLabel(phase: StartPhase | null): string {
  if (phase?.kind === 'uploading') {
    return `Uploading… ${phase.percent} %`;
  }
  return phase?.kind === 'starting' ? 'Starting…' : 'Start run';
}

/**
 * Start form of a workflow whose first step works on an uploaded file. Pressing Start uploads the
 * picked file and then starts the run, as one sequence; Start stays focusable while it runs and a
 * press during it changes nothing. A refusal because a step is not configured goes to
 * `onIncomplete`, which the page shows next to the pipeline; every new start clears it.
 * The dub workflow also asks for a voice and, optionally, for what the video sells, and says where
 * the speech goes and which videos fit.
 */
export function MediaStartForm({
  workflowId,
  disabled,
  dub,
  unavailable,
  onIncomplete,
}: Readonly<{
  workflowId: string;
  disabled: boolean;
  dub: boolean;
  /** The server reports the workflow switched off: nothing may be started. */
  unavailable: boolean;
  onIncomplete: (problem: IncompleteWorkflow | null) => void;
}>) {
  const { go } = useTransitionNavigate();
  const queryClient = useQueryClient();
  const createUpload = useCreateUploadMutation();
  const startRun = useStartRunMutation(workflowId);
  const start = useMemo(
    () =>
      createStartWithUpload({
        requestUpload: createUpload.mutateAsync,
        uploadFile,
        startRun: startRun.mutateAsync,
      }),
    [createUpload.mutateAsync, startRun.mutateAsync],
  );
  const [file, setFile] = useState<File | null>(null);
  const [fieldProblem, setFieldProblem] = useState<FileProblem | null>(null);
  const [phase, setPhase] = useState<StartPhase | null>(null);
  const [failure, setFailure] = useState<Failure | null>(null);
  const [voice, setVoice] = useState<Voice>('female');
  const [sales, setSales] = useState<Record<SalesField, string>>({
    product: '',
    price: '',
    offer: '',
  });
  const [salesProblems, setSalesProblems] = useState<Partial<Record<SalesField, string>>>({});

  // A run started from here still starts after the member left, but must not pull them back to it.
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const onPick = (event: ChangeEvent<HTMLInputElement>) => {
    if (phase) {
      return;
    }
    const picked = event.target.files?.[0] ?? null;
    setFile(picked);
    setFailure(null);
    setFieldProblem(picked ? mediaFileProblem(picked) : null);
  };

  const showFailure = (error: unknown) => {
    if (error instanceof StartStageError && error.stage === 'upload') {
      setFailure({ kind: 'upload' });
      return;
    }
    const stageError = error instanceof StartStageError ? error : null;
    const problem = startProblem(stageError ? stageError.cause : error);
    if (problem.kind === 'field') {
      setFieldProblem({ message: problem.message });
    } else if (problem.kind === 'sales') {
      setSalesProblems(problem.errors);
    } else if (problem.kind === 'incomplete') {
      onIncomplete(problem);
    } else if (problem.kind === 'credits') {
      const refused = problem.canRunAnyway ? stageError?.request : undefined;
      setFailure({
        kind: 'credits',
        message: problem.message,
        resend: refused ? { ...refused, acknowledgeCost: true } : null,
      });
    } else {
      setFailure({ kind: 'alert', message: problem.message });
    }
  };

  const settle = async (started: Promise<string | null>) => {
    try {
      const runId = await started;
      // `null`: this press came while a start was already running, which owns the form state.
      if (runId !== null) {
        void invalidateBalance(queryClient);
        if (mounted.current) {
          go(`/workflows/${workflowId}/runs/${runId}`);
        }
      }
    } catch (error) {
      setPhase(null);
      showFailure(error);
    }
  };

  const clearProblems = () => {
    setFailure(null);
    setFieldProblem(null);
    setSalesProblems({});
    onIncomplete(null);
  };

  const priceRefused = () => {
    const refused = sales.price.trim() !== '' && !priceSchema.safeParse(sales.price).success;
    setSalesProblems(refused ? { price: PRICE_PROBLEM } : {});
    return refused;
  };

  const run = (picked: File) => {
    clearProblems();
    const sold = salesOption(sales);
    const options = { voice, ...(sold && { sales: sold }) };
    return settle(start(picked, setPhase, dub ? options : undefined));
  };

  const runAnyway = (request: StartRunRequest) => {
    clearProblems();
    return settle(start.resend(request, setPhase));
  };

  const onSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (phase || unavailable) {
      return;
    }
    const badPrice = priceRefused();
    if (!file) {
      setFieldProblem(NO_FILE);
      return;
    }
    if (badPrice || mediaFileProblem(file)) {
      return;
    }
    void run(file);
  };

  const resend = failure?.kind === 'credits' ? failure.resend : null;
  const fileDescription =
    [dub ? 'run-file-hint' : null, fieldProblem ? 'run-file-problem' : null]
      .filter(Boolean)
      .join(' ') || undefined;

  return (
    <form onSubmit={onSubmit} noValidate aria-label="Start run" className="media-start-form">
      {dub && (
        <fieldset className="voice-choice" disabled={phase !== null}>
          <legend>Voice</legend>
          {VOICES.map((option) => (
            <label key={option.value} className="voice-option" lang="vi">
              <input
                type="radio"
                name="voice"
                value={option.value}
                checked={voice === option.value}
                onChange={(event) => {
                  const picked = voiceSchema.safeParse(event.target.value);
                  if (picked.success) setVoice(picked.data);
                }}
              />
              {option.label}
            </label>
          ))}
        </fieldset>
      )}
      {dub && (
        <fieldset
          className="voice-choice sales-details"
          disabled={phase !== null}
          aria-describedby="run-sales-hint"
        >
          <legend>Sales video (optional)</legend>
          <p id="run-sales-hint" className="field-hint">
            Fill in any of these to get a Vietnamese sales script instead of a plain translation.
            Chinese text in the picture stays. Use only clips you have the right to reuse.
          </p>
          {SALES_FIELDS.map(({ name, label }) => (
            <div key={name} className="field">
              <label htmlFor={`run-sales-${name}`}>{label}</label>
              <input
                id={`run-sales-${name}`}
                type="text"
                lang="vi"
                autoComplete="off"
                inputMode={name === 'price' ? 'decimal' : undefined}
                maxLength={name === 'price' ? undefined : SALES_TEXT_MAX}
                value={sales[name]}
                onChange={(event) => {
                  const typed = event.target.value;
                  setSales((current) => ({ ...current, [name]: typed }));
                  setSalesProblems((current) => ({ ...current, [name]: undefined }));
                }}
                aria-invalid={salesProblems[name] ? true : undefined}
                aria-describedby={salesProblems[name] ? `run-sales-${name}-problem` : undefined}
              />
              {salesProblems[name] && (
                <div id={`run-sales-${name}-problem`} className="field-error" role="alert">
                  <p>{salesProblems[name]}</p>
                </div>
              )}
            </div>
          ))}
        </fieldset>
      )}
      <div className="field">
        <label htmlFor="run-file">Media file</label>
        <input
          id="run-file"
          type="file"
          required
          onChange={onPick}
          aria-invalid={fieldProblem ? true : undefined}
          aria-describedby={fileDescription}
        />
        {dub && (
          <p id="run-file-hint" className="field-hint run-file-hint">
            <span>Videos up to 60 seconds.</span> <span>{SAVE_FIRST}</span>
          </p>
        )}
        {fieldProblem && (
          <div id="run-file-problem" className="field-error" role="alert">
            <p>{fieldProblem.message}</p>
          </div>
        )}
      </div>
      {phase && (
        <progress
          className="upload-progress"
          max={100}
          value={phase.kind === 'uploading' ? phase.percent : 100}
          aria-label="Upload progress"
        />
      )}
      {failure?.kind === 'upload' && (
        <div role="alert">
          <p>The upload didn&apos;t finish. Try again.</p>
          <button type="button" onClick={() => file && !priceRefused() && void run(file)}>
            Retry
          </button>
        </div>
      )}
      {failure?.kind === 'alert' && (
        <div role="alert">
          <p>{failure.message}</p>
          <p>{NEXT_ACTION}</p>
        </div>
      )}
      {failure?.kind === 'credits' && (
        <CreditsRefusal
          message={failure.message}
          busy={phase !== null}
          onRunAnyway={resend ? () => void runAnyway(resend) : undefined}
        />
      )}
      {dub && (
        <p className="field-hint">
          The speech in your video, and any sales details you fill in, are sent to Google Gemini to
          translate and voice it.
        </p>
      )}
      {unavailable && dub && <p className="start-switched-off">{DUB_SWITCHED_OFF}</p>}
      <button type="submit" aria-busy={phase !== null} disabled={disabled || unavailable}>
        {startButtonLabel(phase)}
      </button>
    </form>
  );
}
