export type StepGroup = 'basic' | 'media' | 'ai' | 'review';

export interface StepCatalogEntry {
  type: string;
  group: StepGroup;
  /** The step runs on the media engine, so a run is refused while media is switched off. */
  remote: boolean;
}

const entry = (type: string, group: StepGroup, remote = false): StepCatalogEntry => ({
  type,
  group,
  remote,
});

export const STEP_CATALOG: readonly StepCatalogEntry[] = [
  entry('echo', 'basic'),
  entry('fail', 'basic'),
  entry('load_template', 'basic'),
  entry('iterate', 'basic'),
  entry('workflow.call', 'basic'),
  entry('connector.call', 'basic'),
  entry('drive.read', 'basic'),
  entry('fetch_video', 'media', true),
  entry('ingest_video', 'media'),
  entry('ingest_image', 'media'),
  entry('probe', 'media', true),
  entry('extract_audio', 'media', true),
  entry('align_audio', 'media', true),
  entry('separate_audio', 'media', true),
  entry('render_video', 'media', true),
  entry('compose_dub', 'media', true),
  entry('translate', 'ai'),
  entry('tts', 'ai'),
  entry('generate_script', 'ai', true),
  entry('generate_storyboard', 'ai', true),
  entry('generate_speech', 'ai', true),
  entry('generate_keyframe', 'ai', true),
  entry('generate_video', 'ai', true),
  entry('lipsync_video', 'ai', true),
  entry('APPROVAL_CHECKPOINT', 'review'),
  entry('qa.review', 'review'),
];

export function stepTypeLabelKey(type: string): string {
  return `workflowBuilder.stepTypes.${type}`;
}

/** The translated label, or the raw type key for a type the catalog does not know. */
export function stepTypeLabel(
  t: (key: string, options: { defaultValue: string }) => string,
  type: string,
): string {
  return t(stepTypeLabelKey(type), { defaultValue: type });
}

/** The name the owner gave the step, else its type label. */
export function stepDisplayName(
  t: (key: string, options: { defaultValue: string }) => string,
  step: { name?: string | null | undefined; type?: string | undefined },
): string {
  return step.name?.trim() || stepTypeLabel(t, step.type ?? '');
}
