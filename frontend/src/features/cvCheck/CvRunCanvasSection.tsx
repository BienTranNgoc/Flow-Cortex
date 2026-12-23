import {
  CaretDown,
  CaretUp,
  Check,
  CheckCircle,
  Clock,
  Copy,
  Eye,
  FileText,
  Sparkle,
  Warning,
} from '@phosphor-icons/react';
import type { TFunction } from 'i18next';
import { useEffect, useState } from 'react';
import { Pipeline } from '../workflow/Pipeline';
import { RunCanvas, useRunCanvasWide } from '../workflow/RunCanvas';
import { formatFileSize } from './cvCheckFormat';
import {
  buildCvCheckRun,
  CV_STAGE_ORDER,
  type CvRunTimeline,
  type CvStageId,
} from './cvCheckRunModel';
import type { CvCheckReport, JobRecommendationsResponse } from './cvCheckTypes';

interface CvRunCanvasSectionProps {
  readonly timeline: CvRunTimeline;
  readonly inputName: string;
  readonly inputSize?: number | undefined;
  readonly hasJd: boolean;
  readonly elapsedSec?: number | undefined;
  readonly startedAtMs?: number | undefined;
  readonly report?: CvCheckReport | null | undefined;
  readonly jobRecs?: JobRecommendationsResponse | null | undefined;
  readonly onSelectStage: (stageId: CvStageId) => void;
  readonly t: TFunction;
}

function formatStartStamp(startedAtMs: number | undefined): string {
  if (!startedAtMs) return '';
  const d = new Date(startedAtMs);
  const hh = String(d.getHours()).padStart(2, '0');
  const mm = String(d.getMinutes()).padStart(2, '0');
  const dd = String(d.getDate()).padStart(2, '0');
  const mo = String(d.getMonth() + 1).padStart(2, '0');
  const yyyy = d.getFullYear();
  return `${hh}:${mm} • ${dd}/${mo}/${yyyy}`;
}

function liveCaption(activeId: CvStageId | undefined, timeline: CvRunTimeline, t: TFunction): string {
  if (timeline.runStatus === 'completed') {
    return t(
      'cvCheck.progress.live.completed',
      'Hoàn tất phân tích — Bấm vào từng bước để xem chi tiết kết quả xử lý',
    );
  }
  if (timeline.runStatus === 'failed') {
    return t('cvCheck.progress.live.failed', 'Quá trình phân tích bị gián đoạn');
  }
  switch (activeId) {
    case 'readPdf':
      return t('cvCheck.progress.live.readPdf', 'Nodi đang đọc và bóc tách nội dung từ file PDF...');
    case 'checkAts':
      return t('cvCheck.progress.live.checkAts', 'Nodi đang kiểm tra bố cục và mức độ thân thiện ATS...');
    case 'scoreCv':
      return t('cvCheck.progress.live.scoreCv', 'Nodi đang đánh giá năng lực, thành tích STAR và chấm điểm...');
    case 'findJobs':
      return t('cvCheck.progress.live.findJobs', 'Nodi đang tìm cơ hội việc làm & bộ câu hỏi phỏng vấn...');
    default:
      return t('cvCheck.progress.live.preparing', 'Đang chuẩn bị phân tích hồ sơ...');
  }
}

function stepSummaryFor(
  id: CvStageId,
  status: string,
  hasJd: boolean,
  inputSize: number | undefined,
  report: CvCheckReport | null | undefined,
  jobRecs: JobRecommendationsResponse | null | undefined,
  t: TFunction,
): string {
  if (status !== 'completed') {
    switch (id) {
      case 'readPdf':
        return t('cvCheck.progress.hints.readPdf', 'Trích xuất & phân tích văn bản');
      case 'checkAts':
        return t('cvCheck.progress.hints.checkAts', 'Phân tích cấu trúc CV');
      case 'scoreCv':
        return hasJd
          ? t('cvCheck.progress.hints.scoreCvJd', 'Đánh giá năng lực & đối chiếu JD')
          : t('cvCheck.progress.hints.scoreCv', 'Đánh giá năng lực & Điểm số');
      case 'findJobs':
        return t('cvCheck.progress.hints.findJobs', 'Matching việc làm & Đề xuất');
    }
  }
  switch (id) {
    case 'readPdf':
      return inputSize !== undefined
        ? t('cvCheck.progress.done.readPdfSize', 'Hoàn tất · {{size}}', {
            size: formatFileSize(inputSize),
          })
        : t('cvCheck.progress.done.readPdf', 'Hoàn tất · Đã đọc nội dung');
    case 'checkAts': {
      const checks = report?.atsChecks ?? [];
      if (checks.length > 0) {
        const passed = checks.filter((c) => c.status === 'PASS').length;
        return t('cvCheck.progress.done.checkAtsCount', 'Hoàn tất · {{passed}}/{{total}} đạt', {
          passed,
          total: checks.length,
        });
      }
      return t('cvCheck.progress.done.checkAts', 'Hoàn tất · Hợp lệ');
    }
    case 'scoreCv':
      return report
        ? t('cvCheck.progress.done.scoreCv', 'Hoàn tất · {{score}}/100', {
            score: report.overallScore,
          })
        : t('cvCheck.progress.done.generic', 'Hoàn tất');
    case 'findJobs':
      return jobRecs
        ? t('cvCheck.progress.done.findJobsCount', 'Hoàn tất · {{count}} việc', {
            count: jobRecs.jobs.length,
          })
        : t('cvCheck.progress.done.generic', 'Hoàn tất');
  }
}

function stageTitle(id: CvStageId, t: TFunction): string {
  switch (id) {
    case 'readPdf':
      return t('cvCheck.progress.readPdf', 'Đọc file PDF');
    case 'checkAts':
      return t('cvCheck.progress.checkAts', 'Kiểm tra bố cục & ATS');
    case 'scoreCv':
      return t('cvCheck.progress.scoreCv', 'Đánh giá & Chấm điểm');
    case 'findJobs':
      return t('cvCheck.progress.findJobs', 'Tìm việc phù hợp');
  }
}

function scoreVerdict(score: number, t: TFunction): string {
  if (score >= 80) return t('cvCheck.progress.verdict.good', 'Khá tốt');
  if (score >= 60) return t('cvCheck.progress.verdict.fair', 'Trung bình khá');
  return t('cvCheck.progress.verdict.improve', 'Cần cải thiện');
}

export function CvRunCanvasSection({
  timeline,
  inputName,
  inputSize,
  hasJd,
  elapsedSec,
  startedAtMs,
  report,
  jobRecs,
  onSelectStage,
  t,
}: Readonly<CvRunCanvasSectionProps>) {
  const wide = useRunCanvasWide();
  const [selectedId, setSelectedId] = useState<CvStageId | undefined>(undefined);
  const [collapsed, setCollapsed] = useState(false);
  const [copied, setCopied] = useState(false);

  const isRunning = timeline.runStatus === 'running';
  useEffect(() => {
    if (isRunning) {
      setCollapsed(false);
    }
  }, [isRunning]);

  if (timeline.runStatus === 'idle') {
    return null;
  }

  const { run, steps: rawSteps, activeStepId } = buildCvCheckRun(timeline, inputName, hasJd, t);
  const steps = rawSteps.map((step) => {
    const id = step.id as CvStageId;
    return {
      ...step,
      summary: stepSummaryFor(
        id,
        timeline.stages[id].status,
        hasJd,
        inputSize,
        report,
        jobRecs,
        t,
      ),
    };
  });

  const activeStageId =
    CV_STAGE_ORDER.find((id) => timeline.stages[id].status === 'running') ??
    CV_STAGE_ORDER.find((id) => timeline.stages[id].status === 'failed') ??
    (timeline.runStatus === 'completed' ? 'scoreCv' : 'readPdf');

  const effectiveSelected: CvStageId = isRunning
    ? activeStageId
    : (selectedId ?? activeStepId);

  const completedCount = CV_STAGE_ORDER.filter(
    (id) => timeline.stages[id].status === 'completed',
  ).length;
  const activeStepNumber = Math.min(
    CV_STAGE_ORDER.length,
    isRunning ? CV_STAGE_ORDER.indexOf(activeStageId) + 1 : completedCount,
  );
  const selectedStepIndex = CV_STAGE_ORDER.indexOf(effectiveSelected) + 1;
  const canInspect = selectedId !== undefined;

  const handleSelect = (id: string) => {
    if (id === 'readPdf' || id === 'checkAts' || id === 'scoreCv' || id === 'findJobs') {
      setSelectedId(id);
      onSelectStage(id);
    }
  };

  const handleCopyJson = () => {
    const payload =
      effectiveSelected === 'readPdf'
        ? { file: inputName, sizeBytes: inputSize ?? null, mode: hasJd ? 'jd' : 'standalone' }
        : effectiveSelected === 'checkAts'
          ? { atsCompliance: report?.dimensions.atsCompliance ?? null, checks: report?.atsChecks ?? [] }
          : effectiveSelected === 'scoreCv'
            ? report
            : jobRecs ?? report?.jobProfile ?? null;
    void navigator.clipboard?.writeText(JSON.stringify(payload, null, 2));
    setCopied(true);
    window.setTimeout(() => setCopied(false), 1800);
  };

  const startStamp = formatStartStamp(startedAtMs);

  return (
    <section
      className="cv-check-run-canvas"
      aria-label={t('cvCheck.progress.canvasRegion', 'Tiến trình phân tích CV')}
    >
      <div className="cv-check-run-canvas__head">
        <div className="cv-check-stepper-head">
          <span className="cv-check-run-canvas__title">
            {t('cvCheck.progress.canvasTitle', 'Tiến trình thực thi')}
          </span>
          <span
            className={`cv-check-stepper-pill cv-check-stepper-pill--${timeline.runStatus}`}
          >
            {isRunning ? (
              <span className="cv-check-stepper-dot" aria-hidden="true" />
            ) : timeline.runStatus === 'completed' ? (
              <CheckCircle size={13} weight="fill" aria-hidden="true" />
            ) : null}
            {isRunning
              ? t('cvCheck.progress.badge.running', 'Đang chạy · Bước {{n}}/4', {
                  n: activeStepNumber,
                })
              : timeline.runStatus === 'completed'
                ? t('cvCheck.progress.badge.completed', 'Hoàn tất 4/4 bước')
                : t('cvCheck.progress.badge.failed', 'Gặp sự cố')}
          </span>
          {elapsedSec !== undefined && (
            <span className="cv-check-stepper-meta-pill">
              <Clock size={13} aria-hidden="true" />
              {t('cvCheck.progress.totalTime', 'Tổng thời gian: {{s}} giây', { s: elapsedSec })}
            </span>
          )}
          {startStamp && (
            <span className="cv-check-stepper-meta-pill">
              {t('cvCheck.progress.startedAt', 'Chạy lúc {{time}}', { time: startStamp })}
            </span>
          )}
        </div>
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
          <div
            className={`cv-check-stepper-banner cv-check-stepper-banner--${timeline.runStatus}`}
            role="status"
            aria-live="polite"
          >
            <Sparkle
              size={18}
              weight="fill"
              className={`cv-check-stepper-banner__icon ${isRunning ? 'is-active' : ''}`}
              aria-hidden="true"
            />
            <span>{liveCaption(activeStageId, timeline, t)}</span>
          </div>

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

          {canInspect && (
            <div className="cv-check-stage-inspector">
              <div className="cv-check-stage-inspector__head">
                <div className="cv-check-stage-inspector__title">
                  <FileText size={16} aria-hidden="true" />
                  <span>
                    {t('cvCheck.progress.inspectorTitle', 'Kết quả: Bước {{n}} — {{label}}', {
                      n: selectedStepIndex,
                      label: stageTitle(effectiveSelected, t),
                    })}
                  </span>
                  <span className="cv-check-stage-inspector__file">({inputName})</span>
                </div>
                {report && (
                  <div className="cv-check-stage-inspector__actions">
                    <button
                      type="button"
                      className="cv-check-tool-btn"
                      onClick={handleCopyJson}
                    >
                      {copied ? <Check size={14} aria-hidden="true" /> : <Copy size={14} aria-hidden="true" />}
                      {copied
                        ? t('cvCheck.progress.copiedJson', 'Đã sao chép')
                        : t('cvCheck.progress.copyJson', 'Copy kết quả JSON')}
                    </button>
                    <button
                      type="button"
                      className="cv-check-tool-btn"
                      onClick={() => onSelectStage(effectiveSelected)}
                    >
                      <Eye size={14} aria-hidden="true" />
                      {t('cvCheck.progress.viewDetail', 'Xem chi tiết')}
                    </button>
                  </div>
                )}
              </div>

              <div className="cv-check-stage-inspector__body">
                {!report ? (
                  <div className="cv-check-inspector-metrics">
                    <div className="cv-check-inspector-metric">
                      <span>{t('cvCheck.progress.stageStateLabel', 'Trạng thái bước')}</span>
                      <strong className="is-primary">
                        {timeline.stages[effectiveSelected].status === 'completed'
                          ? t('cvCheck.progress.status.completed', 'Đã xong')
                          : timeline.stages[effectiveSelected].status === 'running'
                            ? t('cvCheck.progress.status.running', 'Đang chạy')
                            : t('cvCheck.progress.status.pending', 'Chờ xử lý')}
                      </strong>
                    </div>
                    <div className="cv-check-inspector-metric">
                      <span>{t('cvCheck.progress.stageTaskLabel', 'Nội dung xử lý')}</span>
                      <strong>
                        {stepSummaryFor(
                          effectiveSelected,
                          timeline.stages[effectiveSelected].status,
                          hasJd,
                          inputSize,
                          report,
                          jobRecs,
                          t,
                        )}
                      </strong>
                    </div>
                  </div>
                ) : (
                  <>
                {effectiveSelected === 'readPdf' && (
                  <div className="cv-check-inspector-metrics">
                    <div className="cv-check-inspector-metric">
                      <span>{t('cvCheck.progress.readPdfFile', 'Tệp hồ sơ')}</span>
                      <strong>{inputName}</strong>
                    </div>
                    {inputSize !== undefined && (
                      <div className="cv-check-inspector-metric">
                        <span>{t('cvCheck.progress.readPdfSize', 'Dung lượng')}</span>
                        <strong>{formatFileSize(inputSize)}</strong>
                      </div>
                    )}
                    <div className="cv-check-inspector-metric">
                      <span>{t('cvCheck.progress.readPdfMode', 'Chế độ')}</span>
                      <strong>
                        {hasJd
                          ? t('cvCheck.jdFit.modeBadge', 'Đối chiếu theo JD mục tiêu')
                          : t('cvCheck.run.standaloneBadge', 'Đánh giá CV độc lập')}
                      </strong>
                    </div>
                  </div>
                )}

                {effectiveSelected === 'checkAts' && (
                  <div className="cv-check-inspector-split">
                    <div className="cv-check-inspector-metrics">
                      <div className="cv-check-inspector-metric">
                        <span>{t('cvCheck.progress.atsScore', 'Chuẩn ATS')}</span>
                        <strong className="is-primary">{report.dimensions.atsCompliance}/100</strong>
                      </div>
                      <div className="cv-check-inspector-metric">
                        <span>{t('cvCheck.progress.atsChecksCount', 'Tiêu chí kiểm tra')}</span>
                        <strong>{report.atsChecks?.length ?? 0}</strong>
                      </div>
                    </div>
                    <div className="cv-check-inspector-pills">
                      {(report.atsChecks ?? []).slice(0, 4).map((check) => (
                        <span
                          key={check.id}
                          className={`cv-check-inspector-pill ${
                            check.status === 'PASS' ? 'is-pass' : 'is-warn'
                          }`}
                        >
                          {check.status === 'PASS' ? (
                            <CheckCircle size={13} weight="fill" aria-hidden="true" />
                          ) : (
                            <Warning size={13} weight="fill" aria-hidden="true" />
                          )}
                          {check.detail}
                        </span>
                      ))}
                    </div>
                  </div>
                )}

                {effectiveSelected === 'scoreCv' && (
                  <div className="cv-check-inspector-split">
                    <div className="cv-check-inspector-metrics">
                      <div className="cv-check-inspector-metric">
                        <span>{t('cvCheck.progress.overallScore', 'Điểm tổng thể')}</span>
                        <strong className="is-primary">
                          {t('cvCheck.progress.scoreWithVerdict', '{{score}}/100 ({{verdict}})', {
                            score: report.overallScore,
                            verdict: scoreVerdict(report.overallScore, t),
                          })}
                        </strong>
                      </div>
                      <div className="cv-check-inspector-metric">
                        <span>{t('cvCheck.progress.expScore', 'Kinh nghiệm')}</span>
                        <strong>{report.dimensions.experienceImpact}/100</strong>
                      </div>
                      <div className="cv-check-inspector-metric">
                        <span>{t('cvCheck.progress.skillsScore', 'Kỹ năng')}</span>
                        <strong>{report.dimensions.hardSkills}/100</strong>
                      </div>
                      <div className="cv-check-inspector-metric">
                        <span>{t('cvCheck.progress.atsScore', 'Chuẩn ATS')}</span>
                        <strong>{report.dimensions.atsCompliance}/100</strong>
                      </div>
                    </div>
                    <div className="cv-check-inspector-pills">
                      {report.strengths.slice(0, 2).map((item) => (
                        <span key={item} className="cv-check-inspector-pill is-pass">
                          <CheckCircle size={13} weight="fill" aria-hidden="true" />
                          {item}
                        </span>
                      ))}
                      {report.weaknesses.slice(0, 1).map((item) => (
                        <span key={item} className="cv-check-inspector-pill is-warn">
                          <Warning size={13} weight="fill" aria-hidden="true" />
                          {item}
                        </span>
                      ))}
                    </div>
                  </div>
                )}

                {effectiveSelected === 'findJobs' && (
                  <div className="cv-check-inspector-split">
                    <div className="cv-check-inspector-metrics">
                      <div className="cv-check-inspector-metric">
                        <span>{t('cvCheck.progress.targetRole', 'Vị trí phù hợp')}</span>
                        <strong>{report.jobProfile?.primaryRole ?? '—'}</strong>
                      </div>
                      <div className="cv-check-inspector-metric">
                        <span>{t('cvCheck.progress.jobsCount', 'Việc làm gợi ý')}</span>
                        <strong className="is-primary">{jobRecs?.jobs.length ?? 0}</strong>
                      </div>
                    </div>
                    <div className="cv-check-inspector-pills">
                      {(jobRecs?.jobs ?? []).slice(0, 3).map((job) => (
                        <span key={`${job.title}-${job.company}`} className="cv-check-inspector-pill is-pass">
                          {job.title} · {job.company}
                        </span>
                      ))}
                    </div>
                  </div>
                )}
                  </>
                )}
              </div>
            </div>
          )}
        </div>
      )}
    </section>
  );
}
