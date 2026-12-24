import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { DriveRedirect } from './DriveRedirect';

function Readout() {
  const location = useLocation();
  const navigate = useNavigate();
  return (
    <>
      <output data-testid="location">{`${location.pathname}${location.search}`}</output>
      <button type="button" onClick={() => navigate(-1)}>
        Back
      </button>
    </>
  );
}

function show(address: string) {
  render(
    <MemoryRouter initialEntries={['/before', address]} initialIndex={1}>
      <Routes>
        <Route path="/drive" element={<DriveRedirect />} />
        <Route path="*" element={null} />
      </Routes>
      <Readout />
    </MemoryRouter>,
  );
}

describe('former Drive addresses', () => {
  it.each([
    ['/drive', '/assets'],
    ['/drive?tab=memory', '/assets?tab=history'],
    ['/drive?tab=items', '/assets'],
  ])('replaces %s with %s, so Back leaves the library', async (from, to) => {
    const user = userEvent.setup();
    show(from);
    expect(screen.getByTestId('location').textContent).toBe(to);

    await user.click(screen.getByRole('button', { name: 'Back' }));

    expect(screen.getByTestId('location').textContent).toBe('/before');
  });
});
