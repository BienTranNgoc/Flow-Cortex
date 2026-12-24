import {
  ArrowSquareOut,
  ArrowsInSimple,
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
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { formatFileSize } from './cvCheckFormat';

const MIN_ZOOM = 0.6;
const MAX_ZOOM = 2.5;
const ZOOM_STEP = 0.2;
/** The backend refuses a longer CV, and every rendered page holds a canvas of up to tens of MB. */
const MAX_PREVIEW_PAGES = 8;
const DEFAULT_VIEWPORT_SIZE = { width: 520, height: 480 };

type LoadStatus = 'loading' | 'ready' | 'error';
type ViewportSize = { width: number; height: number };

function clampZoom(value: number): number {
  return Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, Math.round(value * 100) / 100));
}

function getDevicePixelRatio(): number {
  return typeof window === 'undefined' ? 1 : Math.min(window.devicePixelRatio || 1, 2);
}

function PdfPageCanvas({
  page,
  viewportSize,
  zoom,
  pageNumber,
}: Readonly<{
  page: PDFPageProxy;
  viewportSize: ViewportSize;
  zoom: number;
  pageNumber: number;
}>) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);

  useLayoutEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return undefined;

    const baseViewport = page.getViewport({ scale: 1 });
    const fitWidthScale = viewportSize.width / baseViewport.width;
    const fitHeightScale = viewportSize.height / baseViewport.height;
    const baseFitScale = Math.min(fitWidthScale, fitHeightScale);
    const cssScale = baseFitScale * zoom;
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
  }, [page, viewportSize, zoom]);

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
  ready,
  onPrevPage,
  onNextPage,
  onZoomOut,
  onZoomIn,
  onFitPage,
  t,
}: Readonly<{
  currentPage: number;
  pageCount: number;
  zoom: number;
  ready: boolean;
  onPrevPage: () => void;
  onNextPage: () => void;
  onZoomOut: () => void;
  onZoomIn: () => void;
  onFitPage: () => void;
  t: TFunction;
}>) {
  const zoomPercent = Math.round(zoom * 100);
  return (
    <div
      className="cv-check-pdf-pill"
      role="group"
      aria-hidden={!ready}
      aria-label={t('cvCheck.preview.controlsAria', 'Điều khiển xem PDF')}
    >
      <div className="cv-check-pdf-pill-group">
        <button
          type="button"
          className="cv-check-pdf-pill-btn"
          onClick={onPrevPage}
          disabled={!ready || currentPage <= 1}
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
          disabled={!ready || currentPage >= pageCount}
          title={t('cvCheck.preview.nextPage', 'Trang sau')}
          aria-label={t('cvCheck.preview.nextPage', 'Trang sau')}
        >
          <CaretRight size={14} weight="bold" aria-hidden="true" />
        </button>
      </div>

      <div className="cv-check-pdf-pill-group">
        <button
          type="button"
          className="cv-check-pdf-pill-btn"
          onClick={onZoomOut}
          disabled={!ready || zoom <= MIN_ZOOM}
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
          disabled={!ready || zoom >= MAX_ZOOM}
          title={t('cvCheck.preview.zoomIn', 'Phóng to')}
          aria-label={t('cvCheck.preview.zoomIn', 'Phóng to')}
        >
          <Plus size={14} weight="bold" aria-hidden="true" />
        </button>
      </div>

      <button
        type="button"
        className="cv-check-pdf-fit-btn"
        onClick={onFitPage}
        disabled={!ready}
        aria-pressed={zoom === 1}
      >
        <ArrowsInSimple size={14} aria-hidden="true" />
        <span>{t('cvCheck.preview.fitPage', 'Vừa trang')}</span>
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
  previewTitle,
  t,
}: Readonly<{
  file: File;
  pdfUrl: string;
  onChangePdf?: () => void;
  onRemovePdf?: () => void;
  previewTitle?: string;
  t: TFunction;
}>) {
  const viewportRef = useRef<HTMLDivElement | null>(null);
  const activePageRef = useRef(1);
  const programmaticScrollTop = useRef<number | null>(null);
  const [pages, setPages] = useState<PDFPageProxy[]>([]);
  const [documentPageCount, setDocumentPageCount] = useState(0);
  const [status, setStatus] = useState<LoadStatus>('loading');
  const [currentPage, setCurrentPage] = useState(1);
  const [zoom, setZoom] = useState(1);
  const [viewportSize, setViewportSize] = useState<ViewportSize>(DEFAULT_VIEWPORT_SIZE);

  useLayoutEffect(() => {
    const el = viewportRef.current;
    if (!el) return undefined;

    const updateSize = () => {
      const style = getComputedStyle(el);
      const width =
        el.clientWidth -
        (parseFloat(style.paddingLeft) || 0) -
        (parseFloat(style.paddingRight) || 0);
      const height =
        el.clientHeight -
        (parseFloat(style.paddingTop) || 0) -
        (parseFloat(style.paddingBottom) || 0);
      if (width <= 0 || height <= 0) return;

      setViewportSize((size) =>
        size.width === width && size.height === height ? size : { width, height },
      );
    };

    updateSize();
    if (typeof ResizeObserver === 'undefined') return undefined;
    const observer = new ResizeObserver(updateSize);
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  useEffect(() => {
    let cancelled = false;
    let loadingTask: PDFDocumentLoadingTask | null = null;
    let rawWorker: Worker | null = null;

    setStatus('loading');
    setPages([]);
    setDocumentPageCount(0);
    setCurrentPage(1);
    activePageRef.current = 1;
    setZoom(1);
    const viewport = viewportRef.current;
    if (viewport) {
      viewport.scrollTop = 0;
      viewport.scrollLeft = 0;
    }
    programmaticScrollTop.current = null;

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
        for (let i = 1; i <= Math.min(pdfDoc.numPages, MAX_PREVIEW_PAGES); i += 1) {
          loadedPages.push(await pdfDoc.getPage(i));
          if (cancelled) return;
        }

        setPages(loadedPages);
        setDocumentPageCount(pdfDoc.numPages);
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

  const alignPage = (targetPage: number, resetHorizontal: boolean) => {
    const container = viewportRef.current;
    const sheet = container?.querySelector<HTMLElement>(`[data-page-number="${targetPage}"]`);
    if (!container || !sheet) return;

    const paddingTop = parseFloat(getComputedStyle(container).paddingTop) || 0;
    container.scrollTop +=
      sheet.getBoundingClientRect().top - container.getBoundingClientRect().top - paddingTop;
    if (resetHorizontal) container.scrollLeft = 0;
    programmaticScrollTop.current = container.scrollTop;
  };

  useLayoutEffect(() => {
    alignPage(activePageRef.current, zoom === 1);
  }, [zoom, viewportSize]);

  const handleScroll = () => {
    const container = viewportRef.current;
    if (!container || pages.length <= 1) return;
    // Clamping near the end of the document can leave the selected page below the viewport start.
    if (container.scrollTop === programmaticScrollTop.current) return;
    programmaticScrollTop.current = null;

    const sheets = container.querySelectorAll<HTMLElement>('[data-page-number]');
    const paddingTop = parseFloat(getComputedStyle(container).paddingTop) || 0;
    const containerTop = container.getBoundingClientRect().top + paddingTop;
    let closestPage = 1;
    let smallestDistance = Number.POSITIVE_INFINITY;

    sheets.forEach((sheet) => {
      const distance = Math.abs(sheet.getBoundingClientRect().top - containerTop);
      if (distance < smallestDistance) {
        smallestDistance = distance;
        closestPage = Number(sheet.dataset.pageNumber) || 1;
      }
    });

    activePageRef.current = closestPage;
    setCurrentPage(closestPage);
  };

  const scrollToPage = (targetPage: number) => {
    activePageRef.current = targetPage;
    setCurrentPage(targetPage);
    alignPage(targetPage, false);
  };

  const handleZoomOut = () => {
    setZoom((prev) => clampZoom(prev - ZOOM_STEP));
  };

  const handleZoomIn = () => {
    setZoom((prev) => clampZoom(prev + ZOOM_STEP));
  };

  const handleFitPage = () => {
    setZoom(1);
  };

  const pageCount = pages.length;
  const ready = status === 'ready' && pageCount > 0;
  const previewLabel = previewTitle ?? t('cvCheck.form.pdfPreviewTitle', 'Xem trước CV PDF');
  const metaLabel =
    documentPageCount > 0
      ? `${formatFileSize(file.size)} · ${t('cvCheck.preview.pageCount', {
          count: documentPageCount,
          defaultValue: '{{count}} trang',
        })}`
      : formatFileSize(file.size);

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
          {onChangePdf && (
            <button type="button" className="cv-check-pdf-action-btn" onClick={onChangePdf}>
              <UploadSimple size={14} aria-hidden="true" />
              <span>{t('cvCheck.actions.changePdf', 'Đổi PDF')}</span>
            </button>
          )}
          {onRemovePdf && (
            <button
              type="button"
              className="cv-check-pdf-icon-btn cv-check-pdf-icon-btn--danger"
              onClick={onRemovePdf}
              title={t('cvCheck.actions.removePdf', 'Xóa file PDF')}
              aria-label={t('cvCheck.actions.removePdf', 'Xóa file PDF')}
            >
              <Trash size={15} aria-hidden="true" />
            </button>
          )}
        </div>
      </div>

      <div className="cv-check-pdf-stage" title={previewLabel}>
        <div
          ref={viewportRef}
          className="cv-check-pdf-viewport"
          role="region"
          aria-label={previewLabel}
          tabIndex={0}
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
                  viewportSize={viewportSize}
                  zoom={zoom}
                  pageNumber={index + 1}
                />
              ))}
              {documentPageCount > pageCount && (
                <p className="cv-check-pdf-state__text">
                  {t('cvCheck.preview.truncated', {
                    count: pageCount,
                    defaultValue: 'Chỉ hiển thị {{count}} trang đầu.',
                  })}
                </p>
              )}
            </div>
          )}
        </div>

        <PdfControlPill
          currentPage={currentPage}
          pageCount={pageCount}
          zoom={zoom}
          ready={ready}
          onPrevPage={() => scrollToPage(currentPage - 1)}
          onNextPage={() => scrollToPage(currentPage + 1)}
          onZoomOut={handleZoomOut}
          onZoomIn={handleZoomIn}
          onFitPage={handleFitPage}
          t={t}
        />
      </div>
    </div>
  );
}
