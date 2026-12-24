import { act, renderHook, waitFor } from '@testing-library/react';
import { useAttachments } from './useAttachments';

const { requestUpload, uploadFile } = vi.hoisted(() => ({
  requestUpload: vi.fn(),
  uploadFile: vi.fn(),
}));
vi.mock('../../workflow/useWorkflows', () => ({
  useCreateUploadMutation: () => ({ mutateAsync: requestUpload }),
}));
vi.mock('../../workflow/uploadFile', () => ({ uploadFile }));

describe('useAttachments', () => {
  it('uploads WebP bytes named .png as WebP and keeps the picked name on show', async () => {
    const headers = { 'Content-Type': 'image/webp' };
    requestUpload.mockResolvedValue({ uploadId: 'up-1', url: 'http://store/up-1', headers });
    uploadFile.mockResolvedValue(undefined);
    const picked = new File(['RIFF1234WEBPVP8 '], 'cup.png', { type: 'image/png' });
    const { result } = renderHook(() => useAttachments(1));

    act(() => result.current.add([picked]));

    await waitFor(() =>
      expect(result.current.ready).toEqual([{ uploadId: 'up-1', fileName: 'cup.png' }]),
    );
    expect(requestUpload).toHaveBeenCalledWith({ fileName: 'cup.webp', size: picked.size });
    expect(uploadFile).toHaveBeenCalledWith(
      'http://store/up-1',
      picked,
      headers,
      expect.any(Function),
    );
  });
});
