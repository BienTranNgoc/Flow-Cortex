export type StepGroup = 'basic' | 'media' | 'ai' | 'review';

export interface StepCatalogEntry {
  type: string;
  group: StepGroup;
  /** The step runs on the media engine, so a run is refused while media is switched off. */
  remote: boolean;
}

/** Types that run in the backend but read or write the media store, so media off refuses them too. */
const NEEDS_MEDIA_STORE: ReadonlySet<string> = new Set([
  'document.read',
  'xlsx.export',
  'docx.export',
  'pdf.export',
  'csv.export',
]);

/** Whether a run with this step is refused while media is switched off. */
export function needsMedia({ type, remote }: StepCatalogEntry): boolean {
  return remote || NEEDS_MEDIA_STORE.has(type);
}

const entry = (type: string, group: StepGroup, remote = false): StepCatalogEntry => ({
  type,
  group,
  remote,
});

/**
 * The display table: each type's group and remote flag, for every type the server publishes. The
 * server states neither, so they live here; a contract test keeps the type set equal to the snapshot.
 */
export const STEP_CATALOG: readonly StepCatalogEntry[] = [
  entry('echo', 'basic'),
  entry('fail', 'basic'),
  entry('fixed.text', 'basic'),
  entry('text.validate', 'basic'),
  entry('load_template', 'basic'),
  entry('save_template', 'basic'),
  entry('data_store.set', 'basic'),
  entry('document.read', 'basic'),
  entry('xlsx.export', 'basic'),
  entry('docx.export', 'basic'),
  entry('pdf.export', 'basic'),
  entry('csv.export', 'basic'),
  entry('table.compute', 'basic'),
  entry('table.chart', 'basic'),
  entry('telegram.deliver', 'basic'),
  entry('email.deliver', 'basic'),
  entry('slack.deliver', 'basic'),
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
  entry('transcribe', 'media', true),
  entry('compose_sales_dub', 'media', true),
  entry('inspect', 'media', true),
  entry('contact_sheet', 'media', true),
  entry('detect_shots', 'media', true),
  entry('still', 'media', true),
  entry('flip', 'media', true),
  entry('reframe', 'media', true),
  entry('derive', 'media', true),
  entry('grade_match', 'media', true),
  entry('concat_video', 'media', true),
  entry('caption_burn', 'media', true),
  entry('clean_overlay', 'media', true),
  entry('translate', 'ai'),
  entry('tts', 'ai'),
  entry('llm.text', 'ai'),
  entry('image.gen', 'ai'),
  entry('evaluate_cv', 'ai'),
  entry('recommend_jobs', 'ai'),
  entry('generate_script', 'ai', true),
  entry('generate_storyboard', 'ai', true),
  entry('generate_speech', 'ai', true),
  entry('generate_keyframe', 'ai', true),
  entry('generate_video', 'ai', true),
  entry('lipsync_video', 'ai', true),
  entry('APPROVAL_CHECKPOINT', 'review'),
  entry('qa.review', 'review'),
];

/**
 * What the palette offers: the server's types in table order, a type the table does not know after
 * them as a basic, local one. While the server list is unknown (pending or failed) it is the table.
 */
export function paletteEntries(
  serverTypes: readonly string[] | undefined,
): readonly StepCatalogEntry[] {
  if (serverTypes === undefined) return STEP_CATALOG;
  const offered = new Set(serverTypes);
  const known = new Set(STEP_CATALOG.map((entry) => entry.type));
  return [
    ...STEP_CATALOG.filter((entry) => offered.has(entry.type)),
    ...serverTypes.filter((type) => !known.has(type)).map((type) => entry(type, 'basic')),
  ];
}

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
