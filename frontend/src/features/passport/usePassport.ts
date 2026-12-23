import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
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
