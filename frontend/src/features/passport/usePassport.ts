import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';
import { useEffect, useRef, type RefObject } from 'react';
import {
  changePassport,
  createPassport,
  readOwnerPassport,
  readPublicPassport,
  type OwnerPassport,
  type PassportSettings,
} from './passportApi';

const ownerKey = (runId: string) => ['runs', runId, 'passport'];

export function useOwnerPassportQuery(runId: string) {
  return useQuery({ queryKey: ownerKey(runId), queryFn: () => readOwnerPassport(runId) });
}

/** The answer is the passport itself, so it replaces the read copy without another request. */
function usePassportMutation<T>(runId: string, send: (input: T) => Promise<OwnerPassport>) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: send,
    onMutate: () => queryClient.cancelQueries({ queryKey: ownerKey(runId) }),
    onSuccess: (passport) => queryClient.setQueryData(ownerKey(runId), passport),
  });
}

export function useCreatePassportMutation(runId: string) {
  return usePassportMutation(runId, (showLines: boolean) => createPassport(runId, showLines));
}

export function useChangePassportMutation(runId: string) {
  return usePassportMutation(runId, (settings: PassportSettings) =>
    changePassport(runId, settings),
  );
}

/**
 * Reads the query again for a "try again" button. The button leaves while the query loads, so
 * focus moves to the heading once there is an answer, good or bad.
 */
export function useRetry(
  query: Pick<UseQueryResult<unknown>, 'data' | 'error' | 'isFetching' | 'refetch'>,
  headingRef: RefObject<HTMLElement>,
) {
  const { data, error, isFetching, refetch } = query;
  const pressed = useRef(false);
  // `data` and `error` too: a quick answer can arrive before a render ever saw `isFetching`.
  useEffect(() => {
    if (!pressed.current || isFetching) return;
    pressed.current = false;
    headingRef.current?.focus();
  }, [data, error, isFetching, headingRef]);
  return () => {
    pressed.current = true;
    void refetch();
  };
}

/**
 * Read once per visit: choosing a file returns focus to the page, and a refetch then could fail
 * without a network. `networkMode` makes an offline first visit an error instead of endless loading.
 */
export function usePublicPassportQuery(code: string) {
  return useQuery({
    queryKey: ['passports', code],
    queryFn: () => readPublicPassport(code),
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    networkMode: 'always',
  });
}
