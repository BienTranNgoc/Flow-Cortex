import { useTranslation } from 'react-i18next';
import { Toast, type ToastItem } from '../../../app/Toast';
import type { PickImagesResult } from './adVideoUpload';
import { rejectionReasonText } from './ProductImageDropzone';

interface ImageFeedbackToastProps {
  id?: string | undefined;
  feedback: PickImagesResult | null;
  onDismiss?: (() => void) | undefined;
}

/** Ad-video wrapper around the global `Toast` for per-file image rejection reasons. */
export function ImageFeedbackToast({
  id,
  feedback,
  onDismiss,
}: Readonly<ImageFeedbackToastProps>) {
  const { t } = useTranslation();

  if (!feedback || feedback.rejected.length === 0) {
    return null;
  }

  const isError = feedback.addedCount === 0;
  const summary = isError
    ? t('workflow.adVideo.imageFeedback.noneAddedSummary', {
        skipped: feedback.rejected.length,
      })
    : t('workflow.adVideo.imageFeedback.partialSummary', {
        added: feedback.addedCount,
        skipped: feedback.rejected.length,
      });

  const items: ToastItem[] = feedback.rejected.map((item) => ({
    label: item.fileName,
    detail: rejectionReasonText(item, feedback.maxImages, t),
  }));

  return (
    <Toast
      id={id}
      tone={isError ? 'error' : 'warning'}
      summary={summary}
      items={items}
      dismissLabel={t('workflow.adVideo.imageFeedback.dismiss')}
      onDismiss={onDismiss}
    />
  );
}
