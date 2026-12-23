import { describe, expect, it } from 'vitest';
import en from '../../locales/en/workflowBuilder.json';
import vi from '../../locales/vi/workflowBuilder.json';
import i18n from '../../lib/i18n';
import * as catalog from './stepCatalog';
import { paletteEntries, STEP_CATALOG, stepTypeLabel, stepTypeLabelKey } from './stepCatalog';
import { snapshot } from './stepParamSnapshot';

const SNAPSHOT_TYPES = Object.keys(snapshot.types);
const VIDEO_OPS = [
  'caption_burn',
  'clean_overlay',
  'concat_video',
  'contact_sheet',
  'derive',
  'detect_shots',
  'flip',
  'grade_match',
  'inspect',
  'reframe',
  'still',
];

type Tree = { [key: string]: string | Tree };

/** Types whose executor answers `Mode.REMOTE`, read from `git grep "Mode mode()"` on the base. */
const REMOTE_TYPES = [
  'fetch_video',
  'probe',
  'extract_audio',
  'align_audio',
  'render_video',
  'separate_audio',
  'compose_dub',
  'transcribe',
  'compose_sales_dub',
  'generate_script',
  'generate_storyboard',
  'generate_speech',
  'generate_keyframe',
  'generate_video',
  'lipsync_video',
];

function labelIn(tree: Tree, type: string): unknown {
  return type
    .split('.')
    .reduce<unknown>((node, part) => (node as Tree | undefined)?.[part], tree.stepTypes);
}

describe('step catalog', () => {
  it('holds exactly the type set of the contract snapshot, each type once', () => {
    const types = STEP_CATALOG.map((step) => step.type);
    expect(new Set(types).size).toBe(types.length);
    expect([...types].sort()).toEqual([...SNAPSHOT_TYPES].sort());
    expect(types).toHaveLength(43);
  });

  it('marks as remote the 15 executors that run remotely, plus the media video ops, and never the inline types', () => {
    const remote = STEP_CATALOG.filter((step) => step.remote).map((step) => step.type);
    expect([...remote].sort()).toEqual([...REMOTE_TYPES, ...VIDEO_OPS].sort());
    const find = (type: string) => STEP_CATALOG.find((step) => step.type === type);
    expect(find('llm.text')).toMatchObject({ group: 'ai', remote: false });
    expect(find('image.gen')).toMatchObject({ group: 'ai', remote: false });
  });

  it('no longer hides any type: the 11 file-reading video ops are listed like other remote media types', () => {
    expect('hiddenUntilFileRefs' in catalog).toBe(false);
    for (const type of VIDEO_OPS) {
      expect(STEP_CATALOG.find((entry) => entry.type === type)).toMatchObject({
        group: 'media',
        remote: true,
      });
    }
  });

  it('offers the server types in table order, and an unknown type as basic', () => {
    const offered = paletteEntries(SNAPSHOT_TYPES.concat('brand.new')).map((entry) => entry.type);
    expect(offered).toContain('llm.text');
    expect(offered).toContain('image.gen');
    for (const type of VIDEO_OPS) expect(offered).toContain(type);
    expect(offered.at(-1)).toBe('brand.new');
    expect(paletteEntries(['brand.new'])[0]).toMatchObject({ group: 'basic', remote: false });
    // A type the server dropped is not offered although the table knows it.
    expect(paletteEntries(['echo']).map((entry) => entry.type)).toEqual(['echo']);
  });

  it('falls back to the whole table while the server list is unknown', () => {
    const offered = paletteEntries(undefined).map((entry) => entry.type);
    expect(offered).toHaveLength(STEP_CATALOG.length);
    expect(offered).toContain('llm.text');
    expect(offered).toContain('flip');
  });

  it('has a non-empty label for every type in both locales', () => {
    for (const { type } of STEP_CATALOG) {
      for (const tree of [en, vi] as Tree[]) {
        const label = labelIn(tree, type);
        expect(typeof label, `${type} label`).toBe('string');
        expect((label as string).trim(), `${type} label`).not.toBe('');
      }
    }
  });

  it('falls back to the raw type for a type it does not know', () => {
    const t = (key: string, options: { defaultValue: string }) => i18n.t(key, options);
    expect(stepTypeLabel(t, 'brand.new')).toBe('brand.new');
    expect(stepTypeLabel(t, 'workflow.call')).toBe(en.stepTypes.workflow.call);
    expect(stepTypeLabelKey('workflow.call')).toBe('workflowBuilder.stepTypes.workflow.call');
  });
});
