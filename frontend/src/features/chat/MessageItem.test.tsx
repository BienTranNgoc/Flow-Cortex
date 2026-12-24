import type { ChatMessage } from '@flow-cortex/api-client';
import { screen } from '@testing-library/react';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { scriptMessage } from './cards/scriptFixtures';
import { MessageItem } from './MessageItem';

const ANSWER = { id: 'a1', seq: 2, role: 'assistant', kind: 'text', body: '' };

function renderItem(message: ChatMessage) {
  stubApi({});
  return renderRoute(
    '/chat/:id',
    '/chat/c1',
    <ol>
      <MessageItem
        conversationId="c1"
        message={message}
        canEdit={false}
        onEdited={() => undefined}
        listedStatus={() => undefined}
        isLast
      />
    </ol>,
  );
}

describe('MessageItem and the video script', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('says that the script is being written', () => {
    renderItem({ ...ANSWER, status: 'streaming', payload: { activity: 'video_script' } });

    expect(screen.getByText('Writing the script…')).toBeInTheDocument();
    expect(screen.queryByText('Writing…')).not.toBeInTheDocument();
  });

  it('says that no script could be written and offers to try again', () => {
    renderItem({ ...ANSWER, status: 'failed', payload: { error: 'video_script' } });

    expect(
      screen.getByText(/script could not be written. No credits were charged/),
    ).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Try again' })).toBeInTheDocument();
  });

  it('shows a script card', () => {
    renderItem(scriptMessage());

    expect(screen.getByRole('region', { name: 'Video script' })).toBeInTheDocument();
  });

  it('shows nothing for a broken script card', () => {
    renderItem(scriptMessage({ scenes: 'none', workflowName: 'Ad Video' }));

    expect(screen.queryByRole('listitem')).not.toBeInTheDocument();
  });
});
