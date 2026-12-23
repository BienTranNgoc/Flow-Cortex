import {
  ArrowLeft,
  ArrowSquareOut,
  Clock,
  Eye,
  EyeSlash,
  FilePdf,
  Plus,
} from '@phosphor-icons/react';
import { useQueryClient } from '@tanstack/react-query';
import type { TFunction } from 'i18next';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Navigate, useNavigate } from 'react-router-dom';
import { formatElapsedClock } from '../workflow/stepDisplay';
import {
  type ActiveTab,
  formatFileSize,
  specificErrorMessage,
} from './cvCheckFormat';
import {
  CvDetailedTabs,
  CvErrorBanner,
  CvJdFitCard,
  CvOverviewCard,
} from './CvCheckResults';
import {
  advanceTimeline,
  completeTimeline,
  CV_STAGE_ORDER,
  failTimeline,
  startTimeline,
  type CvRunTimeline,
  type CvStageId,
} from './cvCheckRunModel';
import {
  clearCvCheckSession,
  getCvCheckSession,
  type CvCheckSession,
} from './cvCheckSession';
import type { CvCheckReport, JobRecommendationsResponse } from './cvCheckTypes';
import { CvRunCanvasSection } from './CvRunCanvasSection';
import {
  useCvCheckMutation,
  useRecommendJobsMutation,
  useTranslateCvReportMutation,
} from './useCvCheck';
import './CvCheckPage.css';

function computeStepProgress(timeline: CvRunTimeline): { current: number; pct: number } {
  const total = CV_STAGE_ORDER.length;
  const completed = CV_STAGE_ORDER.filter(
    (id) => timeline.stages[id].status === 'completed',
  ).length;
  if (timeline.runStatus === 'completed') {
    return { current: total, pct: 100 };
  }
  const runningIdx = CV_STAGE_ORDER.findIndex(
    (id) => timeline.stages[id].status === 'running',
  );
  const current = runningIdx >= 0 ? runningIdx + 1 : Math.max(1, completed);
  const pct = Math.round((completed / total) * 100);
  return { current, pct };
}

function runHeaderMeta(status: CvRunTimeline['runStatus'], t: TFunction) {
  if (status === 'completed') {
    return {
      title: t('cvCheck.run.completedTitle', 'Hoàn tất phân tích CV'),
      badge: t('cvCheck.run.completedBadge', 'Hoàn tất'),
      cls: 'is-completed',
    };
  }
  if (status === 'failed') {
    return {
      title: t('cvCheck.run.failedTitle', 'Phân tích chưa hoàn tất'),
      badge: t('cvCheck.run.failedBadge', 'Cần kiểm tra lại'),
      cls: 'is-failed',
    };
  }
  return {
    title: t('cvCheck.run.runningTitle', 'Đang phân tích CV...'),
    badge: t('cvCheck.run.runningBadge', 'Đang chạy'),
    cls: 'is-running',
  };
}

function CvRunPageContent({ session }: Readonly<{ session: CvCheckSession }>) {
  const { t, i18n } = useTranslation();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const activeLang: 'en' | 'vi' = (i18n.resolvedLanguage ?? i18n.language)
    ?.toLowerCase()
    .startsWith('en')
    ? 'en'
    : 'vi';

  const [report, setReport] = useState<CvCheckReport | null>(null);
  const [reportLang, setReportLang] = useState<'en' | 'vi' | null>(null);
  const [jobRecs, setJobRecs] = useState<JobRecommendationsResponse | null>(null);
  const [activeTab, setActiveTab] = useState<ActiveTab>('evaluation');
  const [runTimeline, setRunTimeline] = useState<CvRunTimeline>(() => startTimeline());
  const [elapsedSec, setElapsedSec] = useState(0);
  const [showPdfPreview, setShowPdfPreview] = useState(true);
  const [pdfUrl, setPdfUrl] = useState<string | null>(null);
  const [translateError, setTranslateError] = useState<string | null>(null);

  useEffect(() => {
    if (!session.cvFile) {
      setPdfUrl(null);
      return;
    }
    const url =
      typeof URL.createObjectURL === 'function'
        ? URL.createObjectURL(session.cvFile)
        : 'blob:preview-cv';
    setPdfUrl(url);
    return () => {
      if (typeof URL.revokeObjectURL === 'function') {
        URL.revokeObjectURL(url);
      }
    };
  }, [session.cvFile]);

  const timersRef = useRef<number[]>([]);
  const startedRunIdRef = useRef<number | null>(null);
  const startedAtMsRef = useRef<number>(Date.now());
  const activeLangRef = useRef<'en' | 'vi'>(activeLang);
  activeLangRef.current = activeLang;
  const latestTranslateLangRef = useRef<'en' | 'vi' | null>(null);
  const reportsByLangRef = useRef<Partial<Record<'en' | 'vi', CvCheckReport>>>({});

  const checkMutation = useCvCheckMutation();
  const jobsMutation = useRecommendJobsMutation();
  const translateMutation = useTranslateCvReportMutation();

  const pendingResolversRef = useRef<Array<() => void>>([]);

  const clearProgressTimers = () => {
    for (const id of timersRef.current) {
      window.clearTimeout(id);
    }
    timersRef.current = [];
    for (const resolve of pendingResolversRef.current.splice(0)) {
      resolve();
    }
  };

  useEffect(
    () => () => {
      runTokenRef.current += 1;
      startedRunIdRef.current = null;
      clearProgressTimers();
    },
    [],
  );

  useEffect(() => {
    if (runTimeline.runStatus !== 'running') return;
    const interval = window.setInterval(() => {
      setElapsedSec(Math.max(0, Math.floor((Date.now() - startedAtMsRef.current) / 1000)));
    }, 1000);
    return () => window.clearInterval(interval);
  }, [runTimeline.runStatus]);

  const finishProgress = () => {
    clearProgressTimers();
    setElapsedSec(Math.max(0, Math.floor((Date.now() - startedAtMsRef.current) / 1000)));
    setRunTimeline((prev) => completeTimeline(prev));
  };

  const STAGE_DWELL_MS = import.meta.env.MODE === 'test' ? 0 : 1600;
  const runTokenRef = useRef(0);

  const waitStep = (ms: number, token: number) =>
    ms <= 0
      ? Promise.resolve(runTokenRef.current === token)
      : new Promise<boolean>((resolve) => {
          const done = () => resolve(runTokenRef.current === token);
          pendingResolversRef.current.push(done);
          const id = window.setTimeout(() => {
            pendingResolversRef.current = pendingResolversRef.current.filter((fn) => fn !== done);
            done();
          }, ms);
          timersRef.current.push(id);
        });

  const triggerJobSearch = async (
    profile: NonNullable<CvCheckReport['jobProfile']>,
    lang: 'en' | 'vi' = activeLang,
    token: number = runTokenRef.current,
  ) => {
    try {
      const [recs, active] = await Promise.all([
        jobsMutation.mutateAsync({ ...profile, lang }),
        waitStep(STAGE_DWELL_MS, token),
      ]);
      if (!active) return;
      setJobRecs(recs);
      finishProgress();
    } catch {
      if (runTokenRef.current !== token) return;
      clearProgressTimers();
      setElapsedSec(Math.max(0, Math.floor((Date.now() - startedAtMsRef.current) / 1000)));
      setRunTimeline((prev) => failTimeline(prev, 'findJobs'));
    }
  };

  const runAnalysis = async (lang: 'en' | 'vi') => {
    clearProgressTimers();
    const token = ++runTokenRef.current;
    startedAtMsRef.current = Date.now();
    setElapsedSec(0);
    setJobRecs(null);
    jobsMutation.reset();
    setRunTimeline(startTimeline());

    const trimmedJd = session.jobDescription.trim();
    const checkPromise = checkMutation.mutateAsync({
      cvFile: session.cvFile,
      cvText: session.cvText.trim(),
      ...(trimmedJd ? { jobDescription: trimmedJd } : {}),
      lang,
    });

    const stageSequencePromise = (async () => {
      if (!(await waitStep(STAGE_DWELL_MS, token))) return false;
      setRunTimeline((prev) => advanceTimeline(prev, 'checkAts'));
      if (!(await waitStep(STAGE_DWELL_MS, token))) return false;
      setRunTimeline((prev) => advanceTimeline(prev, 'scoreCv'));
      return waitStep(STAGE_DWELL_MS, token);
    })();

    try {
      const [result, stagesReady] = await Promise.all([checkPromise, stageSequencePromise]);
      if (!stagesReady || runTokenRef.current !== token) return;
      reportsByLangRef.current[lang] = result;
      if (activeLangRef.current !== lang) {
        const latestLang = activeLangRef.current;
        const cached = reportsByLangRef.current[latestLang];
        if (cached) {
          setReport(cached);
          setReportLang(latestLang);
          finishProgress();
        } else {
          void runAnalysis(latestLang);
        }
        return;
      }
      setReport(result);
      setReportLang(lang);
      setActiveTab('evaluation');
      void queryClient.invalidateQueries({ queryKey: ['run-history'] });
      if (result.jobProfile?.primaryRole) {
        clearProgressTimers();
        setRunTimeline((prev) => advanceTimeline(prev, 'findJobs'));
        void triggerJobSearch(result.jobProfile, lang, token);
      } else {
        finishProgress();
      }
    } catch {
      if (runTokenRef.current !== token) return;
      clearProgressTimers();
      setElapsedSec(Math.max(0, Math.floor((Date.now() - startedAtMsRef.current) / 1000)));
      setRunTimeline((prev) => failTimeline(prev, 'scoreCv'));
      void queryClient.invalidateQueries({ queryKey: ['run-history'] });
    }
  };

  const startRef = useRef<(lang: 'en' | 'vi') => void>(() => {});
  startRef.current = (lang) => {
    void runAnalysis(lang);
  };

  useEffect(() => {
    if (startedRunIdRef.current === session.runId) return;
    startedRunIdRef.current = session.runId;
    startRef.current(activeLangRef.current);
  }, [session.runId]);

  const translateReportTo = async (source: CvCheckReport, targetLang: 'en' | 'vi') => {
    latestTranslateLangRef.current = targetLang;
    setTranslateError(null);
    try {
      const translated = await translateMutation.mutateAsync({ report: source, lang: targetLang });
      reportsByLangRef.current[targetLang] = translated;
      if (latestTranslateLangRef.current === targetLang && activeLangRef.current === targetLang) {
        setReport(translated);
        setReportLang(targetLang);
        setTranslateError(null);
      }
    } catch (error) {
      if (latestTranslateLangRef.current === targetLang && activeLangRef.current === targetLang) {
        setTranslateError(
          specificErrorMessage(error, t) ??
            t(
              'cvCheck.error.translateFailed',
              'Không thể dịch báo cáo lúc này. Đang giữ nguyên ngôn ngữ ban đầu.',
            ),
        );
      }
    }
  };

  const relocalizeRef = useRef<(lang: 'en' | 'vi') => void>(() => {});
  relocalizeRef.current = (lang) => {
    if (!report || !reportLang) return;
    if (reportLang === lang) {
      latestTranslateLangRef.current = lang;
      setTranslateError(null);
      return;
    }
    const cached = reportsByLangRef.current[lang];
    if (cached) {
      latestTranslateLangRef.current = lang;
      setReport(cached);
      setReportLang(lang);
      setTranslateError(null);
      return;
    }
    if (!checkMutation.isPending && !translateMutation.isPending) {
      void translateReportTo(report, lang);
    }
  };

  useEffect(() => {
    relocalizeRef.current(activeLang);
  }, [activeLang]);

  const handleSelectStage = (stageId: CvStageId) => {
    if (!report) return;
    if (stageId === 'findJobs') {
      setActiveTab('jobs');
    } else if (stageId === 'scoreCv') {
      setActiveTab('evaluation');
    }
  };

  const handleNewCheck = () => {
    clearCvCheckSession();
    navigate('/check-cv');
  };

  const hasJd = session.jobDescription.trim().length > 0;
  const headerMeta = runHeaderMeta(runTimeline.runStatus, t);
  const progress = computeStepProgress(runTimeline);
  const inputName = session.cvFile?.name ?? t('cvCheck.form.cvTitle', 'Hồ sơ CV (Định dạng PDF)');
  const isSplitView = Boolean(report && pdfUrl && showPdfPreview);
  const layoutClass = isSplitView ? 'cv-check-layout cv-check-layout--split' : 'cv-check-layout';

  return (
    <div className={layoutClass}>
      <header className="cv-check-run-header">
        <div className="cv-check-run-header__top">
          <div className="cv-check-run-header__title-row">
            <h1 className="cv-check-run-header__title">{headerMeta.title}</h1>
            <span className={`cv-check-run-status ${headerMeta.cls}`}>{headerMeta.badge}</span>
          </div>
          <div className="cv-check-run-header__actions">
            <span className="cv-check-run-clock" aria-label={t('cvCheck.run.elapsedAria', 'Thời gian chạy')}>
              <Clock size={15} aria-hidden="true" />
              {formatElapsedClock(elapsedSec)}
            </span>
            <button
              type="button"
              className="cortex-btn cortex-btn--ghost"
              onClick={() => navigate('/check-cv')}
            >
              <ArrowLeft size={16} aria-hidden="true" />
              {t('cvCheck.run.backToEdit', 'Quay lại chỉnh sửa')}
            </button>
            <button
              type="button"
              className="cortex-btn cortex-btn--primary"
              onClick={handleNewCheck}
            >
              <Plus size={16} aria-hidden="true" />
              {t('cvCheck.run.newCheck', 'Đánh giá CV mới')}
            </button>
          </div>
        </div>

        <div className="cv-check-run-progress">
          <div className="cv-check-run-progress__meta">
            <span>
              {t('cvCheck.run.stepCounter', {
                current: progress.current,
                total: CV_STAGE_ORDER.length,
                defaultValue: 'Bước {{current}} / {{total}}',
              })}
            </span>
            <span>{progress.pct}%</span>
          </div>
          <div className="cv-check-run-progress__track">
            <div
              className={`cv-check-run-progress__fill ${headerMeta.cls}`}
              style={{ width: `${progress.pct}%` }}
            />
          </div>
        </div>

        <div className="cv-check-run-summary">
          <div className="cv-check-run-summary__file">
            <FilePdf size={20} weight="fill" aria-hidden="true" />
            <span className="cv-check-run-summary__name" title={inputName}>
              {inputName}
            </span>
            {session.cvFile && (
              <span className="cv-check-pdf-size">({formatFileSize(session.cvFile.size)})</span>
            )}
          </div>
          <div className="cv-check-run-summary__tags">
            {pdfUrl && (
              <button
                type="button"
                className="cortex-btn cortex-btn--ghost cv-check-pdf-toggle"
                aria-pressed={showPdfPreview}
                onClick={() => setShowPdfPreview((prev) => !prev)}
              >
                {showPdfPreview ? (
                  <>
                    <EyeSlash size={15} aria-hidden="true" />
                    {t('cvCheck.run.hidePdf', 'Ẩn CV PDF')}
                  </>
                ) : (
                  <>
                    <Eye size={15} aria-hidden="true" />
                    {t('cvCheck.run.showPdf', 'Hiện CV PDF đối chiếu')}
                  </>
                )}
              </button>
            )}
            <span className="cv-check-mode-pill">
              {hasJd
                ? t('cvCheck.jdFit.modeBadge', 'Đối chiếu theo JD mục tiêu')
                : t('cvCheck.run.standaloneBadge', 'Đánh giá CV độc lập')}
            </span>
          </div>
        </div>
      </header>

      {checkMutation.isError && <CvErrorBanner error={checkMutation.error} t={t} />}
      {translateMutation.isPending && (
        <div className="cv-check-translate-status" role="status" aria-live="polite">
          {t('cvCheck.run.translating', 'Đang dịch báo cáo...')}
        </div>
      )}
      {translateError && !translateMutation.isPending && (
        <div className="cv-check-translate-error" role="alert">
          {translateError}
        </div>
      )}

      <CvRunCanvasSection
        timeline={runTimeline}
        inputName={inputName}
        inputSize={session.cvFile?.size}
        hasJd={hasJd}
        elapsedSec={elapsedSec}
        startedAtMs={startedAtMsRef.current}
        report={report}
        jobRecs={jobRecs}
        onSelectStage={handleSelectStage}
        t={t}
      />

      {report && (
        <div className={isSplitView ? 'cv-check-run-split' : undefined}>
          {isSplitView && pdfUrl && (
            <aside
              className="cv-check-run-pdf-pane"
              aria-label={t('cvCheck.run.pdfPreviewTitle', 'Xem trước CV PDF đối chiếu')}
            >
              <div className="cv-check-run-pdf-pane__head">
                <div className="cv-check-run-pdf-pane__file">
                  <FilePdf size={18} weight="fill" aria-hidden="true" />
                  <span className="cv-check-run-pdf-pane__name" title={inputName}>
                    {inputName}
                  </span>
                </div>
                <div className="cv-check-run-pdf-pane__actions">
                  <a
                    href={pdfUrl}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="cortex-btn cortex-btn--ghost cv-check-pdf-toggle"
                  >
                    <ArrowSquareOut size={14} aria-hidden="true" />
                    {t('cvCheck.run.openPdfNewTab', 'Mở tab mới')}
                  </a>
                </div>
              </div>
              <iframe
                src={pdfUrl}
                title={t('cvCheck.run.pdfPreviewTitle', 'Xem trước CV PDF đối chiếu')}
                className="cv-check-run-pdf-frame"
              />
            </aside>
          )}
          <section
            className="cv-check-results"
            aria-label={t('cvCheck.results.title', 'Kết quả phân tích')}
          >
            {report.jdFit && <CvJdFitCard jdFit={report.jdFit} t={t} />}
            <CvOverviewCard report={report} t={t} />
            <CvDetailedTabs
              report={report}
              activeTab={activeTab}
              onSelectTab={setActiveTab}
              jobRecs={jobRecs}
              jobsPending={jobsMutation.isPending}
              jobsError={jobsMutation.isError}
              jobsErrorMessage={specificErrorMessage(jobsMutation.error, t)}
              activeLang={activeLang}
              onRetryJobs={(profile) => void triggerJobSearch(profile)}
              t={t}
            />
          </section>
        </div>
      )}
    </div>
  );
}

export function CvCheckRunPage() {
  const session = getCvCheckSession();
  if (!session || (!session.cvFile && !session.cvText.trim())) {
    return <Navigate to="/check-cv" replace />;
  }
  return <CvRunPageContent key={session.runId} session={session} />;
}
