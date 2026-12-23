import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { Skeleton } from './Skeleton';

describe('Skeleton', () => {
  it.each(['text', 'row', 'card'] as const)(
    'repeats the %s shape and hides it from assistive technology',
    (shape) => {
      const { container } = render(<Skeleton shape={shape} count={3} />);

      const placeholders = [...container.children];
      expect(placeholders).toHaveLength(3);
      for (const placeholder of placeholders) {
        expect(placeholder).toHaveClass(`fc-skeleton--${shape}`);
        expect(placeholder).toHaveAttribute('aria-hidden', 'true');
      }
    },
  );
});
