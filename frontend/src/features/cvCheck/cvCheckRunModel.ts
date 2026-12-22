import type { RunResponse, RunStepResponse } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import type { PipelineStep } from '../workflow/Pipeline';

export type CvStageId = 'readPdf' | 'checkAts' | 'scoreCv' | 'findJobs';

export type CvStageStatus = 'pending' | 'running' | 'completed' | 'failed';

export interface CvStageTiming {
  readonly status: CvStageStatus;
  readonly startedAt?: string;
  readonly completedAt?: string;
}

export interface CvRunTimeline {
  readonly runStatus: 'idle' | 'running' | 'completed' | 'failed';
  readonly stages: Readonly<Record<CvStageId, CvStageTiming>>;
}

export const CV_STAGE_ORDER: readonly CvStageId[] = [
  'readPdf',
  'checkAts',
  'scoreCv',
  'findJobs',
];

const STAGE_GLYPH_TYPE: Readonly<Record<CvStageId, string>> = {
  readPdf: 'generate_script',
  checkAts: 'probe',
  scoreCv: 'evaluate_cv',
  findJobs: 'recommend_jobs',
};

export function createIdleTimeline(): CvRunTimeline {
  return {
    runStatus: 'idle',
    stages: {
      readPdf: { status: 'pending' },
      checkAts: { status: 'pending' },
      scoreCv: { status: 'pending' },
      findJobs: { status: 'pending' },
    },
  };
}

export function startTimeline(nowIso: string = new Date().toISOString()): CvRunTimeline {
  return {
    runStatus: 'running',
    stages: {
      readPdf: { status: 'running', startedAt: nowIso },
      checkAts: { status: 'pending' },
      scoreCv: { status: 'pending' },
      findJobs: { status: 'pending' },
    },
  };
}

export function advanceTimeline(
  prev: CvRunTimeline,
  activeStage: CvStageId,
  nowIso: string = new Date().toISOString(),
): CvRunTimeline {
  if (prev.runStatus !== 'running') return prev;
  const targetIdx = CV_STAGE_ORDER.indexOf(activeStage);
  const nextStages = { ...prev.stages };

  CV_STAGE_ORDER.forEach((id, idx) => {
    const current = prev.stages[id];
    if (idx < targetIdx) {
      nextStages[id] = {
        status: 'completed',
        startedAt: current.startedAt ?? nowIso,
        completedAt: current.completedAt ?? nowIso,
      };
    } else if (idx === targetIdx) {
      nextStages[id] = {
        status: 'running',
        startedAt: current.startedAt ?? nowIso,
      };
    }
  });

  return { runStatus: 'running', stages: nextStages };
}

export function completeTimeline(
  prev: CvRunTimeline,
  nowIso: string = new Date().toISOString(),
): CvRunTimeline {
  const nextStages = { ...prev.stages };
  for (const id of CV_STAGE_ORDER) {
    const current = prev.stages[id];
    nextStages[id] = {
      status: 'completed',
      startedAt: current.startedAt ?? nowIso,
      completedAt: current.completedAt ?? nowIso,
    };
  }
  return { runStatus: 'completed', stages: nextStages };
}

export function failTimeline(
  prev: CvRunTimeline,
  failedStage: CvStageId,
  nowIso: string = new Date().toISOString(),
): CvRunTimeline {
  const failedIdx = CV_STAGE_ORDER.indexOf(failedStage);
  const nextStages = { ...prev.stages };

  CV_STAGE_ORDER.forEach((id, idx) => {
    const current = prev.stages[id];
    if (idx < failedIdx) {
      nextStages[id] = {
        status: 'completed',
        startedAt: current.startedAt ?? nowIso,
        completedAt: current.completedAt ?? nowIso,
      };
    } else if (idx === failedIdx) {
      nextStages[id] = {
        status: 'failed',
        startedAt: current.startedAt ?? nowIso,
        completedAt: nowIso,
      };
    }
  });

  return { runStatus: 'failed', stages: nextStages };
}

export function buildCvCheckRun(
  timeline: CvRunTimeline,
  inputName: string,
  hasJd: boolean,
  t: TFunction,
): { run: RunResponse; steps: PipelineStep[]; activeStepId: CvStageId } {
  const labels: Record<CvStageId, string> = {
    readPdf: t('cvCheck.progress.readPdf', 'Đọc file PDF'),
    checkAts: t('cvCheck.progress.checkAts', 'Kiểm tra bố cục & ATS'),
    scoreCv: hasJd
      ? t('cvCheck.progress.scoreCvJd', 'Đánh giá CV & JD')
      : t('cvCheck.progress.scoreCv', 'Đánh giá & Chấm điểm'),
    findJobs: t('cvCheck.progress.findJobs', 'Tìm việc phù hợp'),
  };

  const runSteps: RunStepResponse[] = CV_STAGE_ORDER.map((id, idx) => {
    const timing = timeline.stages[id];
    return {
      id,
      stepOrder: idx + 1,
      type: STAGE_GLYPH_TYPE[id],
      mode: idx === 0 ? 'remote' : 'inline',
      status: timing.status,
      attempt: 1,
      deliveryCount: 0,
      outputs: [],
      children: [],
      editable: false,
      editableFields: [],
      editRevision: 0,
      ...(timing.startedAt ? { startedAt: timing.startedAt, pickedUpAt: timing.startedAt } : {}),
      ...(timing.completedAt ? { finishedAt: timing.completedAt } : {}),
    };
  });

  const steps: PipelineStep[] = CV_STAGE_ORDER.map((id, idx) => ({
    id,
    name: labels[id],
    order: idx + 1,
    run: runSteps[idx]!,
  }));

  const runningId = CV_STAGE_ORDER.find((id) => timeline.stages[id].status === 'running');
  const failedId = CV_STAGE_ORDER.find((id) => timeline.stages[id].status === 'failed');
  const activeStepId: CvStageId = runningId ?? failedId ?? 'scoreCv';

  const run: RunResponse = {
    id: 'cv-check-live-run',
    status: timeline.runStatus === 'idle' ? 'pending' : timeline.runStatus,
    input: inputName,
    steps: runSteps,
    insightPending: false,
  };

  return { run, steps, activeStepId };
}
