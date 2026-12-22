import { within } from '@testing-library/react';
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
});
