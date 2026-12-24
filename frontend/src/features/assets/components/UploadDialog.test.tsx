import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { FakeXhr } from '../../../test/fakeXhr';
import { stubModalDialog } from '../../../test/modalDialog';
import { AssetsPage } from '../AssetsPage';
import { assetItem, callsTo, listBody, ok, renderAt, stubAssetApi, USAGE } from '../assetFixtures';
import { clearUploads } from '../uploadQueue';

const MB = 1024 * 1024;
const GRANT = '/api/v1/assets/uploads';
const LIST = '/api/v1/assets';
let restoreDialog: () => void;

beforeEach(() => {
  restoreDialog = stubModalDialog();
  FakeXhr.instances.length = 0;
  vi.stubGlobal('XMLHttpRequest', FakeXhr);
});

afterEach(() => {
  clearUploads();
  restoreDialog();
  vi.unstubAllGlobals();
});

/** A file that claims `size` bytes without holding them. */
function file(name: string, size: number) {
  const made = new File(['x'], name);
  Object.defineProperty(made, 'size', { value: size });
  return made;
}

function stub(extra: Parameters<typeof stubAssetApi>[0] = {}) {
  return stubAssetApi({
    [`GET ${LIST}`]: ok(listBody([assetItem(1)])),
    [`POST ${GRANT}`]: {
      status: 201,
      body: { uploadId: 'u1', url: 'http://store/u1', headers: {} },
    },
    [`POST ${LIST}`]: { status: 201, body: assetItem(2) },
    ...extra,
  });
}

async function openDialog() {
  const user = userEvent.setup();
  renderAt('/assets', <AssetsPage />);
  await screen.findByRole('link', { name: 'Asset 1' });
  const opener = screen.getByRole('button', { name: 'Upload' });
  await user.click(opener);
  const dialog = screen.getByRole('dialog', { name: 'Upload to Library' });
  return { user, opener, dialog, input: within(dialog).getByLabelText('Choose files') };
}

describe('UploadDialog', () => {
  it('focuses the file field, and returns focus to Upload after Cancel and after Escape', async () => {
    stub();
    const { user, opener, dialog, input } = await openDialog();

    expect(input).toHaveFocus();
    expect(within(dialog).getByText(/PDF, DOCX, PPTX: 20 MB/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(opener).toHaveFocus();

    await user.click(opener);
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(opener).toHaveFocus();
  });

  it('marks a file that is too big or of a wrong type and offers to send the rest', async () => {
    const calls = stub();
    const { dialog, input } = await openDialog();

    fireEvent.change(input, {
      target: {
        files: [
          file('a.jpg', 4 * MB),
          file('film.mp4', 2400 * MB),
          file('trang.html', 10),
          file('e.pdf', 0),
        ],
      },
    });

    expect(
      within(dialog).getByText('Video is 2.3 GB, the limit is 500 MB. Nothing was uploaded.'),
    ).toBeInTheDocument();
    expect(
      within(dialog).getByText('The Library does not take this file type.'),
    ).toBeInTheDocument();
    expect(within(dialog).getByText('The file is empty.')).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Upload 1 file' })).toBeEnabled();
    expect(callsTo(calls, 'POST', GRANT)).toHaveLength(0);
  });

  it('takes dropped files and counts them against the storage left until one is removed', async () => {
    stub({
      'GET /api/v1/assets/usage': ok({
        ...USAGE,
        uploads: { usedBytes: 100 * MB, maxBytes: 200 * MB },
      }),
    });
    const { user, dialog } = await openDialog();
    await screen.findByRole('meter');

    fireEvent.drop(within(dialog).getByText('or drop them here'), {
      dataTransfer: { files: [file('a.mp4', 60 * MB), file('b.mp4', 60 * MB)] },
    });

    expect(
      within(dialog).getByText('40 MB left for uploads, this file is 60 MB.'),
    ).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Remove a.mp4' }));
    expect(within(dialog).queryByText(/left for uploads/)).not.toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Upload 1 file' })).toBeEnabled();
  });
});

describe('UploadDialog drops', () => {
  it('chooses a file dropped on the backdrop and never lets the browser open it', async () => {
    stub();
    const { user, dialog } = await openDialog();
    const dataTransfer = { files: [file('a.mp4', MB)] };

    // `fireEvent` answers false when the default, opening the file, was prevented.
    expect(fireEvent.dragOver(dialog, { dataTransfer })).toBe(false);
    expect(fireEvent.drop(dialog, { dataTransfer })).toBe(false);
    expect(within(dialog).getByText('a.mp4')).toBeInTheDocument();
    expect(fireEvent.drop(document.body, { dataTransfer })).toBe(false);

    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(fireEvent.drop(document.body, { dataTransfer })).toBe(true);
  });
});

describe('UploadPanel', () => {
  it('shows progress, then saving, then done, and announces the file without percentages', async () => {
    const calls = stub();
    const { user, opener, dialog, input } = await openDialog();
    await user.upload(input, [new File(['0123456789'], 'clip.mp4', { type: 'video/mp4' })]);
    await user.click(within(dialog).getByRole('button', { name: 'Upload 1 file' }));

    expect(opener).toHaveFocus();
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    FakeXhr.instances[0]!.progress(5, 10);
    expect(await screen.findByText('Sending 50% · 5 B of 10 B')).toBeInTheDocument();
    expect(screen.getByRole('progressbar', { name: 'clip.mp4' })).toHaveAttribute(
      'aria-valuenow',
      '50',
    );
    expect(screen.queryByText(/clip.mp4 saved/)).not.toBeInTheDocument();
    const reads = callsTo(calls, 'GET', LIST).length;

    FakeXhr.instances[0]!.respond(200);

    expect(await screen.findByText('clip.mp4 saved to Library')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open clip.mp4' })).toHaveAttribute(
      'href',
      '/assets/a2',
    );
    await waitFor(() => expect(callsTo(calls, 'GET', LIST).length).toBeGreaterThan(reads));
    await user.click(screen.getByRole('button', { name: 'Hide clip.mp4' }));
    expect(screen.queryByRole('list', { name: 'Uploads' })).not.toBeInTheDocument();
    expect(opener).toHaveFocus();
  });

  it('keeps an upload running while the result history is shown', async () => {
    stub({ 'GET /api/v1/features': ok({ drive: true }) });
    const { user, dialog, input } = await openDialog();
    await user.upload(input, [new File(['0123456789'], 'clip.mp4', { type: 'video/mp4' })]);
    await user.click(within(dialog).getByRole('button', { name: 'Upload 1 file' }));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));

    await user.click(screen.getByRole('tab', { name: 'Result history' }));
    expect(screen.queryByRole('list', { name: 'Uploads' })).not.toBeInTheDocument();
    FakeXhr.instances[0]!.progress(5, 10);
    await user.click(screen.getByRole('tab', { name: 'Files' }));

    expect(await screen.findByText('Sending 50% · 5 B of 10 B')).toBeInTheDocument();
    FakeXhr.instances[0]!.respond(200);
    expect(await screen.findByText('clip.mp4 saved to Library')).toBeInTheDocument();
  });

  it('shows why a file failed, with Try again and Discard', async () => {
    stub();
    const { user, dialog, input } = await openDialog();
    await user.upload(input, [new File(['0123456789'], 'clip.mp4', { type: 'video/mp4' })]);
    await user.click(within(dialog).getByRole('button', { name: 'Upload 1 file' }));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));

    FakeXhr.instances[0]!.progress(7, 10);
    FakeXhr.instances[0]!.failNetwork();

    const reason =
      'Stopped at 70%, connection lost. The file is not in the Library. Trying again starts over.';
    expect(await screen.findByText(reason)).toBeInTheDocument();
    expect(screen.getByText(`clip.mp4: ${reason}`)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Try again with clip.mp4' }));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(2));
    await user.click(screen.getByRole('button', { name: 'Cancel clip.mp4' }));
    expect(screen.queryByRole('list', { name: 'Uploads' })).not.toBeInTheDocument();
  });
});
