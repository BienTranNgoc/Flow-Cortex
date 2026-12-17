import { describe, expect, it } from 'vitest';
import type { StepFiles } from '@flow-cortex/api-client';
import {
  canAdd,
  candidatesFor,
  emptyRequired,
  initialModel,
  listOf,
  modelFromStored,
  parseFileSentence,
  pickState,
  placeFault,
  slotsOf,
  unreachableSlots,
  withAdded,
  withPick,
  withoutRow,
  canRemove,
  type EarlierStep,
  type FileEnv,
} from './fileRefs';
import { portsSnapshot } from './stepParamSnapshot';

const filesOf = (type: string | undefined): StepFiles | undefined =>
  type === undefined ? undefined : portsSnapshot.types[type];

/** An environment for editing `type` as step `order` among `steps` (types in order). */
function env(type: string, steps: readonly string[], order = steps.length + 1): FileEnv {
  const earlier: EarlierStep[] = steps.map((stepType, index) => ({
    order: index + 1,
    type: stepType,
    name: `${stepType} ${index + 1}`,
  }));
  return { files: filesOf(type) as StepFiles, order, steps: earlier, filesOf };
}

const slot = (type: string, key: string) =>
  slotsOf(filesOf(type)).find((entry) => entry.key === key) as NonNullable<
    ReturnType<typeof slotsOf>[number]
  >;

const item = (stepOrder: number, outputName: string, inputKey: string, optional = false) => ({
  stepOrder,
  outputName,
  inputKey,
  optional,
});

describe('candidates', () => {
  it('offers only outputs of earlier steps', () => {
    const e = env('flip', ['fetch_video', 'fetch_video', 'fetch_video'], 2);
    expect(candidatesFor(e, slot('flip', 'video')).map((c) => c.pick)).toEqual([
      { stepOrder: 1, outputName: 'video' },
    ]);
  });

  it('is bounded by the insert position, and appends see every step', () => {
    const steps = ['fetch_video', 'fetch_video', 'fetch_video', 'fetch_video', 'fetch_video'];
    const inserted = env('flip', steps, 4);
    expect(candidatesFor(inserted, slot('flip', 'video')).map((c) => c.pick.stepOrder)).toEqual([
      1, 2, 3,
    ]);
    const appended = env('flip', steps);
    expect(candidatesFor(appended, slot('flip', 'video')).map((c) => c.pick.stepOrder)).toEqual([
      1, 2, 3, 4, 5,
    ]);
  });

  it('filters by the slot kinds', () => {
    // fetch_video records audio and video; an image slot takes neither.
    const e = env('still', ['fetch_video', 'ingest_image']);
    expect(candidatesFor(e, slot('still', 'image')).map((c) => c.pick)).toEqual([
      { stepOrder: 2, outputName: 'image' },
    ]);
    const audio = env('align_audio', ['fetch_video']);
    expect(
      candidatesFor(audio, slot('align_audio', 'speech')).map((c) => c.pick.outputName),
    ).toEqual(['audio']);
  });

  it('skips a step whose type declares no outputs (null) or records no files', () => {
    const e = env('probe', ['llm.text', 'generate_script', 'fetch_video']);
    expect(candidatesFor(e, slot('probe', 'media')).map((c) => c.pick.stepOrder)).toEqual([3, 3]);
  });

  it('keeps image.gen out of the 11 file-reading ops but offers it elsewhere', () => {
    const reader = env('still', ['image.gen', 'ingest_image']);
    expect(candidatesFor(reader, slot('still', 'image')).map((c) => c.pick.stepOrder)).toEqual([2]);
    const other = env('render_video', ['image.gen']);
    expect(
      candidatesFor(other, slot('render_video', 'image')).every((c) => c.pick.stepOrder === 1),
    ).toBe(true);
    expect(candidatesFor(other, slot('render_video', 'image')).length).toBeGreaterThan(0);
  });
});

describe('preselect', () => {
  it('fills a required plain slot only when exactly one output fits', () => {
    const one = initialModel(env('flip', ['fetch_video']));
    expect(one.rows['video']).toEqual([{ stepOrder: 1, outputName: 'video' }]);
    const two = initialModel(env('flip', ['fetch_video', 'fetch_video']));
    expect(two.rows['video']).toEqual([null]);
  });

  it('never preselects an optional slot or a numbered row', () => {
    const probe = initialModel(env('probe', ['fetch_video']));
    expect(probe.rows['media']).toEqual([null]);
    const concat = initialModel(env('concat_video', ['ingest_video']));
    expect(concat.rows['clip']).toEqual([null, null]);
  });
});

describe('rows from stored items', () => {
  it('maps plain items and sorts numbered rows by n', () => {
    const files = filesOf('concat_video') as StepFiles;
    const model = modelFromStored(files, [
      item(3, 'video', 'clip_2'),
      item(1, 'video', 'clip_1'),
      item(2, 'audio', 'narration', true),
    ]);
    expect(model.rows['clip']).toEqual([
      { stepOrder: 1, outputName: 'video' },
      { stepOrder: 3, outputName: 'video' },
    ]);
    expect(model.rows['narration']).toEqual([{ stepOrder: 2, outputName: 'audio' }]);
    expect(model.extras).toEqual([]);
  });

  it('pads numbered rows up to the minimum and starts an optional numbered slot with one row', () => {
    expect(modelFromStored(filesOf('concat_video') as StepFiles, undefined).rows['clip']).toEqual([
      null,
      null,
    ]);
    expect(modelFromStored(filesOf('render_video') as StepFiles, undefined).rows['image']).toEqual([
      null,
    ]);
  });

  it('keeps an item for an unknown input key, and malformed items, as extras', () => {
    const files = filesOf('flip') as StepFiles;
    const stray = item(1, 'video', 'zz_old');
    const junk = { stepOrder: 'x' };
    const model = modelFromStored(files, [item(1, 'video', 'video'), stray, junk, 'text']);
    expect(model.extras).toEqual([stray, junk, 'text']);
  });
});

describe('list from rows', () => {
  it('writes inputKey, optional from the slot, and numbered keys from 1', () => {
    const files = filesOf('concat_video') as StepFiles;
    let model = initialModel(env('concat_video', ['ingest_video', 'ingest_video']));
    model = withPick(model, 'clip', 0, { stepOrder: 1, outputName: 'video' });
    model = withPick(model, 'clip', 1, { stepOrder: 2, outputName: 'video' });
    model = withPick(model, 'narration', 0, { stepOrder: 1, outputName: 'video' });
    expect(listOf(files, model)).toEqual([
      item(1, 'video', 'clip_1', false),
      item(2, 'video', 'clip_2', false),
      item(1, 'video', 'narration', true),
    ]);
  });

  it('is undefined when no row is filled', () => {
    const files = filesOf('probe') as StepFiles;
    expect(listOf(files, initialModel(env('probe', ['fetch_video'])))).toBeUndefined();
  });

  it('puts kept unknown items after the declared ones, unchanged', () => {
    const files = filesOf('flip') as StepFiles;
    const stray = item(1, 'video', 'zz_old');
    const model = modelFromStored(files, [stray, item(1, 'video', 'video')]);
    const changed = withPick(model, 'video', 0, { stepOrder: 2, outputName: 'video' });
    expect(listOf(files, changed)).toEqual([item(2, 'video', 'video'), stray]);
  });
});

describe('numbered rows', () => {
  it('removes a middle row and renumbers the later ones', () => {
    const files = filesOf('concat_video') as StepFiles;
    const stored = [
      item(1, 'video', 'clip_1'),
      item(2, 'video', 'clip_2'),
      item(3, 'video', 'clip_3'),
    ];
    const model = withoutRow(modelFromStored(files, stored), 'clip', 1);
    expect(listOf(files, model)).toEqual([item(1, 'video', 'clip_1'), item(3, 'video', 'clip_2')]);
  });

  it('respects min and max', () => {
    const clip = slot('concat_video', 'clip');
    expect(clip.min).toBe(2);
    expect(canRemove(clip, 2)).toBe(false);
    expect(canRemove(clip, 3)).toBe(true);
    expect(canAdd(clip, clip.max)).toBe(false);
    expect(canAdd(clip, clip.max - 1)).toBe(true);
    // A plain slot has no rows to add or remove.
    expect(canAdd(slot('flip', 'video'), 1)).toBe(false);
    // An optional numbered slot may go down to no row.
    const image = slot('render_video', 'image');
    expect(canRemove(image, 1)).toBe(true);
    expect(withoutRow(initialModel(env('render_video', [])), 'image', 0).rows['image']).toEqual([]);
  });

  it('appends an empty row', () => {
    const model = withAdded(initialModel(env('concat_video', [])), 'clip');
    expect(model.rows['clip']).toHaveLength(3);
  });
});

describe('required slots', () => {
  it('reports every empty row of a required slot, and none for run-upload or optional ones', () => {
    const e = env('render_video', ['fetch_video', 'fetch_video']);
    const model = initialModel(e);
    expect(emptyRequired(e.files, model).map((entry) => entry.slot)).toEqual([
      'speech',
      'generated_video',
    ]);
    const probe = env('probe', ['fetch_video']);
    expect(emptyRequired(probe.files, initialModel(probe))).toEqual([]);
  });

  it('names the slots that need a source no earlier step offers', () => {
    const none = env('still', ['llm.text']);
    expect(unreachableSlots(none, initialModel(none))).toEqual(['image']);
    const some = env('still', ['ingest_image']);
    expect(unreachableSlots(some, initialModel(some))).toEqual([]);
    // An optional slot never needs a source.
    const probe = env('probe', ['llm.text']);
    expect(unreachableSlots(probe, initialModel(probe))).toEqual([]);
  });
});

describe('legacy marks', () => {
  const e = env('still', ['fetch_video', 'ingest_image', 'echo'], 3);

  it('marks an undeclared output, a missing step and a step that is not earlier', () => {
    expect(pickState(e, { stepOrder: 2, outputName: 'image' })).toBe('ok');
    expect(pickState(e, { stepOrder: 1, outputName: 'source_video' })).toBe('stale');
    expect(pickState(e, { stepOrder: 7, outputName: 'video' })).toBe('missing');
    expect(pickState(e, { stepOrder: 3, outputName: 'video' })).toBe('later');
  });

  it('does not call a reference stale when the source type declares no outputs', () => {
    const generic = env('probe', ['llm.text']);
    expect(pickState(generic, { stepOrder: 1, outputName: 'anything' })).toBe('ok');
  });
});

describe('refusal sentences', () => {
  it('parses the five declaration sentences', () => {
    expect(
      parseFileSentence('outputInputs reads step 3, which does not run before step 2'),
    ).toMatchObject({ code: 'FORWARD_READ', stepOrder: 3 });
    expect(parseFileSentence("outputInputs gives input key 'video' twice")).toMatchObject({
      code: 'DUPLICATE_KEY',
      inputKey: 'video',
    });
    expect(
      parseFileSentence(
        "outputInputs reads 'source_video' from step 1, which records only: audio, video",
      ),
    ).toMatchObject({ code: 'UNDECLARED_FILE', stepOrder: 1, outputName: 'source_video' });
    expect(
      parseFileSentence("outputInputs reads 'x' from step 2, which records no files"),
    ).toMatchObject({ code: 'UNDECLARED_FILE', stepOrder: 2, outputName: 'x' });
    expect(
      parseFileSentence(
        "'inspect' needs a file from an earlier step, so it must read it through outputInputs",
      ),
    ).toMatchObject({ code: 'NEEDS_EARLIER_FILE' });
    expect(
      parseFileSentence(
        "'flip' follows an ingest step, so it must read the file through outputInputs",
      ),
    ).toMatchObject({ code: 'NEEDS_EARLIER_FILE' });
    expect(
      parseFileSentence("only a remote step reads outputInputs; 'echo' runs inline"),
    ).toMatchObject({ code: 'INLINE_READS' });
  });

  it('gives any other outputInputs sentence the generic code, and ignores unrelated text', () => {
    expect(
      parseFileSentence(
        'outputInputs must be a non-empty list of {stepOrder, outputName, inputKey} entries',
      ),
    ).toMatchObject({ code: 'GENERIC' });
    expect(parseFileSentence('profile: REQUIRED')).toBeNull();
    expect(parseFileSentence('something else entirely')).toBeNull();
  });

  it('places a fault on the row it names', () => {
    const files = filesOf('concat_video') as StepFiles;
    const model = modelFromStored(files, [item(1, 'video', 'clip_1'), item(2, 'video', 'clip_2')]);
    const at = (line: string) => placeFault(files, model, parseFileSentence(line)!);
    expect(at('outputInputs reads step 2, which does not run before step 2')).toEqual({
      slot: 'clip',
      index: 1,
    });
    expect(at("outputInputs reads 'video' from step 1, which records no files")).toEqual({
      slot: 'clip',
      index: 0,
    });
    expect(at("outputInputs gives input key 'clip_2' twice")).toEqual({ slot: 'clip', index: 1 });
    expect(at("outputInputs reads 'x' from step 9, which records no files")).toBeNull();
  });

  it('places an indexed code line by the position of the item in the list', () => {
    const files = filesOf('concat_video') as StepFiles;
    const model = modelFromStored(files, [item(1, 'video', 'clip_1'), item(2, 'video', 'clip_2')]);
    expect(placeFault(files, model, { code: 'REQUIRED', index: 1, params: {} })).toEqual({
      slot: 'clip',
      index: 1,
    });
    expect(placeFault(files, model, { code: 'REQUIRED', index: 5, params: {} })).toBeNull();
  });
});
