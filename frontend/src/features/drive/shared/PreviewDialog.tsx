import { SignedMedia } from './SignedMedia';
import { ViewDialog } from './ViewDialog';
import './DriveShared.css';

interface PreviewDialogProps {
  open: boolean;
  title: string;
  kind: 'image' | 'video' | 'audio';
  url?: string | undefined;
  urlExpiresAt?: string | undefined;
  onRenew: () => void;
  onClose: () => void;
}

/** A native modal that shows one result in full: an image or a player. */
export function PreviewDialog({
  open,
  title,
  kind,
  url,
  urlExpiresAt,
  onRenew,
  onClose,
}: Readonly<PreviewDialogProps>) {
  return (
    <ViewDialog open={open} title={title} onClose={onClose}>
      <SignedMedia
        kind={kind}
        url={url}
        expiresAt={urlExpiresAt}
        label={title}
        onRenew={onRenew}
        withStatus
        className="drive-preview__media"
      />
    </ViewDialog>
  );
}
