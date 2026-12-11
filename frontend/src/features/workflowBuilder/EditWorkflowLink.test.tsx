import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { EditWorkflowLink } from './EditWorkflowLink';

const show = (workflow: { id: string; owned: boolean }) =>
  render(
    <MemoryRouter>
      <EditWorkflowLink workflow={workflow} />
    </MemoryRouter>,
  );

describe('EditWorkflowLink', () => {
  it('links the owner to the editor of the workflow', () => {
    show({ id: 'w1', owned: true });

    expect(screen.getByRole('link', { name: 'Edit workflow' })).toHaveAttribute(
      'href',
      '/workflows/w1/edit',
    );
  });

  it('shows no link to another member', () => {
    show({ id: 'w1', owned: false });

    expect(screen.queryByRole('link')).not.toBeInTheDocument();
  });

  it('follows ownership, not visibility', () => {
    // Visibility is not an input: a public workflow the viewer owns shows the link, a private one
    // owned by someone else does not.
    const publicOwned = show({ id: 'public-mine', owned: true });
    expect(screen.getByRole('link', { name: 'Edit workflow' })).toHaveAttribute(
      'href',
      '/workflows/public-mine/edit',
    );
    publicOwned.unmount();

    show({ id: 'private-theirs', owned: false });
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
  });
});
