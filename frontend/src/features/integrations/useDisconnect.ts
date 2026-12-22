import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { disconnectProvider, refusalMessage } from './connectorActions';

/** The confirmed removal of one connection: `run` resolves true once it is gone, with the reason kept in `error` otherwise. */
export function useDisconnect(provider: string) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function run(): Promise<boolean> {
    setBusy(true);
    setError(null);
    try {
      await disconnectProvider(queryClient, provider);
      return true;
    } catch (failure) {
      setError(refusalMessage(failure, t('integrations.disconnect.failed')));
      return false;
    } finally {
      setBusy(false);
    }
  }

  return { busy, error, run, reset: () => setError(null) };
}
