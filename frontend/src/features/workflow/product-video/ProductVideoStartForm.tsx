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
} from 'react';
import { useTranslation } from 'react-i18next';
import { useLocation } from 'react-router-dom';
import type { ProductVideoRunRequest, RunResponse } from '@flow-cortex/api-client';
import { useTransitionNavigate } from '../../../app/useTransitionNavigate';
import { activeLocale } from '../../../lib/i18n';
import { CreditsRefusal } from '../../credits/CreditsRefusal';
import { invalidateBalance } from '../../credits/useBalance';
import { startProblem, type IncompleteWorkflow } from '../startProblem';
import { uploadFile } from '../uploadFile';
import { useCreateUploadMutation, useStartProductVideoRunMutation } from '../useWorkflows';
import { AssetPickerField, type AssetMode } from './AssetPickerField';
import { ProductImageDropzone, type ImageError } from './ProductImageDropzone';
import {
  ProductVideoAudioVoiceFields,
  ProductVideoTemplateField,
} from './ProductVideoOptionsFields';
import {
  backgroundPresetLabel,
  mcPresetLabel,
  useProductVideoTemplatesQuery,
  type ProductVideoTemplateId,
  type VoiceGender,
} from './productVideoPresets';
import { ProductVideoPreviewPanel } from './ProductVideoPreviewPanel';
import {
  createMultiUpload,
  firstImageProblem,
  MultiUploadError,
  type ImageProblem,
  type MultiUploadPhase,
} from './productVideoUpload';
import {
  mergeUniqueFiles,
  readInitialDraft,
  TEXT_FIELDS,
  useObjectUrl,
  useProductDraftImages,
  type TextFieldName,
} from './useProductDraftImages';

type Failure =
  | { kind: 'upload' }
  | { kind: 'alert'; message: string }
  | { kind: 'credits'; message: string; resend: ProductVideoRunRequest | null };

const asCheck = (problem: ImageProblem | null): ImageError | null =>
  problem ? { kind: 'check', problem } : null;

function startButtonLabel(phase: MultiUploadPhase | null, t: TFunction): string {
  if (phase?.kind === 'requesting') {
    return t('workflow.productVideo.preparing');
  }
  if (phase?.kind === 'uploading') {
    return t('workflow.productVideo.uploading', { index: phase.index + 1, total: phase.total });
  }
  return t('workflow.start.button');
}

function resolveMcPreview(
  templateId: ProductVideoTemplateId,
  mcMode: AssetMode,
  mcUploadPreviewUrl: string | null,
  mcFile: File | null,
  preset: { imageUrl: string; label: string } | null,
): { url: string | null; label: string | null } {
  if (templateId !== 'mc-v1') return { url: null, label: null };
  if (mcMode === 'upload') return { url: mcUploadPreviewUrl, label: mcFile?.name ?? null };
  return { url: preset?.imageUrl ?? null, label: preset?.label ?? null };
}

function resolveBgPreview(
  bgMode: AssetMode,
  bgUploadPreviewUrl: string | null,
  bgFile: File | null,
  sceneNote: string,
  preset: { imageUrl: string; label: string } | null,
): { url: string | null; label: string | null } {
  if (bgMode === 'upload') return { url: bgUploadPreviewUrl, label: bgFile?.name ?? null };
  if (bgMode === 'note') return { url: null, label: sceneNote.trim() || null };
  return { url: preset?.imageUrl ?? null, label: preset?.label ?? null };
}

/**
 * Product Video start form: captures product name, description, and 1 product photo alongside a 9:16 preview.
 */
export function ProductVideoStartForm({
  disabled,
  onIncomplete,
  initialTemplateId = 'showroom-v1',
}: Readonly<{
  disabled: boolean;
  onIncomplete: (problem: IncompleteWorkflow | null) => void;
  initialTemplateId?: ProductVideoTemplateId | undefined;
}>) {
  const { t } = useTranslation();
  const { go } = useTransitionNavigate();
  const location = useLocation();
  const queryClient = useQueryClient();
  const createUpload = useCreateUploadMutation();
  const startRun = useStartProductVideoRunMutation();
  const catalogQuery = useProductVideoTemplatesQuery();
  const catalog = catalogQuery.data;
  const uploadAll = useMemo(
    () =>
      createMultiUpload({
        requestUpload: createUpload.mutateAsync,
        uploadFile,
      }),
    [createUpload.mutateAsync],
  );

  const [templateId, setTemplateId] = useState<ProductVideoTemplateId>(initialTemplateId);
  const [audioMode, setAudioMode] = useState<'voice_bgm' | 'music_only'>('voice_bgm');
  const [voiceGender, setVoiceGender] = useState<VoiceGender>('male');
  const [mcMode, setMcMode] = useState<AssetMode>('preset');
  const [mcPresetId, setMcPresetId] = useState<string>('mc-nu-tre');
  const [mcFile, setMcFile] = useState<File | null>(null);
  const [bgMode, setBgMode] = useState<AssetMode>('preset');
  const [bgPresetId, setBgPresetId] = useState<string | null>(null);
  const [bgFile, setBgFile] = useState<File | null>(null);
  const [sceneNote, setSceneNote] = useState('');

  const [text, setText] = useState<Record<TextFieldName, string>>(() =>
    readInitialDraft(location.state),
  );
  const { files, setFiles, previewUrls, restoringImages, unrestoredImages } =
    useProductDraftImages(location.state);
  const [blankFieldKey, setBlankFieldKey] = useState<string | null>(null);
  const [dragOver, setDragOver] = useState(false);
  const [imageError, setImageError] = useState<ImageError | null>(null);
  const [phase, setPhase] = useState<MultiUploadPhase | null>(null);
  const [failure, setFailure] = useState<Failure | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);

  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const previewUrl = previewUrls[0] ?? null;
  const mcUploadPreviewUrl = useObjectUrl(mcFile);
  const bgUploadPreviewUrl = useObjectUrl(bgFile);

  const selectedMcPreset = catalog?.mcPresets.find((p) => p.id === mcPresetId) ?? null;
  const selectedBgPreset = catalog?.backgroundPresets.find((p) => p.id === bgPresetId) ?? null;

  const { url: mcPreviewUrl, label: mcLabel } = resolveMcPreview(
    templateId,
    mcMode,
    mcUploadPreviewUrl,
    mcFile,
    selectedMcPreset && {
      imageUrl: selectedMcPreset.imageUrl,
      label: mcPresetLabel(t, selectedMcPreset.id),
    },
  );
  const { url: bgPreviewUrl, label: bgLabel } = resolveBgPreview(
    bgMode,
    bgUploadPreviewUrl,
    bgFile,
    sceneNote,
    selectedBgPreset && {
      imageUrl: selectedBgPreset.imageUrl,
      label: backgroundPresetLabel(t, selectedBgPreset.id),
    },
  );

  const onSelectTemplate = (next: ProductVideoTemplateId) => {
    setTemplateId(next);
    if (next === 'mc-v1' && mcMode === 'preset' && selectedMcPreset) {
      setVoiceGender(selectedMcPreset.voiceGender);
    }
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
    const merged = mergeUniqueFiles(files, Array.from(fileList));
    setFiles(merged);
    setFailure(null);
    setImageError(asCheck(firstImageProblem(merged)));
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
    setImageError(next.length > 0 ? asCheck(firstImageProblem(next)) : null);
    if (fileInputRef.current) {
      fileInputRef.current.value = '';
    }
  };

  const onClearImage = () => {
    if (phase) return;
    setFiles([]);
    setImageError(null);
    setFailure(null);
    if (fileInputRef.current) {
      fileInputRef.current.value = '';
    }
  };

  const onTextChange = (name: TextFieldName, value: string) => {
    setText((current) => ({ ...current, [name]: value }));
    setBlankFieldKey(null);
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
    setBlankFieldKey(null);
    setImageError(null);
    onIncomplete(null);
  };

  const submitRun = async (body: ProductVideoRunRequest) => {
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

  const run = async () => {
    clearProblems();
    let uploadIds: string[] | null;
    let mcUploadId: string | undefined;
    let backgroundUploadId: string | undefined;
    try {
      uploadIds = await uploadAll(files, setPhase);
      if (uploadIds === null) return;
      if (templateId === 'mc-v1' && mcMode === 'upload' && mcFile) {
        const mcIds = await uploadAll([mcFile], setPhase);
        if (mcIds === null) return;
        mcUploadId = mcIds[0];
      }
      if (bgMode === 'upload' && bgFile) {
        const bgIds = await uploadAll([bgFile], setPhase);
        if (bgIds === null) return;
        backgroundUploadId = bgIds[0];
      }
    } catch (error) {
      setPhase(null);
      showFailure(error);
      return;
    }
    const payload: ProductVideoRunRequest & { audioMode?: 'voice_bgm' | 'music_only' } = {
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
    await submitRun(payload);
  };

  const runAnyway = (body: ProductVideoRunRequest) => {
    if (startRun.isPending) {
      return;
    }
    clearProblems();
    void submitRun(body);
  };

  const onSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (phase || startRun.isPending || restoringImages) {
      return;
    }
    const blank = TEXT_FIELDS.find((field) => field.required && text[field.name].trim() === '');
    if (blank) {
      setBlankFieldKey(blank.labelKey);
      return;
    }
    setBlankFieldKey(null);
    const listProblem = firstImageProblem(files);
    if (listProblem) {
      setImageError(asCheck(listProblem));
      return;
    }
    void run();
  };

  const uploadPercent = phase?.kind === 'uploading' ? phase.percent : null;
  const resend = failure?.kind === 'credits' ? failure.resend : null;

  return (
    <div className="pv-studio-grid">
      <div className="pv-studio-card">
        <form
          onSubmit={onSubmit}
          noValidate
          aria-label={t('workflow.productVideo.formLabel')}
          className="pv-form"
        >
          <ProductVideoTemplateField
            templates={catalog?.templates ?? []}
            loading={catalogQuery.isPending}
            failed={catalogQuery.isError}
            onRetry={() => void catalogQuery.refetch()}
            templateId={templateId}
            disabled={phase !== null}
            onSelectTemplate={onSelectTemplate}
          />
          {TEXT_FIELDS.map((field) => (
            <div className="pv-field" key={field.id}>
              <div className="pv-field-header">
                <label htmlFor={field.id}>
                  {t(field.labelKey)}
                  {field.required ? ' *' : ''}
                </label>
                <span className="pv-char-count">
                  {t('workflow.productVideo.charCount', {
                    count: text[field.name].length,
                    max: field.maxLength,
                  })}
                </span>
              </div>
              {'multiline' in field && field.multiline ? (
                <textarea
                  id={field.id}
                  className="pv-textarea"
                  value={text[field.name]}
                  maxLength={field.maxLength}
                  required={field.required}
                  placeholder={t(field.placeholderKey)}
                  onChange={(event) => onTextChange(field.name, event.target.value)}
                />
              ) : (
                <input
                  id={field.id}
                  className="pv-input"
                  type="text"
                  value={text[field.name]}
                  maxLength={field.maxLength}
                  required={field.required}
                  placeholder={t(field.placeholderKey)}
                  onChange={(event) => onTextChange(field.name, event.target.value)}
                />
              )}
            </div>
          ))}
          {blankFieldKey && (
            <div className="field-error" role="alert">
              <p>{t('workflow.productVideo.required', { field: t(blankFieldKey) })}</p>
            </div>
          )}
          <ProductImageDropzone
            files={files}
            previewUrls={previewUrls}
            dragOver={dragOver}
            disabled={phase !== null}
            imageError={imageError}
            restoringImages={restoringImages}
            unrestoredImages={unrestoredImages}
            fileInputRef={fileInputRef}
            onDragOverChange={setDragOver}
            onPick={onPick}
            onDrop={onDrop}
            onRemoveImage={onRemoveImage}
            onClearImage={onClearImage}
          />
          {templateId === 'mc-v1' && (
            <AssetPickerField
              id="pv-mc"
              label={t('workflow.productVideo.mcLabel')}
              hint={t('workflow.productVideo.mcHint')}
              presets={(catalog?.mcPresets ?? []).map((p) => ({
                id: p.id,
                label: mcPresetLabel(t, p.id),
                imageUrl: p.imageUrl,
                badge:
                  p.voiceGender === 'female'
                    ? t('workflow.productVideo.voiceFemale')
                    : t('workflow.productVideo.voiceMale'),
              }))}
              mode={mcMode}
              onModeChange={setMcMode}
              selectedPresetId={mcPresetId}
              onSelectPreset={onSelectMcPreset}
              uploadedFile={mcFile}
              onUploadFile={setMcFile}
              disabled={phase !== null}
            />
          )}
          <AssetPickerField
            id="pv-bg"
            label={t('workflow.productVideo.bgLabel')}
            hint={t('workflow.productVideo.bgHint')}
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
            disabled={phase !== null}
          />
          <ProductVideoAudioVoiceFields
            templateId={templateId}
            audioMode={audioMode}
            voiceGender={voiceGender}
            disabled={phase !== null}
            onAudioModeChange={setAudioMode}
            onVoiceGenderChange={setVoiceGender}
          />
          {uploadPercent !== null && (
            <progress
              className="upload-progress"
              max={100}
              value={uploadPercent}
              aria-label={t('workflow.productVideo.uploadingImage', {
                index: (phase as { index: number }).index + 1,
              })}
            />
          )}
          {failure?.kind === 'upload' && (
            <div role="alert">
              <p>{t('workflow.productVideo.uploadsUnfinished')}</p>
              <button type="button" onClick={() => void run()}>
                {t('workflow.start.retry')}
              </button>
            </div>
          )}
          {failure?.kind === 'alert' && (
            <div role="alert">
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
          <div className="pv-submit-row">
            <button
              type="submit"
              className="primary-button"
              aria-busy={phase !== null || startRun.isPending || restoringImages}
              disabled={disabled || restoringImages}
            >
              {startButtonLabel(phase, t)}
            </button>
          </div>
        </form>
      </div>
      <ProductVideoPreviewPanel
        productName={text.productName}
        description={text.description}
        previewUrl={previewUrl}
        templateId={templateId}
        voiceGender={voiceGender}
        mcLabel={mcLabel}
        mcPreviewUrl={mcPreviewUrl}
        backgroundLabel={bgLabel}
        backgroundPreviewUrl={bgPreviewUrl}
        imageCount={files.length}
      />
    </div>
  );
}
