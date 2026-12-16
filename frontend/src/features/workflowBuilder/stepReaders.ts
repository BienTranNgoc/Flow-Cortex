import type { QueryClient } from '@tanstack/react-query';
import { builderGetGraph } from './builderApi';
import { builderKeys } from './builderKeys';

export interface StepReader {
  readonly id: string;
  readonly order: number;
  readonly name: string | undefined;
  readonly type: string | undefined;
}

/**
 * The steps that read `stepId` explicitly, from a graph fetched now: an implicit "previous" edge
 * never blocks a delete or a rename, so only `reference` and `outputInput` edges count. A graph
 * that cannot be fetched yields no readers, and the caller falls back to the server's sentence.
 */
export async function findReaders(
  queryClient: QueryClient,
  workflowId: string,
  stepId: string,
): Promise<StepReader[]> {
  try {
    const graph = await queryClient.fetchQuery({
      queryKey: builderKeys.graph(workflowId),
      queryFn: () => builderGetGraph(workflowId),
      staleTime: 0,
    });
    const readerIds = new Set(
      (graph.edges ?? [])
        .filter(
          (edge) =>
            edge.fromStepId === stepId &&
            (edge.kind === 'reference' || edge.kind === 'outputInput'),
        )
        .flatMap((edge) => edge.toStepId ?? []),
    );
    return (graph.nodes ?? [])
      .flatMap((node) =>
        node.id && readerIds.has(node.id)
          ? [{ id: node.id, order: node.stepOrder ?? 0, name: node.name, type: node.type }]
          : [],
      )
      .sort((a, b) => a.order - b.order);
  } catch {
    return [];
  }
}
