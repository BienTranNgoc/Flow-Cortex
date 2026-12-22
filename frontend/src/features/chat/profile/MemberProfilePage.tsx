import { useAuthToken, type ChatMemoryFact } from '@flow-cortex/api-client';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { Skeleton } from '../../../app/Skeleton';
import { accountIdOf } from '../../../lib/tokenAccount';
import '../chat.css';
import { ChatSectionNav } from '../ChatSectionNav';
import { useMemoryFacts } from '../memory/useChatMemory';
import { AnswersSection } from './AnswersSection';
import { InstructionsForm } from './InstructionsForm';
import './profile.css';
import { useMemberProfile } from './useMemberProfile';

const SKELETON_ROWS = 4;

interface LoadedProps {
  query: { isPending: boolean; isFetching: boolean; refetch: () => unknown };
  ready: boolean;
  children: ReactNode;
}

/** The section's content once its data is there; until then a skeleton, or the failure with a retry. */
function Loaded({ query, ready, children }: Readonly<LoadedProps>) {
  const { t } = useTranslation();
  if (ready) return <>{children}</>;
  if (query.isPending) {
    return (
      <div aria-busy="true">
        <output className="chat-sr-only">{t('chat.profile.loading')}</output>
        <Skeleton shape="row" count={SKELETON_ROWS} />
      </div>
    );
  }
  return (
    <div role="alert" className="chat-state">
      <p>{t('chat.profile.loadFailed')}</p>
      <button
        type="button"
        className="chat-button"
        disabled={query.isFetching}
        onClick={() => void query.refetch()}
      >
        {t('chat.profile.retry')}
      </button>
    </div>
  );
}

function Section({ title, children }: Readonly<{ title: string; children: ReactNode }>) {
  return (
    <section className="chat-profile__section" aria-label={title}>
      <h2>{title}</h2>
      {children}
    </section>
  );
}

/** The remembered facts, newest change first; the ones past `perTurn` are kept but reach no answer. */
function Facts({ items, perTurn }: Readonly<{ items: readonly ChatMemoryFact[]; perTurn: number }>) {
  const { t } = useTranslation();
  const list = (facts: readonly ChatMemoryFact[], label?: string) => (
    <ul className="chat-profile__facts" aria-label={label}>
      {facts.map((fact) => (
        <li key={fact.id}>
          <strong>{fact.label}</strong>: {fact.value}
        </li>
      ))}
    </ul>
  );
  if (items.length <= perTurn) return list(items);
  const used = t('chat.profile.facts.used');
  const unused = t('chat.profile.facts.unused');
  return (
    <>
      <p className="chat-profile__hint">{t('chat.profile.facts.limit', { count: perTurn })}</p>
      <h3>{used}</h3>
      {list(items.slice(0, perTurn), used)}
      <h3>{unused}</h3>
      {list(items.slice(perTurn), unused)}
    </>
  );
}

/** Everything the assistant is told about the member, each part with the place to change it. */
export function MemberProfilePage() {
  // Another account on this tab starts over, not with the text typed for the one before it.
  return <Profile key={accountIdOf(useAuthToken())} />;
}

function Profile() {
  const { t } = useTranslation();
  const profile = useMemberProfile();
  const facts = useMemoryFacts();
  const { answers, stage = 'neutral', instructions = '' } = profile.data ?? {};
  const items = facts.data?.items ?? [];
  const factsUsed = facts.data?.enabled !== false && facts.data?.memberEnabled !== false;

  return (
    <div className="chat-profile">
      <h1>{t('chat.profile.title')}</h1>
      <ChatSectionNav />
      <p className="chat-profile__hint">{t('chat.profile.intro')}</p>
      <Loaded query={profile} ready={profile.data !== undefined}>
        <Section title={t('chat.profile.instructions.title')}>
          <InstructionsForm saved={instructions} />
        </Section>
        <Section title={t('chat.profile.answers.title')}>
          <AnswersSection answers={answers ?? {}} />
        </Section>
        <Section title={t('chat.profile.stage.title')}>
          <p>{t(`chat.profile.stage.${stage}`)}</p>
          <p className="chat-profile__hint">{t('chat.profile.stage.hint')}</p>
          <Link to="/runs" className="chat-link">
            {t('chat.profile.stage.link')}
          </Link>
        </Section>
      </Loaded>
      <Section title={t('chat.profile.facts.title')}>
        <Loaded query={facts} ready={facts.data !== undefined}>
          {!factsUsed && <output className="chat-off">{t('chat.profile.facts.off')}</output>}
          {items.length === 0 ? (
            <p className="chat-profile__hint">{t('chat.memory.empty')}</p>
          ) : (
            <Facts
              items={items}
              perTurn={(factsUsed ? facts.data?.factsPerTurn : undefined) ?? items.length}
            />
          )}
        </Loaded>
        <Link to="/chat/memory" className="chat-link">
          {t('chat.profile.facts.link')}
        </Link>
      </Section>
    </div>
  );
}
