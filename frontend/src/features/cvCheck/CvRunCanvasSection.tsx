import { CaretDown, CaretUp } from '@phosphor-icons/react';
import type { TFunction } from 'i18next';
import { useEffect, useState } from 'react';
import { Pipeline } from '../workflow/Pipeline';
import { RunCanvas, useRunCanvasWide } from '../workflow/RunCanvas';
import {
  buildCvCheckRun,
  type CvRunTimeline,
  type CvStageId,
} from './cvCheckRunModel';

interface CvRunCanvasSectionProps {
  readonly timeline: CvRunTimeline;
  readonly inputName: string;
  readonly hasJd: boolean;
  readonly onSelectStage: (stageId: CvStageId) => void;
  readonly t: TFunction;
}

export function CvRunCanvasSection({
  timeline,
  inputName,
  hasJd,
  onSelectStage,
  t,
}: Readonly<CvRunCanvasSectionProps>) {
  const wide = useRunCanvasWide();
  const [selectedId, setSelectedId] = useState<string | undefined>(undefined);
  const [collapsed, setCollapsed] = useState(false);

  const isRunning = timeline.runStatus === 'running';
  useEffect(() => {
    if (isRunning) {
      setCollapsed(false);
    }
  }, [isRunning]);

  if (timeline.runStatus === 'idle') {
    return null;
  }

  const { run, steps, activeStepId } = buildCvCheckRun(timeline, inputName, hasJd, t);
  const effectiveSelected = isRunning ? activeStepId : (selectedId ?? activeStepId);

  const handleSelect = (id: string) => {
    setSelectedId(id);
    if (id === 'readPdf' || id === 'checkAts' || id === 'scoreCv' || id === 'findJobs') {
      onSelectStage(id);
    }
  };

  return (
    <section
      className="cv-check-run-canvas"
      aria-label={t('cvCheck.progress.canvasRegion', 'Tiến trình phân tích CV')}
    >
      <div className="cv-check-run-canvas__head">
        <span className="cv-check-run-canvas__title">
          {t('cvCheck.progress.canvasTitle', 'Tiến trình thực thi')}
        </span>
        {!isRunning && (
          <button
            type="button"
            className="cv-check-tool-btn"
            aria-expanded={!collapsed}
            onClick={() => setCollapsed((prev) => !prev)}
          >
            {collapsed ? (
              <>
                <CaretDown size={14} aria-hidden="true" />
                {t('cvCheck.progress.expandCanvas', 'Mở rộng đồ thị')}
              </>
            ) : (
              <>
                <CaretUp size={14} aria-hidden="true" />
                {t('cvCheck.progress.collapseCanvas', 'Thu gọn')}
              </>
            )}
          </button>
        )}
      </div>

      {!collapsed && (
        <div className="cv-check-run-canvas__body">
          {wide ? (
            <RunCanvas
              run={run}
              steps={steps}
              selectedId={effectiveSelected}
              onSelect={handleSelect}
              inputSelectable={false}
            />
          ) : (
            <Pipeline
              steps={steps}
              runStatus={run.status}
              selectedId={effectiveSelected}
              onSelect={handleSelect}
            />
          )}
        </div>
      )}
    </section>
  );
}
