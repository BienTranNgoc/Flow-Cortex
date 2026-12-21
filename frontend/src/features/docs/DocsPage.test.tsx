import { render, screen, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation, useNavigationType } from 'react-router-dom';
import i18n from '../../lib/i18n';
import { DocsPage } from './DocsPage';

function Where() {
  const { pathname, search } = useLocation();
  const type = useNavigationType();
  return (
    <output data-testid="where" data-nav={type}>
      {pathname + search}
    </output>
  );
}

function renderDocs(initialEntries: string[]) {
  return render(
    <MemoryRouter initialEntries={initialEntries} initialIndex={initialEntries.length - 1}>
      <Routes>
        <Route path="/docs" element={<DocsPage />} />
        <Route path="/docs/api" element={<DocsPage initialTab="api" />} />
        <Route path="/docs/guides" element={<DocsPage initialTab="guides" />} />
      </Routes>
      <Where />
    </MemoryRouter>,
  );
}

describe('DocsPage', () => {
  it('marks the overview tab and links its contents without adding a main landmark', () => {
    renderDocs(['/docs']);

    expect(screen.getByRole('heading', { level: 1, name: 'How FlowCortex works' })).toBeInTheDocument();
    const tabs = within(screen.getByRole('navigation', { name: 'Documentation sections' }));
    expect(tabs.getByRole('link', { name: 'Overview' })).toHaveAttribute('aria-current', 'page');
    expect(within(screen.getByRole('navigation', { name: 'On this page' })).getByRole('link', {
      name: 'Terms and legal',
    })).toHaveAttribute('href', '/legal');
    expect(screen.queryByRole('main')).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: 'Overview' })).toBeInTheDocument();
  });

  it('keeps the Overview links to the guides and the API reference', () => {
    renderDocs(['/docs']);

    expect(screen.getByRole('link', { name: /Read a guided walk-through/ })).toHaveAttribute('href', '/docs/guides');
    expect(screen.getByRole('link', { name: /Browse the HTTP API/ })).toHaveAttribute('href', '/docs/api');
  });

  it('shows the section its route names', () => {
    renderDocs(['/docs/api']);

    expect(screen.getByRole('heading', { level: 2, name: 'API Reference' })).toBeInTheDocument();
    const tabs = within(screen.getByRole('navigation', { name: 'Documentation sections' }));
    expect(tabs.getByRole('link', { name: 'API Reference' })).toHaveAttribute('aria-current', 'page');
    const contents = within(screen.getByRole('navigation', { name: 'On this page' }));
    expect(contents.getByRole('link', { name: 'Error responses (RFC 9457)' })).toHaveAttribute('href', '#errors');
    expect(screen.getByRole('heading', { name: 'Error responses (RFC 9457)' })).toHaveAttribute('id', 'errors');
  });

  it('sends an old ?tab=api address to /docs/api and replaces the history entry', () => {
    renderDocs(['/before', '/docs?tab=api']);

    const where = screen.getByTestId('where');
    expect(where).toHaveTextContent(/^\/docs\/api$/);
    expect(where).toHaveAttribute('data-nav', 'REPLACE');
    expect(screen.getByRole('heading', { level: 2, name: 'API Reference' })).toBeInTheDocument();
  });

  it('sends an old ?tab=guides address to /docs/guides', () => {
    renderDocs(['/before', '/docs?tab=guides']);

    const where = screen.getByTestId('where');
    expect(where).toHaveTextContent(/^\/docs\/guides$/);
    expect(where).toHaveAttribute('data-nav', 'REPLACE');
    expect(screen.getByRole('heading', { level: 2, name: 'Guides' })).toBeInTheDocument();
  });

  describe('in Vietnamese', () => {
    beforeEach(async () => {
      await i18n.changeLanguage('vi');
    });
    afterEach(async () => {
      await i18n.changeLanguage('en');
    });

    it('renders the header, overview and section navigation', () => {
      renderDocs(['/docs']);

      expect(screen.getByRole('heading', { level: 1, name: 'Tài liệu & API' })).toBeInTheDocument();
      expect(screen.getByRole('navigation', { name: 'Các mục tài liệu' })).toBeInTheDocument();
      expect(screen.getByRole('heading', { level: 2, name: 'Tổng quan' })).toBeInTheDocument();
      expect(screen.getByRole('link', { name: 'Đọc hướng dẫn từng bước →' })).toHaveAttribute(
        'href',
        '/docs/guides',
      );
    });
  });
});
