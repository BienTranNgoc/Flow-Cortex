import {
  getChatMemberProfile,
  patchOnboardingQuiz,
  saveChatInstructions,
  type ChatMemberProfile,
  type OnboardingQuizBody,
} from '@flow-cortex/api-client';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ONBOARDING_STATUS_KEY } from '../../onboarding/useOnboarding';
import { chatAccount } from '../chatStorage';
import { memoryKeys } from '../memory/useChatMemory';
import { requestInit, unwrapChat } from '../useConversations';

const PROFILE_KEY = ['chat', 'profile'] as const;

/** The onboarding answers, stage and instructions the assistant is told about the member. */
export function useMemberProfile() {
  return useQuery({
    queryKey: PROFILE_KEY,
    queryFn: () => unwrapChat(getChatMemberProfile(requestInit())),
  });
}

/** Stores the instructions; an empty text removes them. */
export function useSaveInstructions() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (text: string) => unwrapChat(saveChatInstructions({ text }, requestInit())),
    onMutate: () => chatAccount(),
    onSuccess: ({ text }, _sent, account) => {
      // The cache belongs to the account signed in now, which may no longer be the one that saved.
      if (account !== chatAccount()) return;
      queryClient.setQueryData<ChatMemberProfile>(PROFILE_KEY, (profile) =>
        profile ? { ...profile, instructions: text } : profile,
      );
    },
  });
}

/** Stores the changed onboarding answers; done once the profile was read back with them. */
export function useSaveAnswers() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: OnboardingQuizBody) => unwrapChat(patchOnboardingQuiz(body, requestInit())),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ONBOARDING_STATUS_KEY });
      void queryClient.invalidateQueries({ queryKey: memoryKeys.opening });
      return queryClient.invalidateQueries({ queryKey: PROFILE_KEY });
    },
  });
}
