export type ExploreJob = 'video' | 'audio' | 'documents' | 'text';

/**
 * What a member comes to Explore for, told by the step types that do that work. At most ten types a
 * job: the catalogue route refuses more. A step many jobs share (upload, translate, a script for a video) names none.
 */
const JOB_TYPES: Readonly<Record<ExploreJob, readonly string[]>> = {
  video: [
    'generate_video',
    'render_video',
    'compose_sales_dub',
    'concat_video',
    'caption_burn',
    'reframe',
    'derive',
    'flip',
    'still',
    'clean_overlay',
  ],
  audio: ['tts', 'generate_speech', 'transcribe', 'separate_audio', 'align_audio'],
  documents: [
    'evaluate_cv',
    'recommend_jobs',
    'document.read',
    'docx.export',
    'pdf.export',
    'xlsx.export',
    'csv.export',
    'table.compute',
    'table.chart',
  ],
  text: ['llm.text', 'fixed.text', 'text.validate'],
};

const JOBS = Object.keys(JOB_TYPES) as ExploreJob[];

export interface JobFilter {
  readonly job: ExploreJob;
  /** The step types of the job that published workflows use; the route refuses a type it does not know. */
  readonly types: readonly string[];
}

/** The jobs some published workflow does, in menu order. */
export function jobFilters(published: readonly string[]): readonly JobFilter[] {
  return JOBS.map((job) => ({
    job,
    types: JOB_TYPES[job].filter((type) => published.includes(type)),
  })).filter(({ types }) => types.length > 0);
}

/** Whether the chosen step types are all of this job, so an older link to one type still lights it. */
export function isJobChosen(job: ExploreJob, chosen: readonly string[]): boolean {
  return chosen.length > 0 && chosen.every((type) => JOB_TYPES[job].includes(type));
}
