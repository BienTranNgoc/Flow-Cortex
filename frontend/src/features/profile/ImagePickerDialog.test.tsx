import { setToken } from '@flow-cortex/api-client';
import { within } from '@testing-library/react';
import { renderRoute, stubApi, type FakeReply } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { ImagePickerDialog } from './ImagePickerDialog';

describe('ImagePickerDialog', () => {
  let restoreDialog: () => void;

  beforeEach(() => {
    restoreDialog = stubModalDialog();
    setToken('t', true);
  });
  afterEach(() => {
    restoreDialog();
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('holds the earlier uploads in a busy region with a hidden label, and no bare loading sentence', () => {
    stubApi({
      'GET /api/v1/profile/images/avatar/originals': () => new Promise<FakeReply>(() => {}),
    });
    renderRoute(
      '/',
      '/',
      <ImagePickerDialog
        open
        title="Choose your photo"
        slot="avatar"
        aspect={1}
        cropShape="round"
        maxWidth={512}
        maxHeight={512}
        onClose={() => {}}
      />,
    );

    const dialog = document.querySelector('dialog') as HTMLDialogElement;
    const busy = dialog.querySelector<HTMLElement>('[aria-busy="true"]');
    expect(busy).not.toBeNull();
    expect(within(busy as HTMLElement).getByText('Loading…')).toHaveClass('visually-hidden');
    expect(busy?.querySelector('.skeleton-row')).not.toBeNull();
    expect(dialog.querySelectorAll('output')).toHaveLength(0);
  });
});
