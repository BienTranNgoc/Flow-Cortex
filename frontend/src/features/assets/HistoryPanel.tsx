import { useTranslation } from 'react-i18next';
import { MigrationNotice } from '../drive/MigrationNotice';
import { MemoryTab } from '../drive/memory/MemoryTab';

/** The results of the member's completed runs; its own reads start only when it is shown. */
export function HistoryPanel() {
  const { t } = useTranslation();
  return (
    <>
      <MigrationNotice />
      <p className="assets-history__note">{t('assets.history.note')}</p>
      <MemoryTab />
    </>
  );
}
