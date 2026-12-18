import type { TFunction } from 'i18next';
import {
  advanceTimeline,
  buildCvCheckRun,
  completeTimeline,
  createIdleTimeline,
  failTimeline,
  startTimeline,
} from './cvCheckRunModel';

const identityT = ((_key: string, fallback?: string) => fallback ?? _key) as TFunction;

describe('cvCheckRunModel', () => {
  it('progresses stages with real timestamps and builds a RunResponse for RunCanvas', () => {
    const t0 = '2026-12-17T07:00:00.000Z';
    const t1 = '2026-12-17T07:00:01.000Z';
    const t2 = '2026-12-17T07:00:03.000Z';
    const t3 = '2026-12-17T07:00:06.000Z';

    let timeline = startTimeline(t0);
    timeline = advanceTimeline(timeline, 'checkAts', t1);
    timeline = advanceTimeline(timeline, 'scoreCv', t2);

    const running = buildCvCheckRun(timeline, 'resume.pdf', true, identityT);
    expect(running.run.status).toBe('running');
    expect(running.run.input).toBe('resume.pdf');
    expect(running.activeStepId).toBe('scoreCv');
    expect(running.steps[2]?.name).toBe('Đánh giá CV & JD');
    expect(running.run.steps?.map((s) => s.status)).toEqual([
      'completed',
      'completed',
      'running',
      'pending',
    ]);
    expect(running.run.steps?.[0]?.finishedAt).toBe(t1);
    expect(running.run.steps?.[2]?.pickedUpAt).toBe(t2);

    const done = buildCvCheckRun(completeTimeline(timeline, t3), 'resume.pdf', false, identityT);
    expect(done.run.status).toBe('completed');
    expect(done.steps[2]?.name).toBe('Đánh giá & Chấm điểm');
    expect(done.run.steps?.map((s) => s.status)).toEqual([
      'completed',
      'completed',
      'completed',
      'completed',
    ]);
  });

  it('marks the failing stage as failed while preserving prior completed stages', () => {
    const t0 = '2026-12-17T07:00:00.000Z';
    const t1 = '2026-12-17T07:00:02.000Z';
    const failed = failTimeline(advanceTimeline(startTimeline(t0), 'scoreCv', t0), 'scoreCv', t1);
    const built = buildCvCheckRun(failed, 'cv.pdf', false, identityT);

    expect(built.run.status).toBe('failed');
    expect(built.activeStepId).toBe('scoreCv');
    expect(built.run.steps?.map((s) => s.status)).toEqual([
      'completed',
      'completed',
      'failed',
      'pending',
    ]);
  });

  it('creates an idle timeline with all stages pending', () => {
    const idle = createIdleTimeline();
    expect(idle.runStatus).toBe('idle');
    expect(Object.values(idle.stages).every((s) => s.status === 'pending')).toBe(true);
  });
});
