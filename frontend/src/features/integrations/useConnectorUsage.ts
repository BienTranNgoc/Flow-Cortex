import { authHeaders, setConnectorUsage, unwrap, type ConnectorListItem } from '@flow-cortex/api-client';
import { useIsMutating, useMutation, useQueryClient } from '@tanstack/react-query';
import { useCallback, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { problemDetailOf } from '../../lib/problemMessage';
import { LIST_KEY } from './connectorActions';

const USAGE_KEY = ['connectors', 'usage'] as const;

interface UsageChange {
  readonly provider: string;
  readonly usageEnabled: boolean;
}

/**
 * The usage switch of a connection: the list shows the new position at once, goes back to the old
 * one when the server refuses, and reloads either way. `isPending(provider)` is true while that
 * provider's request is in flight, so its switch can hold still.
 */
export function useConnectorUsage() {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [failure, setFailure] = useState<string | null>(null);
  const pendingProviders = useIsMutating({ mutationKey: USAGE_KEY });

  const mutation = useMutation({
    mutationKey: USAGE_KEY,
    mutationFn: ({ provider, usageEnabled }: UsageChange) =>
      unwrap(setConnectorUsage(provider, { usageEnabled }, authHeaders())),
    onMutate: async ({ provider, usageEnabled }) => {
      await queryClient.cancelQueries({ queryKey: LIST_KEY });
      const previous = queryClient.getQueryData<ConnectorListItem[]>(LIST_KEY);
      queryClient.setQueryData<ConnectorListItem[]>(LIST_KEY, (items) =>
        items?.map((item) => (item.provider === provider ? { ...item, usageEnabled } : item)),
      );
      setFailure(null);
      return { previous };
    },
    onError: (error, _change, context) => {
      if (context?.previous) queryClient.setQueryData(LIST_KEY, context.previous);
      setFailure(problemDetailOf(error) ?? t('integrations.usage.failed'));
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: LIST_KEY }),
  });

  const { mutate } = mutation;
  const setUsage = useCallback(
    (provider: string, usageEnabled: boolean) => mutate({ provider, usageEnabled }),
    [mutate],
  );
  // `pendingProviders` re-renders the caller whenever a request starts or ends.
  const isPending = (provider: string) =>
    pendingProviders > 0 &&
    queryClient
      .getMutationCache()
      .findAll({ mutationKey: USAGE_KEY, status: 'pending' })
      .some((pending) => (pending.state.variables as UsageChange | undefined)?.provider === provider);

  return { setUsage, isPending, failure, clearFailure: () => setFailure(null) };
}
