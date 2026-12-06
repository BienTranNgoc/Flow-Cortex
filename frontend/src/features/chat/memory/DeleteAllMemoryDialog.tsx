import { useTranslation } from 'react-i18next';
import { DeleteDialog } from '../DeleteDialog';

interface DeleteAllMemoryDialogProps {
  open: boolean;
  deleting: boolean;
  failed: boolean;
  onKeep: () => void;
  onDelete: () => void;
}

/** The shared delete confirmation with the "forget everything" copy. */
export function DeleteAllMemoryDialog({ open, ...rest }: Readonly<DeleteAllMemoryDialogProps>) {
  const { t } = useTranslation();
  return (
    <DeleteDialog
      {...rest}
      title={open ? '' : null}
      copy={{
        title: t('chat.memory.deleteAllDialog.title'),
        text: t('chat.memory.deleteAllDialog.text'),
        failed: t('chat.memory.deleteAllDialog.failed'),
      }}
    />
  );
}
