import type { ChatOpening, ChatOpeningStage } from '@flow-cortex/api-client';

const OPENING_KEYS: Record<ChatOpeningStage, string> = {
  new: 'chat.opening.new',
  activating: 'chat.opening.activating',
  returning: 'chat.opening.returning',
  neutral: 'chat.opening.neutral',
};

/** The greeting key for the member's stage, the neutral one when the request failed, `null` while it loads. */
export function openingKey(opening: {
  isPending: boolean;
  isError: boolean;
  data: ChatOpening | undefined;
}): string | null {
  if (opening.isPending) return null;
  if (opening.isError) return OPENING_KEYS.neutral;
  return OPENING_KEYS[opening.data?.stage ?? 'neutral'];
}
