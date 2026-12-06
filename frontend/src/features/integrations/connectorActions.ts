import { ApiError, authHeaders, disconnectConnector, unwrap } from '@flow-cortex/api-client';
import type { QueryClient } from '@tanstack/react-query';
import { problemDetailOf } from '../../lib/problemMessage';
import { fieldErrorsFrom } from '../auth/useAuth';

export const CONNECTORS_KEY = ['connectors'] as const;
export const DIRECTORY_KEY = ['connectors', 'directory'] as const;
export const LIST_KEY = ['connectors', 'list'] as const;
export const TELEGRAM_KEY = ['connectors', 'telegram'] as const;
export const HTTP_KEY = ['connectors', 'http'] as const;

/** Reloads every connector read that is on screen; the promise settles once they answered. */
export function refreshConnectors(queryClient: QueryClient): Promise<void> {
  return queryClient.invalidateQueries({ queryKey: CONNECTORS_KEY });
}

/**
 * Removes the member's connection and reloads the reads. A 404 means it was already gone (another
 * tab), which is the state the member asked for.
 */
export async function disconnectProvider(queryClient: QueryClient, provider: string): Promise<void> {
  try {
    await unwrap(disconnectConnector(provider, authHeaders()));
  } catch (error) {
    if (!(error instanceof ApiError && error.status === 404)) throw error;
  }
  if (provider === 'telegram') queryClient.removeQueries({ queryKey: TELEGRAM_KEY });
  await refreshConnectors(queryClient);
}

/** The server's own sentence for a refused action: its detail, else the first field message, else `fallback`. */
export function refusalMessage(error: unknown, fallback: string): string {
  return problemDetailOf(error) ?? Object.values(fieldErrorsFrom(error))[0] ?? fallback;
}
