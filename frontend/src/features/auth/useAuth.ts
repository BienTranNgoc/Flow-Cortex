import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ApiError,
  authHeaders,
  confirmEmail as confirmEmailRequest,
  forgotPassword as forgotPasswordRequest,
  login as loginRequest,
  me as meRequest,
  openPasswordLink as openPasswordLinkRequest,
  register as registerRequest,
  resendConfirmation as resendConfirmationRequest,
  resetPassword as resetPasswordRequest,
  setPassword as setPasswordRequest,
  setToken,
  signOut,
  unwrap,
  useAuthToken,
} from '@flow-cortex/api-client';
import type {
  ConfirmEmailResponse,
  LoginRequest,
  PasswordResetResponse,
  RegisterRequest,
  ResetPasswordRequest,
  SetPasswordRequest,
  TotpLinkChallengeResponse,
} from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import { clearFilmTalks } from '../film/filmTalk';
import { clearDubDrafts } from '../workflow/dubDraft';

export { useAuthToken, useSessionReady } from '@flow-cortex/api-client';
export { accountLockedMessage } from '@flow-cortex/i18n';

/**
 * Signs out and forgets the unsent dub lines and the talks about films, which a session that merely
 * expired keeps.
 */
export async function logout(): Promise<void> {
  await signOut();
  clearDubDrafts();
  clearFilmTalks();
}

/**
 * The signed-in user's own record. Disabled while signed out — there's
 * nothing to fetch, and an unauthenticated call would only bounce back a
 * 401 the query cache has no reason to hold onto.
 */
export function useMeQuery() {
  const token = useAuthToken();
  return useQuery({
    queryKey: ['me', token],
    queryFn: () => unwrap(meRequest(authHeaders())),
    enabled: Boolean(token),
    retry: false,
    // A failed /me with no data turns pending again on each new observer; PasswordSetupGate
    // remounts the page on pending, so retrying on mount would refetch forever.
    retryOnMount: false,
  });
}

/**
 * `session`: signed in. `totp`: the password was right but the account owes a code; no token exists yet
 * and the challenge cookie the server set lets `/login/totp` finish the sign-in.
 */
export type LoginOutcome = { kind: 'session' } | { kind: 'totp' };

export function useLoginMutation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (credentials: LoginVariables): Promise<LoginOutcome> => {
      const data = await unwrap(loginRequest(credentials));
      if (!('accessToken' in data)) {
        return { kind: 'totp' };
      }
      setToken(data.accessToken ?? null, credentials.rememberMe);
      queryClient.invalidateQueries({ queryKey: ['me'] });
      return { kind: 'session' };
    },
  });
}

export type LoginVariables = LoginRequest & { rememberMe: boolean };

/** `confirmation_sent` (202) leaves the visitor signed out until the emailed link is opened. */
export type RegisterOutcome = 'signed_in' | 'confirmation_sent';

export function useRegisterMutation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (input: Omit<RegisterRequest, 'rememberMe'>): Promise<RegisterOutcome> => {
      const data = await unwrap(registerRequest({ ...input, rememberMe: true }));
      if (!('accessToken' in data)) {
        return 'confirmation_sent';
      }
      setToken(data.accessToken ?? null, true);
      queryClient.invalidateQueries({ queryKey: ['me'] });
      return 'signed_in';
    },
  });
}

/** What an opened emailed link leads to: a password to set, with the one-time token it needs. */
export interface OpenedLink {
  passwordSetupRequired: boolean;
  passwordSetupToken: string | null;
}

/** An opened link either signed the member in (`session`) or left a code to enter first (`totp`). */
export type LinkOutcome = OpenedLink & { kind: 'session' | 'totp' };

/**
 * Spends an emailed confirmation link; the server signs the member in for this browser session only.
 * Confirming drops the password chosen at sign-up, so the result usually asks for a new one.
 */
export function useConfirmEmailMutation() {
  return useLinkMutation((token) => unwrap(confirmEmailRequest({ token })));
}

/** Spends an emailed set-password link; like confirming, it signs in and hands out a setup token. */
export function useOpenPasswordLinkMutation() {
  return useLinkMutation((token) => unwrap(openPasswordLinkRequest({ token })));
}

function useLinkMutation(spend: (token: string) => Promise<object>) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (token: string): Promise<LinkOutcome> => {
      const data = await spend(token);
      const opened = 'accessToken' in data ? (data as ConfirmEmailResponse) : null;
      // A link that owes a code signs nobody in yet, so a token this browser holds is not the link's account.
      setToken(opened?.accessToken ?? null, false);
      const pending = (opened ?? data) as Partial<TotpLinkChallengeResponse>;
      return {
        kind: opened ? 'session' : 'totp',
        passwordSetupRequired: pending.passwordSetupRequired ?? false,
        passwordSetupToken: pending.passwordSetupToken ?? null,
      };
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['me'] });
    },
  });
}

export type SetPasswordVariables = Omit<SetPasswordRequest, 'username'> & { username?: string };

/**
 * The signed-in account's first password, with the names and username chosen alongside it. The server
 * answers 409 once it has one, 422 when the setup token is spent or expired; on success it ends every
 * other session and this one continues on the token it returns.
 */
export function useSetPasswordMutation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (input: SetPasswordVariables) => unwrap(setPasswordRequest(input, authHeaders())),
    onSuccess: (data) => {
      setToken('accessToken' in data ? (data.accessToken ?? null) : null, false);
      queryClient.invalidateQueries({ queryKey: ['me'] });
    },
  });
}

/** Always answered 202 by the server, so success says nothing about whether the email exists. */
export function useResendConfirmationMutation() {
  return useMutation({
    mutationFn: (email: string) => unwrap(resendConfirmationRequest({ email })),
  });
}

/** Answered 202 whatever the email belongs to, so success says nothing about the account. */
export function useForgotPasswordMutation() {
  return useMutation({
    mutationFn: (email: string) => unwrap(forgotPasswordRequest({ email })),
  });
}

/** Spends an emailed reset link; resolves to the account's email and signs nobody in. */
export function useResetPasswordMutation() {
  return useMutation({
    mutationFn: async (input: ResetPasswordRequest) => {
      // unwrap throws on the 422 arm of the generated union, so only the 200 body reaches here.
      const { email } = (await unwrap(resetPasswordRequest(input))) as PasswordResetResponse;
      // The reset revoked every session, so a token this browser still holds is already dead.
      setToken(null);
      return email;
    },
  });
}

export const EMAIL_NOT_CONFIRMED = 'EMAIL_NOT_CONFIRMED';
export const CONFIRMATION_LINK_INVALID = 'CONFIRMATION_LINK_INVALID';
export const PASSWORD_LINK_INVALID = 'PASSWORD_LINK_INVALID';
export const PASSWORD_SETUP_TOKEN_INVALID = 'PASSWORD_SETUP_TOKEN_INVALID';
export const RESET_LINK_INVALID = 'RESET_LINK_INVALID';

function problemMemberFrom(error: unknown, name: string): unknown {
  const problem = error instanceof ApiError ? error.problem : undefined;
  return problem && name in problem ? (problem as Record<string, unknown>)[name] : undefined;
}

/** The problem's `code` extension member, when the error is an API refusal that carries one. */
export function problemCodeFrom(error: unknown): unknown {
  return problemMemberFrom(error, 'code');
}

/** A 429's `retryAfterSeconds` member; the client cannot read the `Retry-After` header. */
export function retryAfterSecondsFrom(error: unknown): number | undefined {
  const seconds = problemMemberFrom(error, 'retryAfterSeconds');
  return typeof seconds === 'number' && seconds > 0 ? seconds : undefined;
}

/** The wait a 429 with `retryAfterSeconds` asks for, in whole minutes; undefined for any other error. */
export function resetWaitMessage(error: unknown, t: TFunction): string | undefined {
  const seconds = retryAfterSecondsFrom(error);
  if (!(error instanceof ApiError) || error.status !== 429 || seconds === undefined) {
    return undefined;
  }
  return t('auth.reset.waitMinutes', { count: Math.max(1, Math.ceil(seconds / 60)) });
}

/** A 423's `lockedUntil` instant, when it is present and parses. */
export function lockedUntilFrom(error: unknown): Date | undefined {
  if (!(error instanceof ApiError) || error.status !== 423) return undefined;
  const until = problemMemberFrom(error, 'lockedUntil');
  const date = typeof until === 'string' ? new Date(until) : undefined;
  return date && !Number.isNaN(date.getTime()) ? date : undefined;
}

/** Field name to message from a 400/409 problem's `errors`; empty for any other error. */
export function fieldErrorsFrom(error: unknown): Record<string, string> {
  return (error instanceof ApiError ? error.problem?.errors : undefined) ?? {};
}

const REMEMBERED_EMAIL_KEY = 'flowcortex.auth.rememberedEmail';

export function getRememberedEmail(): string {
  try {
    return window.localStorage.getItem(REMEMBERED_EMAIL_KEY) ?? '';
  } catch {
    return '';
  }
}

export function setRememberedEmail(email: string): void {
  try {
    window.localStorage.setItem(REMEMBERED_EMAIL_KEY, email);
  } catch {
    // private mode / disabled — skip silently
  }
}

export function clearRememberedEmail(): void {
  try {
    window.localStorage.removeItem(REMEMBERED_EMAIL_KEY);
  } catch {
    // private mode / disabled — skip silently
  }
}

/** The server's `detail` for a failed request, else the `fallbackKey` message; nothing before a failure. */
export function failureMessage(
  mutation: { readonly error: unknown },
  t: TFunction,
  fallbackKey = 'common.errors.requestFailed',
): string | undefined {
  if (!mutation.error) return undefined;
  const detail = mutation.error instanceof ApiError ? mutation.error.problem?.detail : undefined;
  return detail || t(fallbackKey);
}

export type SubmitDataState = 'idle' | 'pending' | 'success';

/** Resolves the form's `data-state` from a success flag and the mutation's pending flag. */
export function submitState(succeeded: boolean, isPending: boolean): SubmitDataState {
  if (succeeded) return 'success';
  if (isPending) return 'pending';
  return 'idle';
}
