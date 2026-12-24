import {
  Briefcase,
  FilePdf,
  Sparkle,
  Trash,
  UploadSimple,
} from '@phosphor-icons/react';
import type { TFunction } from 'i18next';
import { type ChangeEvent, useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLocation, useNavigate } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { CvPdfPreview } from './CvPdfPreview';
import {
  clearCvCheckSession,
  getCvCheckSession,
  saveCvCheckSession,
} from './cvCheckSession';
import './CvCheckPage.css';

const MAX_JD_CHARS = 10_000;

function CvJdPanel({
  jdId,
  value,
  onChange,
  t,
}: Readonly<{
  jdId: string;
  value: string;
  onChange: (next: string) => void;
  t: TFunction;
}>) {
  return (
    <section className="cv-check-panel cv-check-jd-panel" aria-labelledby={`${jdId}-label`}>
      <header className="cv-check-panel__head">
        <label id={`${jdId}-label`} htmlFor={jdId} className="cv-check-panel__title">
          <Briefcase size={16} aria-hidden="true" />
          {t('cvCheck.form.jdTitle', 'Bản mô tả công việc (JD)')}
        </label>
        <span className="cv-check-jd-badge">{t('cvCheck.form.jdOptional', 'Không bắt buộc')}</span>
      </header>
      <div className="cv-check-panel__body">
        <p className="cv-check-jd-hint">
          {t(
            'cvCheck.form.jdHint',
            'Dán JD mục tiêu để đánh giá mức độ phù hợp cụ thể, hoặc để trống để chấm điểm CV độc lập.',
          )}
        </p>
        <textarea
          id={jdId}
          className="cv-check-jd-textarea"
          value={value}
          maxLength={MAX_JD_CHARS}
          onChange={(e) => onChange(e.target.value)}
          placeholder={t(
            'cvCheck.form.jdPlaceholder',
            'Dán bản mô tả công việc (JD) mục tiêu vào đây (yêu cầu kỹ thuật, trách nhiệm công việc, kinh nghiệm)...',
          )}
        />
        <div className="cv-check-jd-foot">
          <span>{t('cvCheck.form.maxCharsJd', { count: value.length })}</span>
          {value.length > 0 && (
            <button
              type="button"
              className="cv-check-tool-btn"
              onClick={() => onChange('')}
            >
              <Trash size={12} aria-hidden="true" />
              {t('cvCheck.actions.clearJd', 'Xóa JD')}
            </button>
          )}
        </div>
      </div>
    </section>
  );
}

function createPreviewUrl(file: File | null): string | null {
  if (!file) return null;
  return typeof URL.createObjectURL === 'function' ? URL.createObjectURL(file) : 'blob:preview-cv';
}

export function CvCheckPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const location = useLocation();
  const fileUploadId = useId();
  const jdInputId = useId();
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const preserveSession =
    (location.state as { preserveSession?: boolean } | null)?.preserveSession === true;
  const initialSession = preserveSession ? getCvCheckSession() : null;
  const [cvFile, setCvFile] = useState<File | null>(() => initialSession?.cvFile ?? null);
  const [cvPdfUrl, setCvPdfUrl] = useState<string | null>(() =>
    createPreviewUrl(initialSession?.cvFile ?? null),
  );
  const [cvText, setCvText] = useState(() => initialSession?.cvText ?? '');
  const [jobDescription, setJobDescription] = useState(
    () => initialSession?.jobDescription ?? '',
  );
  const [isDragOver, setIsDragOver] = useState(false);

  useEffect(() => {
    if (!preserveSession) {
      clearCvCheckSession();
    }
  }, [preserveSession]);

  useEffect(() => {
    return () => {
      if (cvPdfUrl && typeof URL.revokeObjectURL === 'function') {
        URL.revokeObjectURL(cvPdfUrl);
      }
    };
  }, [cvPdfUrl]);

  const setPdfFile = (file: File | null) => {
    if (cvPdfUrl && typeof URL.revokeObjectURL === 'function') {
      URL.revokeObjectURL(cvPdfUrl);
    }
    setCvFile(file);
    setCvPdfUrl(createPreviewUrl(file));
  };

  const handleClear = () => {
    clearCvCheckSession();
    setPdfFile(null);
    setCvText('');
    setJobDescription('');
  };

  const isPdfFile = (file: File) =>
    file.type === 'application/pdf' || file.name.toLowerCase().endsWith('.pdf');

  const handleFileUpload = (e: ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (file && isPdfFile(file)) {
      setPdfFile(file);
      setCvText('');
    }
    e.target.value = '';
  };

  const handleDrop = (e: React.DragEvent) => {
    e.preventDefault();
    setIsDragOver(false);
    const file = e.dataTransfer.files[0];
    if (file && isPdfFile(file)) {
      setPdfFile(file);
      setCvText('');
    }
  };

  const handleStartEvaluation = () => {
    if (!cvFile && !cvText.trim()) return;
    saveCvCheckSession({
      cvFile,
      cvText,
      jobDescription,
    });
    navigate('/check-cv/run');
  };

  const hasPdfPreview = Boolean(cvFile && cvPdfUrl);
  const hasContent = Boolean(cvFile || cvText || jobDescription.trim());
  const hasJd = jobDescription.trim().length > 0;
  const analyzeLabel = hasJd
    ? t('cvCheck.actions.analyzeWithJd', 'Đánh giá độ phù hợp CV & JD')
    : t('cvCheck.actions.analyze', 'Đánh giá CV');

  const layoutClass = [
    'cv-check-layout',
    hasPdfPreview ? 'cv-check-layout--preview' : '',
  ]
    .filter(Boolean)
    .join(' ');

  return (
    <div className={layoutClass}>
      <PageHeading
        title={t('cvCheck.pageTitle', 'Kiểm tra CV')}
        lede={
          hasPdfPreview
            ? undefined
            : t(
                'cvCheck.pageLede',
                'Tải lên file CV PDF để phân tích toàn diện: điểm chuẩn ATS, kỹ năng cốt lõi, tối ưu thành tích STAR và gợi ý câu hỏi phỏng vấn.',
              )
        }
        actions={
          hasContent ? (
            <div className="cv-check-panel__tools">
              <button
                type="button"
                className="cortex-btn cortex-btn--ghost"
                onClick={handleClear}
              >
                <Trash size={16} aria-hidden="true" />
                {t('cvCheck.actions.clearAll', 'Xóa tất cả')}
              </button>
            </div>
          ) : undefined
        }
      />

      <div className="cv-check-workspace">
        <section
          className={`cv-check-panel ${cvFile && cvPdfUrl ? 'cv-check-panel--preview' : ''}`}
          aria-label={t('cvCheck.form.dropzoneAria', 'Khung tải lên file CV PDF')}
        >
          <input
            ref={fileInputRef}
            id={fileUploadId}
            type="file"
            accept="application/pdf,.pdf"
            hidden
            onChange={handleFileUpload}
          />
          <div className="cv-check-panel__body">
            {cvFile && cvPdfUrl ? (
              <CvPdfPreview
                file={cvFile}
                pdfUrl={cvPdfUrl}
                onChangePdf={() => fileInputRef.current?.click()}
                onRemovePdf={() => setPdfFile(null)}
                t={t}
              />
            ) : (
              <button
                type="button"
                className={`cv-check-pdf-dropzone ${isDragOver ? 'is-dragover' : ''}`}
                onDragOver={(e) => {
                  e.preventDefault();
                  setIsDragOver(true);
                }}
                onDragLeave={(e) => {
                  e.preventDefault();
                  setIsDragOver(false);
                }}
                onDrop={handleDrop}
                onClick={() => fileInputRef.current?.click()}
                aria-label={t('cvCheck.form.dropzoneAria', 'Khung tải lên file CV PDF')}
              >
                <span className="cv-check-pdf-dropzone__icon-wrap" aria-hidden="true">
                  <FilePdf
                    size={36}
                    weight="duotone"
                    className="cv-check-pdf-dropzone__icon"
                  />
                </span>
                <span className="cv-check-pdf-dropzone__title">
                  {t('cvCheck.form.dropzoneTitle', 'Kéo & thả file CV PDF vào đây')}
                </span>
                <span className="cv-check-pdf-dropzone__desc">
                  {t(
                    'cvCheck.form.dropzoneDesc',
                    'hoặc bấm để chọn từ máy tính · Chỉ hỗ trợ .pdf, tối đa 8MB',
                  )}
                </span>
                <span className="cv-check-pdf-dropzone__actions">
                  <span className="cortex-btn cortex-btn--secondary cv-check-browse-btn">
                    <UploadSimple size={16} aria-hidden="true" />
                    {t('cvCheck.actions.browsePdf', 'Chọn file PDF')}
                  </span>
                </span>
                <span className="cv-check-pdf-dropzone__highlights" aria-hidden="true">
                  <span className="cv-check-highlight-pill">
                    {t('cvCheck.form.highlights.ats', 'Điểm chuẩn ATS')}
                  </span>
                  <span className="cv-check-highlight-pill">
                    {t('cvCheck.form.highlights.skills', 'Kỹ năng cốt lõi')}
                  </span>
                  <span className="cv-check-highlight-pill">
                    {t('cvCheck.form.highlights.star', 'Tối ưu STAR')}
                  </span>
                </span>
              </button>
            )}
          </div>
        </section>

        <aside className="cv-check-side-actions">
          <CvJdPanel
            jdId={jdInputId}
            value={jobDescription}
            onChange={setJobDescription}
            t={t}
          />
          <div className="cv-check-submit-wrap">
            <button
              type="button"
              className="cortex-btn cortex-btn--primary cv-check-submit-btn"
              disabled={!cvFile && !cvText.trim()}
              onClick={handleStartEvaluation}
            >
              <Sparkle size={18} weight="fill" aria-hidden="true" />
              {analyzeLabel}
            </button>
            {!cvFile && !cvText.trim() && (
              <p className="cv-check-submit-hint">
                {t('cvCheck.actions.needCvHint', 'Tải lên file CV PDF ở bên trái để bắt đầu đánh giá.')}
              </p>
            )}
          </div>
        </aside>
      </div>
    </div>
  );
}
