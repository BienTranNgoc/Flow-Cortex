import { describe, expect, it } from 'vitest';
import i18n from './i18n';

const NAMESPACES = [
  'workflowBuilder',
  'versions',
  'schedules',
  'batches',
  'runResume',
  'entities',
];

describe('i18n namespaces', () => {
  it.each(['en', 'vi'])('registers the workflow-feature namespaces for %s', (locale) => {
    const registered = Object.keys(i18n.options.resources?.[locale]?.translation ?? {});

    expect(registered).toEqual(expect.arrayContaining(NAMESPACES));
  });
});
