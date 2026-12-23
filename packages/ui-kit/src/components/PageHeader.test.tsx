import { createRef } from 'react';
import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { PageHeader } from './PageHeader';

describe('PageHeader', () => {
  it.each(['page', 'compact', 'hero'] as const)(
    'has one h1 that can take the focus but is no tab stop, size %s',
    (size) => {
      const ref = createRef<HTMLHeadingElement>();
      render(
        <PageHeader
          ref={ref}
          size={size}
          title="Pottery studio"
          lede="Every line, checked by you."
          leading={<a href="/">Home</a>}
          meta="Waiting for approval"
          actions={<button type="button">Stop the run</button>}
        />,
      );

      const headings = screen.getAllByRole('heading', { level: 1 });
      expect(headings).toEqual([ref.current]);
      expect(ref.current).toHaveAccessibleName('Pottery studio');
      expect(ref.current).toHaveAttribute('tabindex', '-1');

      ref.current?.focus();
      expect(ref.current).toHaveFocus();
    },
  );
});
