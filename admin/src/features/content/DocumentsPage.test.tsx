import { setToken, type ContentDocumentSummary } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import i18n from '../../lib/i18n';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { DocumentsPage } from './DocumentsPage';
import { documentStatus } from './documentStatus';

const LIST_PATH = 'GET /api/v1/admin/content/documents';

function summary(overrides: Partial<ContentDocumentSummary> = {}): ContentDocumentSummary {
  return {
    slug: 'legal-terms',
    title: { vi: 'Điều khoản dịch vụ', en: 'Terms of service' },
    sectionTypes: ['legalDoc'],
    publicHistory: true,
    minSections: 1,
    maxSections: 1,
    draftVersion: 2,
    publishedVersion: 2,
    draftUpdatedAt: '2026-12-20T07:00:00Z',
    publishedAt: '2026-12-20T07:00:00Z',
    ...overrides,
  };
}

beforeEach(() => setToken('admin-token-documents', true));
afterEach(async () => {
  setToken(null);
  vi.unstubAllGlobals();
  await i18n.changeLanguage('en');
});

describe('documentStatus', () => {
  it('treats never-published documents as unpublished even when a draft exists', () => {
    expect(documentStatus({ draftVersion: 3, publishedVersion: 0 })).toEqual({
      key: 'unpublished',
      tone: 'muted',
    });
    expect(documentStatus({ draftVersion: 0, publishedVersion: 0 })).toEqual({
      key: 'unpublished',
      tone: 'muted',
    });
  });

  it('marks published documents with a newer draft as draftAhead', () => {
    expect(documentStatus({ draftVersion: 4, publishedVersion: 3 })).toEqual({
      key: 'draftAhead',
      tone: 'warning',
    });
  });

  it('marks published documents matching the draft version as synced', () => {
    expect(documentStatus({ draftVersion: 2, publishedVersion: 2 })).toEqual({
      key: 'synced',
      tone: 'success',
    });
  });
});

describe('DocumentsPage', () => {
  it('renders the Status column in priority order for unpublished, draft-ahead, and synced documents', async () => {
    stubApi({
      [LIST_PATH]: {
        status: 200,
        body: [
          summary({ slug: 'legal-refund', title: { vi: 'Hoàn tiền', en: 'Refund' }, draftVersion: 1, publishedVersion: 0 }),
          summary({ slug: 'legal-terms', title: { vi: 'Điều khoản', en: 'Terms' }, draftVersion: 4, publishedVersion: 3 }),
          summary({ slug: 'legal-privacy', title: { vi: 'Bảo mật', en: 'Privacy' }, draftVersion: 2, publishedVersion: 2 }),
        ],
      },
    });
    renderRoute('/content/documents', '/content/documents', <DocumentsPage />);

    const table = await screen.findByRole('table');
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows[0]).toHaveTextContent('Unpublished');
    expect(rows[1]).toHaveTextContent('New draft');
    expect(rows[2]).toHaveTextContent('Synced');
  });
});
