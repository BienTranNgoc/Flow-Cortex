import { UploadSimple, X } from '@phosphor-icons/react';
import { useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useRef, useState, type RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../../lib/i18n';
import { formatBytes } from '../assetFormat';
import { useAssetUsage } from '../hooks/useAssetQueries';
import { addUploads, pendingBytes, useUploads } from '../uploadQueue';
import { reviewSelection, type FileProblem } from '../uploadRules';
import { ModalShell } from './ModalShell';
import './library.css';

interface UploadDialogProps {
  readonly open: boolean;
  readonly onClose: () => void;
}

/** Choose or drop files, see why any of them cannot be sent, and hand the rest to the queue. */
export function UploadDialog({ open, onClose }: Readonly<UploadDialogProps>) {
  const { t } = useTranslation();
  const inputRef = useRef<HTMLInputElement>(null);
  return (
    <ModalShell
      open={open}
      title={t('assets.upload.title')}
      initialFocus={inputRef}
      busy={false}
      onCancel={onClose}
    >
      <UploadForm inputRef={inputRef} onClose={onClose} />
    </ModalShell>
  );
}

interface Chosen {
  readonly key: number;
  readonly name: string;
  readonly size: number;
  readonly file: File;
}

function UploadForm({
  inputRef,
  onClose,
}: Readonly<{ inputRef: RefObject<HTMLInputElement>; onClose: () => void }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const client = useQueryClient();
  const uploads = useUploads();
  const usage = useAssetUsage().data?.uploads;
  const [chosen, setChosen] = useState<Chosen[]>([]);
  const nextKey = useRef(0);

  const room = usage && usage.maxBytes - usage.usedBytes - pendingBytes(uploads);
  const rows = reviewSelection(chosen, room);
  const ready = rows.filter((row) => !row.problem);

  const add = useCallback((files: FileList) => {
    const added = Array.from(files, (file) => {
      nextKey.current += 1;
      return { key: nextKey.current, name: file.name, size: file.size, file };
    });
    setChosen((current) => [...current, ...added]);
  }, []);

  // While the dialog is open, a file dropped anywhere (the backdrop too) is chosen: the browser must
  // never open it and leave the app.
  useEffect(() => {
    const allow = (event: DragEvent) => event.preventDefault();
    const take = (event: DragEvent) => {
      event.preventDefault();
      if (event.dataTransfer) add(event.dataTransfer.files);
    };
    document.addEventListener('dragover', allow);
    document.addEventListener('drop', take);
    return () => {
      document.removeEventListener('dragover', allow);
      document.removeEventListener('drop', take);
    };
  }, [add]);

  function problemText(problem: FileProblem, size: number): string {
    if (problem.reason === 'size') {
      return t('assets.upload.problem.size', {
        kind: t(`assets.kind.${problem.kind}`),
        size: formatBytes(size, locale),
        max: formatBytes(problem.max, locale),
      });
    }
    if (problem.reason === 'space') {
      return t('assets.upload.problem.space', {
        left: formatBytes(problem.left, locale),
        size: formatBytes(size, locale),
      });
    }
    return t(`assets.upload.problem.${problem.reason}`);
  }

  return (
    <div>
      <div className="upload-drop">
        <label className="assets-button">
          <UploadSimple aria-hidden="true" />
          {t('assets.upload.choose')}
          <input
            ref={inputRef}
            type="file"
            multiple
            className="visually-hidden"
            onChange={(event) => {
              if (event.target.files) add(event.target.files);
              event.target.value = '';
            }}
          />
        </label>
        <p className="upload-drop__hint">{t('assets.upload.drop')}</p>
        <p className="upload-drop__limits">{t('assets.upload.limits')}</p>
      </div>
      <ul className="upload-rows" aria-live="polite" aria-label={t('assets.upload.chosenLabel')}>
        {rows.map(({ file: { key, name, size }, problem }) => (
          <li key={key} className={problem ? 'upload-row upload-row--failed' : 'upload-row'}>
            <div>
              <strong className="upload-row__name">{name}</strong>{' '}
              <span className="upload-row__size assets-num">{formatBytes(size, locale)}</span>
              {problem && <p className="upload-row__reason">{problemText(problem, size)}</p>}
            </div>
            <button
              type="button"
              className="assets-icon-button"
              aria-label={t('assets.upload.remove', { name })}
              onClick={() => {
                setChosen((current) => current.filter((item) => item.key !== key));
                inputRef.current?.focus();
              }}
            >
              <X aria-hidden="true" />
            </button>
          </li>
        ))}
      </ul>
      <div className="assets-dialog__actions">
        <button type="button" className="assets-button" onClick={onClose}>
          {t('assets.dialog.cancel')}
        </button>
        <button
          type="button"
          className="assets-button assets-button--primary"
          disabled={ready.length === 0}
          onClick={() => {
            addUploads(
              ready.map((row) => row.file.file),
              client,
            );
            onClose();
          }}
        >
          {ready.length === 0
            ? t('assets.upload.action')
            : t('assets.upload.submit', { count: ready.length })}
        </button>
      </div>
    </div>
  );
}
