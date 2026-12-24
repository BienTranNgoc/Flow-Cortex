import type { ChatMessage, ChatScriptSave } from '@flow-cortex/api-client';
import type { CardImage } from './cardModel';

export type ScriptAudio = 'VOICE_FEMALE' | 'VOICE_MALE' | 'NONE';
export type ScriptSource = 'photo' | 'ai';
/** `starting`: a press on Run holds the card; pressed again it gets the same run. */
export type ScriptState = 'pending' | 'parked' | 'replaced' | 'starting' | 'started';

const STATES: readonly unknown[] = ['pending', 'parked', 'replaced', 'starting', 'started'];
const isState = (value: unknown): value is ScriptState => STATES.includes(value);

export interface ScriptScene {
  id: string;
  narration: string;
  source: ScriptSource;
  /** Kept while the AI draws, so switching back loses nothing; the same holds for `picture`. */
  uploadId: string | null;
  picture: string;
}

/** What the member edits and what is saved. */
export interface ScriptDraft {
  title: string;
  titleByAssistant: boolean;
  audio: ScriptAudio;
  audioByAssistant: boolean;
  photos: CardImage[];
  scenes: ScriptScene[];
}

export interface ScriptAssumption {
  sceneId: string;
  text: string;
  quote: string;
}

export interface ScriptNote {
  code: string;
  value: string;
}

export interface ScriptCardModel extends ScriptDraft {
  state: ScriptState;
  version: number;
  revision: number;
  assumptions: ScriptAssumption[];
  notes: ScriptNote[];
}

export type SceneProblem =
  'needs-narration' | 'too-long-text' | 'too-long-time' | 'missing-picture' | 'missing-photo';

/** The sentence for each problem; each takes the scene number `n`, one also the `length`. */
export const PROBLEM_KEYS: Record<SceneProblem, string> = {
  'needs-narration': 'chat.script.needNarration',
  'too-long-text': 'chat.script.tooLongText',
  'too-long-time': 'chat.script.tooLongTime',
  'missing-picture': 'chat.script.missingPicture',
  'missing-photo': 'chat.script.missingPhoto',
};

export const MAX_SCENES = 6;
export const MAX_PHOTOS = 10;
export const TITLE_MAX = 120;
/** What a save accepts; a draft may be longer than what can run. */
export const TEXT_MAX = 2000;
export const NARRATION_MAX = 300;

// The same numbers as ComposedVideoCompiler on the server.
const WORDS_PER_SECOND = 3.5;
const BREATH_SECONDS = 0.5;
const MIN_SCENE_SECONDS = 3;
const MAX_SCENE_SECONDS = 20;
const SILENT_SCENE_SECONDS = 5;

type Raw = Record<string, unknown>;

const isRecord = (value: unknown): value is Raw =>
  typeof value === 'object' && value !== null && !Array.isArray(value);

const isWhole = (value: unknown): value is number =>
  typeof value === 'number' && Number.isInteger(value) && value >= 0;

const list = (value: unknown): Raw[] => (Array.isArray(value) ? value.filter(isRecord) : []);

/** An absent text is empty; anything else that is not a string makes the card broken. */
function optionalText(value: unknown): string | null {
  if (value === undefined || value === null) return '';
  return typeof value === 'string' ? value : null;
}

function readScene(value: unknown): ScriptScene | null {
  if (!isRecord(value)) return null;
  const { id, source, uploadId } = value;
  const narration = optionalText(value.narration);
  const picture = optionalText(value.picture);
  if (typeof id !== 'string' || id === '' || narration === null || picture === null) return null;
  if (source !== 'photo' && source !== 'ai') return null;
  return {
    id,
    narration,
    source,
    uploadId: typeof uploadId === 'string' && uploadId !== '' ? uploadId : null,
    picture,
  };
}

/** Whether a payload claims to be a script card, readable or not. */
export function isScriptPayload(payload: ChatMessage['payload']): boolean {
  return isRecord(payload) && payload.type === 'video_script';
}

/** The script card a message holds; `null` when it is broken or in a state this page does not know. */
export function readScriptCard(payload: ChatMessage['payload']): ScriptCardModel | null {
  if (!isRecord(payload) || payload.type !== 'video_script') return null;
  const { state, revision, version, title, audio } = payload;
  if (!isState(state)) return null;
  if (!isWhole(revision) || typeof title !== 'string') return null;
  if (audio !== 'VOICE_FEMALE' && audio !== 'VOICE_MALE' && audio !== 'NONE') return null;
  if (!Array.isArray(payload.scenes)) return null;
  const scenes = payload.scenes
    .map(readScene)
    .filter((scene): scene is ScriptScene => scene !== null);
  if (scenes.length !== payload.scenes.length) return null;
  if (scenes.length < 1 || scenes.length > MAX_SCENES) return null;
  if (new Set(scenes.map((scene) => scene.id)).size !== scenes.length) return null;
  return {
    state,
    revision,
    version: isWhole(version) && version > 0 ? version : 1,
    title,
    titleByAssistant: payload.titleByAssistant === true,
    audio,
    audioByAssistant: payload.audioByAssistant === true,
    photos: list(payload.photos).flatMap(({ uploadId, fileName }) =>
      typeof uploadId === 'string'
        ? [{ uploadId, fileName: typeof fileName === 'string' ? fileName : '' }]
        : [],
    ),
    scenes,
    assumptions: list(payload.assumptions).flatMap(({ sceneId, text, quote }) =>
      typeof sceneId === 'string' && typeof quote === 'string'
        ? [{ sceneId, quote, text: typeof text === 'string' ? text : '' }]
        : [],
    ),
    notes: list(payload.notes).flatMap(({ code, value }) =>
      typeof code === 'string'
        ? [
            {
              code,
              value: typeof value === 'string' || typeof value === 'number' ? String(value) : '',
            },
          ]
        : [],
    ),
  };
}

export function draftOf(card: ScriptCardModel): ScriptDraft {
  const { title, titleByAssistant, audio, audioByAssistant, photos, scenes } = card;
  return { title, titleByAssistant, audio, audioByAssistant, photos, scenes };
}

export function toSaveBody(draft: ScriptDraft, revision: number): ChatScriptSave {
  return {
    revision,
    title: draft.title,
    audio: draft.audio,
    photos: draft.photos,
    scenes: draft.scenes.map(({ id, narration, source, uploadId, picture }) => ({
      id,
      narration,
      source,
      picture,
      ...(uploadId === null ? {} : { uploadId }),
    })),
  };
}

// Java's `\s`: ASCII white space only.
const words = (text: string) => text.trim().split(/[ \t\n\v\f\r]+/).length;
const spokenSeconds = (narration: string) => words(narration) / WORDS_PER_SECOND + BREATH_SECONDS;

/** How long a scene stays on screen, to a tenth of a second. */
export function sceneSeconds(narration: string, voiced: boolean): number {
  if (!voiced || narration.trim() === '') return SILENT_SCENE_SECONDS;
  const rounded = Math.round(spokenSeconds(narration) * 10) / 10;
  return Math.min(MAX_SCENE_SECONDS, Math.max(MIN_SCENE_SECONDS, rounded));
}

/** What keeps one scene from running. */
export function sceneProblems(scene: ScriptScene, draft: ScriptDraft): SceneProblem[] {
  const voiced = draft.audio !== 'NONE';
  const narration = scene.narration.trim();
  const problems: SceneProblem[] = [];
  // A silent video leaves the narration out, so nothing about it can keep the video from running.
  if (voiced) {
    if (narration === '') problems.push('needs-narration');
    else if (narration.length > NARRATION_MAX) problems.push('too-long-text');
    else if (spokenSeconds(narration) > MAX_SCENE_SECONDS) problems.push('too-long-time');
  }
  if (scene.source === 'ai' && scene.picture.trim() === '') problems.push('missing-picture');
  if (
    scene.source === 'photo' &&
    !draft.photos.some((photo) => photo.uploadId === scene.uploadId)
  ) {
    problems.push('missing-photo');
  }
  return problems;
}

/** An assumption stays listed while its quoted words are in the narration a voice will read. */
export function shownAssumptions(
  assumptions: readonly ScriptAssumption[],
  draft: ScriptDraft,
): (ScriptAssumption & { number: number })[] {
  if (draft.audio === 'NONE') return [];
  return assumptions.flatMap((assumption) => {
    const index = draft.scenes.findIndex((scene) => scene.id === assumption.sceneId);
    return draft.scenes[index]?.narration.includes(assumption.quote)
      ? [{ ...assumption, number: index + 1 }]
      : [];
  });
}

/** Whether an answer row says a script is being written. */
export function isWritingScript(payload: ChatMessage['payload']): boolean {
  return isRecord(payload) && payload.activity === 'video_script';
}

/** Whether an answer failed because no script could be written. */
export function isScriptFailure(payload: ChatMessage['payload']): boolean {
  return isRecord(payload) && payload.error === 'video_script';
}
