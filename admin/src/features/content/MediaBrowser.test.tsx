import { setToken } from '@flow-cortex/api-client';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ADMIN_ME, renderRoute, settled, staffMe, stubApi } from '../../test/fakeApi';
import { MediaLibraryPage } from './MediaLibraryPage';
import { MediaPicker } from './MediaPicker';

const ME = 'GET /api/v1/auth/me';
const MEDIA = 'GET /api/v1/admin/content/media';
const EMPTY_MEDIA = { status: 200, body: { items: [], page: 0, size: 24, total: 0 } };

beforeEach(() => {
  setToken('admin-token-media', true);
  Object.defineProperty(HTMLDialogElement.prototype, 'showModal', {
    configurable: true,
    value(this: HTMLDialogElement) {
      this.setAttribute('open', '');
    },
  });
  Object.defineProperty(HTMLDialogElement.prototype, 'close', {
    configurable: true,
    value(this: HTMLDialogElement) {
      this.removeAttribute('open');
      this.dispatchEvent(new Event('close'));
    },
  });
});

afterEach(() => {
  setToken(null);
  vi.unstubAllGlobals();
});

describe('Media upload permission', () => {
  it('reaches the upload button by keyboard without focusing the hidden file input', async () => {
    stubApi({ [ME]: { status: 200, body: ADMIN_ME }, [MEDIA]: EMPTY_MEDIA });
    const user = userEvent.setup();
    renderRoute('/content/media', '/content/media', <MediaLibraryPage />);

    const upload = await screen.findByRole('button', { name: '+ Upload file' });
    await user.tab();
    expect(screen.getByRole('combobox')).toHaveFocus();
    await user.tab();
    expect(upload).toHaveFocus();
  });

  it('hides the upload button on MediaLibraryPage when the caller only holds content.media.view', async () => {
    stubApi({
      [ME]: { status: 200, body: staffMe('VIEWER', ['content.media.view']) },
      [MEDIA]: EMPTY_MEDIA,
    });
    const { queryClient } = renderRoute('/content/media', '/content/media', <MediaLibraryPage />);
    await settled(queryClient);

    expect(screen.queryByRole('button', { name: '+ Upload file' })).not.toBeInTheDocument();
  });

  it('respects canUpload in MediaPicker as well', async () => {
    stubApi({ [MEDIA]: EMPTY_MEDIA });
    const first = renderRoute(
      '/',
      '/',
      <MediaPicker canUpload={true} onPick={() => undefined} onClose={() => undefined} />,
    );
    expect(await screen.findByRole('button', { name: '+ Upload file' })).toBeInTheDocument();
    first.unmount();

    const second = renderRoute(
      '/',
      '/',
      <MediaPicker canUpload={false} onPick={() => undefined} onClose={() => undefined} />,
    );
    await settled(second.queryClient);
    expect(screen.queryByRole('button', { name: '+ Upload file' })).not.toBeInTheDocument();
  });
});
