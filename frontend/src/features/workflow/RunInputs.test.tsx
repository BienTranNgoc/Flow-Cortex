import { screen, within } from '@testing-library/react';
import { renderRoute, stubApi, type FakeReply } from '../../test/fakeApi';
import { RunInputs } from './RunInputs';

describe('RunInputs', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('holds the inputs in a busy region with a hidden label, and no bare loading sentence', () => {
    stubApi({ 'GET /api/v1/runs/r1/inputs': () => new Promise<FakeReply>(() => {}) });
    const { container } = renderRoute('/', '/', <RunInputs runId="r1" />);

    const busy = container.querySelector<HTMLElement>('[aria-busy="true"]');
    expect(busy).not.toBeNull();
    expect(within(busy as HTMLElement).getByText('Loading inputs…')).toHaveClass('visually-hidden');
    expect(busy?.querySelector('.skeleton-row')).not.toBeNull();
    expect(container.querySelectorAll('output')).toHaveLength(0);
  });

  it('names the file while the inputs load and when they cannot be read', async () => {
    stubApi({ 'GET /api/v1/runs/r1/inputs': { status: 500, body: { status: 500 } } });
    renderRoute('/', '/', <RunInputs runId="r1" collapsible fileName="clip.mp4" />);

    expect(screen.getByText('File: clip.mp4')).toBeInTheDocument();
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(screen.getByText('File: clip.mp4')).toBeInTheDocument();
  });

  it('folds the inputs under one line that names the file once', async () => {
    stubApi({
      'GET /api/v1/runs/r1/inputs': {
        status: 200,
        body: [
          {
            bindingKey: 'media',
            kind: 'document',
            mimeType: 'application/pdf',
            url: 'https://store.test/a.pdf',
            expiresAt: '2999-01-01T00:00:00Z',
          },
        ],
      },
    });
    const { container } = renderRoute(
      '/',
      '/',
      <RunInputs runId="r1" collapsible fileName="clip.mp4" />,
    );

    expect(await screen.findByText('clip.mp4')).toBeInTheDocument();
    expect(screen.queryByText('File: clip.mp4')).not.toBeInTheDocument();
    expect(container.querySelector('details')).not.toHaveAttribute('open');
  });

  it('links to an uploaded document instead of drawing it as a picture', async () => {
    stubApi({
      'GET /api/v1/runs/r1/inputs': {
        status: 200,
        body: [
          {
            bindingKey: 'media',
            kind: 'document',
            mimeType: 'application/pdf',
            url: 'https://store.test/a.pdf',
            expiresAt: '2999-01-01T00:00:00Z',
          },
        ],
      },
    });
    renderRoute('/', '/', <RunInputs runId="r1" />);

    expect(await screen.findByRole('link', { name: 'Open the uploaded document' })).toHaveAttribute(
      'href',
      'https://store.test/a.pdf',
    );
    expect(screen.queryByRole('img')).toBeNull();
  });
});
