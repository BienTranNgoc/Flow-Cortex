import {
  ArrowSquareOut,
  ArrowsClockwise,
  Briefcase,
  Buildings,
  Check,
  CheckCircle,
  Copy,
  FileText,
  MapPin,
  PencilSimple,
  Sparkle,
  WarningCircle,
  X,
} from '@phosphor-icons/react';
import type { TFunction } from 'i18next';
import { useEffect, useRef, useState } from 'react';
import {
  type ActiveTab,
  DEFAULT_RUBRIC_NAME,
  formatAtsCheckDetail,
  formatSyncDate,
  specificErrorMessage,
} from './cvCheckFormat';
import type {
  CvCheckBullet,
  CvCheckReport,
  CvInterviewQuestionItem,
  CvJdFit,
  JobRecommendationsResponse,
} from './cvCheckTypes';
import { CvCheckError } from './useCvCheck';

function getScoreVerdict(score: number, t: TFunction) {
  if (score >= 90) {
    return {
      cls: 'score--excellent',
      label: t('cvCheck.verdict.tier1', 'Tier 1 — Xuất sắc (Chuẩn Big Tech)'),
    };
  }
  if (score >= 75) {
    return {
      cls: 'score--good',
      label: t('cvCheck.verdict.tier2', 'Tier 2 — Đạt chuẩn tuyển dụng (SHRM 75+)'),
    };
  }
  if (score >= 60) {
    return {
      cls: 'score--moderate',
      label: t('cvCheck.verdict.tier3', 'Tier 3 — Cần tối ưu trước khi nộp'),
    };
  }
  return {
    cls: 'score--poor',
    label: t('cvCheck.verdict.tier4', 'Tier 4 — Nguy cơ bị ATS loại sớm'),
  };
}

function atsStatusLabel(status: 'PASS' | 'WARN' | 'FAIL', t: TFunction): string {
  if (status === 'PASS') return t('cvCheck.atsChecklist.pass', 'ĐẠT');
  if (status === 'WARN') return t('cvCheck.atsChecklist.warn', 'CẢNH BÁO');
  return t('cvCheck.atsChecklist.fail', 'CHƯA ĐẠT');
}

function jdFitMeta(level: CvJdFit['level'], t: TFunction): { cls: string; label: string } {
  if (level === 'STRONG_FIT') {
    return {
      cls: 'cv-check-jd-fit-pill--strong',
      label: t('cvCheck.jdFit.strong', 'Phù hợp cao với JD'),
    };
  }
  if (level === 'MODERATE_FIT') {
    return {
      cls: 'cv-check-jd-fit-pill--moderate',
      label: t('cvCheck.jdFit.moderate', 'Phù hợp một phần với JD'),
    };
  }
  return {
    cls: 'cv-check-jd-fit-pill--weak',
    label: t('cvCheck.jdFit.weak', 'Chưa phù hợp với JD'),
  };
}

export function CvErrorBanner({ error, t }: Readonly<{ error: unknown; t: TFunction }>) {
  const errCode = error instanceof CvCheckError ? error.code : undefined;
  const isNotCv = errCode === 'cv-not-a-cv';
  const isInvalidJd = errCode === 'cv-invalid-jd';
  const isValidationWarning = isNotCv || isInvalidJd;
  const extraReason = isValidationWarning && error instanceof CvCheckError ? error.message : '';

  let message =
    specificErrorMessage(error, t) ??
    t(
      'cvCheck.error.general',
      'Đã xảy ra lỗi khi phân tích CV. Vui lòng kiểm tra lại file PDF hoặc thử lại sau ít phút.',
    );
  if (isNotCv) {
    message = t(
      'cvCheck.error.notACv',
      'Có vẻ file PDF này không phải là CV. Vui lòng kiểm tra lại và tải lên đúng hồ sơ xin việc của bạn.',
    );
  } else if (isInvalidJd) {
    message = t(
      'cvCheck.error.invalidJd',
      'Nội dung Job Description (JD) chưa hợp lệ hoặc quá ngắn. Vui lòng dán mô tả công việc cụ thể hơn (vị trí, kỹ năng, yêu cầu) hoặc xóa trống khung JD để đánh giá CV độc lập.',
    );
  }

  return (
    <div
      className={isValidationWarning ? 'cv-check-warning-banner' : 'cv-check-error-banner'}
      role="alert"
    >
      <WarningCircle size={20} weight="fill" aria-hidden="true" />
      <div className="cv-check-banner-text">
        <span>{message}</span>
        {extraReason && <span className="cv-check-banner-reason">{extraReason}</span>}
      </div>
    </div>
  );
}

export function CvJdFitCard({ jdFit, t }: Readonly<{ jdFit: CvJdFit; t: TFunction }>) {
  const meta = jdFitMeta(jdFit.level, t);
  return (
    <div className="cv-check-jd-fit-card">
      <div className="cv-check-jd-fit-head">
        <h3 className="cv-check-jd-fit-title">
          <Briefcase size={18} weight="fill" aria-hidden="true" />
          {t('cvCheck.jdFit.title', 'Đánh giá mức độ phù hợp với JD')}
        </h3>
        <span className={`cv-check-jd-fit-pill ${meta.cls}`}>{meta.label}</span>
      </div>
      {jdFit.summary && <p className="cv-check-jd-fit-summary">{jdFit.summary}</p>}
      {(jdFit.matchedRequirements.length > 0 || jdFit.missingRequirements.length > 0) && (
        <div className="cv-check-jd-fit-grid">
          <div className="cv-check-jd-fit-col cv-check-jd-fit-col--matched">
            <h4>
              <CheckCircle size={15} weight="fill" aria-hidden="true" />
              {t('cvCheck.jdFit.matchedTitle', 'Yêu cầu JD đã đáp ứng')}
            </h4>
            <ul>
              {jdFit.matchedRequirements.map((req) => (
                <li key={req}>{req}</li>
              ))}
            </ul>
          </div>
          <div className="cv-check-jd-fit-col cv-check-jd-fit-col--missing">
            <h4>
              <WarningCircle size={15} weight="fill" aria-hidden="true" />
              {t('cvCheck.jdFit.missingTitle', 'Yêu cầu JD còn thiếu / cần bổ sung')}
            </h4>
            <ul>
              {jdFit.missingRequirements.map((req) => (
                <li key={req}>{req}</li>
              ))}
            </ul>
          </div>
        </div>
      )}
    </div>
  );
}

export function CvOverviewCard({ report, t }: Readonly<{ report: CvCheckReport; t: TFunction }>) {
  const verdict = getScoreVerdict(report.overallScore, t);
  const dimensionRows = [
    {
      id: 'experienceImpact',
      label: t('cvCheck.dimensions.experienceImpact', 'Tác động & Định lượng (Google XYZ)'),
      weight: report.rubric?.weights.experienceImpact ?? 30,
      score: report.dimensions.experienceImpact,
    },
    {
      id: 'hardSkills',
      label: t('cvCheck.dimensions.hardSkills', 'Kỹ năng cốt lõi (ESCO / O*NET)'),
      weight: report.rubric?.weights.hardSkills ?? 25,
      score: report.dimensions.hardSkills,
    },
    {
      id: 'atsCompliance',
      label: t('cvCheck.dimensions.atsCompliance', 'Chuẩn ATS & Cấu trúc (SHRM)'),
      weight: report.rubric?.weights.atsCompliance ?? 20,
      score: report.dimensions.atsCompliance,
    },
    {
      id: 'domainRelevance',
      label: t('cvCheck.dimensions.domainRelevance', 'Lộ trình & Độ rõ ràng (Harvard OCS)'),
      weight: report.rubric?.weights.domainRelevance ?? 15,
      score: report.dimensions.domainRelevance,
    },
    {
      id: 'softSkills',
      label: t('cvCheck.dimensions.softSkills', 'Kỹ năng mềm & Văn phong'),
      weight: report.rubric?.weights.softSkills ?? 10,
      score: report.dimensions.softSkills,
    },
  ];

  return (
    <div className="cv-check-overview-card">
      <div className="cv-check-overview-top">
        <div className={`cv-check-score-box ${verdict.cls}`}>
          <span className="cv-check-score-number">{report.overallScore}</span>
          <span className="cv-check-score-label">
            {t('cvCheck.results.overallScoreOf100', 'Điểm chuẩn quốc tế / 100')}
          </span>
          <span className="cv-check-score-verdict">{verdict.label}</span>
          {report.mode === 'jd' && (
            <span className="cv-check-mode-pill">
              {t('cvCheck.jdFit.modeBadge', 'Đối chiếu theo JD mục tiêu')}
            </span>
          )}
          <span className="cv-check-rubric-tag">
            {report.rubric?.name ?? DEFAULT_RUBRIC_NAME}
          </span>
        </div>

        <div className="cv-check-dimension-list">
          {dimensionRows.map((dim) => (
            <div key={dim.id} className="cv-check-dim-row">
              <div className="cv-check-dim-head">
                <span>
                  {dim.label}{' '}
                  <em className="cv-check-dim-weight">({dim.weight}%)</em>
                </span>
                <span>{dim.score}%</span>
              </div>
              <div className="cv-check-dim-bar">
                <div
                  className="cv-check-dim-fill"
                  style={{ width: `${Math.min(100, Math.max(0, dim.score))}%` }}
                />
              </div>
            </div>
          ))}
        </div>
      </div>

      {Boolean(report.atsChecks?.length) && (
        <div className="cv-check-ats-section">
          <div className="cv-check-ats-card__head">
            <h3 className="cv-check-ats-card__title">
              {t('cvCheck.atsChecklist.title', 'Kiểm tra ATS & Chuẩn Quốc tế (Tất định)')}
            </h3>
            <span className="cv-check-ats-card__sub">
              {t('cvCheck.atsChecklist.subtitle', 'Đo trực tiếp từ cấu trúc PDF & nội dung CV')}
            </span>
          </div>
          <ul className="cv-check-ats-list">
            {report.atsChecks!.map((check) => (
              <li
                key={check.id}
                className={`cv-check-ats-row cv-check-ats-row--${check.status.toLowerCase()}`}
              >
                <span className="cv-check-ats-badge">{atsStatusLabel(check.status, t)}</span>
                <span className="cv-check-ats-item__detail">{formatAtsCheckDetail(check, t)}</span>
                <span className="cv-check-ats-standard">{check.standard}</span>
              </li>
            ))}
          </ul>
        </div>
      )}
    </div>
  );
}

function CvJobsTab({
  report,
  jobRecs,
  isPending,
  isError,
  errorMessage,
  activeLang,
  onRetry,
  t,
}: Readonly<{
  report: CvCheckReport;
  jobRecs: JobRecommendationsResponse | null;
  isPending: boolean;
  isError: boolean;
  errorMessage: string | undefined;
  activeLang: 'en' | 'vi';
  onRetry: (profile: NonNullable<CvCheckReport['jobProfile']>) => void;
  t: TFunction;
}>) {
  return (
    <div className="cv-check-tab-panel cv-check-jobs-panel">
      {report.jobProfile && (
        <div className="cv-check-job-profile-bar">
          <span className="cv-check-job-profile-label">
            {t('cvCheck.jobs.detectedProfile', 'Hồ sơ tìm việc đề xuất:')}
          </span>
          <span className="cv-check-profile-pill cv-check-profile-pill--role">
            {report.jobProfile.primaryRole}
          </span>
          {report.jobProfile.seniority && (
            <span className="cv-check-profile-pill">{report.jobProfile.seniority}</span>
          )}
          {report.jobProfile.location && (
            <span className="cv-check-profile-pill">
              <MapPin size={12} aria-hidden="true" />
              {report.jobProfile.location}
            </span>
          )}
          {jobRecs?.lastSyncedAt && (
            <span className="cv-check-profile-pill">
              {t('cvCheck.jobs.syncedNote', 'Cập nhật (7 ngày/lần):')}{' '}
              {formatSyncDate(jobRecs.lastSyncedAt, activeLang)}
            </span>
          )}
          {jobRecs?.cached && (
            <span className="cv-check-profile-pill cv-check-profile-pill--role">
              {t('cvCheck.jobs.cachedBadge', 'Từ bộ nhớ đệm · Tự làm mới sau 7 ngày')}
            </span>
          )}
        </div>
      )}

      {isPending && (
        <output className="cv-check-jobs-loading">
          <ArrowsClockwise className="spinner" size={20} aria-hidden="true" />
          <span>
            {t(
              'cvCheck.jobs.loading',
              'Đang tìm tin tuyển dụng tại Việt Nam phù hợp với hồ sơ...',
            )}
          </span>
        </output>
      )}

      {isError && !isPending && (
        <div className="cv-check-jobs-error" role="alert">
          <WarningCircle size={18} weight="fill" aria-hidden="true" />
          <span>
            {errorMessage ??
              t(
                'cvCheck.jobs.error',
                'Không thể tải danh sách tin tuyển dụng lúc này. Bạn có thể thử lại hoặc tìm trực tiếp trên các trang tuyển dụng.',
              )}
          </span>
          {report.jobProfile && (
            <button
              type="button"
              className="cortex-btn cortex-btn--ghost"
              onClick={() => onRetry(report.jobProfile!)}
            >
              {t('cvCheck.jobs.retry', 'Thử lại')}
            </button>
          )}
        </div>
      )}

      {!isPending && Boolean(jobRecs?.jobs.length) && (
        <div className="cv-check-jobs-grid">
          {jobRecs!.jobs.map((job) => (
            <article key={`${job.applyUrl}-${job.title}`} className="cv-check-job-card">
              <div className="cv-check-job-card__head">
                <div>
                  <h4 className="cv-check-job-card__title">{job.title}</h4>
                  <div className="cv-check-job-card__meta">
                    <span>
                      <Buildings size={14} aria-hidden="true" />
                      {job.company}
                    </span>
                    <span>
                      <MapPin size={14} aria-hidden="true" />
                      {job.location}
                    </span>
                    {job.workMode && <span>{job.workMode}</span>}
                  </div>
                </div>
                <span className="cv-check-job-match">
                  {job.matchScore}% {t('cvCheck.jobs.matchSuffix', 'phù hợp')}
                </span>
              </div>

              {job.salary && <div className="cv-check-job-salary">{job.salary}</div>}
              {job.summary && <p className="cv-check-job-card__summary">{job.summary}</p>}

              {job.matchedSkills.length > 0 && (
                <div className="cv-check-chips-wrap">
                  {job.matchedSkills.map((sk) => (
                    <span key={sk} className="cv-check-job-skill">
                      {sk}
                    </span>
                  ))}
                </div>
              )}

              <div className="cv-check-job-card__foot">
                <span className="cv-check-job-source">{job.source}</span>
                <a
                  href={job.applyUrl}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="cortex-btn cortex-btn--ghost cv-check-job-link"
                >
                  {t('cvCheck.jobs.viewAndApply', 'Xem & Ứng tuyển')}
                  <ArrowSquareOut size={14} aria-hidden="true" />
                </a>
              </div>
            </article>
          ))}
        </div>
      )}

      {!isPending && jobRecs?.jobs.length === 0 && (
        <p className="cv-check-jobs-empty">
          {jobRecs.configured === false
            ? t(
                'cvCheck.jobs.unconfigured',
                'Chưa cấu hình khóa SERPAPI_API_KEY hoặc JSEARCH_API_KEY để tự động lấy tin tuyển dụng Việt Nam. Bạn có thể tìm trực tiếp trên các sàn tuyển dụng bên dưới.',
              )
            : t(
                'cvCheck.jobs.empty',
                'Chưa tìm thấy tin tuyển dụng trực tiếp cho vị trí này. Hãy dùng các liên kết tìm kiếm nhanh bên dưới.',
              )}
        </p>
      )}

      {Boolean(jobRecs?.searchLinks.length) && (
        <div className="cv-check-search-links">
          <span className="cv-check-search-links__label">
            {t('cvCheck.jobs.moreOnBoards', 'Tìm thêm trên các sàn tuyển dụng:')}
          </span>
          <div className="cv-check-search-links__list">
            {jobRecs!.searchLinks.map((link) => (
              <a
                key={link.url}
                href={link.url}
                target="_blank"
                rel="noopener noreferrer"
                className="cv-check-board-link"
              >
                {link.label}
                <ArrowSquareOut size={13} aria-hidden="true" />
              </a>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}

type BulletDecision = 'accepted' | 'dismissed';

const BULLET_CARD_STATE_CLASS: Readonly<Record<BulletDecision, string>> = {
  accepted: 'cv-check-bullet-card--accepted',
  dismissed: 'cv-check-bullet-card--dismissed',
};

function CvBulletsTab({
  bullets,
  t,
}: Readonly<{ bullets: readonly CvCheckBullet[]; t: TFunction }>) {
  const [drafts, setDrafts] = useState<Readonly<Record<number, string>>>({});
  const [decisions, setDecisions] = useState<Readonly<Record<number, BulletDecision>>>({});
  const [editingIdx, setEditingIdx] = useState<number | null>(null);
  const [editValue, setEditValue] = useState('');
  const [copiedKey, setCopiedKey] = useState<string | null>(null);
  const copyTimerRef = useRef<number | null>(null);

  useEffect(() => {
    setDrafts({});
    setDecisions({});
    setEditingIdx(null);
    setEditValue('');
  }, [bullets]);

  useEffect(
    () => () => {
      if (copyTimerRef.current !== null) {
        window.clearTimeout(copyTimerRef.current);
      }
    },
    [],
  );

  const copyText = async (text: string, key: string) => {
    try {
      await navigator.clipboard?.writeText(text);
    } catch {
      return;
    }
    setCopiedKey(key);
    if (copyTimerRef.current !== null) {
      window.clearTimeout(copyTimerRef.current);
    }
    copyTimerRef.current = window.setTimeout(() => setCopiedKey(null), 1800);
  };

  const toggleDecision = (idx: number, next: BulletDecision) => {
    setDecisions((prev) => {
      if (prev[idx] === next) {
        const copy = { ...prev };
        delete copy[idx];
        return copy;
      }
      return { ...prev, [idx]: next };
    });
  };

  const startEdit = (idx: number, current: string) => {
    setEditingIdx(idx);
    setEditValue(current);
  };

  const saveEdit = (idx: number) => {
    const trimmed = editValue.trim();
    if (trimmed) {
      setDrafts((prev) => ({ ...prev, [idx]: trimmed }));
    }
    setEditingIdx(null);
  };

  const acceptedTexts = bullets
    .map((bullet, idx) => (decisions[idx] === 'accepted' ? (drafts[idx] ?? bullet.improved) : null))
    .filter((value): value is string => value !== null);

  if (!bullets.length) {
    return (
      <div className="cv-check-tab-panel">
        <p>{t('cvCheck.bullets.empty', 'Không có gợi ý viết lại nào.')}</p>
      </div>
    );
  }

  return (
    <div className="cv-check-tab-panel">
      <div className="cv-check-bullets-toolbar">
        <span className="cv-check-bullets-count">
          {t('cvCheck.bullets.acceptedCount', 'Đã chấp thuận {{accepted}} / {{total}} đề xuất', {
            accepted: acceptedTexts.length,
            total: bullets.length,
          })}
        </span>
        <button
          type="button"
          className="cortex-btn cortex-btn--ghost cv-check-bullet-btn"
          disabled={acceptedTexts.length === 0}
          onClick={() => void copyText(acceptedTexts.map((line) => `- ${line}`).join('\n'), 'all')}
        >
          {copiedKey === 'all' ? (
            <>
              <Check size={14} aria-hidden="true" />
              {t('cvCheck.bullets.copied', 'Đã sao chép')}
            </>
          ) : (
            <>
              <Copy size={14} aria-hidden="true" />
              {t('cvCheck.bullets.copyAccepted', 'Sao chép các mục đã chấp thuận')}
            </>
          )}
        </button>
      </div>

      <div className="cv-check-bullets-list">
        {bullets.map((bullet, idx) => {
          const decision = decisions[idx];
          const currentText = drafts[idx] ?? bullet.improved;
          const isEditing = editingIdx === idx;
          const copyId = `bullet-${idx}`;
          const cardStateClass = decision ? BULLET_CARD_STATE_CLASS[decision] : '';

          return (
            <div key={bullet.original} className={`cv-check-bullet-card ${cardStateClass}`}>
              <div className="cv-check-bullet-card__head">
                <div className="cv-check-bullet-meta">
                  {bullet.section && (
                    <span className="cv-check-bullet-section">{bullet.section}</span>
                  )}
                  {decision === 'accepted' && (
                    <span className="cv-check-bullet-status cv-check-bullet-status--accepted">
                      {t('cvCheck.bullets.accepted', 'Đã chấp thuận')}
                    </span>
                  )}
                  {decision === 'dismissed' && (
                    <span className="cv-check-bullet-status cv-check-bullet-status--dismissed">
                      {t('cvCheck.bullets.dismissed', 'Đã bỏ qua')}
                    </span>
                  )}
                </div>

                <div className="cv-check-bullet-actions">
                  <button
                    type="button"
                    className={`cv-check-bullet-action ${decision === 'accepted' ? 'is-active-accept' : ''}`}
                    aria-pressed={decision === 'accepted'}
                    onClick={() => toggleDecision(idx, 'accepted')}
                  >
                    <Check size={14} aria-hidden="true" />
                    {t('cvCheck.bullets.accept', 'Chấp thuận')}
                  </button>
                  <button
                    type="button"
                    className="cv-check-bullet-action"
                    onClick={() => startEdit(idx, currentText)}
                  >
                    <PencilSimple size={14} aria-hidden="true" />
                    {t('cvCheck.bullets.edit', 'Chỉnh sửa')}
                  </button>
                  <button
                    type="button"
                    className={`cv-check-bullet-action ${decision === 'dismissed' ? 'is-active-dismiss' : ''}`}
                    aria-pressed={decision === 'dismissed'}
                    onClick={() => toggleDecision(idx, 'dismissed')}
                  >
                    <X size={14} aria-hidden="true" />
                    {t('cvCheck.bullets.dismiss', 'Bỏ qua')}
                  </button>
                  <button
                    type="button"
                    className="cv-check-bullet-action"
                    onClick={() => void copyText(currentText, copyId)}
                  >
                    {copiedKey === copyId ? (
                      <>
                        <Check size={14} aria-hidden="true" />
                        {t('cvCheck.bullets.copied', 'Đã sao chép')}
                      </>
                    ) : (
                      <>
                        <Copy size={14} aria-hidden="true" />
                        {t('cvCheck.bullets.copy', 'Sao chép')}
                      </>
                    )}
                  </button>
                </div>
              </div>

              <div className="cv-check-bullet-row cv-check-bullet-row--orig">
                <strong>{t('cvCheck.bullets.original', '[Bản gốc]:')}</strong>
                {bullet.original}
              </div>

              <div className="cv-check-bullet-row cv-check-bullet-row--improved">
                <strong>{t('cvCheck.bullets.improved', '[Đề xuất STAR]:')}</strong>
                {isEditing ? (
                  <div className="cv-check-bullet-editor">
                    <textarea
                      className="cv-check-bullet-textarea"
                      rows={3}
                      aria-label={t('cvCheck.bullets.editLabel', 'Chỉnh sửa câu mô tả đề xuất')}
                      value={editValue}
                      onChange={(e) => setEditValue(e.target.value)}
                    />
                    <div className="cv-check-bullet-editor__actions">
                      <button
                        type="button"
                        className="cortex-btn cortex-btn--primary cv-check-bullet-btn"
                        onClick={() => saveEdit(idx)}
                      >
                        {t('cvCheck.bullets.save', 'Lưu')}
                      </button>
                      <button
                        type="button"
                        className="cortex-btn cortex-btn--ghost cv-check-bullet-btn"
                        onClick={() => setEditingIdx(null)}
                      >
                        {t('cvCheck.bullets.cancel', 'Hủy')}
                      </button>
                    </div>
                  </div>
                ) : (
                  currentText
                )}
              </div>

              {bullet.reason && (
                <div className="cv-check-bullet-reason">
                  <strong>{t('cvCheck.bullets.reason', 'Lý do sửa:')}</strong> {bullet.reason}
                </div>
              )}
            </div>
          );
        })}
      </div>
    </div>
  );
}

function normalizeInterviewQuestion(item: CvInterviewQuestionItem): {
  question: string;
  suggestedAnswer: string;
} {
  if (typeof item === 'string') {
    return { question: item, suggestedAnswer: '' };
  }
  return {
    question: item.question,
    suggestedAnswer: item.suggestedAnswer ?? '',
  };
}

export function CvDetailedTabs({
  report,
  activeTab,
  onSelectTab,
  jobRecs,
  jobsPending,
  jobsError,
  jobsErrorMessage,
  activeLang,
  onRetryJobs,
  t,
}: Readonly<{
  report: CvCheckReport;
  activeTab: ActiveTab;
  onSelectTab: (tab: ActiveTab) => void;
  jobRecs: JobRecommendationsResponse | null;
  jobsPending: boolean;
  jobsError: boolean;
  jobsErrorMessage: string | undefined;
  activeLang: 'en' | 'vi';
  onRetryJobs: (profile: NonNullable<CvCheckReport['jobProfile']>) => void;
  t: TFunction;
}>) {
  return (
    <div className="cv-check-tabs-container">
      <nav
        className="cv-check-tabs-nav"
        aria-label={t('cvCheck.tabs.ariaLabel', 'Kết quả chi tiết')}
      >
        <button
          type="button"
          className={`cv-check-tab-btn ${activeTab === 'evaluation' ? 'is-active' : ''}`}
          onClick={() => onSelectTab('evaluation')}
        >
          <CheckCircle size={16} aria-hidden="true" />
          {t('cvCheck.tabs.evaluation', 'Điểm mạnh & Điểm yếu')}
        </button>
        <button
          type="button"
          className={`cv-check-tab-btn ${activeTab === 'bullets' ? 'is-active' : ''}`}
          onClick={() => onSelectTab('bullets')}
        >
          <Sparkle size={16} aria-hidden="true" />
          {t('cvCheck.tabs.bullets', 'Tối ưu câu mô tả (STAR)')}
        </button>
        <button
          type="button"
          className={`cv-check-tab-btn ${activeTab === 'interview' ? 'is-active' : ''}`}
          onClick={() => onSelectTab('interview')}
        >
          <FileText size={16} aria-hidden="true" />
          {t('cvCheck.tabs.interview', 'Dự đoán câu hỏi phỏng vấn')}
        </button>
        <button
          type="button"
          className={`cv-check-tab-btn ${activeTab === 'jobs' ? 'is-active' : ''}`}
          onClick={() => onSelectTab('jobs')}
        >
          <Briefcase size={16} aria-hidden="true" />
          {t('cvCheck.tabs.jobs', 'Việc làm phù hợp')}
          {jobsPending && <ArrowsClockwise className="spinner" size={14} aria-hidden="true" />}
          {!jobsPending && Boolean(jobRecs?.jobs.length) && (
            <span className="cv-check-tab-count">{jobRecs!.jobs.length}</span>
          )}
        </button>
      </nav>

      <div className="cv-check-tab-body">
        {activeTab === 'evaluation' && (
          <div className="cv-check-tab-panel">
            <div className="cv-check-eval-grid">
              <div className="cv-check-eval-box cv-check-eval-box--strength">
                <h4 className="cv-check-eval-box__title">
                  <CheckCircle size={18} weight="fill" aria-hidden="true" />
                  {t('cvCheck.results.strengths', 'Điểm mạnh nổi bật')}
                </h4>
                <ul className="cv-check-eval-list">
                  {report.strengths.map((str) => (
                    <li key={str}>{str}</li>
                  ))}
                </ul>
              </div>

              <div className="cv-check-eval-box cv-check-eval-box--weakness">
                <h4 className="cv-check-eval-box__title">
                  <WarningCircle size={18} weight="fill" aria-hidden="true" />
                  {t('cvCheck.results.weaknesses', 'Điểm cần cải thiện')}
                </h4>
                <ul className="cv-check-eval-list">
                  {report.weaknesses.map((weak) => (
                    <li key={weak}>{weak}</li>
                  ))}
                </ul>
              </div>
            </div>

            {Boolean(report.missingKeywords?.length) && (
              <div className="cv-check-keywords-section">
                <h4 className="cv-check-keywords-title">
                  {t('cvCheck.results.missingKeywords', 'Từ khóa kỹ năng còn thiếu trong CV')}
                </h4>
                <div className="cv-check-chips-wrap">
                  {report.missingKeywords.map((kw) => (
                    <span key={kw} className="cv-check-chip">
                      {kw}
                    </span>
                  ))}
                </div>
              </div>
            )}
          </div>
        )}

        {activeTab === 'bullets' && (
          <CvBulletsTab bullets={report.rewrittenBullets ?? []} t={t} />
        )}

        {activeTab === 'interview' && (
          <div className="cv-check-tab-panel">
            <div className="cv-check-questions-list">
              {report.interviewQuestions?.length ? (
                report.interviewQuestions.map((raw, idx) => {
                  const item = normalizeInterviewQuestion(raw);
                  return (
                    <div key={item.question} className="cv-check-question-card">
                      <div className="cv-check-question-head">
                        <span className="cv-check-question-num">{idx + 1}</span>
                        <span className="cv-check-question-text">{item.question}</span>
                      </div>
                      {item.suggestedAnswer && (
                        <details className="cv-check-answer-box" open>
                          <summary className="cv-check-answer-summary">
                            {t('cvCheck.interview.suggestedAnswer', 'Gợi ý trả lời')}
                          </summary>
                          <p className="cv-check-answer-body">{item.suggestedAnswer}</p>
                        </details>
                      )}
                    </div>
                  );
                })
              ) : (
                <p>{t('cvCheck.interview.empty', 'Không có câu hỏi phỏng vấn nào.')}</p>
              )}
            </div>
          </div>
        )}

        {activeTab === 'jobs' && (
          <CvJobsTab
            report={report}
            jobRecs={jobRecs}
            isPending={jobsPending}
            isError={jobsError}
            errorMessage={jobsErrorMessage}
            activeLang={activeLang}
            onRetry={onRetryJobs}
            t={t}
          />
        )}
      </div>
    </div>
  );
}
