import { useId, useRef, useState } from 'react';
import { authHeaders, simulateAudience, unwrap } from '@flow-cortex/api-client';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { sameLines, toVerdicts, type Verdict } from './audience';
import { audienceProblem, unusableAnswer, type AudienceProblem } from './audienceProblem';

interface Shown {
  result: { verdicts: Verdict[]; lines: readonly string[] } | null;
  failure: { problem: AudienceProblem; lines: readonly string[] } | null;
}

interface AudienceInput {
  runId: string;
  taskId: string;
  segments: readonly { index: number }[];
  /** The lines as they are in the boxes now. */
  lines: readonly string[];
}

/** One simulation at a time over the lines of a dub review, kept only while the review is open. */
export function useAudience({ runId, taskId, segments, lines }: Readonly<AudienceInput>) {
  const baseId = useId();
  const queryClient = useQueryClient();
  const [{ result, failure }, setShown] = useState<Shown>({ result: null, failure: null });
  // `isPending` lands a render later than a second press of a double click.
  const sending = useRef(false);
  const lastViewer = useRef<Verdict['key'] | null>(null);
  const simulate = useMutation({
    mutationFn: async (sent: readonly string[]) => {
      const body = {
        lines: segments.map(({ index }, position) => ({ index, vi: sent[position] ?? '' })),
      };
      const { viewers } = await unwrap(simulateAudience(taskId, body, authHeaders()));
      return toVerdicts(viewers, segments);
    },
  });

  const verdicts = result?.verdicts ?? [];
  const outdated = result !== null && !sameLines(result.lines, lines);
  const unchanged =
    (result !== null && !outdated) || (failure !== null && sameLines(failure.lines, lines));
  const buttonId = (viewer: Verdict['key']) => `${baseId}-${viewer}`;

  return {
    verdicts,
    problem: failure?.problem ?? null,
    running: simulate.isPending,
    outdated,
    /** False when these lines were answered, or refused in a way that asking again won't mend. */
    canAsk: !unchanged || (failure?.problem.next === 'retry' && (result === null || outdated)),
    /** An answer has just arrived; false once a later run was dropped. */
    answered: simulate.isSuccess,
    ask: () => {
      if (sending.current) return;
      sending.current = true;
      const fail = (problem: AudienceProblem) =>
        setShown((current) => ({ ...current, failure: { problem, lines } }));
      simulate.mutate(lines, {
        onSuccess: (answer) => {
          if (answer) setShown({ result: { verdicts: answer, lines }, failure: null });
          else fail(unusableAnswer(result !== null));
        },
        onError: (error) => fail(audienceProblem(error, result !== null)),
        onSettled: () => {
          sending.current = false;
        },
      });
    },
    /** Forgets a running simulation: a reset mutation no longer calls back. */
    drop: () => {
      sending.current = false;
      simulate.reset();
    },
    reload: () => queryClient.invalidateQueries({ queryKey: ['runs', runId] }),
    buttonId,
    leaveViewer: (viewer: Verdict['key']) => {
      lastViewer.current = viewer;
    },
    /** Focus goes to the viewer the person came from, or the first who leaves at this line. */
    backToViewers: (position: number) => {
      const here = verdicts.filter((verdict) => verdict.position === position);
      const target = here.find((verdict) => verdict.key === lastViewer.current) ?? here[0];
      if (target) document.getElementById(buttonId(target.key))?.focus();
    },
  };
}

export type Audience = ReturnType<typeof useAudience>;
