import { useAuthToken } from '@flow-cortex/api-client';
import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useParams } from 'react-router-dom';
import { accountIdOf } from '../../lib/tokenAccount';
import './chat.css';
import { ChatSidebar } from './ChatSidebar';
import { useFolders } from './history/useChatHistory';
import { NewThreadPane } from './NewThreadPane';
import { ThreadPane } from './ThreadPane';
import { useConversation, useConversationList } from './useConversations';

export function ChatPage() {
  const { t } = useTranslation();
  const { conversationId } = useParams();
  // Another account on this tab starts with fresh panes, not with the text and queue they hold in memory.
  const account = accountIdOf(useAuthToken());
  // The same cache entry as the sidebar's Recent list, so reading the switch costs no request.
  const recent = useConversationList();
  const { data: conversation } = useConversation(conversationId);
  const folders = useFolders();
  const folder = folders.data?.find((item) => item.id === conversation?.folderId)?.name;
  const [drawerOpen, setDrawerOpen] = useState(false);
  const chatEnabled = recent.data?.pages[0]?.chatEnabled !== false;

  useEffect(() => {
    if (!drawerOpen) return;
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setDrawerOpen(false);
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [drawerOpen]);

  return (
    <div className="chat-page">
      <h1 className="chat-sr-only">{t('chat.page.title')}</h1>
      <button
        type="button"
        className="chat-button chat-drawer-toggle"
        aria-expanded={drawerOpen}
        aria-controls="chat-sidebar"
        onClick={() => setDrawerOpen(true)}
      >
        {t('chat.list.open')}
      </button>
      {drawerOpen && (
        <button
          type="button"
          className="chat-backdrop"
          tabIndex={-1}
          aria-hidden="true"
          onClick={() => setDrawerOpen(false)}
        />
      )}
      <ChatSidebar
        activeId={conversationId}
        open={drawerOpen}
        onClose={() => setDrawerOpen(false)}
      />
      <section className={conversationId ? 'chat-pane' : 'chat-pane chat-pane--new'}>
        {conversationId ? (
          <>
            <header className="chat-thread-header">
              <h2>{conversation?.title || t('chat.list.heading')}</h2>
              {(conversation?.pinned || folder) && (
                <p>
                  {[conversation?.pinned && t('chat.list.pinned'), folder]
                    .filter(Boolean)
                    .join(' · ')}
                </p>
              )}
            </header>
            <ThreadPane
              key={`${account}:${conversationId}`}
              conversationId={conversationId}
              chatEnabled={chatEnabled}
            />
          </>
        ) : (
          <NewThreadPane key={account} chatEnabled={chatEnabled} />
        )}
      </section>
    </div>
  );
}
