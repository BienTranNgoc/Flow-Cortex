import { useTranslation } from 'react-i18next';
import { NavLink } from 'react-router-dom';

export function ChatSectionNav() {
  const { t } = useTranslation();

  return (
    <nav className="chat-section-nav" aria-label={t('chat.page.title')}>
      <NavLink to="/chat" end>
        {t('chat.page.title')}
      </NavLink>
      <NavLink to="/chat/history" end>
        {t('chat.list.history')}
      </NavLink>
      <NavLink to="/chat/memory" end>
        {t('chat.list.memory')}
      </NavLink>
      <NavLink to="/chat/profile" end>
        {t('chat.list.profile')}
      </NavLink>
    </nav>
  );
}
