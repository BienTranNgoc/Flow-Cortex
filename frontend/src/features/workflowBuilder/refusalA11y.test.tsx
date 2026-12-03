import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { problem, stubBuilderApi } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('refusals are announced and reachable', () => {
  it('marks a refused name invalid, links its error and moves focus to the field', async () => {
    stubBuilderApi({
      steps: [{ id: 'a', type: 'echo', name: 'A' }],
      override: (call) =>
        call.method === 'PATCH'
          ? problem(400, { errors: { name: 'size must be between 0 and 255' } })
          : undefined,
    });
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Edit A' }));
    const name = screen.getByRole('textbox', { name: 'Name' });
    await user.type(name, 'x');
    await user.click(screen.getByRole('button', { name: 'Save now' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('A step name can have at most 255 characters.');
    expect(name).toHaveAttribute('aria-invalid', 'true');
    expect(name).toHaveAccessibleDescription(/A step name can have at most 255 characters/);
    expect(name.getAttribute('aria-describedby')).toBe(alert.id);
    await waitFor(() => expect(name).toHaveFocus());
  });
});
