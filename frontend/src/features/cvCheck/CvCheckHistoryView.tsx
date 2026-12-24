import type { RunResponse, RunStepResponse } from '@flow-cortex/api-client';
import { ArrowLeft, FilePdf, Plus, WarningCircle } from '@phosphor-icons/react';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import {
  type ActiveTab,
  recordedErrorMessage,
  specificErrorMessage,
} from './cvCheckFormat';
import {
  CvDetailedTabs,
  CvJdFitCard,
  CvOverviewCard,
} from './CvCheckResults';
import type {
  CvCheckReport,
  CvJobProfile,
  JobRecommendationsResponse,
} from './cvCheckTypes';
import {
  useRecommendJobsMutation,
  useTranslateCvReportMutation,
} from './useCvCheck';
import './CvCheckPage.css';

function parseStoredCvReport(output: unknown): CvCheckReport | null {
  if (!output) return null;
  let candidate: unknown = output;
  if (typeof output === 'string') {
    try {
      candidate = JSON.parse(output);
    } catch {
      return null;
    }
  }
  if (!candidate || typeof candidate !== 'object') return null;
  const record = candidate as Partial<CvCheckReport>;
  if (typeof record.overallScore !== 'number' || !record.dimensions) return null;
  return record as CvCheckReport;
}

const VIETNAMESE_LETTER =
  /[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]/i;

/** An English report may quote Vietnamese names, so the share of Vietnamese words decides. */
const VIETNAMESE_WORD_SHARE = 0.2;

function detectReportLanguage(report: CvCheckReport): 'en' | 'vi' {
  const words = [
    ...(report.strengths ?? []),
    ...(report.weaknesses ?? []),
    report.jdFit?.summary ?? '',
  ]
    .join(' ')
    .split(/\s+/)
    .filter(Boolean);
  const vietnameseWords = words.filter((word) => VIETNAMESE_LETTER.test(word)).length;
  return vietnameseWords > words.length * VIETNAMESE_WORD_SHARE ? 'vi' : 'en';
}

export function CvCheckHistoryView({
  run,
  step,
}: Readonly<{
  run: RunResponse;
  step: RunStepResponse;
}>) {
  const { t, i18n } = useTranslation();
  const activeLang: 'en' | 'vi' = (i18n.resolvedLanguage ?? i18n.language)
    ?.toLowerCase()
    .startsWith('en')
    ? 'en'
    : 'vi';

  const initialReport = useMemo(() => parseStoredCvReport(step.output), [step.output]);
  const initialLang = useMemo(
    () => (initialReport ? detectReportLanguage(initialReport) : null),
    [initialReport],
  );

  const [report, setReport] = useState<CvCheckReport | null>(initialReport);
  const [reportLang, setReportLang] = useState<'en' | 'vi' | null>(initialLang);
  const [activeTab, setActiveTab] = useState<ActiveTab>('evaluation');
  const [jobRecs, setJobRecs] = useState<JobRecommendationsResponse | null>(null);
  const [translateError, setTranslateError] = useState<string | null>(null);

  const reportsByLangRef = useRef<Partial<Record<'en' | 'vi', CvCheckReport>>>(
    initialReport && initialLang ? { [initialLang]: initialReport } : {},
  );
  const latestTranslateLangRef = useRef<'en' | 'vi' | null>(null);

  const jobsMutation = useRecommendJobsMutation();
  const translateMutation = useTranslateCvReportMutation();

  // isPending only hides the button on the next render; each request costs credits.
  const jobSearchInFlightRef = useRef(false);

  const triggerJobSearch = async (profile: CvJobProfile) => {
    if (jobSearchInFlightRef.current) return;
    jobSearchInFlightRef.current = true;
    try {
      const jobs = await jobsMutation.mutateAsync({ ...profile, lang: activeLang });
      setJobRecs(jobs);
    } catch {
      // Handled via jobsMutation.isError in CvDetailedTabs.
    } finally {
      jobSearchInFlightRef.current = false;
    }
  };

  useEffect(() => {
    if (!report || !reportLang || reportLang === activeLang) return;

    const cached = reportsByLangRef.current[activeLang];
    if (cached) {
      setReport(cached);
      setReportLang(activeLang);
      setTranslateError(null);
      return;
    }

    latestTranslateLangRef.current = activeLang;
    setTranslateError(null);
    void translateMutation
      .mutateAsync({ report, lang: activeLang })
      .then((translated) => {
        reportsByLangRef.current[activeLang] = translated;
        if (latestTranslateLangRef.current !== activeLang) return;
        setReport(translated);
        setReportLang(activeLang);
      })
      .catch(() => {
        if (latestTranslateLangRef.current !== activeLang) return;
        setTranslateError(
          t(
            'cvCheck.error.translateFailed',
            'Không thể dịch báo cáo lúc này. Đang giữ nguyên ngôn ngữ ban đầu.',
          ),
        );
      });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeLang, reportLang]);

  const isFailed = run.status === 'error';
  const statusBadge = isFailed
    ? t('cvCheck.run.failedBadge', 'Cần kiểm tra lại')
    : t('cvCheck.run.completedBadge', 'Hoàn tất');
  const statusCls = isFailed ? 'is-failed' : 'is-completed';
  const title =
    run.input?.trim() || step.input?.trim() || t('cvCheck.pageTitle', 'Kiểm tra CV');

  return (
    <div className="cv-check-layout">
      <header className="cv-check-run-header">
        <div className="cv-check-run-header__top">
          <div className="cv-check-run-header__title-row">
            <h1 className="cv-check-run-header__title">{title}</h1>
            <span className={`cv-check-run-status ${statusCls}`}>{statusBadge}</span>
          </div>
          <div className="cv-check-run-header__actions">
            <Link to="/runs" className="cortex-btn cortex-btn--ghost">
              <ArrowLeft size={16} aria-hidden="true" />
              {t('cvCheck.run.backToRuns', 'Quay lại Lượt chạy')}
            </Link>
            <Link to="/check-cv" className="cortex-btn cortex-btn--primary">
              <Plus size={16} aria-hidden="true" />
              {t('cvCheck.run.newCheck', 'Đánh giá CV mới')}
            </Link>
          </div>
        </div>

        <div className="cv-check-run-summary">
          <div className="cv-check-run-summary__file">
            <FilePdf size={20} weight="fill" aria-hidden="true" />
            <span className="cv-check-run-summary__name" title={title}>
              {title}
            </span>
          </div>
          <div className="cv-check-run-summary__tags">
            <span className="cv-check-mode-pill">
              {report?.jdFit
                ? t('cvCheck.jdFit.modeBadge', 'Đối chiếu theo JD mục tiêu')
                : t('cvCheck.run.standaloneBadge', 'Đánh giá CV độc lập')}
            </span>
          </div>
        </div>
      </header>

      {translateMutation.isPending && (
        <output className="cv-check-translate-status">
          {t('cvCheck.run.translating', 'Đang dịch báo cáo...')}
        </output>
      )}
      {translateError && !translateMutation.isPending && (
        <div className="cv-check-translate-error" role="alert">
          {translateError}
        </div>
      )}

      {report ? (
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
      ) : (
        <div className="cv-check-error-banner" role="alert">
          <WarningCircle size={20} weight="fill" aria-hidden="true" />
          <span>{recordedErrorMessage(step.errorCode, t)}</span>
        </div>
      )}
    </div>
  );
}
