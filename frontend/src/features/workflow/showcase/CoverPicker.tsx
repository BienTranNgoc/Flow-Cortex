import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import { problemDetailOf } from '../../../lib/problemMessage';
import { ModalShell } from '../../assets/components/ModalShell';
import { useAssetList } from '../../assets/hooks/useAssetList';
import '../../assets/assets.css';

interface CoverPickerProps {
  readonly open: boolean;
  readonly selectedAssetId: string | null | undefined;
  readonly saving: boolean;
  /** Why the last choice was refused. */
  readonly error: string | null;
  readonly onChoose: (assetId: string) => void;
  readonly onClose: () => void;
}

/** Chooses the cover among the images of the member's library. */
export function CoverPicker({ open, ...body }: Readonly<CoverPickerProps>) {
  const { t } = useTranslation();
  const searchRef = useRef<HTMLInputElement>(null);
  return (
    <ModalShell
      open={open}
      title={t('showcase.picker.title')}
      initialFocus={searchRef}
      busy={body.saving}
      onCancel={body.onClose}
    >
      <PickerBody {...body} searchRef={searchRef} />
    </ModalShell>
  );
}

function PickerBody({
  selectedAssetId,
  saving,
  error,
  onChoose,
  onClose,
  searchRef,
}: Readonly<Omit<CoverPickerProps, 'open'> & { searchRef: React.RefObject<HTMLInputElement> }>) {
  const { t } = useTranslation();
  const searchId = useId();
  const [search, setSearch] = useState('');
  const q = search.trim();
  const images = useAssetList({ kind: 'image', ...(q === '' ? {} : { q }) });
  const usable = images.items.filter((item) => !item.missing);

  return (
    <div className="showcase-picker">
      <label htmlFor={searchId}>{t('showcase.picker.search')}</label>
      <input
        ref={searchRef}
        id={searchId}
        type="search"
        maxLength={200}
        value={search}
        onChange={(event) => setSearch(event.target.value)}
      />
      {error && <p role="alert">{error}</p>}
      {images.isPending && (
        <BusyRegion label={t('showcase.picker.loading')}>
          <Skeleton shape="row" count={3} />
        </BusyRegion>
      )}
      {images.isError && (
        <StatusBlock
          kind="error"
          message={problemDetailOf(images.error) ?? t('showcase.picker.failed')}
          action={{ label: t('common.state.retry'), onClick: () => void images.refetch() }}
        />
      )}
      {images.isSuccess && usable.length === 0 && q !== '' && (
        <StatusBlock kind="empty" message={t('showcase.picker.noMatch')} />
      )}
      {images.isSuccess && usable.length === 0 && q === '' && (
        <StatusBlock
          kind="empty"
          message={t('showcase.picker.empty')}
          action={{ label: t('showcase.picker.openLibrary'), to: '/assets' }}
        />
      )}
      {usable.length > 0 && (
        <ul className="showcase-picker__list">
          {usable.map((item) => (
            <li key={item.id}>
              <button
                type="button"
                className="showcase-picker__item"
                aria-pressed={item.id === selectedAssetId}
                disabled={saving}
                onClick={() => onChoose(item.id)}
              >
                {item.thumbnailUrl && <img src={item.thumbnailUrl} alt="" loading="lazy" />}
                <span>{item.title}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
      {images.hasNextPage && (
        <button
          type="button"
          disabled={images.isFetchingNextPage}
          onClick={() => void images.fetchNextPage()}
        >
          {t('showcase.picker.more')}
        </button>
      )}
      <div className="assets-dialog__actions">
        <button type="button" disabled={saving} onClick={onClose}>
          {t('showcase.picker.cancel')}
        </button>
      </div>
    </div>
  );
}
