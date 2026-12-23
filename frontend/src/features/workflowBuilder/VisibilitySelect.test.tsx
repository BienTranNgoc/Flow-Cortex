import { fireEvent, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { VisibilitySelect } from './VisibilitySelect';

const PATH = '/api/v1/workflows/w1/visibility';

function open() {
  return renderRoute(
    '/',
    '/',
    <VisibilitySelect workflowId="w1" visibility="private" expiresAt={null} />,
  );
}

const apply = () => userEvent.click(screen.getByRole('button', { name: 'Apply' }));
const expiryField = () => screen.getByLabelText('Link expires (optional)');

describe('visibility select', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('sends only the visibility when the owner picks Public', async () => {
    const calls = stubApi({ [`PATCH ${PATH}`]: { status: 200, body: { visibility: 'public' } } });
    open();

    await userEvent.click(screen.getByRole('radio', { name: /Public/ }));
    await apply();

    expect(await screen.findByText('Visibility saved.')).toBeInTheDocument();
    expect(calls.filter((call) => call.method === 'PATCH').map((call) => call.body)).toEqual([
      { visibility: 'public' },
    ]);
  });

  it('refuses an expiry in the past without a request', async () => {
    const calls = stubApi({});
    open();

    await userEvent.click(screen.getByRole('radio', { name: /Unlisted/ }));
    fireEvent.change(expiryField(), { target: { value: '2000-01-01T00:00' } });
    await apply();

    expect(await screen.findByText('Choose a time in the future.')).toBeInTheDocument();
    expect(expiryField()).toHaveAttribute('aria-invalid', 'true');
    expect(calls).toHaveLength(0);
  });

  it('shows the server text beside the expiry and the stored choice again on a 422', async () => {
    stubApi({
      [`PATCH ${PATH}`]: {
        status: 422,
        body: { status: 422, errors: { expiresAt: 'Expiry is more than a year away' } },
      },
    });
    open();

    await userEvent.click(screen.getByRole('radio', { name: /Unlisted/ }));
    fireEvent.change(expiryField(), { target: { value: '2099-01-01T00:00' } });
    await apply();

    expect(await screen.findByText('Expiry is more than a year away')).toBeInTheDocument();
    expect(expiryField()).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByRole('radio', { name: /Private/ })).toBeChecked();
  });

  it('asks for no expiry in words the server can tell from silence when the date is cleared', async () => {
    const calls = stubApi({ [`PATCH ${PATH}`]: { status: 200, body: { visibility: 'unlisted' } } });
    renderRoute(
      '/',
      '/',
      <VisibilitySelect workflowId="w1" visibility="unlisted" expiresAt="2099-01-01T00:00:00Z" />,
    );

    fireEvent.change(expiryField(), { target: { value: '' } });
    await apply();

    expect(await screen.findByText('Visibility saved.')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'PATCH')?.body).toEqual({
      visibility: 'unlisted',
      expiresAt: null,
    });
  });

  it('sends nothing when the choice is unchanged', async () => {
    const calls = stubApi({});
    open();

    await apply();

    expect(calls).toHaveLength(0);
  });
});
