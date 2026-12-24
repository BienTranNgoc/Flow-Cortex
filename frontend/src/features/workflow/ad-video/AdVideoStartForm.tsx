import { ArrowLeft, FilmSlate } from '@phosphor-icons/react';
import { useQueryClient } from '@tanstack/react-query';
import type { TFunction } from 'i18next';
import {
  useEffect,
  useMemo,
  useRef,
  useState,
  type ChangeEvent,
  type DragEvent,
  type FormEvent,
  type ReactNode,
} from 'react';
import { useTranslation } from 'react-i18next';
import { useLocation } from 'react-router-dom';
import type { AdVideoRunRequest, RunResponse } from '@flow-cortex/api-client';
import { useTransitionNavigate } from '../../../app/useTransitionNavigate';
import { PageHeading } from '../../../app/PageHeading';
import { activeLocale } from '../../../lib/i18n';
import { CreditsRefusal } from '../../credits/CreditsRefusal';
import { invalidateBalance } from '../../credits/useBalance';
import { newUuidV4 } from '../../support/uuid';
import { CLIP_COLD_START_ID, CLIP_REASON_ID, clipUnavailableText } from '../clipGuard';
import { startProblem, type IncompleteWorkflow } from '../startProblem';
import { uploadFile } from '../uploadFile';
import { useCreateUploadMutation, useStartAdVideoRunMutation } from '../useWorkflows';
import { AdVideoAudioVoiceFields } from './AdVideoOptionsFields';
import { AdVideoInputDialog } from './AdVideoInputDialog';
import { checkAdVideoInputs, imageIssueTarget, type AdVideoInputCheck } from './adVideoInputChecks';
import { AdVideoPreviewPanel } from './AdVideoPreviewPanel';
import { AdVideoStepper, type AdVideoWizardStep } from './AdVideoStepper';
import { Toast } from '../../../app/Toast';
import { AssetPickerField, type AssetMode } from './AssetPickerField';
import { ProductImageDropzone, type ImageError } from './ProductImageDropzone';
import { validateAdVideoForm, type AdVideoFieldErrors } from './adVideoValidation';
import { FilmSceneFields } from './FilmSceneFields';
import { TemplateChoiceStep } from './TemplateChoiceStep';
import {
  backgroundPresetLabel,
  mcPresetLabel,
  templateName,
  useAdVideoTemplatesQuery,
  type AdVideoTemplateId,
  type VoiceGender,
} from './adVideoPresets';
import {
  classifyPickedImages,
  createMultiUpload,
  firstImageProblem,
  MAX_IMAGES,
  MultiUploadError,
  type ImageProblem,
  type MultiUploadPhase,
  type PickImagesResult,
} from './adVideoUpload';
import {
  readInitialDraft,
  readInitialScenes,
  TEXT_FIELDS,
  useProductDraftImages,
  type TextFieldName,
} from './useProductDraftImages';

type Failure =
  | { kind: 'upload' }
  | { kind: 'alert'; message: string }
  | { kind: 'credits'; message: string; resend: AdVideoRunRequest | null };

const FORM_ID = 'ad-video-start-form';

const asCheck = (problem: ImageProblem | null): ImageError | null =>
  problem ? { kind: 'check', problem } : null;

function startButtonLabel(phase: MultiUploadPhase | null, t: TFunction): string {
  if (phase?.kind === 'requesting') {
    return t('workflow.adVideo.preparing');
  }
  if (phase?.kind === 'uploading') {
    return t('workflow.adVideo.uploading', { index: phase.index + 1, total: phase.total });
  }
  return t('workflow.adVideo.wizard.createVideo');
}

function hasProductDraftState(state: unknown): boolean {
  if (!state || typeof state !== 'object' || !('productDraft' in state)) {
    return false;
  }
  const draft = (state as { productDraft?: unknown }).productDraft;
  return Boolean(draft && typeof draft === 'object');
}

function resolveMcLabel(
  templateId: AdVideoTemplateId,
  mcMode: AssetMode,
  mcFile: File | null,
  presetLabel: string | null,
): string | null {
  if (templateId !== 'mc-v1') return null;
  return mcMode === 'upload' ? (mcFile?.name ?? null) : presetLabel;
}

function resolveBgLabel(
  bgMode: AssetMode,
  bgFile: File | null,
  sceneNote: string,
  presetLabel: string | null,
): string | null {
  if (bgMode === 'upload') return bgFile?.name ?? null;
  if (bgMode === 'note') return sceneNote.trim() || null;
  return presetLabel;
}

/** Two-step Ad-Video creation wizard: Step 1 choose a template, Step 2 product setup & preview. */
export function AdVideoStartForm({
  title,
  headerActions,
  disabled,
  onIncomplete,
  initialTemplateId = 'showroom-v1',
  defaultEstimatedCredits,
}: Readonly<{
  title?: string | undefined;
  headerActions?: ReactNode;
  disabled: boolean;
  onIncomplete: (problem: IncompleteWorkflow | null) => void;
  initialTemplateId?: AdVideoTemplateId | undefined;
  defaultEstimatedCredits?: number | undefined;
}>) {
  const { t } = useTranslation();
  const { go } = useTransitionNavigate();
  const location = useLocation();
  const queryClient = useQueryClient();
  const [requestKey, setRequestKey] = useState(() => newUuidV4());
  const createUpload = useCreateUploadMutation();
  const startRun = useStartAdVideoRunMutation(requestKey);
  const catalogQuery = useAdVideoTemplatesQuery();
  const catalog = catalogQuery.data;
  const clipReason = clipUnavailableText(t, catalog?.clipAvailability);
  const uploadAll = useMemo(
    () =>
      createMultiUpload({
        requestUpload: createUpload.mutateAsync,
        uploadFile,
      }),
    [createUpload.mutateAsync],
  );

  const [step, setStep] = useState<AdVideoWizardStep>(() =>
    hasProductDraftState(location.state) ? 'setup' : 'choose',
  );
  const [templateId, setTemplateId] = useState<AdVideoTemplateId>(initialTemplateId);
  const [audioMode, setAudioMode] = useState<'voice_bgm' | 'music_only'>('voice_bgm');
  const [voiceGender, setVoiceGender] = useState<VoiceGender>('male');
  const [autoApprove, setAutoApprove] = useState(false);
  const [pickedMcMode, setMcMode] = useState<AssetMode>('preset');
  const mcUploadAllowed = catalog?.mcUploadEnabled === true;
  const mcMode: AssetMode = mcUploadAllowed ? pickedMcMode : 'preset';
  const [mcPresetId, setMcPresetId] = useState<string>('mc-nu-tre');
  const [mcFile, setMcFile] = useState<File | null>(null);
  const [bgMode, setBgMode] = useState<AssetMode>('preset');
  const [bgPresetId, setBgPresetId] = useState<string | null>(null);
  const [bgFile, setBgFile] = useState<File | null>(null);
  const [sceneNote, setSceneNote] = useState('');
  const [sceneTexts, setSceneTexts] = useState<string[]>(() => readInitialScenes(location.state));
  const isFilm = templateId === 'film-v1';

  const [text, setText] = useState<Record<TextFieldName, string>>(() =>
    readInitialDraft(location.state),
  );
  const { files, setFiles, previewUrls, restoringImages, unrestoredImages } =
    useProductDraftImages(location.state);
  const [fieldErrors, setFieldErrors] = useState<AdVideoFieldErrors>({});
  const [validationToastKeys, setValidationToastKeys] = useState<string[] | null>(null);
  const [dragOver, setDragOver] = useState(false);
  const [imageError, setImageError] = useState<ImageError | null>(null);
  const [pickFeedback, setPickFeedback] = useState<PickImagesResult | null>(null);
  const [phase, setPhase] = useState<MultiUploadPhase | null>(null);
  const [checking, setChecking] = useState(false);
  const [inspection, setInspection] = useState<{
    body: AdVideoRunRequest;
    result: AdVideoInputCheck;
    seq: number;
  } | null>(null);
  const [failure, setFailure] = useState<Failure | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);
  const uploaded = useRef(new WeakMap<File, string>());
  const activeCheck = useRef<AbortController>();
  const submissionSeq = useRef(0);
  const working = useRef(false);

  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      activeCheck.current?.abort();
    };
  }, []);

  useEffect(() => {
    submissionSeq.current += 1;
    setRequestKey(newUuidV4());
    activeCheck.current?.abort();
    setInspection(null);
  }, [
    templateId,
    audioMode,
    voiceGender,
    autoApprove,
    mcMode,
    mcPresetId,
    mcFile,
    bgMode,
    bgPresetId,
    bgFile,
    sceneNote,
    sceneTexts,
    text,
    files,
    step,
  ]);

  const previewUrl = previewUrls[0] ?? null;

  const selectedMcPreset = catalog?.mcPresets.find((p) => p.id === mcPresetId) ?? null;
  const selectedBgPreset = catalog?.backgroundPresets.find((p) => p.id === bgPresetId) ?? null;
  const activeTemplateSpec = catalog?.templates.find((tpl) => tpl.id === templateId) ?? null;
  const estimatedCredits =
    activeTemplateSpec?.estimatedCredits ?? defaultEstimatedCredits ?? undefined;

  const posterByTemplate: Partial<Record<AdVideoTemplateId, string | undefined>> = useMemo(
    () => ({
      'showroom-v1': catalog?.backgroundPresets[0]?.imageUrl,
      'mc-v1': catalog?.mcPresets[0]?.imageUrl,
    }),
    [catalog],
  );

  const mcLabel = resolveMcLabel(
    templateId,
    mcMode,
    mcFile,
    selectedMcPreset && mcPresetLabel(t, selectedMcPreset.id),
  );
  const bgLabel = resolveBgLabel(
    bgMode,
    bgFile,
    sceneNote,
    selectedBgPreset && backgroundPresetLabel(t, selectedBgPreset.id),
  );

  const onChooseTemplate = (next: AdVideoTemplateId) => {
    setTemplateId(next);
    if (next === 'mc-v1' && mcMode === 'preset' && selectedMcPreset) {
      setVoiceGender(selectedMcPreset.voiceGender);
    }
    setStep('setup');
  };

  const onSelectMcPreset = (id: string) => {
    setMcPresetId(id);
    const preset = catalog?.mcPresets.find((p) => p.id === id);
    if (preset) {
      setVoiceGender(preset.voiceGender);
    }
  };

  const onSelectBgPreset = (id: string) => {
    setBgPresetId((current) => (current === id ? null : id));
  };

  const applyPickedFiles = (fileList: FileList | null) => {
    if (phase || !fileList || fileList.length === 0) return;
    const result = classifyPickedImages(files, Array.from(fileList), MAX_IMAGES);
    setFiles(result.accepted);
    setFailure(null);
    if (result.addedCount > 0) {
      setValidationToastKeys(null);
    }
    setPickFeedback(result.rejected.length > 0 ? result : null);
    setImageError(result.accepted.length > 0 ? asCheck(firstImageProblem(result.accepted)) : null);
    if (fileInputRef.current) {
      fileInputRef.current.value = '';
    }
  };

  const onPick = (event: ChangeEvent<HTMLInputElement>) => {
    applyPickedFiles(event.target.files);
  };

  const onDrop = (event: DragEvent<HTMLDivElement>) => {
    event.preventDefault();
    setDragOver(false);
    applyPickedFiles(event.dataTransfer.files);
  };

  const onRemoveImage = (index: number) => {
    if (phase) return;
    const next = files.filter((_, i) => i !== index);
    setFiles(next);
    setFailure(null);
    setPickFeedback(null);
    setImageError(next.length > 0 ? asCheck(firstImageProblem(next)) : null);
    if (fileInputRef.current) {
      fileInputRef.current.value = '';
    }
  };

  const onClearImage = () => {
    if (phase) return;
    setFiles([]);
    setImageError(null);
    setPickFeedback(null);
    setFailure(null);
    if (fileInputRef.current) {
      fileInputRef.current.value = '';
    }
  };

  const onTextChange = (name: TextFieldName, value: string) => {
    setText((current) => ({ ...current, [name]: value }));
    setFieldErrors((current) => {
      if (!current[name]) return current;
      const next = { ...current };
      delete next[name];
      return next;
    });
    setValidationToastKeys(null);
  };

  const onSceneChange = (index: number, value: string) => {
    setSceneTexts((current) => current.map((scene, i) => (i === index ? value : scene)));
    setFieldErrors((current) =>
      current.sceneTexts?.[index]
        ? {
            ...current,
            sceneTexts: current.sceneTexts.map((problem, i) => (i === index ? null : problem)),
          }
        : current,
    );
    setValidationToastKeys(null);
  };

  const showFailure = (error: unknown) => {
    if (error instanceof MultiUploadError && error.stage === 'upload') {
      setFailure({ kind: 'upload' });
      return;
    }
    const problem = startProblem(
      error instanceof MultiUploadError ? error.cause : error,
      undefined,
      t,
      activeLocale(),
    );
    if (problem.kind === 'field') {
      setImageError({ kind: 'server', message: problem.message });
    } else if (problem.kind === 'incomplete') {
      onIncomplete(problem);
    } else {
      setFailure({ kind: 'alert', message: problem.message });
    }
  };

  const clearProblems = () => {
    setFailure(null);
    setFieldErrors({});
    setValidationToastKeys(null);
    setImageError(null);
    setPickFeedback(null);
    onIncomplete(null);
  };

  const submitRun = async (body: AdVideoRunRequest) => {
    let runResponse: RunResponse;
    try {
      runResponse = await startRun.mutateAsync(body);
    } catch (error) {
      setPhase(null);
      const problem = startProblem(error, undefined, t, activeLocale());
      if (problem.kind === 'credits') {
        setFailure({
          kind: 'credits',
          message: problem.message,
          resend: problem.canRunAnyway ? { ...body, acknowledgeCost: true } : null,
        });
      } else {
        showFailure(error);
      }
      return;
    }
    void invalidateBalance(queryClient);
    if (runResponse.id && mounted.current) {
      go(`/runs/${runResponse.id}`);
    }
  };

  const checkAndStart = async (body: AdVideoRunRequest, seq: number, mayReupload = false) => {
    const controller = new AbortController();
    activeCheck.current = controller;
    setChecking(true);
    let result: AdVideoInputCheck;
    try {
      result = await checkAdVideoInputs(body, controller.signal);
    } catch {
      result = { status: 'unavailable', issues: [] };
    } finally {
      if (activeCheck.current === controller) {
        activeCheck.current = undefined;
        if (mounted.current) setChecking(false);
      }
    }
    if (controller.signal.aborted || submissionSeq.current !== seq || !mounted.current) return;
    if (result.status === 'blocked') {
      setInspection(null);
      const issueFile = (target: string) =>
        target === 'mc' ? mcFile : target === 'background' ? bgFile
          : files[Number(target.slice(-1)) - 1];
      for (const issue of result.issues) {
        const file = issueFile(issue.target);
        if ((issue.code === 'invalid_image' || issue.code === 'expired_image') && file) {
          uploaded.current.delete(file);
        }
      }
      if (mayReupload && result.issues.length > 0
          && result.issues.every((issue) => issue.code === 'expired_image' && issueFile(issue.target))) {
        await prepareRun(false);
        return;
      }
      const removeDuplicates = new Set<File>();
      const productNames = files.map((file) => file.name);
      const label = (target: string) =>
        imageIssueTarget(target, productNames) || t(`workflow.adVideo.inspection.targets.${target}`);
      const messages = result.issues.map((issue) => {
        const file = issueFile(issue.target);
        if (issue.code === 'duplicate_image' && issue.target.startsWith('product_')
            && issue.relatedTarget?.startsWith('product_') && file) removeDuplicates.add(file);
        return t(`workflow.adVideo.inspection.issues.${issue.code}`, {
          target: label(issue.target),
          related: issue.relatedTarget ? label(issue.relatedTarget) : '',
        });
      });
      if (removeDuplicates.size) setFiles(files.filter((file) => !removeDuplicates.has(file)));
      setFailure({ kind: 'alert', message: messages.join(' ') || t('workflow.adVideo.inspection.blocked') });
      return;
    }
    if (result.status === 'warning' || result.status === 'unavailable') {
      setInspection({ body, result, seq });
      return;
    }
    setInspection(null);
    if (submissionSeq.current !== seq || !mounted.current) return;
    await submitRun(body);
  };

  const prepareRun = async (mayReupload = true): Promise<void> => {
    clearProblems();
    const seq = ++submissionSeq.current;
    const isStale = () => submissionSeq.current !== seq || !mounted.current;
    let uploadIds: string[] | null;
    let mcUploadId: string | undefined;
    let backgroundUploadId: string | undefined;
    try {
      uploadIds = await uploadAll(files, setPhase, uploaded.current);
      if (uploadIds === null || isStale()) {
        setPhase(null);
        return;
      }
      if (templateId === 'mc-v1' && mcMode === 'upload' && mcFile) {
        const mcIds = await uploadAll([mcFile], setPhase, uploaded.current);
        if (mcIds === null || isStale()) {
          setPhase(null);
          return;
        }
        mcUploadId = mcIds[0];
      }
      if (!isFilm && bgMode === 'upload' && bgFile) {
        const bgIds = await uploadAll([bgFile], setPhase, uploaded.current);
        if (bgIds === null || isStale()) {
          setPhase(null);
          return;
        }
        backgroundUploadId = bgIds[0];
      }
    } catch (error) {
      setPhase(null);
      if (!isStale()) showFailure(error);
      return;
    }
    if (isStale()) {
      setPhase(null);
      return;
    }
    if (isFilm) {
      setPhase(null);
      await checkAndStart(
        {
          productName: text.productName.trim(),
          description: text.description.trim(),
          uploadIds,
          video: { aspectRatio: '16:9' },
          templateId,
          sceneTexts: sceneTexts.map((scene) => scene.trim()),
        },
        seq,
        mayReupload,
      );
      return;
    }
    const payload: AdVideoRunRequest = {
      productName: text.productName.trim(),
      description: text.description.trim(),
      uploadIds,
      video: { aspectRatio: '9:16' },
      templateId,
      voiceGender,
    };
    if (templateId === 'showroom-v1' && audioMode === 'music_only') {
      payload.audioMode = 'music_only';
    }
    if (autoApprove) {
      payload.autoApprove = true;
    }
    if (templateId === 'mc-v1') {
      if (mcUploadId) {
        payload.mcUploadId = mcUploadId;
      } else if (mcMode === 'preset' && mcPresetId) {
        payload.mcPresetId = mcPresetId;
      }
    }
    if (backgroundUploadId) {
      payload.backgroundUploadId = backgroundUploadId;
    } else if (bgMode === 'preset' && bgPresetId) {
      payload.backgroundPresetId = bgPresetId;
    } else if (bgMode === 'note' && sceneNote.trim()) {
      payload.sceneNote = sceneNote.trim();
    }
    setPhase(null);
    await checkAndStart(payload, seq, mayReupload);
  };

  const runExclusive = async (action: () => Promise<void>) => {
    if (working.current || startRun.isPending) return;
    working.current = true;
    try {
      await action();
    } finally {
      working.current = false;
    }
  };

  const run = () => runExclusive(prepareRun);

  const runAnyway = (body: AdVideoRunRequest) => {
    if (startRun.isPending) {
      return;
    }
    clearProblems();
    void submitRun(body);
  };

  const onSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (phase || checking || inspection || startRun.isPending || restoringImages || clipReason !== null) {
      return;
    }
    const validation = validateAdVideoForm({
      text,
      files,
      templateId,
      mcMode,
      mcFile,
      sceneTexts,
    });
    if (!validation.valid) {
      setFieldErrors(validation.fieldErrors);
      setImageError(asCheck(validation.imageProblem));
      setValidationToastKeys(validation.missingFieldLabelKeys);
      if (validation.firstErrorId) {
        const target = document.getElementById(validation.firstErrorId);
        target?.focus();
        target?.scrollIntoView?.({ behavior: 'smooth', block: 'center' });
      }
      return;
    }
    setFieldErrors({});
    setValidationToastKeys(null);
    setImageError(null);
    void run();
  };

  const uploadPercent = phase?.kind === 'uploading' ? phase.percent : null;
  const resend = failure?.kind === 'credits' ? failure.resend : null;
  const submitBusy = phase !== null || checking || startRun.isPending || restoringImages;

  return (
    <div className="pv-wizard">
      {title && (
        <div className="pv-wizard-header">
          <PageHeading title={title} actions={headerActions} />
        </div>
      )}
      <AdVideoStepper
        step={step}
        onBackToChoose={() => setStep('choose')}
        disabled={phase !== null}
      />

      {step === 'choose' ? (
        <TemplateChoiceStep
          templates={catalog?.templates ?? []}
          loading={catalogQuery.isPending}
          failed={catalogQuery.isError}
          onRetry={() => void catalogQuery.refetch()}
          posterByTemplate={posterByTemplate}
          disabled={disabled}
          onChoose={onChooseTemplate}
        />
      ) : (
        <div className="pv-setup-step">
          <div className="pv-setup-header">
            <button
              type="button"
              className="pv-back-btn"
              disabled={phase !== null}
              onClick={() => setStep('choose')}
            >
              <ArrowLeft size={16} aria-hidden="true" />
              <span>{t('workflow.adVideo.wizard.back')}</span>
            </button>
            <span className="pv-pill pv-pill--accent">
              <FilmSlate size={14} aria-hidden="true" />
              <span>
                {t('workflow.adVideo.wizard.activeTemplatePill', {
                  name: templateName(t, templateId),
                })}
              </span>
            </span>
          </div>

          <form
            id={FORM_ID}
            onSubmit={onSubmit}
            noValidate
            aria-label={t('workflow.adVideo.formLabel')}
            className="pv-studio-grid"
          >
            <div className="pv-studio-card pv-form">
              <section className="pv-section">
                <h2 className="pv-section-title">
                  {t('workflow.adVideo.wizard.productSection')}
                </h2>
                {TEXT_FIELDS.map((field) => {
                  const errorKey = fieldErrors[field.name];
                  const errorId = errorKey ? `${field.id}-error` : undefined;
                  return (
                    <div className="pv-field" key={field.id}>
                      <div className="pv-field-header">
                        <label htmlFor={field.id}>
                          {t(field.labelKey)}
                          {field.required ? ' *' : ''}
                        </label>
                        <span className="pv-char-count">
                          {t('workflow.adVideo.charCount', {
                            count: text[field.name].length,
                            max: field.maxLength,
                          })}
                        </span>
                      </div>
                      {'multiline' in field && field.multiline ? (
                        <textarea
                          id={field.id}
                          className={errorKey ? 'pv-textarea pv-textarea--invalid' : 'pv-textarea'}
                          value={text[field.name]}
                          maxLength={field.maxLength}
                          required={field.required}
                          aria-invalid={errorKey ? true : undefined}
                          aria-describedby={errorId}
                          placeholder={t(field.placeholderKey)}
                          onChange={(event) => onTextChange(field.name, event.target.value)}
                        />
                      ) : (
                        <input
                          id={field.id}
                          className={errorKey ? 'pv-input pv-input--invalid' : 'pv-input'}
                          type="text"
                          value={text[field.name]}
                          maxLength={field.maxLength}
                          required={field.required}
                          aria-invalid={errorKey ? true : undefined}
                          aria-describedby={errorId}
                          placeholder={t(field.placeholderKey)}
                          onChange={(event) => onTextChange(field.name, event.target.value)}
                        />
                      )}
                      {errorKey && (
                        <div id={errorId} className="field-error" role="alert">
                          <p>{t('workflow.adVideo.required', { field: t(errorKey) })}</p>
                        </div>
                      )}
                    </div>
                  );
                })}
                <ProductImageDropzone
                  files={files}
                  previewUrls={previewUrls}
                  dragOver={dragOver}
                  disabled={phase !== null}
                  imageError={imageError}
                  pickFeedback={pickFeedback}
                  onDismissFeedback={() => setPickFeedback(null)}
                  restoringImages={restoringImages}
                  unrestoredImages={unrestoredImages}
                  fileInputRef={fileInputRef}
                  onDragOverChange={setDragOver}
                  onPick={onPick}
                  onDrop={onDrop}
                  onRemoveImage={onRemoveImage}
                  onClearImage={onClearImage}
                />
              </section>

              <hr className="pv-section-rule" />

              {isFilm ? (
                <FilmSceneFields
                  values={sceneTexts}
                  problems={fieldErrors.sceneTexts ?? []}
                  disabled={phase !== null}
                  onChange={onSceneChange}
                />
              ) : (
                <section className="pv-section">
                  <h2 className="pv-section-title">
                    {templateId === 'mc-v1'
                      ? t('workflow.adVideo.wizard.mcStyleSection')
                      : t('workflow.adVideo.wizard.showroomStyleSection')}
                  </h2>
                  {templateId === 'mc-v1' && (
                    <AssetPickerField
                      id="pv-mc"
                      label={t('workflow.adVideo.mcLabel')}
                      presets={(catalog?.mcPresets ?? []).map((p) => ({
                        id: p.id,
                        label: mcPresetLabel(t, p.id),
                        imageUrl: p.imageUrl,
                        badge:
                          p.voiceGender === 'female'
                            ? t('workflow.adVideo.voiceFemale')
                            : t('workflow.adVideo.voiceMale'),
                      }))}
                      mode={mcMode}
                      onModeChange={(nextMode) => {
                        setMcMode(nextMode);
                        setFieldErrors((current) => {
                          if (!current.mcUpload) return current;
                          const next = { ...current };
                          delete next.mcUpload;
                          return next;
                        });
                      }}
                      selectedPresetId={mcPresetId}
                      onSelectPreset={onSelectMcPreset}
                      uploadedFile={mcFile}
                      onUploadFile={(nextFile) => {
                        setMcFile(nextFile);
                        if (nextFile) {
                          setFieldErrors((current) => {
                            if (!current.mcUpload) return current;
                            const next = { ...current };
                            delete next.mcUpload;
                            return next;
                          });
                          setValidationToastKeys(null);
                        }
                      }}
                      allowUpload={mcUploadAllowed}
                      errorMessage={fieldErrors.mcUpload ? t(fieldErrors.mcUpload) : null}
                      disabled={phase !== null}
                    />
                  )}
                  <AssetPickerField
                    id="pv-bg"
                    label={t('workflow.adVideo.bgLabel')}
                    presets={(catalog?.backgroundPresets ?? []).map((p) => ({
                      id: p.id,
                      label: backgroundPresetLabel(t, p.id),
                      imageUrl: p.imageUrl,
                    }))}
                    mode={bgMode}
                    onModeChange={setBgMode}
                    selectedPresetId={bgPresetId}
                    onSelectPreset={onSelectBgPreset}
                    uploadedFile={bgFile}
                    onUploadFile={setBgFile}
                    allowNote
                    noteValue={sceneNote}
                    onNoteChange={setSceneNote}
                    collapsible
                    collapsedSummary={bgLabel}
                    disabled={phase !== null}
                  />
                  <AdVideoAudioVoiceFields
                    templateId={templateId}
                    audioMode={audioMode}
                    voiceGender={voiceGender}
                    autoApprove={autoApprove}
                    disabled={phase !== null}
                    onAudioModeChange={setAudioMode}
                    onVoiceGenderChange={setVoiceGender}
                    onAutoApproveChange={setAutoApprove}
                  />
                </section>
              )}

              {uploadPercent !== null && (
                <progress
                  className="upload-progress"
                  max={100}
                  value={uploadPercent}
                  aria-label={t('workflow.adVideo.uploadingImage', {
                    index: (phase as { index: number }).index + 1,
                  })}
                />
              )}
              {failure?.kind === 'upload' && (
                <div role="alert" className="field-error">
                  <p>{t('workflow.adVideo.uploadsUnfinished')}</p>
                  <button
                    type="button"
                    className="pv-secondary-btn"
                    onClick={() => void run()}
                  >
                    {t('workflow.start.retry')}
                  </button>
                </div>
              )}
              {failure?.kind === 'alert' && (
                <div role="alert" className="field-error">
                  <p>{failure.message}</p>
                  <p>{t('workflow.start.nextAction')}</p>
                </div>
              )}
              {failure?.kind === 'credits' && (
                <CreditsRefusal
                  message={failure.message}
                  busy={startRun.isPending}
                  onRunAnyway={resend ? () => runAnyway(resend) : undefined}
                />
              )}
            </div>

            <AdVideoPreviewPanel
              productName={text.productName}
              description={text.description}
              previewUrl={previewUrl}
              templateId={templateId}
              audioMode={audioMode}
              voiceGender={voiceGender}
              autoApprove={autoApprove}
              mcLabel={mcLabel}
              backgroundLabel={bgLabel}
              imageCount={files.length}
              estimatedCredits={estimatedCredits}
              formId={FORM_ID}
              submitLabel={checking ? t('workflow.adVideo.inspection.checking') : startButtonLabel(phase, t)}
              submitDisabled={disabled || restoringImages || clipReason !== null}
              submitReason={clipReason === null ? null : { id: CLIP_REASON_ID, text: clipReason }}
              submitNote={
                catalog?.clipAvailability?.coldStartNotice
                  ? { id: CLIP_COLD_START_ID, text: t('workflow.clipGuard.coldStart') }
                  : null
              }
              submitBusy={submitBusy}
            />
          </form>
          <AdVideoInputDialog
            result={inspection?.result ?? null}
            busy={checking}
            productNames={files.map((file) => file.name)}
            onDismiss={() => setInspection(null)}
            onRetry={() => {
              if (inspection && submissionSeq.current === inspection.seq) {
                void runExclusive(() => checkAndStart(inspection.body, inspection.seq));
              }
            }}
            onContinue={() => {
              if (!inspection || submissionSeq.current !== inspection.seq) return;
              const { body, seq } = inspection;
              void runExclusive(async () => {
                setInspection(null);
                if (submissionSeq.current !== seq || !mounted.current) return;
                await submitRun(body);
              });
            }}
          />
          {validationToastKeys && validationToastKeys.length > 0 && (
            <Toast
              tone="error"
              summary={t('workflow.adVideo.validationToastTitle')}
              items={validationToastKeys.map((key) => ({ detail: t(key) }))}
              dismissLabel={t('workflow.adVideo.validationToastDismiss')}
              onDismiss={() => setValidationToastKeys(null)}
            />
          )}
        </div>
      )}
    </div>
  );
}
