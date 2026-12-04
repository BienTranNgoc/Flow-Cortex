import { describe, expect, it } from 'vitest';
import en from '../../locales/en/workflowBuilder.json';
import vi from '../../locales/vi/workflowBuilder.json';
import i18n from '../../lib/i18n';
import { STEP_CATALOG, stepTypeLabel, stepTypeLabelKey } from './stepCatalog';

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
  it('lists 26 unique types, 13 of them remote and equal to the executors that run remotely', () => {
    const types = STEP_CATALOG.map((step) => step.type);
    expect(types).toHaveLength(26);
    expect(new Set(types).size).toBe(26);

    const remote = STEP_CATALOG.filter((step) => step.remote).map((step) => step.type);
    expect(remote).toHaveLength(13);
    expect([...remote].sort()).toEqual([...REMOTE_TYPES].sort());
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
