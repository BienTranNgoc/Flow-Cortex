import { cropOutputSize } from '../profile/cropImage';

export const PICTURE_SIDE = 1536;
const JPEG_QUALITY = 0.92;

/**
 * The picture as a JPEG of at most 1,536 px on its long side, on white where it was clear. It has a
 * name of its own, so the member's file name never leaves the browser.
 */
export async function shrinkPicture(file: File): Promise<File> {
  const image = await createImageBitmap(file);
  try {
    const size = cropOutputSize(image, PICTURE_SIDE, PICTURE_SIDE);
    const canvas = document.createElement('canvas');
    canvas.width = size.width;
    canvas.height = size.height;
    const context = canvas.getContext('2d');
    if (!context) throw new Error('The canvas is not available');
    context.fillStyle = '#fff';
    context.fillRect(0, 0, size.width, size.height);
    context.drawImage(image, 0, 0, size.width, size.height);
    const blob = await new Promise<Blob | null>((resolve) => {
      canvas.toBlob(resolve, 'image/jpeg', JPEG_QUALITY);
    });
    if (!blob) throw new Error('The picture could not be encoded');
    return new File([blob], 'picture.jpg', { type: 'image/jpeg' });
  } finally {
    image.close();
  }
}
