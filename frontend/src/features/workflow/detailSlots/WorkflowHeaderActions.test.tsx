import type { WorkflowResponse } from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { WorkflowHeaderActions } from './WorkflowHeaderActions';

const show = (owned: boolean) =>
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter>
        <WorkflowHeaderActions
          workflow={{ id: 'w1', owned } as unknown as WorkflowResponse}
          productVideo={false}
        />
      </MemoryRouter>
    </QueryClientProvider>,
  );

describe('WorkflowHeaderActions', () => {
  it('puts the edit link in the heading for the owner', () => {
    show(true);

    expect(screen.getByRole('link', { name: 'Edit workflow' })).toHaveAttribute(
      'href',
      '/workflows/w1/edit',
    );
  });

  it('adds nothing for another member', () => {
    show(false);

    expect(screen.queryByRole('link')).not.toBeInTheDocument();
  });
});
