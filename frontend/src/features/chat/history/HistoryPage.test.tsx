import { within } from '@testing-library/react';
import { renderRoute, stubApi, type FakeReply } from '../../../test/fakeApi';
import { HistoryPage } from './HistoryPage';

const never = () => new Promise<FakeReply>(() => {});

function expectBusy(container: HTMLElement, label: string) {
  const region = [...container.querySelectorAll<HTMLElement>('[aria-busy="true"]')].find((node) =>
    node.textContent?.includes(label),
  );
  expect(region, label).toBeDefined();
  expect(within(region as HTMLElement).getByText(label)).toHaveClass('visually-hidden');
  expect(region?.querySelector('.skeleton-row')).not.toBeNull();
  expect(container.querySelectorAll('p[role="status"]')).toHaveLength(0);
}

describe('HistoryPage loading states', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('holds the whole-history list in a busy region with a hidden label', () => {
    stubApi({
      'GET /api/v1/chat/conversations': never,
      'GET /api/v1/chat/folders': never,
    });
    const { container } = renderRoute('/chat/history', '/chat/history', <HistoryPage />);

    expectBusy(container, 'Loading conversations…');
  });

  it('holds the folder cards in a busy region with a hidden label while the folders load', () => {
    stubApi({
      'GET /api/v1/chat/conversations': { status: 200, body: { chatEnabled: true, items: [] } },
      'GET /api/v1/chat/folders': never,
    });
    const { container } = renderRoute('/chat/history', '/chat/history', <HistoryPage />);

    expectBusy(container, 'Loading folders…');
  });
});
