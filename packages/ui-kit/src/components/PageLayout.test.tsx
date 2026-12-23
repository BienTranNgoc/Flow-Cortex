import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { PageLayout } from './PageLayout';

describe('PageLayout', () => {
  it('scrolls as an ordinary page by default', () => {
    render(<PageLayout>Content</PageLayout>);

    const page = screen.getByText('Content');
    expect(page).toHaveAttribute('data-page-mode', 'scroll');
    expect(page).toHaveClass('fc-page--page');
  });

  it('marks a work screen for the shell', () => {
    render(
      <PageLayout width="full" mode="workspace">
        Content
      </PageLayout>,
    );

    const page = screen.getByText('Content');
    expect(page).toHaveAttribute('data-page-mode', 'workspace');
    expect(page).toHaveClass('fc-page--full');
  });
});
