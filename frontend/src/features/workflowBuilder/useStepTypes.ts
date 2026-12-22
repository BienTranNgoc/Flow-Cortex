import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import type { StepType } from '@flow-cortex/api-client';
import { builderGetStepTypes } from './builderApi';

/**
 * The server's step types with their params schemas. One read per page load serves the palette,
 * the add dialog and the step panel; it sits outside `['workflows']`, so a write never refetches it.
 */
export function useStepTypes() {
  const query = useQuery({
    queryKey: ['stepTypes'],
    queryFn: builderGetStepTypes,
    staleTime: 60_000,
  });
  const byType = useMemo(
    () => new Map<string, StepType>((query.data ?? []).map((entry) => [entry.type, entry])),
    [query.data],
  );
  return {
    types: query.data,
    isPending: query.isPending,
    isError: query.isError,
    refetch: query.refetch,
    /** The type's published entry, or `undefined` while unread, failed or unknown. */
    lookup: (type: string | undefined): StepType | undefined =>
      type === undefined ? undefined : byType.get(type),
  };
}
