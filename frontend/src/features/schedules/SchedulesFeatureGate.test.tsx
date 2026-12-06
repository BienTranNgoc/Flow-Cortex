import { screen } from '@testing-library/react';
import { Route } from 'react-router-dom';
import { renderRoute, stubApi, type FakeReply } from '../../test/fakeApi';
import { SchedulesFeatureGate } from './SchedulesFeatureGate';

function renderGate() {
  return renderRoute(
    '/runs/schedules',
    '/runs/schedules',
    <SchedulesFeatureGate>
      <p>schedules shown</p>
    </SchedulesFeatureGate>,
    <Route path="/runs" element={<p>run history</p>} />,
  );
}

describe('SchedulesFeatureGate', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('sends the visitor to the run history while the switch is off', async () => {
    stubApi({ 'GET /api/v1/features': { status: 200, body: { schedules: false } } });
    renderGate();

    expect(await screen.findByText('run history')).toBeInTheDocument();
    expect(screen.queryByText('schedules shown')).not.toBeInTheDocument();
  });

  it('renders nothing while the switch is still being read', () => {
    stubApi({ 'GET /api/v1/features': () => new Promise<FakeReply>(() => {}) });
    const { container } = renderGate();

    expect(container).toBeEmptyDOMElement();
  });

  it('renders the page when the switch is on', async () => {
    stubApi({ 'GET /api/v1/features': { status: 200, body: { schedules: true } } });
    renderGate();

    expect(await screen.findByText('schedules shown')).toBeInTheDocument();
    expect(screen.queryByText('run history')).not.toBeInTheDocument();
  });
});
