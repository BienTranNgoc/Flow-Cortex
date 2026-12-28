import { ImageSquare } from '@phosphor-icons/react/dist/csr/ImageSquare';
import { Sparkle } from '@phosphor-icons/react/dist/csr/Sparkle';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { AttachmentPicker } from '../stream/AttachmentPicker';
import type { Attachments } from '../stream/useAttachments';
import {
  MAX_PHOTOS,
  NARRATION_MAX,
  PROBLEM_KEYS,
  sceneSeconds,
  TEXT_MAX,
  type SceneProblem,
  type ScriptDraft,
  type ScriptScene,
} from './scriptModel';
import { previewOf } from './scriptPreviews';

/** The picture a scene will show: the member's photo when this tab has it, else an icon. */
export function ScriptThumb({
  source,
  uploadId,
}: Readonly<Pick<ScriptScene, 'source' | 'uploadId'>>) {
  const preview = source === 'photo' && uploadId !== null ? previewOf(uploadId) : undefined;
  if (preview !== undefined) return <img className="chat-script__thumb" src={preview} alt="" />;
  const Icon = source === 'ai' ? Sparkle : ImageSquare;
  return (
    <span className="chat-script__thumb chat-script__thumb--icon" aria-hidden="true">
      <Icon size={18} />
    </span>
  );
}

const SOURCES = ['photo', 'ai'] as const;

interface ScriptSceneEditorProps {
  scene: ScriptScene;
  index: number;
  draft: ScriptDraft;
  problems: readonly SceneProblem[];
  readOnly: boolean;
  attachments: Attachments;
  onChange: (change: Partial<ScriptScene>) => void;
  /** Takes a photo off the card, for every scene that shows it. */
  onDropPhoto: (uploadId: string) => void;
  onMove: (step: -1 | 1) => void;
  onRemove: () => void;
  onDone: () => void;
}

export function ScriptSceneEditor({
  scene,
  index,
  draft,
  problems,
  readOnly,
  attachments,
  onChange,
  onDropPhoto,
  onMove,
  onRemove,
  onDone,
}: Readonly<ScriptSceneEditorProps>) {
  const { t } = useTranslation();
  const id = useId();
  const number = index + 1;
  const length = scene.narration.trim().length;
  const voiced = draft.audio !== 'NONE';
  const first = index === 0;
  const last = index === draft.scenes.length - 1;
  const only = draft.scenes.length === 1;
  const narrationProblem = problems.find(
    (problem) =>
      problem === 'needs-narration' || problem === 'too-long-text' || problem === 'too-long-time',
  );
  const noPicture = problems.includes('missing-picture');
  const noPhoto = problems.includes('missing-photo');
  const chosenPhoto = noPhoto ? null : scene.uploadId;
  return (
    <div className="chat-script__edit">
      {voiced ? (
        <div className="chat-card__field">
          <label htmlFor={`${id}-text`}>{t('chat.script.narration')}</label>
          <textarea
            id={`${id}-text`}
            className="chat-card__input"
            data-focus={`narration:${scene.id}`}
            value={scene.narration}
            maxLength={TEXT_MAX}
            readOnly={readOnly}
            aria-invalid={narrationProblem !== undefined}
            aria-describedby={`${id}-under`}
            onChange={(event) => onChange({ narration: event.target.value })}
          />
          <div className="chat-script__under" id={`${id}-under`}>
            <span className={narrationProblem ? 'chat-script__bad' : undefined}>
              {narrationProblem
                ? t(PROBLEM_KEYS[narrationProblem], { n: number, length })
                : t('chat.script.narrationHint', {
                    seconds: Math.round(sceneSeconds(scene.narration, voiced)),
                  })}
            </span>
            <span
              className={
                length > NARRATION_MAX
                  ? 'chat-script__count chat-script__bad'
                  : 'chat-script__count'
              }
            >
              {t('chat.composer.counter', { length, max: NARRATION_MAX })}
            </span>
          </div>
        </div>
      ) : (
        <p className="chat-card__caption">{t('chat.script.silentNote')}</p>
      )}
      <fieldset className="chat-script__group" disabled={readOnly}>
        <legend>{t('chat.script.source')}</legend>
        <div className="chat-script__options">
          {SOURCES.map((source) => (
            <label key={source} className="chat-script__option">
              <input
                type="radio"
                name={`${id}-source`}
                checked={scene.source === source}
                onChange={() =>
                  onChange(
                    source === 'photo' && scene.uploadId === null
                      ? { source, uploadId: draft.photos.at(-1)?.uploadId ?? null }
                      : { source },
                  )
                }
              />
              {t(source === 'photo' ? 'chat.script.useMine' : 'chat.script.useAi')}
            </label>
          ))}
        </div>
      </fieldset>
      {scene.source === 'ai' ? (
        <div className="chat-card__field">
          <label htmlFor={`${id}-picture`}>{t('chat.script.picture')}</label>
          <textarea
            id={`${id}-picture`}
            className="chat-card__input"
            data-focus={`picture:${scene.id}`}
            value={scene.picture}
            maxLength={TEXT_MAX}
            readOnly={readOnly}
            aria-invalid={noPicture}
            aria-describedby={`${id}-picture-help`}
            onChange={(event) => onChange({ picture: event.target.value })}
          />
          <div id={`${id}-picture-help`}>
            {noPicture && (
              <p className="chat-script__bad">{t('chat.script.missingPicture', { n: number })}</p>
            )}
            <p className="chat-card__caption">{t('chat.script.pictureHint')}</p>
          </div>
        </div>
      ) : (
        <>
          <fieldset
            className="chat-script__group"
            disabled={readOnly}
            aria-describedby={noPhoto ? `${id}-photo-help` : undefined}
          >
            <legend className="chat-sr-only">{t('chat.script.pickPhoto')}</legend>
            {draft.photos.length === 0 && (
              <p className="chat-card__caption">{t('chat.script.noPhoto')}</p>
            )}
            <div className="chat-script__options">
              {draft.photos.map((photo) => (
                <label key={photo.uploadId} className="chat-script__option">
                  <input
                    type="radio"
                    name={`${id}-photo`}
                    checked={scene.uploadId === photo.uploadId}
                    onChange={() => onChange({ uploadId: photo.uploadId })}
                  />
                  <ScriptThumb source="photo" uploadId={photo.uploadId} />
                  <span className="chat-script__file">{photo.fileName}</span>
                </label>
              ))}
            </div>
            {noPhoto && (
              <p id={`${id}-photo-help`} className="chat-script__bad">
                {t('chat.script.missingPhoto', { n: number })}
              </p>
            )}
          </fieldset>
          {draft.photos.length < MAX_PHOTOS ? (
            <AttachmentPicker
              attachments={attachments}
              max={MAX_PHOTOS - draft.photos.length}
              label={t('chat.script.addPhoto')}
              disabled={readOnly}
            />
          ) : (
            <div className="chat-script__under">
              <p className="chat-card__caption">
                {t('chat.script.photosFull', { max: MAX_PHOTOS })}
              </p>
              {chosenPhoto !== null && (
                <button
                  type="button"
                  className="chat-button"
                  disabled={readOnly}
                  onClick={() => onDropPhoto(chosenPhoto)}
                >
                  {t('chat.script.dropPhoto')}
                </button>
              )}
            </div>
          )}
        </>
      )}
      <div className="chat-script__actions">
        <button
          type="button"
          className="chat-button"
          data-focus={`up:${scene.id}`}
          disabled={readOnly}
          aria-disabled={first || undefined}
          onClick={() => onMove(-1)}
        >
          {t('chat.script.up')}
        </button>
        <button
          type="button"
          className="chat-button"
          data-focus={`down:${scene.id}`}
          disabled={readOnly}
          aria-disabled={last || undefined}
          onClick={() => onMove(1)}
        >
          {t('chat.script.down')}
        </button>
        <button
          type="button"
          className="chat-button chat-button--quiet chat-script__remove"
          disabled={readOnly}
          aria-disabled={only || undefined}
          aria-describedby={only ? `${id}-min` : undefined}
          onClick={onRemove}
        >
          {t('chat.script.remove')}
        </button>
        <button type="button" className="chat-button chat-script__done" onClick={onDone}>
          {t('chat.script.done')}
        </button>
      </div>
      {only && (
        <p id={`${id}-min`} className="chat-card__caption">
          {t('chat.script.min')}
        </p>
      )}
    </div>
  );
}
