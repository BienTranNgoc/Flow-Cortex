import { useQueryClient } from '@tanstack/react-query';
import type { TFunction } from 'i18next';
import { useEffect, useMemo, useRef, useState, type ChangeEvent, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import type { SalesRequest, StartRunRequest } from '@flow-cortex/api-client';
import { useTransitionNavigate } from '../../app/useTransitionNavigate';
import { activeLocale } from '../../lib/i18n';
import { CreditsRefusal } from '../credits/CreditsRefusal';
import { invalidateBalance } from '../credits/useBalance';
import { startProblem, type IncompleteWorkflow } from './startProblem';
import { EMPTY_IMAGE_LIST, imageFileProblem } from './ad-video/adVideoUpload';
import './DubStart.css';
import {
  DOCUMENT,
  documentFileProblem,
  IMAGE,
  mediaFileProblem,
  NO_DOCUMENT,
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

const VOICES: readonly { value: Voice; labelKey: string }[] = [
  { value: 'female', labelKey: 'dub.start.voiceFemale' },
  { value: 'male', labelKey: 'dub.start.voiceMale' },
];

const SALES_FIELDS: readonly SalesField[] = ['product', 'price', 'offer'];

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

/** A check made here (translated at render) or a field message the server wrote (shown as received). */
type FieldProblem = { kind: 'check'; problem: FileProblem } | { kind: 'server'; message: string };

const asCheck = (problem: FileProblem | null): FieldProblem | null =>
  problem ? { kind: 'check', problem } : null;

const problemText = (shown: FieldProblem, t: TFunction): string =>
  shown.kind === 'server'
    ? shown.message
    : t(shown.problem.messageKey, shown.problem.values ?? {});

type SalesProblems = Partial<Record<SalesField, FieldProblem | undefined>>;

function startButtonLabel(phase: StartPhase | null, t: TFunction): string {
  if (phase?.kind === 'uploading') {
    return t('workflow.start.uploadingPercent', { percent: phase.percent });
  }
  return phase?.kind === 'starting' ? t('workflow.start.starting') : t('workflow.start.button');
}

const accepts = (extensions: readonly string[]) =>
  extensions.map((extension) => `.${extension}`).join(',');

/** What differs between the files a run can start with. */
const MODES = {
  media: {
    label: 'workflow.start.mediaFile',
    accept: undefined,
    fileProblem: mediaFileProblem,
    missing: NO_FILE,
  },
  image: {
    label: 'workflow.start.imageLabel',
    accept: accepts(IMAGE.extensions),
    fileProblem: imageFileProblem,
    missing: EMPTY_IMAGE_LIST,
  },
  document: {
    label: 'workflow.start.documentLabel',
    accept: accepts(DOCUMENT.extensions),
    fileProblem: documentFileProblem,
    missing: NO_DOCUMENT,
  },
} as const;

/**
 * Start form of a workflow whose first step works on an uploaded file, of the kind `mode` names.
 * Pressing Start uploads the picked file and then starts the run, as one sequence; Start stays
 * focusable while it runs and a press during it changes nothing. A refusal because a step is not
 * configured goes to `onIncomplete`, which the page shows above the form.
 * The dub workflow also asks for a voice and, optionally, for what the video sells, and says where
 * the speech goes and which videos fit.
 */
export function MediaStartForm({
  workflowId,
  disabled,
  onIncomplete,
  mode = 'media',
  dub = false,
  unavailable = false,
}: Readonly<{
  workflowId: string;
  disabled: boolean;
  onIncomplete: (problem: IncompleteWorkflow | null) => void;
  mode?: keyof typeof MODES;
  dub?: boolean;
  /** The server reports the dub workflow switched off: nothing may be started. */
  unavailable?: boolean;
}>) {
  const { t } = useTranslation();
  const { go } = useTransitionNavigate();
  const queryClient = useQueryClient();
  const createUpload = useCreateUploadMutation();
  const startRun = useStartRunMutation(workflowId);
  const { label, accept, fileProblem, missing } = MODES[mode];
  const start = useMemo(
    () =>
      createStartWithUpload(
        {
          requestUpload: createUpload.mutateAsync,
          uploadFile,
          startRun: startRun.mutateAsync,
        },
        mode === 'image' ? 'image' : 'media',
      ),
    [createUpload.mutateAsync, startRun.mutateAsync, mode],
  );
  const [file, setFile] = useState<File | null>(null);
  const [fieldProblem, setFieldProblem] = useState<FieldProblem | null>(null);
  const [phase, setPhase] = useState<StartPhase | null>(null);
  const [failure, setFailure] = useState<Failure | null>(null);
  const [voice, setVoice] = useState<Voice>('female');
  const [sales, setSales] = useState<Record<SalesField, string>>({
    product: '',
    price: '',
    offer: '',
  });
  const [salesProblems, setSalesProblems] = useState<SalesProblems>({});
  const [salesOpen, setSalesOpen] = useState(false);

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
    setFieldProblem(picked ? asCheck(fileProblem(picked)) : null);
  };

  const showFailure = (error: unknown) => {
    if (error instanceof StartStageError && error.stage === 'upload') {
      setFailure({ kind: 'upload' });
      return;
    }
    const stageError = error instanceof StartStageError ? error : null;
    const problem = startProblem(stageError ? stageError.cause : error, undefined, t, activeLocale());
    if (problem.kind === 'field') {
      setFieldProblem({ kind: 'server', message: problem.message });
    } else if (problem.kind === 'sales') {
      const refused: SalesProblems = {};
      for (const name of SALES_FIELDS) {
        const message = problem.errors[name];
        if (message) refused[name] = { kind: 'server', message };
      }
      setSalesProblems(refused);
      setSalesOpen(true);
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
    setSalesProblems(refused ? { price: { kind: 'check', problem: PRICE_PROBLEM } } : {});
    if (refused) setSalesOpen(true);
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
      setFieldProblem(asCheck(missing));
      return;
    }
    if (badPrice || fileProblem(file)) {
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
    <form
      onSubmit={onSubmit}
      noValidate
      aria-label={t('workflow.start.formLabel')}
      className="media-start-form"
    >
      <div className="field">
        <label htmlFor="run-file">{t(label)}</label>
        <input
          id="run-file"
          type="file"
          accept={accept}
          required
          onChange={onPick}
          aria-invalid={fieldProblem ? true : undefined}
          aria-describedby={fileDescription}
        />
        {dub && (
          <p id="run-file-hint" className="field-hint run-file-hint">
            <span>{t('dub.start.length')}</span> <span>{t('dub.start.saveFirst')}</span>
          </p>
        )}
        {fieldProblem && (
          <div id="run-file-problem" className="field-error" role="alert">
            <p>{problemText(fieldProblem, t)}</p>
          </div>
        )}
      </div>
      {dub && (
        <>
          <fieldset className="voice-choice" disabled={phase !== null}>
            <legend>{t('dub.start.voice')}</legend>
            {VOICES.map((option) => (
              <label key={option.value} className="voice-option">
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
                {t(option.labelKey)}
              </label>
            ))}
          </fieldset>
          <details
            className="sales-disclosure"
            open={salesOpen}
            onToggle={(event) => setSalesOpen(event.currentTarget.open)}
          >
            <summary>{t('dub.start.sales')}</summary>
            <fieldset
              className="voice-choice sales-details"
              disabled={phase !== null}
              aria-describedby="run-sales-hint"
            >
              <legend className="visually-hidden">{t('dub.start.sales')}</legend>
              <p id="run-sales-hint" className="field-hint">
                {t('dub.start.salesHint')}
              </p>
              {SALES_FIELDS.map((name) => {
                const problem = salesProblems[name];
                return (
                  <div key={name} className="field">
                    <label htmlFor={`run-sales-${name}`}>{t(`dub.start.${name}`)}</label>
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
                      aria-invalid={problem ? true : undefined}
                      aria-describedby={problem ? `run-sales-${name}-problem` : undefined}
                    />
                    {problem && (
                      <div id={`run-sales-${name}-problem`} className="field-error" role="alert">
                        <p>{problemText(problem, t)}</p>
                      </div>
                    )}
                  </div>
                );
              })}
            </fieldset>
          </details>
        </>
      )}
      {phase && (
        <progress
          className="upload-progress"
          max={100}
          value={phase.kind === 'uploading' ? phase.percent : 100}
          aria-label={t('workflow.start.uploadProgress')}
        />
      )}
      {failure?.kind === 'upload' && (
        <div role="alert">
          <p>{t('workflow.start.uploadUnfinished')}</p>
          <button type="button" onClick={() => file && !priceRefused() && void run(file)}>
            {t('workflow.start.retry')}
          </button>
        </div>
      )}
      {failure?.kind === 'alert' && (
        <div role="alert">
          <p>{failure.message}</p>
          <p>{t('workflow.start.nextActionLater')}</p>
        </div>
      )}
      {failure?.kind === 'credits' && (
        <CreditsRefusal
          message={failure.message}
          busy={phase !== null}
          onRunAnyway={resend ? () => void runAnyway(resend) : undefined}
        />
      )}
      {dub && <p className="field-hint">{t('dub.start.sentToGemini')}</p>}
      {unavailable && <p className="start-switched-off">{t('dub.start.switchedOff')}</p>}
      <button
        type="submit"
        className="cortex-btn cortex-btn--primary"
        aria-busy={phase !== null}
        disabled={disabled || unavailable}
      >
        {startButtonLabel(phase, t)}
      </button>
    </form>
  );
}
