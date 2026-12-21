import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { PageContainer, type PageTemplateVariant } from './PageContainer';

describe('PageContainer', () => {
  it.each<PageTemplateVariant>(['launchpad', 'directory', 'detail', 'settings', 'full'])(
    'applies template class and data-template for %s',
    (variant) => {
      const { container } = render(
        <PageContainer variant={variant}>
          <p>Content</p>
        </PageContainer>,
      );

      const root = container.firstElementChild;
      expect(root).toHaveClass('page-container', `page-container--${variant}`);
      expect(root).toHaveAttribute('data-template', variant);
      expect(screen.getByText('Content')).toBeInTheDocument();
    },
  );

  it('merges custom className and supports section tag', () => {
    const { container } = render(
      <PageContainer variant="settings" as="section" className="custom-hub">
        <span>Settings</span>
      </PageContainer>,
    );

    const root = container.firstElementChild;
    expect(root?.tagName).toBe('SECTION');
    expect(root).toHaveClass('page-container', 'page-container--settings', 'custom-hub');
  });
});
