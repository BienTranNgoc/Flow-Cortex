import {
  ApiError,
  authHeaders,
  parkChatCard,
  unwrap,
  type ChatMessage,
} from '@flow-cortex/api-client';
import { PencilSimple } from '@phosphor-icons/react/dist/csr/PencilSimple';
import { Plus } from '@phosphor-icons/react/dist/csr/Plus';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../../lib/i18n';
import { newUuidV4 } from '../../support/uuid';
import { chatProblem, chatProblemCode } from '../chatProblem';
import { useAttachments } from '../stream/useAttachments';
import { chatKeys } from '../useConversations';
import {
  MAX_PHOTOS,
  MAX_SCENES,
  PROBLEM_KEYS,
  sceneProblems,
  sceneSeconds,
  shownAssumptions,
  TITLE_MAX,
  type ScriptAudio,
  type ScriptCardModel,
  type ScriptDraft,
  type ScriptScene,
  type ScriptState,
} from './scriptModel';
import { rememberPreview } from './scriptPreviews';
import { ScriptRunPanel } from './ScriptRunPanel';
import { ScriptSceneEditor, ScriptThumb } from './ScriptSceneEditor';
import { useScriptRun } from './useScriptRun';
import { useScriptSave, useStoreCardMessage, type SaveStatus } from './useScriptSave';

const VOICES: readonly (readonly [ScriptAudio, string])[] = [
  ['VOICE_FEMALE', 'chat.script.female'],
  ['VOICE_MALE', 'chat.script.male'],
  ['NONE', 'chat.script.noVoice'],
];

const UNAVAILABLE: Record<string, string> = {
  MUSIC: 'chat.script.unavailable.music',
  CAPTIONS: 'chat.script.unavailable.captions',
  AI_CLIPS: 'chat.script.unavailable.aiClips',
  LANDSCAPE: 'chat.script.unavailable.landscape',
};

const SAVE_KEYS: Record<Exclude<SaveStatus, 'idle'>, string> = {
  pending: 'chat.script.saving',
  saving: 'chat.script.saving',
  saved: 'chat.script.saved',
  failed: 'chat.script.saveFailed',
  conflict: 'chat.script.conflict',
};

const FOLDED_KEYS: Record<Exclude<ScriptState, 'pending' | 'starting'>, string> = {
  parked: 'chat.script.parked',
  replaced: 'chat.script.replaced',
  started: 'chat.script.started',
};

/** Field errors of a refused save, keyed as the server names the fields. */
function fieldErrors(error: unknown): Record<string, string> {
  if (!(error instanceof ApiError) || chatProblemCode(error) !== 'chat-card-invalid') return {};
  return { ...error.problem?.errors };
}

/** The fields whose refusal is shown beside them. */
const SHOWN_FIELDS = ['title', 'audio', 'scenes'];

function withScene(draft: ScriptDraft, id: string, change: Partial<ScriptScene>): ScriptDraft {
  return {
    ...draft,
    scenes: draft.scenes.map((scene) => (scene.id === id ? { ...scene, ...change } : scene)),
  };
}

interface ScriptCardProps {
  conversationId: string;
  messageId: string;
  card: ScriptCardModel;
  /** An answer is being written: the card is read-only. */
  answering: boolean;
  /** That answer is a new script. */
  writingScript: boolean;
}

/**
 * The video script the assistant drafted. The member reads and changes it here; edits save by
 * themselves, a card can be set aside and brought back, and Run starts the video at the price
 * shown.
 */
export function ScriptCard({
  conversationId,
  messageId,
  card,
  answering,
  writingScript,
}: Readonly<ScriptCardProps>) {
  const { t } = useTranslation();
  const prefix = useId();
  const queryClient = useQueryClient();
  const store = useStoreCardMessage(conversationId);
  const {
    draft,
    edit: editDraft,
    flush,
    status,
    error,
    revision,
  } = useScriptSave(conversationId, messageId, card);
  const [openId, setOpenId] = useState<string | null>(null);
  const [titleOpen, setTitleOpen] = useState(false);
  const [removed, setRemoved] = useState<{ scene: ScriptScene; index: number } | null>(null);
  const [announced, setAnnounced] = useState({ count: 0, text: '' });
  const root = useRef<HTMLElement>(null);
  const pendingFocus = useRef<string | null>(null);
  /** The scene each picked file was picked for. */
  const uploadTargets = useRef(new WeakMap<File, string>());
  const attachments = useAttachments(MAX_PHOTOS - draft.photos.length);
  const blankTitle = draft.title.trim() === '';
  const broken = blankTitle || draft.scenes.some((scene) => sceneProblems(scene, draft).length > 0);
  const saved = status === 'idle' || status === 'saved' || status === 'conflict';
  const run = useScriptRun({
    conversationId,
    messageId,
    revision,
    ready:
      (card.state === 'pending' || card.state === 'starting') &&
      saved &&
      !broken &&
      !attachments.uploading,
    flush,
  });
  const { clearProblem, starting } = run;
  // The thread is read again after a start; until then the stored card still says pending.
  const state = run.started ? 'started' : card.state;

  const edit = useCallback(
    (change: (current: ScriptDraft) => ScriptDraft) => {
      clearProblem();
      editDraft(change);
    },
    [clearProblem, editDraft],
  );

  const announce = useCallback(
    (text: string) => setAnnounced((last) => ({ count: last.count + 1, text })),
    [],
  );

  // The element to focus may only exist after the next render.
  useLayoutEffect(() => {
    const key = pendingFocus.current;
    if (key === null) return;
    const target =
      key === 'card'
        ? root.current
        : Array.from(root.current?.querySelectorAll<HTMLElement>('[data-focus]') ?? []).find(
            (element) => element.dataset.focus === key,
          );
    if (!target) return;
    pendingFocus.current = null;
    target.focus();
  });

  useEffect(() => {
    if (answering) void flush();
  }, [answering, flush]);

  useEffect(() => {
    if (status === 'failed') announce(t('chat.script.saveFailed'));
    if (status === 'conflict') announce(t('chat.script.conflict'));
  }, [status, announce, t]);

  useEffect(() => {
    // An upload that ends while the card is read-only waits: a save would refuse the version being written.
    if (answering || starting || state !== 'pending') return;
    for (const item of attachments.items) {
      const { uploadId, fileName, file, localId } = item;
      if (item.status !== 'ready' || uploadId === undefined) continue;
      if (file) rememberPreview(uploadId, file);
      const target = file && uploadTargets.current.get(file);
      edit((current) => {
        const known = current.photos.some((photo) => photo.uploadId === uploadId);
        const next = known
          ? current
          : { ...current, photos: [...current.photos, { uploadId, fileName }] };
        return target === undefined ? next : withScene(next, target, { source: 'photo', uploadId });
      });
      attachments.remove(localId);
    }
  }, [answering, attachments, edit, starting, state]);

  const park = useMutation({
    mutationFn: async (parked: boolean) => {
      // A card that is set aside takes no save, so what is pending goes first.
      if (!(await flush())) return null;
      return (await unwrap(
        parkChatCard(conversationId, messageId, { parked }, authHeaders()),
      )) as ChatMessage;
    },
    onSuccess: (message, parked) => {
      if (message === null) return;
      pendingFocus.current = parked ? 'reopen' : 'card';
      store(message);
      announce(t(parked ? 'chat.script.parked' : 'chat.script.reopened'));
      // Bringing a card back folds the open one.
      void queryClient.invalidateQueries({ queryKey: chatKeys.messages(conversationId) });
    },
    onError: (failure) => {
      if (chatProblemCode(failure) === 'chat-card-changed') {
        void queryClient.invalidateQueries({ queryKey: chatKeys.messages(conversationId) });
      }
    },
  });
  const parkProblem = park.isError ? chatProblem(park.error, t).message : null;

  const start = async (acknowledgeCost: boolean) => {
    setRemoved(null);
    announce(t('chat.script.starting'));
    const outcome = await run.start(acknowledgeCost);
    // Run is gone or locked after these two, and the focus with it.
    if (outcome === 'started' || outcome === 'stale') pendingFocus.current = 'card';
    if (outcome === 'started') announce(t('chat.script.started'));
  };

  const version = (card.version > 1 || card.state === 'replaced') && (
    <span className="chat-script__tag">{t('chat.script.version', { n: card.version })}</span>
  );
  const live = (
    <p className="chat-sr-only" role="status">
      <span key={announced.count}>{announced.text}</span>
    </p>
  );
  // The thread is a live log; the card announces its own changes instead, once each.
  const section = {
    ref: root,
    tabIndex: -1,
    'aria-live': 'off',
    'aria-label': t('chat.script.card'),
  } as const;

  if (state !== 'pending' && state !== 'starting') {
    return (
      <>
        <section
          {...section}
          className="chat-card chat-card--slim"
          data-tone={state === 'started' ? 'done' : 'off'}
        >
          <p className="chat-script__kicker">
            {version}
            <span>{draft.title}</span>
            <strong>{t(FOLDED_KEYS[state])}</strong>
          </p>
          {state === 'parked' && (
            <button
              type="button"
              className="chat-button chat-button--quiet"
              data-focus="reopen"
              disabled={answering || park.isPending}
              onClick={() => park.mutate(false)}
            >
              {t('chat.script.reopen')}
            </button>
          )}
          {parkProblem !== null && (
            <p role="alert" className="form-error">
              {parkProblem}
            </p>
          )}
        </section>
        {live}
      </>
    );
  }

  const readOnly = answering || park.isPending || starting || state === 'starting';
  const voiced = draft.audio !== 'NONE';
  const errors = fieldErrors(error);
  const unshownError =
    status === 'failed' && error instanceof ApiError
      ? Object.keys(errors).length === 0
        ? error.problem?.detail
        : Object.entries(errors).find(([field]) => !SHOWN_FIELDS.includes(field))?.[1]
      : undefined;
  const seconds = draft.scenes.reduce(
    (sum, scene) => sum + Math.round(sceneSeconds(scene.narration, voiced)),
    0,
  );
  const assumptions = shownAssumptions(card.assumptions, draft);
  const full = draft.scenes.length >= MAX_SCENES;
  const unavailable = card.notes.flatMap(({ code, value }) => {
    const key = UNAVAILABLE[code.toUpperCase()] ?? UNAVAILABLE[value.toUpperCase()];
    return key === undefined ? [] : [t(key)];
  });
  const askedScenes = card.notes.find((note) => note.code === 'max_scenes')?.value;

  const toggle = (id: string) => {
    setRemoved(null);
    setOpenId(openId === id ? null : id);
    pendingFocus.current = `toggle:${id}`;
  };

  const goTo = (id: string) => {
    const scene = draft.scenes.find((item) => item.id === id);
    if (!scene) return;
    setRemoved(null);
    setOpenId(id);
    if (scene.source === 'ai' && scene.picture.trim() === '')
      pendingFocus.current = `picture:${id}`;
    else pendingFocus.current = voiced ? `narration:${id}` : `toggle:${id}`;
  };

  const move = (index: number, step: -1 | 1) => {
    const scenes = [...draft.scenes];
    const [scene] = scenes.splice(index, 1);
    const to = index + step;
    if (!scene || to < 0 || to > scenes.length) return;
    scenes.splice(to, 0, scene);
    setRemoved(null);
    edit((current) => ({ ...current, scenes }));
    announce(t('chat.script.moved', { n: to + 1 }));
    pendingFocus.current = `${step < 0 ? 'up' : 'down'}:${scene.id}`;
  };

  const remove = (scene: ScriptScene, index: number) => {
    if (draft.scenes.length === 1) {
      announce(t('chat.script.min'));
      return;
    }
    setRemoved({ scene, index });
    setOpenId(null);
    edit((current) => ({
      ...current,
      scenes: current.scenes.filter((item) => item.id !== scene.id),
    }));
    announce(t('chat.script.removed', { n: index + 1 }));
    pendingFocus.current = 'undo';
  };

  const restore = () => {
    if (!removed || full) return;
    const scenes = [...draft.scenes];
    scenes.splice(removed.index, 0, removed.scene);
    setRemoved(null);
    edit((current) => ({ ...current, scenes }));
    announce(t('chat.script.restored', { n: removed.index + 1 }));
    pendingFocus.current = `toggle:${removed.scene.id}`;
  };

  const dropPhoto = (uploadId: string, sceneId: string) => {
    edit((current) => ({
      ...current,
      photos: current.photos.filter((photo) => photo.uploadId !== uploadId),
      scenes: current.scenes.map((scene) =>
        scene.uploadId === uploadId ? { ...scene, uploadId: null } : scene,
      ),
    }));
    announce(t('chat.script.photoDropped'));
    pendingFocus.current = `toggle:${sceneId}`;
  };

  const add = () => {
    if (full) {
      announce(t('chat.script.max'));
      return;
    }
    const photo = draft.photos.at(-1)?.uploadId ?? null;
    const scene: ScriptScene = {
      id: newUuidV4(),
      narration: '',
      source: photo === null ? 'ai' : 'photo',
      uploadId: photo,
      picture: '',
    };
    setRemoved(null);
    setOpenId(scene.id);
    edit((current) => ({ ...current, scenes: [...current.scenes, scene] }));
    announce(t('chat.script.added', { n: draft.scenes.length + 1 }));
    pendingFocus.current = voiced ? `narration:${scene.id}` : `toggle:${scene.id}`;
  };

  const toggleTitle = () => {
    setTitleOpen(!titleOpen);
    pendingFocus.current = titleOpen ? 'title-edit' : 'title';
  };

  const assistantTag = <span className="chat-script__tag">{t('chat.script.byAssistant')}</span>;

  return (
    <>
      <section
        {...section}
        className="chat-card chat-script"
        data-tone={broken ? 'error' : 'active'}
      >
        <div className="chat-script__head">
          <p className="chat-script__kicker chat-card__caption">
            {t('chat.script.card')}
            {version}
          </p>
          {titleOpen ? (
            <div className="chat-card__field">
              <label htmlFor={`${prefix}-title`}>{t('chat.script.titleLabel')}</label>
              <div className="chat-script__title-row">
                <input
                  id={`${prefix}-title`}
                  className="chat-card__input"
                  data-focus="title"
                  value={draft.title}
                  maxLength={TITLE_MAX}
                  readOnly={readOnly}
                  aria-invalid={blankTitle || errors.title !== undefined}
                  aria-describedby={`${prefix}-title-help`}
                  onChange={(event) => {
                    const title = event.target.value;
                    edit((current) => ({ ...current, title, titleByAssistant: false }));
                  }}
                />
                <button type="button" className="chat-button" onClick={toggleTitle}>
                  {t('chat.script.done')}
                </button>
              </div>
            </div>
          ) : (
            <div className="chat-script__title-row">
              <h3 className="chat-card__title">
                {draft.title} {draft.titleByAssistant && assistantTag}
              </h3>
              <button
                type="button"
                className="chat-button chat-button--quiet chat-script__icon"
                data-focus="title-edit"
                disabled={readOnly}
                aria-label={t('chat.script.editTitle')}
                title={t('chat.script.editTitle')}
                onClick={toggleTitle}
              >
                <PencilSimple size={18} aria-hidden="true" />
              </button>
            </div>
          )}
          <div id={`${prefix}-title-help`}>
            {blankTitle && <p className="chat-script__bad">{t('chat.script.missingTitle')}</p>}
            {errors.title && <p className="form-error">{errors.title}</p>}
          </div>
          <p className="chat-card__caption">
            {t('chat.script.meta', { count: draft.scenes.length, seconds })}
          </p>
        </div>

        {askedScenes !== undefined && (
          <p className="chat-script__info">
            {t('chat.script.tooManyScenes', { asked: askedScenes, count: draft.scenes.length })}
          </p>
        )}
        {unavailable.length > 0 && (
          <p className="chat-script__info">
            {t(voiced ? 'chat.script.notAvailable' : 'chat.script.notAvailableSilent', {
              items: new Intl.ListFormat(activeLocale(), { type: 'conjunction' }).format(
                unavailable,
              ),
            })}
          </p>
        )}

        <fieldset
          className="chat-script__group"
          disabled={readOnly}
          aria-describedby={errors.audio ? `${prefix}-audio-error` : undefined}
        >
          <legend>
            {t('chat.script.voice')} {draft.audioByAssistant && assistantTag}
          </legend>
          <div className="chat-script__options">
            {VOICES.map(([audio, key]) => (
              <label key={audio} className="chat-script__option">
                <input
                  type="radio"
                  name={`${prefix}-voice`}
                  checked={draft.audio === audio}
                  onChange={() => {
                    edit((current) => ({ ...current, audio, audioByAssistant: false }));
                    if (audio === 'NONE') announce(t('chat.script.silentNote'));
                  }}
                />
                {t(key)}
              </label>
            ))}
          </div>
          {!voiced && <p className="chat-card__caption">{t('chat.script.silentNote')}</p>}
          {errors.audio && (
            <p id={`${prefix}-audio-error`} className="form-error">
              {errors.audio}
            </p>
          )}
        </fieldset>

        <div className="chat-script__body">
          <h4 className="chat-script__heading">{t('chat.script.heading')}</h4>
          {errors.scenes && (
            <p id={`${prefix}-scenes-error`} className="form-error">
              {errors.scenes}
            </p>
          )}
          <ol
            className="chat-script__scenes"
            aria-describedby={errors.scenes ? `${prefix}-scenes-error` : undefined}
          >
            {draft.scenes.map((scene, index) => {
              const open = openId === scene.id;
              const number = index + 1;
              const problems = sceneProblems(scene, draft);
              const fileName = draft.photos.find(
                (photo) => photo.uploadId === scene.uploadId,
              )?.fileName;
              const spoken = voiced && scene.narration.trim() !== '' ? scene.narration : null;
              const standIn =
                scene.source === 'ai'
                  ? scene.picture || t('chat.script.picture')
                  : (fileName ?? t('chat.script.pickPhoto'));
              const needsNarration = problems.includes('needs-narration');
              const rowProblems = problems.filter((problem) => problem !== 'needs-narration');
              return (
                <li key={scene.id} className="chat-script__scene" data-open={open}>
                  <div className="chat-script__row">
                    <span className="chat-script__number">
                      <span className="chat-sr-only">{t('chat.script.scene')} </span>
                      {number}
                    </span>
                    <ScriptThumb source={scene.source} uploadId={scene.uploadId} />
                    <div className="chat-script__summary">
                      <p className="chat-script__text">{spoken ?? standIn}</p>
                      <p className="chat-card__caption">
                        {t(scene.source === 'ai' ? 'chat.script.ai' : 'chat.script.mine')}
                        {scene.source === 'photo' && spoken !== null && fileName !== undefined && (
                          <> · {fileName}</>
                        )}
                        {' · '}
                        {needsNarration ? (
                          <span className="chat-script__bad">{t('chat.script.needNarration')}</span>
                        ) : (
                          t('chat.script.seconds', {
                            seconds: Math.round(sceneSeconds(scene.narration, voiced)),
                          })
                        )}
                        {!voiced && <>, {t('chat.script.noVoiceMeta')}</>}
                      </p>
                      {!open &&
                        rowProblems.map((problem) => (
                          <p key={problem} className="chat-script__bad">
                            {t(PROBLEM_KEYS[problem], {
                              n: number,
                              length: scene.narration.trim().length,
                            })}
                          </p>
                        ))}
                    </div>
                    <button
                      type="button"
                      className="chat-button chat-button--quiet"
                      data-focus={`toggle:${scene.id}`}
                      aria-expanded={open}
                      aria-label={t(open ? 'chat.script.closeScene' : 'chat.script.editScene', {
                        n: number,
                      })}
                      onClick={() => toggle(scene.id)}
                    >
                      {t(open ? 'chat.script.close' : 'chat.script.edit')}
                    </button>
                  </div>
                  {open && (
                    <ScriptSceneEditor
                      scene={scene}
                      index={index}
                      draft={draft}
                      problems={problems}
                      readOnly={readOnly}
                      attachments={{
                        ...attachments,
                        add: (files) => {
                          for (const file of files) uploadTargets.current.set(file, scene.id);
                          attachments.add(files);
                        },
                      }}
                      onChange={(change) => edit((current) => withScene(current, scene.id, change))}
                      onDropPhoto={(uploadId) => dropPhoto(uploadId, scene.id)}
                      onMove={(step) => move(index, step)}
                      onRemove={() => remove(scene, index)}
                      onDone={() => toggle(scene.id)}
                    />
                  )}
                </li>
              );
            })}
          </ol>
          <div className="chat-script__actions">
            <button
              type="button"
              className="chat-button"
              disabled={readOnly}
              aria-disabled={full || undefined}
              aria-describedby={full ? `${prefix}-max` : undefined}
              onClick={add}
            >
              <Plus size={16} aria-hidden="true" /> {t('chat.script.add')}
            </button>
            {full && (
              <span id={`${prefix}-max`} className="chat-card__caption">
                {t('chat.script.max')}
              </span>
            )}
            {removed && (
              <>
                <span className="chat-card__caption">
                  {t('chat.script.removed', { n: removed.index + 1 })}
                </span>
                <button
                  type="button"
                  className="chat-button chat-button--quiet"
                  data-focus="undo"
                  disabled={readOnly}
                  onClick={restore}
                >
                  {t('chat.script.undo')}
                </button>
              </>
            )}
          </div>
        </div>

        <div className="chat-script__assumed">
          {assumptions.length > 0 && (
            <>
              <h4 className="chat-script__heading">{t('chat.script.assumedTitle')}</h4>
              <ul>
                {assumptions.map(({ sceneId, quote, text, number }, position) => {
                  const id = `${prefix}-assumed-${position}`;
                  // A number the server could not find in the member's words has no sentence of its own.
                  const unchecked = text.trim() === '' || /^needs[ _-]?check$/i.test(text.trim());
                  return (
                    <li key={`${sceneId}|${quote}|${text}`}>
                      <span id={id}>
                        {unchecked ? t('chat.script.uncheckedNumber', { quote }) : text}
                      </span>
                      <button
                        type="button"
                        className="chat-button chat-button--quiet chat-script__link"
                        aria-describedby={id}
                        onClick={() => goTo(sceneId)}
                      >
                        {t('chat.script.toScene', { n: number })}
                      </button>
                    </li>
                  );
                })}
              </ul>
            </>
          )}
          <p>{t('chat.script.check')}</p>
        </div>

        <ScriptRunPanel
          run={run}
          pricing={!broken && status !== 'failed' && run.price === null && run.priceError === null}
          locked={answering || park.isPending}
          held={state === 'starting' && !starting}
          onRun={(acknowledgeCost) => void start(acknowledgeCost)}
          onAskPrice={() => {
            pendingFocus.current = 'card';
            run.askPrice();
          }}
        >
          <button
            type="button"
            className="chat-button chat-button--quiet"
            disabled={readOnly}
            onClick={() => {
              setRemoved(null);
              park.mutate(true);
            }}
          >
            {t('chat.script.later')}
          </button>
          {status !== 'idle' && (
            <span className={status === 'failed' ? 'chat-script__bad' : 'chat-card__caption'}>
              {t(SAVE_KEYS[status])}
            </span>
          )}
          {status === 'failed' && (
            <button type="button" className="chat-button" onClick={() => void flush()}>
              {t('chat.script.retry')}
            </button>
          )}
        </ScriptRunPanel>
        {unshownError !== undefined && <p className="form-error">{unshownError}</p>}
        {parkProblem !== null && (
          <p role="alert" className="form-error">
            {parkProblem}
          </p>
        )}
        {answering && (
          <p className="chat-card__caption">
            {t(writingScript ? 'chat.script.writingNewVersion' : 'chat.script.locked')}
          </p>
        )}
      </section>
      {live}
    </>
  );
}
