import {
  ArrowSquareOut,
  ArrowsOutLineHorizontal,
  CaretLeft,
  CaretRight,
  FilePdf,
  Minus,
  Plus,
  Trash,
  UploadSimple,
} from '@phosphor-icons/react';
import type { TFunction } from 'i18next';
import type { PDFDocumentLoadingTask, PDFPageProxy } from 'pdfjs-dist';
import PdfWorker from 'pdfjs-dist/build/pdf.worker.min.mjs?worker';
import { useEffect, useRef, useState } from 'react';
import { formatFileSize } from './cvCheckFormat';

const MIN_ZOOM = 0.6;
const MAX_ZOOM = 2;
const ZOOM_STEP = 0.15;
const DEFAULT_FIT_WIDTH = 520;
const VIEWPORT_HORIZONTAL_INSET = 64;

type LoadStatus = 'loading' | 'ready' | 'error';

function clampZoom(value: number): number {
  return Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, Math.round(value * 100) / 100));
}

function getDevicePixelRatio(): number {
  return typeof window === 'undefined' ? 1 : Math.min(window.devicePixelRatio || 1, 2);
}

function PdfPageCanvas({
  page,
  targetWidth,
  pageNumber,
}: Readonly<{
  page: PDFPageProxy;
  targetWidth: number;
  pageNumber: number;
}>) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return undefined;

    const baseViewport = page.getViewport({ scale: 1 });
    const cssScale = Math.max(0.25, targetWidth / baseViewport.width);
    const viewport = page.getViewport({ scale: cssScale });
    const dpr = getDevicePixelRatio();

    canvas.width = Math.floor(viewport.width * dpr);
    canvas.height = Math.floor(viewport.height * dpr);
    canvas.style.width = `${Math.floor(viewport.width)}px`;
    canvas.style.height = `${Math.floor(viewport.height)}px`;

    const transform = dpr === 1 ? undefined : [dpr, 0, 0, dpr, 0, 0];
    const renderTask = page.render({ canvas, viewport, transform });

    renderTask.promise.catch(() => {
      // Ignore cancellation errors when scale or file changes mid-render.
    });

    return () => {
      renderTask.cancel();
    };
  }, [page, targetWidth]);

  return (
    <div className="cv-check-pdf-sheet" data-page-number={pageNumber}>
      <canvas ref={canvasRef} className="cv-check-pdf-canvas" />
    </div>
  );
}

function PdfControlPill({
  currentPage,
  pageCount,
  zoom,
  isFitWidth,
  onPrevPage,
  onNextPage,
  onZoomOut,
  onZoomIn,
  onFitWidth,
  t,
}: Readonly<{
  currentPage: number;
  pageCount: number;
  zoom: number;
  isFitWidth: boolean;
  onPrevPage: () => void;
  onNextPage: () => void;
  onZoomOut: () => void;
  onZoomIn: () => void;
  onFitWidth: () => void;
  t: TFunction;
}>) {
  const zoomPercent = Math.round(zoom * 100);
  const fitBtnClass = [
    'cv-check-pdf-fit-btn',
    isFitWidth ? 'is-active' : '',
  ]
    .filter(Boolean)
    .join(' ');

  return (
    <div
      className="cv-check-pdf-pill"
      role="toolbar"
      aria-label={t('cvCheck.preview.controlsAria', 'Điều khiển xem PDF')}
    >
      <button
        type="button"
        className="cv-check-pdf-pill-btn"
        onClick={onPrevPage}
        disabled={currentPage <= 1}
        title={t('cvCheck.preview.prevPage', 'Trang trước')}
        aria-label={t('cvCheck.preview.prevPage', 'Trang trước')}
      >
        <CaretLeft size={14} weight="bold" aria-hidden="true" />
      </button>
      <span className="cv-check-pdf-pill-counter">
        {currentPage} / {pageCount}
      </span>
      <button
        type="button"
        className="cv-check-pdf-pill-btn"
        onClick={onNextPage}
        disabled={currentPage >= pageCount}
        title={t('cvCheck.preview.nextPage', 'Trang sau')}
        aria-label={t('cvCheck.preview.nextPage', 'Trang sau')}
      >
        <CaretRight size={14} weight="bold" aria-hidden="true" />
      </button>

      <span className="cv-check-pdf-pill-divider" aria-hidden="true" />

      <button
        type="button"
        className="cv-check-pdf-pill-btn"
        onClick={onZoomOut}
        disabled={zoom <= MIN_ZOOM}
        title={t('cvCheck.preview.zoomOut', 'Thu nhỏ')}
        aria-label={t('cvCheck.preview.zoomOut', 'Thu nhỏ')}
      >
        <Minus size={14} weight="bold" aria-hidden="true" />
      </button>
      <span className="cv-check-pdf-pill-zoom">{zoomPercent}%</span>
      <button
        type="button"
        className="cv-check-pdf-pill-btn"
        onClick={onZoomIn}
        disabled={zoom >= MAX_ZOOM}
        title={t('cvCheck.preview.zoomIn', 'Phóng to')}
        aria-label={t('cvCheck.preview.zoomIn', 'Phóng to')}
      >
        <Plus size={14} weight="bold" aria-hidden="true" />
      </button>

      <span className="cv-check-pdf-pill-divider" aria-hidden="true" />

      <button
        type="button"
        className={fitBtnClass}
        onClick={onFitWidth}
        aria-pressed={isFitWidth}
      >
        <ArrowsOutLineHorizontal size={14} aria-hidden="true" />
        <span>{t('cvCheck.preview.fitWidth', 'Vừa khung')}</span>
      </button>
    </div>
  );
}

async function readPdfBytes(file: File): Promise<Uint8Array> {
  if (typeof file.arrayBuffer === 'function') {
    const buffer = await file.arrayBuffer();
    return new Uint8Array(buffer);
  }
  return new Uint8Array();
}

export function CvPdfPreview({
  file,
  pdfUrl,
  onChangePdf,
  onRemovePdf,
  t,
}: Readonly<{
  file: File;
  pdfUrl: string;
  onChangePdf: () => void;
  onRemovePdf: () => void;
  t: TFunction;
}>) {
  const viewportRef = useRef<HTMLDivElement | null>(null);
  const [pages, setPages] = useState<PDFPageProxy[]>([]);
  const [status, setStatus] = useState<LoadStatus>('loading');
  const [currentPage, setCurrentPage] = useState(1);
  const [zoom, setZoom] = useState(1);
  const [isFitWidth, setIsFitWidth] = useState(true);
  const [fitWidth, setFitWidth] = useState(DEFAULT_FIT_WIDTH);

  useEffect(() => {
    const el = viewportRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return undefined;

    const updateWidth = () => {
      const available = el.clientWidth - VIEWPORT_HORIZONTAL_INSET;
      if (available > 180) {
        setFitWidth(Math.min(available, 680));
      }
    };

    updateWidth();
    const observer = new ResizeObserver(updateWidth);
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  useEffect(() => {
    let cancelled = false;
    let loadingTask: PDFDocumentLoadingTask | null = null;
    let rawWorker: Worker | null = null;

    setStatus('loading');
    setPages([]);
    setCurrentPage(1);
    setZoom(1);
    setIsFitWidth(true);

    async function loadPdf() {
      try {
        const pdfjs = await import('pdfjs-dist');
        if (cancelled) return;
        const bytes = await readPdfBytes(file);
        if (cancelled) return;

        let pdfWorker: InstanceType<typeof pdfjs.PDFWorker> | undefined;
        if (typeof Worker !== 'undefined' && typeof pdfjs.PDFWorker === 'function') {
          rawWorker = new PdfWorker();
          // pdfjs-dist v6 runtime expects a Worker instance here, though its .d.ts narrows port to null.
          pdfWorker = new pdfjs.PDFWorker({ port: rawWorker as never });
        }

        const source = bytes.byteLength > 0 ? { data: bytes } : { url: pdfUrl };
        loadingTask = pdfjs.getDocument({
          ...source,
          disableWorkerRendering: true,
          ...(pdfWorker ? { worker: pdfWorker } : {}),
        });
        const pdfDoc = await loadingTask.promise;
        if (cancelled) {
          void loadingTask.destroy();
          rawWorker?.terminate();
          return;
        }

        const loadedPages: PDFPageProxy[] = [];
        for (let i = 1; i <= pdfDoc.numPages; i += 1) {
          loadedPages.push(await pdfDoc.getPage(i));
          if (cancelled) return;
        }

        setPages(loadedPages);
        setStatus('ready');
      } catch (error) {
        if (!cancelled) {
          console.error('Failed to render PDF preview:', error);
          setStatus('error');
        }
      }
    }

    void loadPdf();

    return () => {
      cancelled = true;
      if (loadingTask) {
        void loadingTask.destroy();
      }
      if (rawWorker) {
        rawWorker.terminate();
      }
    };
  }, [file, pdfUrl]);

  const handleScroll = () => {
    const container = viewportRef.current;
    if (!container || pages.length <= 1) return;

    const sheets = container.querySelectorAll<HTMLElement>('[data-page-number]');
    const containerTop = container.getBoundingClientRect().top;
    let closestPage = 1;
    let smallestDistance = Number.POSITIVE_INFINITY;

    sheets.forEach((sheet) => {
      const distance = Math.abs(sheet.getBoundingClientRect().top - containerTop - 24);
      if (distance < smallestDistance) {
        smallestDistance = distance;
        closestPage = Number(sheet.dataset.pageNumber) || 1;
      }
    });

    setCurrentPage(closestPage);
  };

  const scrollToPage = (targetPage: number) => {
    const clamped = Math.min(pages.length, Math.max(1, targetPage));
    setCurrentPage(clamped);
    const sheet = viewportRef.current?.querySelector<HTMLElement>(
      `[data-page-number="${clamped}"]`,
    );
    sheet?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  };

  const handleZoomOut = () => {
    setZoom((prev) => clampZoom(prev - ZOOM_STEP));
    setIsFitWidth(false);
  };

  const handleZoomIn = () => {
    setZoom((prev) => clampZoom(prev + ZOOM_STEP));
    setIsFitWidth(false);
  };

  const handleFitWidth = () => {
    setZoom(1);
    setIsFitWidth(true);
  };

  const pageCount = pages.length;
  const metaLabel =
    pageCount > 0
      ? `${formatFileSize(file.size)} · ${t('cvCheck.preview.pageCount', {
          count: pageCount,
          defaultValue: '{{count}} trang',
        })}`
      : formatFileSize(file.size);

  const renderedWidth = Math.round(fitWidth * zoom);

  return (
    <div className="cv-check-pdf-preview-box">
      <div className="cv-check-pdf-info-bar">
        <div className="cv-check-pdf-info-left">
          <span className="cv-check-pdf-badge" aria-hidden="true">
            <FilePdf size={16} weight="fill" />
          </span>
          <span className="cv-check-pdf-name" title={file.name}>
            {file.name}
          </span>
          <span className="cv-check-pdf-meta">{metaLabel}</span>
        </div>

        <div className="cv-check-pdf-actions">
          <a
            href={pdfUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="cv-check-pdf-icon-btn"
            title={t('cvCheck.actions.openPdfNewTab', 'Mở trong tab mới')}
            aria-label={t('cvCheck.actions.openPdfNewTab', 'Mở trong tab mới')}
          >
            <ArrowSquareOut size={15} aria-hidden="true" />
          </a>
          <button
            type="button"
            className="cv-check-pdf-action-btn"
            onClick={onChangePdf}
          >
            <UploadSimple size={14} aria-hidden="true" />
            <span>{t('cvCheck.actions.changePdf', 'Đổi PDF')}</span>
          </button>
          <button
            type="button"
            className="cv-check-pdf-icon-btn cv-check-pdf-icon-btn--danger"
            onClick={onRemovePdf}
            title={t('cvCheck.actions.removePdf', 'Xóa file PDF')}
            aria-label={t('cvCheck.actions.removePdf', 'Xóa file PDF')}
          >
            <Trash size={15} aria-hidden="true" />
          </button>
        </div>
      </div>

      <section
        className="cv-check-pdf-stage"
        title={t('cvCheck.form.pdfPreviewTitle', 'Xem trước CV PDF')}
        aria-label={t('cvCheck.form.pdfPreviewTitle', 'Xem trước CV PDF')}
      >
        <div
          ref={viewportRef}
          className="cv-check-pdf-viewport"
          onScroll={handleScroll}
        >
          {status === 'loading' && (
            <output className="cv-check-pdf-state">
              {t('cvCheck.preview.loading', 'Đang tải trang PDF...')}
            </output>
          )}

          {status === 'error' && (
            <div className="cv-check-pdf-state">
              <p className="cv-check-pdf-state__text">
                {t('cvCheck.preview.loadError', 'Không thể hiển thị bản xem trước PDF này.')}
              </p>
              <a
                href={pdfUrl}
                target="_blank"
                rel="noopener noreferrer"
                className="cv-check-pdf-action-btn"
              >
                <ArrowSquareOut size={14} aria-hidden="true" />
                <span>{t('cvCheck.actions.openPdfNewTab', 'Mở trong tab mới')}</span>
              </a>
            </div>
          )}

          {status === 'ready' && (
            <div className="cv-check-pdf-pages">
              {pages.map((page, index) => (
                <PdfPageCanvas
                  key={index + 1}
                  page={page}
                  targetWidth={renderedWidth}
                  pageNumber={index + 1}
                />
              ))}
            </div>
          )}
        </div>

        {status === 'ready' && pageCount > 0 && (
          <PdfControlPill
            currentPage={currentPage}
            pageCount={pageCount}
            zoom={zoom}
            isFitWidth={isFitWidth}
            onPrevPage={() => scrollToPage(currentPage - 1)}
            onNextPage={() => scrollToPage(currentPage + 1)}
            onZoomOut={handleZoomOut}
            onZoomIn={handleZoomIn}
            onFitWidth={handleFitWidth}
            t={t}
          />
        )}
      </section>
    </div>
  );
}
