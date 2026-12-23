import { describe, expect, it } from 'vitest';
import { cn } from './cn';

describe('cn', () => {
  it('omits falsy values and resolves conditional objects and arrays', () => {
    expect(cn('flex', false, null, undefined, '', { 'items-center': true, hidden: false }, ['gap-2'])).toBe(
      'flex items-center gap-2',
    );
  });

  it('lets the later conflicting Tailwind utility win deterministically', () => {
    expect(cn('px-2 py-1 text-sm rounded-sm', 'px-4 text-base rounded-lg')).toBe(
      'py-1 px-4 text-base rounded-lg',
    );
    expect(cn('bg-red-500 text-white', 'bg-blue-500')).toBe('text-white bg-blue-500');
  });

  it('returns an empty string when every input is empty or falsy', () => {
    expect(cn(false, null, undefined, '')).toBe('');
  });
});
