/** Every step type the engine registers, plus the two a person decides. */
export const LABELLED_STEP_TYPES: readonly string[] = [
  'echo',
  'fail',
  'generate_script',
  'generate_storyboard',
  'generate_speech',
  'generate_video',
  'fetch_video',
  'ingest_video',
  'ingest_image',
  'probe',
  'extract_audio',
  'align_audio',
  'render_video',
  'separate_audio',
  'translate',
  'tts',
  'fixed.text',
  'text.validate',
  'load_template',
  'save_template',
  'data_store.set',
  'document.read',
  'xlsx.export',
  'docx.export',
  'pdf.export',
  'csv.export',
  'workflow.call',
  'connector.call',
  'iterate',
  'inspect',
  'contact_sheet',
  'detect_shots',
  'still',
  'flip',
  'reframe',
  'derive',
  'grade_match',
  'concat_video',
  'caption_burn',
  'clean_overlay',
  'APPROVAL_CHECKPOINT',
  'qa.review',
];

/** The catalogue key of a type's label, or null for a type with none (shown by its raw name). */
export function stepTypeLabelKey(type: string): string | null {
  return LABELLED_STEP_TYPES.includes(type)
    ? `workflow.marketplace.stepTypes.${type.replaceAll('.', '_')}`
    : null;
}
