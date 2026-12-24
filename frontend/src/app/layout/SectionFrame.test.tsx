import { render, screen, within } from '@testing-library/react';
import { MemoryRouter, Outlet, Route, Routes, useOutletContext } from 'react-router-dom';
import { SectionFrame } from './SectionFrame';

vi.mock('../useFeatures', () => ({ useFeatures: () => ({ drive: false, trash: false }) }));

function Preferences() {
  return <p>{useOutletContext<string>()}</p>;
}

describe('SectionFrame', () => {
  it('marks the open settings page and hands the outer context to it', () => {
    render(
      <MemoryRouter initialEntries={['/notifications/preferences']}>
        <Routes>
          <Route element={<Outlet context="from the layout" />}>
            <Route element={<SectionFrame section="settings" />}>
              <Route path="/notifications/preferences" element={<Preferences />} />
            </Route>
          </Route>
        </Routes>
      </MemoryRouter>,
    );

    expect(screen.getByText('from the layout')).toBeInTheDocument();
    const menu = screen.getByRole('navigation', { name: 'Settings' });
    const current = within(menu)
      .getAllByRole('link')
      .filter((link) => link.getAttribute('aria-current') === 'page');
    expect(current.map((link) => link.textContent)).toEqual(['Notifications']);
  });
});
