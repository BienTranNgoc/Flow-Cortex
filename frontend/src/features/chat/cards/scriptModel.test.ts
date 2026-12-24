import { SCRIPT_PAYLOAD } from './scriptFixtures';
import {
  draftOf,
  readScriptCard,
  sceneProblems,
  sceneSeconds,
  shownAssumptions,
  toSaveBody,
  type ScriptScene,
} from './scriptModel';

const words = (count: number) => Array.from({ length: count }, () => 'w').join(' ');
const card = () => {
  const read = readScriptCard(SCRIPT_PAYLOAD);
  if (read === null) throw new Error('fixture must read');
  return read;
};
const scene = (change: Partial<ScriptScene>): ScriptScene => ({
  id: 's1',
  narration: 'Hello',
  source: 'ai',
  uploadId: null,
  picture: 'A cup',
  ...change,
});

describe('readScriptCard', () => {
  it('reads the card the server stored', () => {
    expect(card()).toMatchObject({
      state: 'pending',
      version: 1,
      revision: 0,
      title: 'Morning coffee',
    });
    expect(card().scenes[1]).toMatchObject({ source: 'ai', uploadId: null });
  });

  it('reads a card whose video was started', () => {
    expect(readScriptCard({ ...SCRIPT_PAYLOAD, state: 'started' })?.state).toBe('started');
  });

  it.each([
    ['another type', { type: 'ad_video' }],
    ['an unknown state', { state: 'archived' }],
    ['no revision', { revision: undefined }],
    ['an unknown voice', { audio: 'ROBOT' }],
    ['no scenes', { scenes: [] }],
    ['seven scenes', { scenes: Array.from({ length: 7 }, (_, i) => scene({ id: `s${i}` })) }],
    ['two scenes with one id', { scenes: [scene({}), scene({})] }],
    ['a broken scene', { scenes: [scene({}), { id: 's2', source: 'video' }] }],
  ])('refuses %s', (_name, change) => {
    expect(readScriptCard({ ...SCRIPT_PAYLOAD, ...change })).toBeNull();
  });
});

describe('sceneSeconds', () => {
  // The same values as ComposedVideoCompilerTest on the server.
  it.each([
    [words(1), 3],
    [words(10), 3.4],
    [words(68), 19.9],
    [words(150), 20],
    ['', 5],
    ['  ', 5],
  ])('estimates %#', (narration, seconds) => {
    expect(sceneSeconds(narration, true)).toBe(seconds);
  });

  it('gives every scene five seconds without a voice', () => {
    expect(sceneSeconds(words(40), false)).toBe(5);
  });
});

describe('sceneProblems', () => {
  const voiced = draftOf(card());
  const silent = { ...voiced, audio: 'NONE' as const };

  it('wants narration only when a voice reads', () => {
    expect(sceneProblems(scene({ narration: ' ' }), voiced)).toEqual(['needs-narration']);
    expect(sceneProblems(scene({ narration: ' ' }), silent)).toEqual([]);
  });

  it('allows 300 characters and refuses 301', () => {
    expect(sceneProblems(scene({ narration: 'a'.repeat(300) }), voiced)).toEqual([]);
    expect(sceneProblems(scene({ narration: 'a'.repeat(301) }), voiced)).toEqual(['too-long-text']);
    expect(sceneProblems(scene({ narration: 'a'.repeat(301) }), silent)).toEqual([]);
  });

  it('refuses more than 20 spoken seconds', () => {
    expect(sceneProblems(scene({ narration: words(68) }), voiced)).toEqual([]);
    expect(sceneProblems(scene({ narration: words(69) }), voiced)).toEqual(['too-long-time']);
  });

  it('wants a picture source that exists', () => {
    expect(sceneProblems(scene({ picture: ' ' }), voiced)).toEqual(['missing-picture']);
    expect(sceneProblems(scene({ source: 'photo', uploadId: 'gone' }), voiced)).toEqual([
      'missing-photo',
    ]);
    expect(sceneProblems(scene({ source: 'photo', uploadId: 'u1' }), voiced)).toEqual([]);
  });
});

describe('shownAssumptions', () => {
  it('drops an entry once its words are gone or nobody reads them', () => {
    const { assumptions } = card();
    const draft = draftOf(card());
    expect(shownAssumptions(assumptions, draft)).toMatchObject([{ number: 1, quote: 'from 6' }]);
    expect(shownAssumptions(assumptions, { ...draft, audio: 'NONE' })).toEqual([]);
    expect(
      shownAssumptions(assumptions, { ...draft, scenes: [scene({ narration: 'Open early' })] }),
    ).toEqual([]);
  });
});

describe('toSaveBody', () => {
  it('keeps both picture sources of a scene and leaves out a missing photo', () => {
    const body = toSaveBody(draftOf(card()), 3);
    expect(body.revision).toBe(3);
    expect(body.scenes?.[0]).toMatchObject({ uploadId: 'u1', picture: 'A stall' });
    expect(body.scenes?.[1]).not.toHaveProperty('uploadId');
  });
});
