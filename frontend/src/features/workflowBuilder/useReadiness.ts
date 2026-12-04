import { useQuery } from '@tanstack/react-query';
import { builderGetReadiness } from './builderApi';
import { builderKeys } from './builderKeys';

/**
 * The live draft's readiness. It sits under `['workflows', id]`, so each write's invalidation
 * refetches it once; it is never polled.
 */
export function useReadiness(workflowId: string) {
  return useQuery({
    queryKey: builderKeys.readiness(workflowId),
    queryFn: () => builderGetReadiness(workflowId),
    refetchInterval: false,
  });
}
