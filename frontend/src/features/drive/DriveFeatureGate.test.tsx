import { screen } from '@testing-library/react';
import { Route } from 'react-router-dom';
import { renderRoute, stubApi, type FakeReply } from '../../test/fakeApi';
import { DriveFeatureGate } from './DriveFeatureGate';

function renderGate() {
  return renderRoute(
    '/drive',
    '/drive',
    <DriveFeatureGate>
      <p>drive shown</p>
    </DriveFeatureGate>,
    <Route path="/" element={<p>home</p>} />,
  );
}

describe('DriveFeatureGate', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('shows a card placeholder in a busy region, with the loading label, while the switch is read', () => {
    stubApi({ 'GET /api/v1/features': () => new Promise<FakeReply>(() => {}) });
    const { container } = renderGate();

    const busy = container.querySelector('[aria-busy="true"]');
    expect(busy).not.toBeNull();
    expect(busy?.querySelector('.skeleton-card')).not.toBeNull();
    expect(busy).toHaveTextContent('Loading Drive…');
    expect(screen.queryByText('drive shown')).not.toBeInTheDocument();
  });

  it('renders the page once the switch is on, and sends the visitor home when it is off', async () => {
    stubApi({ 'GET /api/v1/features': { status: 200, body: { drive: true } } });
    const on = renderGate();
    expect(await screen.findByText('drive shown')).toBeInTheDocument();
    expect(on.container.querySelector('[aria-busy="true"]')).toBeNull();
    on.unmount();

    stubApi({ 'GET /api/v1/features': { status: 200, body: { drive: false } } });
    renderGate();
    expect(await screen.findByText('home')).toBeInTheDocument();
  });
});
