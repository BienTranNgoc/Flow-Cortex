import type { FeaturesResponse } from '@flow-cortex/api-client';
import { NodiAvatar } from '@flow-cortex/ui-kit';
import { ArrowRight, ChatsCircle, Plus, Sparkle, SquaresFour } from '@phosphor-icons/react';
import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate } from 'react-router-dom';
import '../../features/chat/chat.css';
import { chatProblem } from '../../features/chat/chatProblem';
import { NEW_THREAD } from '../../features/chat/chatStorage';
import { Composer } from '../../features/chat/Composer';
import { useCreateConversation } from '../../features/chat/useConversations';
import { HeroNodeField } from './HeroNodeField';
import { HomeToolsPanel } from './HomeToolsPanel';

type HeroView = 'agents' | 'tools';

interface HomeHeroProps {
  readonly greeting: string;
  readonly features: FeaturesResponse;
}

export function HomeHero({ greeting, features }: HomeHeroProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const heroRef = useRef<HTMLElement>(null);
  const stageRef = useRef<HTMLDivElement>(null);
  const [view, setView] = useState<HeroView>('agents');

  const createConversation = useCreateConversation();
  const problem = createConversation.error ? chatProblem(createConversation.error, t) : null;
  const chatReady = features.chat && problem?.kind !== 'disabled';
  const effectiveView: HeroView = chatReady ? view : 'tools';

  return (
    <section className="home-hero" aria-labelledby="launchpad-hero-heading" ref={heroRef}>
      <HeroNodeField heroRef={heroRef} targetRef={stageRef} />

      <div className="home-hero__content">
        <div className="home-hero__mascot" aria-hidden="true">
          <NodiAvatar size={84} mood="idle" decorative />
        </div>

        <h1 id="launchpad-hero-heading" className="home-hero__title" tabIndex={-1}>
          {greeting}
        </h1>
        <p className="home-hero__lede">{t('common.home.lede')}</p>

        {chatReady && (
          <div
            className="home-view-switch"
            role="group"
            aria-label={t('common.home.viewSwitch.label')}
            data-active={effectiveView}
          >
            <button
              type="button"
              className="home-view-switch__item"
              aria-pressed={effectiveView === 'agents'}
              onClick={() => setView('agents')}
            >
              <Sparkle size={15} aria-hidden="true" />
              <span>{t('common.home.viewSwitch.agents')}</span>
            </button>
            <button
              type="button"
              className="home-view-switch__item"
              aria-pressed={effectiveView === 'tools'}
              onClick={() => setView('tools')}
            >
              <SquaresFour size={15} aria-hidden="true" />
              <span>{t('common.home.viewSwitch.tools')}</span>
            </button>
          </div>
        )}

        <div className="home-hero__stage" ref={stageRef}>
          {effectiveView === 'agents' ? (
            <div className="home-hero__composer" data-testid="home-hero-composer">
              <Composer
                isNewThread
                draftId={NEW_THREAD}
                busy={false}
                sending={createConversation.isPending}
                problem={problem}
                onSend={async (text, key, attachments) => {
                  const created = await createConversation.mutateAsync({
                    firstMessage: attachments.length > 0 ? { text, attachments } : { text },
                    key,
                  });
                  void navigate(`/chat/${created.id}`);
                }}
                onStop={() => {}}
                stopping={false}
              />
              <div className="home-hero__quick-links">
                <Link to="/workflows" className="cortex-btn cortex-btn--primary">
                  <Plus size={16} weight="bold" aria-hidden="true" />
                  {t('common.home.start')}
                </Link>
                <Link to="/chat" className="cortex-btn cortex-btn--ghost">
                  <ChatsCircle size={16} aria-hidden="true" />
                  {t('common.home.openAssistant')}
                  <ArrowRight size={14} weight="bold" aria-hidden="true" />
                </Link>
              </div>
            </div>
          ) : (
            <HomeToolsPanel features={features} showPrimaryCta />
          )}
        </div>
      </div>
    </section>
  );
}
