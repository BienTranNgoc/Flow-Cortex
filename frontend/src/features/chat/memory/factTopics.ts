import type { ChatMemoryFact } from '@flow-cortex/api-client';

/** The topics the server files facts under, in the order the page shows them. */
export const FACT_TOPICS = ['brand', 'audience', 'style', 'content', 'work', 'other'] as const;

export type FactTopic = (typeof FACT_TOPICS)[number];

export interface FactGroup {
  topic: FactTopic;
  facts: ChatMemoryFact[];
}

/** The facts by topic in display order, without empty topics; a topic this page does not know counts as other. */
export function groupByTopic(facts: readonly ChatMemoryFact[]): FactGroup[] {
  const topicOf = (fact: ChatMemoryFact): FactTopic =>
    FACT_TOPICS.find((topic) => topic === fact.topic) ?? 'other';
  return FACT_TOPICS.map((topic) => ({
    topic,
    facts: facts.filter((fact) => topicOf(fact) === topic),
  })).filter((group) => group.facts.length > 0);
}
