import '@testing-library/jest-dom/vitest';
import i18n from '../lib/i18n';

// The auth frame reads the seasonal look once per page load, which would add a request and a timer
// to whichever test of a file mounts it first. Here the look is settled to default; the tests of
// the hook itself call `vi.unmock`.
vi.mock('../features/auth/useAuthLook', () => ({ useAuthLook: () => null }));

beforeAll(async () => {
  await i18n.changeLanguage('en');
});

Object.assign(URL, {
  revokeObjectURL: vi.fn(),
});

beforeEach(() => {
  // The builder keeps unsaved drafts in sessionStorage; one test's must not reach the next.
  window.sessionStorage.clear();
});

afterEach(() => {
  if (typeof URL.revokeObjectURL !== 'function') {
    URL.revokeObjectURL = vi.fn();
  }
});
