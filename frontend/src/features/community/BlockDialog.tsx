import type { CommunityBlock } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { ConfirmDialog } from '../drive/shared/ConfirmDialog';
import { failureMessage } from '../auth/useAuth';
import { useBlockMember } from './useCommunity';

interface BlockDialogProps {
  /** Who is about to be blocked; null keeps the dialog closed. */
  readonly member: { readonly username: string; readonly name: string } | null;
  readonly onClose: () => void;
  readonly onBlocked: (block: CommunityBlock) => void;
}

/** Says what a block does before it is made. */
export function BlockDialog({ member, onClose, onBlocked }: BlockDialogProps) {
  const { t } = useTranslation();
  const block = useBlockMember();

  const close = () => {
    block.reset();
    onClose();
  };

  return (
    <ConfirmDialog
      open={member !== null}
      title={t('community.block.title', { name: member?.name ?? '' })}
      message={t('community.block.message')}
      confirmLabel={t('community.block.confirm')}
      busyLabel={t('community.block.blocking')}
      error={failureMessage(block, t) ?? null}
      busy={block.isPending}
      onCancel={close}
      onConfirm={() => {
        if (!member) return;
        block.mutate(member.username, {
          onSuccess: (made) => {
            close();
            onBlocked(made);
          },
        });
      }}
    />
  );
}
