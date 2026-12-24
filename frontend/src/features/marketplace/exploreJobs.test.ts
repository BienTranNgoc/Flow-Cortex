import { isJobChosen, jobFilters } from './exploreJobs';
import { MAX_STEP_TYPES } from './exploreSearchParams';

describe('jobFilters', () => {
  it('lists the jobs published workflows do, with only the types they use', () => {
    expect(jobFilters(['tts', 'probe', 'render_video', 'llm.text', 'translate'])).toEqual([
      { job: 'video', types: ['render_video'] },
      { job: 'audio', types: ['tts'] },
      { job: 'text', types: ['llm.text'] },
    ]);
    expect(jobFilters(['probe', 'echo'])).toEqual([]);
  });

  it('never sends more types than the catalogue route accepts', () => {
    const video = ['generate_video', 'render_video', 'compose_sales_dub', 'concat_video'];
    const more = ['caption_burn', 'reframe', 'derive', 'flip', 'still', 'clean_overlay'];
    const [job] = jobFilters([...video, ...more]);
    expect(job?.types).toHaveLength(10);
    expect(job?.types.length).toBeLessThanOrEqual(MAX_STEP_TYPES);
  });
});

describe('isJobChosen', () => {
  it('is true for the types of the job, also when an older link names one', () => {
    expect(isJobChosen('audio', ['tts', 'transcribe'])).toBe(true);
    expect(isJobChosen('audio', ['tts'])).toBe(true);
    expect(isJobChosen('audio', ['tts', 'render_video'])).toBe(false);
    expect(isJobChosen('audio', [])).toBe(false);
  });
});
