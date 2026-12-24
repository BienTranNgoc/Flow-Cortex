import { setToken, type WorkflowResponse } from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import i18n from '../../../lib/i18n';
import { renderRoute, stubApi, type Handler, type RecordedCall } from '../../../test/fakeApi';
import { FakeXhr } from '../../../test/fakeXhr';
import { stubModalDialog } from '../../../test/modalDialog';
import { WorkflowDetailPage } from '../WorkflowDetailPage';
import { AD_VIDEO_FILM_WORKFLOW_ID } from './adVideoSchemas';

// These tests look for the start form's own alert and Retry; the reviews below it are tested on their own.
vi.mock('../reviews/WorkflowReviews', () => ({ WorkflowReviews: () => null }));

const AD_VIDEO_ID = '9aa35334-b672-4b6c-93e8-1a4c2cc14301';

const AD_VIDEO: WorkflowResponse = {
  id: AD_VIDEO_ID,
  name: 'Ad Video',
  visibility: 'public',
  available: true,
  allowFork: false,
  generateInsight: false,
  forkCount: 0,
  bookmarked: false,
  owned: false,
  startInput: 'upload',
  inputFields: [],
  steps: [
    { id: 's1', stepOrder: 1, name: 'Generate script', type: 'provider-script', mode: 'remote' },
  ],
};

const GRANT = {
  uploadId: 'up-1',
  url: 'http://localhost:9000/flowcortex-uploads/u/up-1?X-Amz-Signature=abc',
  method: 'PUT',
  headers: { 'Content-Type': 'image/png' },
  expiresAt: '2026-10-11T10:15:00Z',
  maxBytes: 10_485_760,
};

const CATALOG = {
  templates: [
    {
      id: 'showroom-v1',
      version: 1,
      estimatedCredits: 700,
      maxProductImages: 3,
      requiredRoles: ['product'],
      optionalRoles: ['background'],
      available: true,
    },
    {
      id: 'mc-v1',
      version: 1,
      estimatedCredits: 1060,
      maxProductImages: 3,
      requiredRoles: ['product', 'mc'],
      optionalRoles: ['background'],
      available: false,
    },
  ],
  mcPresets: [
    {
      id: 'mc-nu-tre',
      voiceGender: 'female',
      imageUrl: '/api/v1/ad-videos/presets/mc/mc-nu-tre',
    },
    {
      id: 'mc-nam-nang-dong',
      voiceGender: 'male',
      imageUrl: '/api/v1/ad-videos/presets/mc/mc-nam-nang-dong',
    },
  ],
  backgroundPresets: [
    {
      id: 'bg-studio-minimal',
      imageUrl: '/api/v1/ad-videos/presets/backgrounds/bg-studio-minimal',
    },
    { id: 'bg-warm-wood', imageUrl: '/api/v1/ad-videos/presets/backgrounds/bg-warm-wood' },
  ],
};

const TEMPLATES_ROUTE = { 'GET /api/v1/ad-videos/templates': { status: 200, body: CATALOG } };

function image(name: string, size = 10) {
  const picked = new File(['0123456789'], name);
  Object.defineProperty(picked, 'size', { value: size });
  Object.defineProperty(picked, 'type', { value: 'image/png' });
  return picked;
}

function renderForm(routes: Record<string, Handler> = {}) {
  const calls = stubApi({
    ...TEMPLATES_ROUTE,
    'GET /api/v1/workflows': { status: 200, body: [AD_VIDEO] },
    'GET /api/v1/capabilities': {
      status: 200,
      body: {
        mediaEnabled: true,
        adVideoEnabled: true,
        adVideoWorkflowId: AD_VIDEO_ID,
      },
    },
    [`GET /api/v1/workflows/${AD_VIDEO_ID}`]: { status: 200, body: AD_VIDEO },
    'POST /api/v1/uploads': { status: 201, body: GRANT },
    'POST /api/v1/ad-videos/input-checks': { status: 200, body: { status: 'skipped', issues: [] } },
    'POST /api/v1/ad-videos/runs': { status: 200, body: { id: 'r1', status: 'running' } },
    ...routes,
  });
  renderRoute(
    '/workflows/:id',
    `/workflows/${AD_VIDEO_ID}`,
    <WorkflowDetailPage />,
    <Route path="/runs/r1" element={<p>Ad video run r1</p>} />,
  );
  return calls;
}

function sent(calls: RecordedCall[]) {
  return calls.filter((call) => call.method !== 'GET' && call.path !== '/api/v1/ad-videos/input-checks');
}

async function enterShowroom(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: /Product showroom/ }));
  await screen.findByLabelText('Product name *');
}

async function fillRequired(user: ReturnType<typeof userEvent.setup>) {
  await enterShowroom(user);
  await user.type(screen.getByLabelText('Product name *'), 'Bình giữ nhiệt');
  await user.type(screen.getByLabelText('Description *'), 'Giữ nhiệt 12 tiếng');
  await user.upload(screen.getByLabelText(/Product image/), [image('front.png')]);
}

describe('AdVideoStartForm', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
    setToken('t', false);
    FakeXhr.instances.length = 0;
    vi.stubGlobal('XMLHttpRequest', FakeXhr);
    vi.stubGlobal('scrollTo', vi.fn());
  });
  afterEach(() => {
    restoreDialog();
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('waits for confirmation after an image warning and reuses the uploaded image', async () => {
    const user = userEvent.setup();
    const calls = renderForm({
      'POST /api/v1/ad-videos/input-checks': {
        status: 200,
        body: { status: 'warning', issues: [{ target: 'product_1', code: 'product_unclear' }] },
      },
    });
    await fillRequired(user);
    await user.click(screen.getByRole('button', { name: 'Create video' }));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    act(() => FakeXhr.instances[0]!.respond(200));
    const dialog = await screen.findByRole('dialog', { name: /image to review/ });
    expect(calls.filter((call) => call.path === '/api/v1/ad-videos/runs')).toHaveLength(0);
    await user.click(within(dialog).getByRole('button', { name: 'Continue anyway' }));
    await screen.findByText('Ad video run r1');
    expect(calls.filter((call) => call.path === '/api/v1/uploads')).toHaveLength(1);
    expect(calls.filter((call) => call.path === '/api/v1/ad-videos/runs')).toHaveLength(1);
  });

  /** Grants up-1, up-2, … and answers the first `codes.length` input checks with one blocking issue each. */
  function blockedChecks(...codes: string[]): Record<string, Handler> {
    let grants = 0;
    return {
      'POST /api/v1/uploads': () => ({
        status: 201,
        body: { ...GRANT, uploadId: `up-${(grants += 1)}` },
      }),
      'POST /api/v1/ad-videos/input-checks': () => {
        const code = codes.shift();
        return {
          status: 200,
          body: code
            ? { status: 'blocked', issues: [{ target: 'product_1', code }] }
            : { status: 'skipped', issues: [] },
        };
      },
    };
  }

  it('uploads an expired image again and starts exactly one run with the new upload', async () => {
    const user = userEvent.setup();
    const calls = renderForm(blockedChecks('expired_image'));
    await fillRequired(user);
    await user.click(screen.getByRole('button', { name: 'Create video' }));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    act(() => FakeXhr.instances[0]!.respond(200));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(2));
    act(() => FakeXhr.instances[1]!.respond(200));

    await screen.findByText('Ad video run r1');
    const runs = calls.filter((call) => call.path === '/api/v1/ad-videos/runs');
    expect(runs).toHaveLength(1);
    expect(runs[0]!.body).toMatchObject({ uploadIds: ['up-2'] });
  });

  it('shows the message and starts nothing when the new upload has expired too', async () => {
    const user = userEvent.setup();
    const calls = renderForm(blockedChecks('expired_image', 'expired_image'));
    await fillRequired(user);
    await user.click(screen.getByRole('button', { name: 'Create video' }));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    act(() => FakeXhr.instances[0]!.respond(200));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(2));
    act(() => FakeXhr.instances[1]!.respond(200));

    expect(await screen.findByText('front.png has expired. Choose the image again.')).toBeInTheDocument();
    expect(FakeXhr.instances).toHaveLength(2);
    expect(calls.filter((call) => call.path === '/api/v1/ad-videos/runs')).toHaveLength(0);
  });

  it('stops the second upload of an expired image when the member edits the form meanwhile', async () => {
    const user = userEvent.setup();
    const calls = renderForm(blockedChecks('expired_image'));
    await fillRequired(user);
    await user.click(screen.getByRole('button', { name: 'Create video' }));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    act(() => FakeXhr.instances[0]!.respond(200));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(2));
    await user.type(screen.getByLabelText('Product name *'), ' 500ml');
    act(() => FakeXhr.instances[1]!.respond(200));

    await screen.findByRole('button', { name: 'Create video' });
    expect(calls.filter((call) => call.path === '/api/v1/ad-videos/input-checks')).toHaveLength(1);
    expect(calls.filter((call) => call.path === '/api/v1/ad-videos/runs')).toHaveLength(0);
  });

  it('names the accepted formats for an invalid image and does not upload it again by itself', async () => {
    const user = userEvent.setup();
    const calls = renderForm(blockedChecks('invalid_image'));
    await fillRequired(user);
    await user.click(screen.getByRole('button', { name: 'Create video' }));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    act(() => FakeXhr.instances[0]!.respond(200));

    expect(
      await screen.findByText('front.png is not a valid JPG, PNG or WebP image. Choose another image.'),
    ).toBeInTheDocument();
    expect(FakeXhr.instances).toHaveLength(1);
    expect(calls.filter((call) => call.path === '/api/v1/ad-videos/runs')).toHaveLength(0);
  });

  it('renders Step 1 minimalist video cards first, then product inputs on Step 2', async () => {
    const user = userEvent.setup();
    renderForm();

    expect(
      await screen.findByRole('region', { name: 'Choose an ad video format' }),
    ).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Save / })).toBeInTheDocument();
    expect(screen.queryByText('Shared with every member.')).not.toBeInTheDocument();
    expect(screen.queryByText(/credits/)).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Product name *')).not.toBeInTheDocument();

    await enterShowroom(user);
    expect(screen.getByLabelText('Description *')).toBeInTheDocument();
    expect(screen.queryByLabelText('Call to action *')).not.toBeInTheDocument();
    const picker = screen.getByLabelText(/Product image/);
    expect(picker).toHaveAttribute('multiple');
    expect(picker).toHaveAttribute('accept', 'image/jpeg,image/png,image/webp');
    expect(picker).toBeRequired();
  });

  it('supports picking up to 3 images, removing one, and rejecting a 4th', async () => {
    const user = userEvent.setup();
    renderForm();
    await enterShowroom(user);
    const picker = screen.getByLabelText(/Product image/);

    const filenames = ['front.png', 'anh-mu-bao-hiem-royal-chinh-hang-goc-nghieng.png'];
    await user.upload(picker, filenames.map((name) => image(name)));
    for (const name of filenames) {
      expect(screen.getByTitle(name).textContent).toBe(name);
    }
    expect(screen.getByText('2 / 3 photos')).toBeInTheDocument();

    await user.upload(picker, [image('back.png')]);
    expect(screen.getByText('back.png')).toBeInTheDocument();
    expect(screen.getByText('3 / 3 photos')).toBeInTheDocument();

    await user.upload(picker, [image('extra.png')]);
    expect(screen.getByText('3 / 3 photos')).toBeInTheDocument();
    expect(screen.getByText('extra.png')).toBeInTheDocument();
    expect(screen.getByText('exceeds the maximum of 3 photo(s)')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Dismiss image notice' }));
    expect(screen.queryByText('extra.png')).not.toBeInTheDocument();
    expect(screen.getByText('3 / 3 photos')).toBeInTheDocument();
  });

  it('keeps the hidden file input out of the tab order so only the visible picker takes focus', async () => {
    const user = userEvent.setup();
    renderForm();
    await enterShowroom(user);

    expect(screen.getByLabelText(/Product image/)).toHaveAttribute('tabindex', '-1');
  });

  it('shows image upload requirements on hover, touch, and keyboard after adding an image', async () => {
    const user = userEvent.setup();
    renderForm();
    await enterShowroom(user);

    const input = screen.getByLabelText('Product image *');
    await user.upload(input, [image('front.png')]);
    const openFilePicker = vi.spyOn(input, 'click');
    const help = screen.getByRole('button', { name: 'Image upload requirements' });
    const addPhoto = screen.getByRole('button', { name: 'Add photo' });
    const requirements = 'Supports JPG, PNG, or WebP, up to 10 MB each.';
    const note = screen.getByText(requirements);

    expect(note).not.toBeVisible();
    expect(input).toHaveAccessibleDescription(requirements);
    expect(addPhoto).toHaveAccessibleDescription(requirements);

    await user.hover(help);
    expect(note).toBeVisible();
    await user.hover(note);
    expect(note).toBeVisible();
    await user.unhover(note);
    expect(note).not.toBeVisible();

    await user.pointer({ keys: '[TouchA]', target: help });
    expect(help).toHaveAttribute('aria-expanded', 'true');
    expect(note).toBeVisible();
    await user.pointer({ keys: '[TouchA]', target: screen.getByText('1 / 3 photos') });
    expect(note).not.toBeVisible();

    help.focus();
    await user.keyboard('{Enter}');
    expect(note).toBeVisible();
    await user.keyboard(' ');
    expect(note).not.toBeVisible();
    await user.keyboard(' ');
    expect(note).toBeVisible();
    await user.keyboard('{Escape}');
    expect(help).toHaveFocus();
    expect(help).toHaveAttribute('aria-expanded', 'false');
    expect(note).not.toBeVisible();
    expect(openFilePicker).not.toHaveBeenCalled();
  });

  it('ties the image error to the visible picker button', async () => {
    const user = userEvent.setup();
    renderForm();
    await enterShowroom(user);

    await user.type(screen.getByLabelText('Product name *'), 'Bình giữ nhiệt');
    await user.type(screen.getByLabelText('Description *'), 'Giữ nhiệt 12 tiếng');
    await user.click(screen.getByRole('button', { name: 'Create video' }));

    await screen.findByText('Add at least one product image');
    const picker = screen.getByRole('button', { name: /Drag & drop 1–3 photos/ });
    expect(picker).toHaveAccessibleDescription('Add at least one product image');
  });

  it('ties the image error to the Add photo button once a rejected file is chosen', async () => {
    const user = userEvent.setup();
    renderForm();
    await enterShowroom(user);

    await user.upload(screen.getByLabelText(/Product image/), [image('holiday.avi')]);

    expect(await screen.findByRole('button', { name: /Drag & drop|Choose photos/i })).toHaveAccessibleDescription(
      /holiday\.avi.*unsupported format/,
    );
  });

  it('asks for at least one product image when Start is pressed without one', async () => {
    const user = userEvent.setup();
    const calls = renderForm();
    await enterShowroom(user);

    await user.type(screen.getByLabelText('Product name *'), 'Bình giữ nhiệt');
    await user.type(screen.getByLabelText('Description *'), 'Giữ nhiệt 12 tiếng');
    await user.click(screen.getByRole('button', { name: 'Create video' }));

    expect(await screen.findByText('Add at least one product image')).toBeInTheDocument();
    expect(sent(calls)).toEqual([]);
  });

  it('refuses Start when a required text field is blank', async () => {
    const user = userEvent.setup();
    const calls = renderForm();
    await enterShowroom(user);

    await user.upload(screen.getByLabelText(/Product image/), [image('front.png')]);
    await user.click(screen.getByRole('button', { name: 'Create video' }));

    expect(await screen.findByText('Product name is required.')).toBeInTheDocument();
    expect(sent(calls)).toEqual([]);
  });

  it('starts the run once the blank field is filled after a refusal', async () => {
    const user = userEvent.setup();
    const calls = renderForm();
    await enterShowroom(user);

    await user.upload(screen.getByLabelText(/Product image/), [image('front.png')]);
    await user.click(screen.getByRole('button', { name: 'Create video' }));
    expect(await screen.findByText('Product name is required.')).toBeInTheDocument();
    expect(screen.getByText('Description is required.')).toBeInTheDocument();
    expect(screen.getByText('Missing required fields')).toBeInTheDocument();
    expect(screen.getByLabelText('Product name *')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByLabelText('Description *')).toHaveAttribute('aria-invalid', 'true');

    await user.type(screen.getByLabelText('Product name *'), 'Bình giữ nhiệt');
    expect(screen.queryByText('Product name is required.')).not.toBeInTheDocument();
    await user.type(screen.getByLabelText('Description *'), 'Giữ nhiệt 12 tiếng');
    await user.click(screen.getByRole('button', { name: 'Create video' }));

    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    act(() => FakeXhr.instances[0]!.respond(200));
    expect(await screen.findByText('Ad video run r1')).toBeInTheDocument();
    expect(sent(calls).map((call) => call.path)).toEqual([
      '/api/v1/uploads',
      '/api/v1/ad-videos/runs',
    ]);
  });

  it('rejects an .avi on pick and Start sends nothing', async () => {
    const user = userEvent.setup();
    const calls = renderForm();
    await enterShowroom(user);

    await user.upload(screen.getByLabelText(/Product image/), [image('holiday.avi')]);

    expect(screen.getByText('holiday.avi')).toBeInTheDocument();
    expect(
      screen.getByText('unsupported format (use .jpg, .jpeg, .png, or .webp)'),
    ).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Create video' }));
    expect(sent(calls)).toEqual([]);
  });

  it('rejects an over-10MB image on pick', async () => {
    const user = userEvent.setup();
    const calls = renderForm();
    await enterShowroom(user);

    await user.upload(screen.getByLabelText(/Product image/), [
      image('huge.png', 11 * 1024 * 1024),
    ]);

    expect(screen.getByText('huge.png')).toBeInTheDocument();
    expect(screen.getByText('exceeds the 10 MB size limit')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Create video' }));
    expect(sent(calls)).toEqual([]);
  });

  it('uploads the image, then starts the run, then opens the run page', async () => {
    const user = userEvent.setup();
    const calls = renderForm();
    await fillRequired(user);

    await user.click(screen.getByRole('button', { name: 'Create video' }));

    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    act(() => FakeXhr.instances[0]!.respond(200));

    expect(await screen.findByText('Ad video run r1')).toBeInTheDocument();
    expect(sent(calls).map((call) => call.path)).toEqual([
      '/api/v1/uploads',
      '/api/v1/ad-videos/runs',
    ]);
    const start = sent(calls).find((call) => call.path === '/api/v1/ad-videos/runs')!;
    expect(start.body).toEqual({
      productName: 'Bình giữ nhiệt',
      description: 'Giữ nhiệt 12 tiếng',
      uploadIds: ['up-1'],
      video: { aspectRatio: '9:16' },
      templateId: 'showroom-v1',
      voiceGender: 'male',
    });
  });

  it('sends autoApprove: true when Auto-approve mode is selected', async () => {
    const user = userEvent.setup();
    const calls = renderForm();
    await fillRequired(user);

    await user.click(screen.getByRole('radio', { name: 'Auto-approve' }));
    await user.click(screen.getByRole('button', { name: 'Create video' }));

    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    act(() => FakeXhr.instances[0]!.respond(200));

    expect(await screen.findByText('Ad video run r1')).toBeInTheDocument();
    const start = sent(calls).find((call) => call.path === '/api/v1/ad-videos/runs')!;
    expect(start.body).toMatchObject({ autoApprove: true });
  });

  const mcCatalog = (extra: Record<string, unknown>) => ({
    'GET /api/v1/ad-videos/templates': {
      status: 200,
      body: {
        ...CATALOG,
        templates: CATALOG.templates.map((tpl) => ({ ...tpl, available: true })),
        ...extra,
      },
    },
  });

  async function enterMc(user: ReturnType<typeof userEvent.setup>) {
    await user.click(await screen.findByRole('button', { name: /MC presents the product/ }));
    await screen.findByLabelText('Product name *');
  }

  it.each([{ mcUploadEnabled: false }, {}])(
    'offers only the ready MCs and keeps the background upload (%o)',
    async (extra) => {
      const user = userEvent.setup();
      renderForm(mcCatalog(extra));
      await enterMc(user);

      const mcTabs = screen.getByRole('tablist', { name: 'MC presenter' });
      expect(within(mcTabs).queryByRole('tab', { name: 'Upload' })).not.toBeInTheDocument();
      expect(document.getElementById('pv-mc-upload')).toBeNull();

      await user.click(screen.getByRole('button', { name: 'Customize' }));
      const bgTabs = screen.getByRole('tablist', { name: 'Background (optional)' });
      expect(within(bgTabs).getByRole('tab', { name: 'Upload' })).toBeInTheDocument();
    },
  );

  it('offers the MC photo upload when the catalogue says it is on', async () => {
    const user = userEvent.setup();
    renderForm(mcCatalog({ mcUploadEnabled: true }));
    await enterMc(user);

    const mcTabs = screen.getByRole('tablist', { name: 'MC presenter' });
    await user.click(within(mcTabs).getByRole('tab', { name: 'Upload' }));
    expect(document.getElementById('pv-mc-upload')).not.toBeNull();
  });

  it('says an MC run on auto-approve still stops at the opening picture', async () => {
    const user = userEvent.setup();
    renderForm(mcCatalog({}));
    await enterMc(user);

    await user.click(screen.getByRole('radio', { name: 'Auto-approve' }));

    expect(screen.getByText(/still stops at the opening picture/)).toBeInTheDocument();
    expect(screen.getByText('Auto-approve script, review opening picture')).toBeInTheDocument();
  });

  it('says a showroom run on auto-approve does not pause', async () => {
    const user = userEvent.setup();
    renderForm();
    await enterShowroom(user);

    await user.click(screen.getByRole('radio', { name: 'Auto-approve' }));

    expect(screen.getByText(/end to end without pausing/)).toBeInTheDocument();
    expect(screen.queryByText(/opening picture/)).not.toBeInTheDocument();
  });

  describe('the product film', () => {
    const FILM_ROUTE = {
      'GET /api/v1/ad-videos/templates': {
        status: 200,
        body: {
          ...CATALOG,
          templates: [
            ...CATALOG.templates,
            {
              id: 'film-v1',
              version: 1,
              estimatedCredits: 650,
              maxProductImages: 3,
              requiredRoles: ['product'],
              optionalRoles: [],
              available: true,
            },
          ],
        },
      },
    };
    const SCENES = [
      'Chai nước hoa đứng trên bàn gỗ',
      'Nắng sớm lướt qua thân chai',
      'Một bàn tay cầm chai lên',
    ];

    async function enterFilm(user: ReturnType<typeof userEvent.setup>) {
      const card = await screen.findByRole('button', { name: /Product film/ });
      expect(card).toHaveTextContent(
        'Landscape 16:9, about 30 seconds, background music, no speech',
      );
      await user.click(card);
      await user.type(await screen.findByLabelText('Product name *'), 'Nước hoa');
      await user.type(screen.getByLabelText('Description *'), 'Quà tặng cho nàng');
      await user.upload(screen.getByLabelText(/Product image/), [image('front.png')]);
    }

    it('shows only the fields of a film, its price, its length and what to expect', async () => {
      const user = userEvent.setup();
      renderForm(FILM_ROUTE);
      await enterFilm(user);

      for (const label of ['Scene 1 *', 'Scene 2 *', 'Scene 3 *']) {
        expect(screen.getByLabelText(label)).toHaveAttribute('maxlength', '500');
      }
      expect(screen.queryByRole('tablist')).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Customize' })).not.toBeInTheDocument();
      expect(screen.queryByRole('radio')).not.toBeInTheDocument();
      expect(screen.getByText('~650 credits')).toBeInTheDocument();
      expect(screen.getByText(/Usually takes 15–25 minutes\. You can close/)).toBeInTheDocument();
      expect(
        screen.getByText('The film has background music only, no speech.'),
      ).toBeInTheDocument();
      expect(screen.getByText(/Small product details .* can come out wrong/)).toBeInTheDocument();

      const preview = screen.getByRole('region', { name: 'Preview' });
      expect(within(preview).getByText('16:9')).toBeInTheDocument();
      expect(preview.querySelector('.pv-phone-frame')).toHaveClass('pv-phone-frame--wide');
      expect(within(preview).getByText('Background music, no speech')).toBeInTheDocument();
    });

    it('sends nothing for a blank scene and moves the focus to it', async () => {
      const user = userEvent.setup();
      const calls = renderForm(FILM_ROUTE);
      await enterFilm(user);
      await user.type(screen.getByLabelText('Scene 1 *'), SCENES[0]!);
      await user.type(screen.getByLabelText('Scene 3 *'), 'Ngắn');

      await user.click(screen.getByRole('button', { name: 'Create video' }));

      const second = screen.getByLabelText('Scene 2 *');
      expect(second).toHaveFocus();
      expect(second).toHaveAttribute('aria-invalid', 'true');
      expect(second).toHaveAccessibleDescription('Scene 2 is required.');
      expect(screen.getByLabelText('Scene 1 *')).not.toHaveAttribute('aria-invalid');
      expect(screen.getByLabelText('Scene 3 *')).toHaveAccessibleDescription(
        'Scene 3 needs at least 10 characters.',
      );
      expect(sent(calls)).toEqual([]);

      await user.type(second, 'N');
      expect(second).not.toHaveAttribute('aria-invalid');
      expect(screen.getByLabelText('Scene 3 *')).toHaveAttribute('aria-invalid', 'true');
    });

    it('sends the three scenes in 16:9 and none of the other templates’ options', async () => {
      const user = userEvent.setup();
      const calls = renderForm(FILM_ROUTE);
      await enterFilm(user);
      await user.type(screen.getByLabelText('Scene 1 *'), ` ${SCENES[0]!} `);
      await user.type(screen.getByLabelText('Scene 2 *'), SCENES[1]!);
      await user.type(screen.getByLabelText('Scene 3 *'), SCENES[2]!);

      await user.click(screen.getByRole('button', { name: 'Create video' }));
      await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
      act(() => FakeXhr.instances[0]!.respond(200));

      expect(await screen.findByText('Ad video run r1')).toBeInTheDocument();
      const start = sent(calls).find((call) => call.path === '/api/v1/ad-videos/runs')!;
      expect(start.body).toEqual({
        productName: 'Nước hoa',
        description: 'Quà tặng cho nàng',
        uploadIds: ['up-1'],
        video: { aspectRatio: '16:9' },
        templateId: 'film-v1',
        sceneTexts: SCENES,
      });
    });

    it('opens the film form with the scenes of a failed film', async () => {
      stubApi({
        ...FILM_ROUTE,
        'GET /api/v1/capabilities': {
          status: 200,
          body: { mediaEnabled: true, adVideoEnabled: true, adVideoWorkflowId: AD_VIDEO_ID },
        },
        [`GET /api/v1/workflows/${AD_VIDEO_FILM_WORKFLOW_ID}`]: {
          status: 200,
          body: { ...AD_VIDEO, id: AD_VIDEO_FILM_WORKFLOW_ID, name: 'Ad Video Film' },
        },
      });
      render(
        <QueryClientProvider
          client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
        >
          <MemoryRouter
            initialEntries={[
              {
                pathname: `/workflows/${AD_VIDEO_FILM_WORKFLOW_ID}`,
                state: {
                  productDraft: {
                    productName: 'Nước hoa',
                    description: 'Quà tặng cho nàng',
                    sceneTexts: SCENES,
                  },
                },
              },
            ]}
          >
            <Routes>
              <Route path="/workflows/:id" element={<WorkflowDetailPage />} />
            </Routes>
          </MemoryRouter>
        </QueryClientProvider>,
      );

      expect(await screen.findByLabelText('Scene 1 *')).toHaveValue(SCENES[0]);
      expect(screen.getByLabelText('Scene 2 *')).toHaveValue(SCENES[1]);
      expect(screen.getByLabelText('Scene 3 *')).toHaveValue(SCENES[2]);
    });
  });

  it('disables mc-v1 by default until enabled by catalog', async () => {
    renderForm();
    const mcCard = await screen.findByRole('button', { name: /MC presents the product/ });
    expect(mcCard).toBeDisabled();
    expect(screen.getByText('Coming soon')).toBeInTheDocument();
  });

  it('shows dynamic template credits in the Step 2 preview footer', async () => {
    const user = userEvent.setup();
    renderForm();

    await enterShowroom(user);
    expect(await screen.findByText('~700 credits')).toBeInTheDocument();
    expect(screen.queryByText(/2 cảnh|5s \+ 5s/)).not.toBeInTheDocument();
  });

  it('shows a loading region while the templates are fetched', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => (release = resolve));
    renderForm({
      'GET /api/v1/ad-videos/templates': async () => {
        await gate;
        return { status: 200, body: CATALOG };
      },
    });

    expect(await screen.findByText('Loading video templates…')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Product showroom/ })).not.toBeInTheDocument();

    await act(async () => release());
    expect(await screen.findByRole('button', { name: /Product showroom/ })).toBeInTheDocument();
  });

  it('says the templates could not load and offers a retry', async () => {
    const user = userEvent.setup();
    let answer: () => { status: number; body: unknown } = () => ({
      status: 500,
      body: { status: 500, detail: 'boom' },
    });
    const calls = renderForm({
      'GET /api/v1/ad-videos/templates': () => answer(),
    });

    expect(await screen.findByRole('alert')).toHaveTextContent(
      "We couldn't load the video templates.",
    );
    expect(screen.queryByRole('button', { name: /Product showroom/ })).not.toBeInTheDocument();

    answer = () => ({ status: 200, body: CATALOG });
    await user.click(screen.getByRole('button', { name: 'Try again' }));

    expect(await screen.findByRole('button', { name: /Product showroom/ })).toBeInTheDocument();
    expect(calls.filter((call) => call.path === '/api/v1/ad-videos/templates')).toHaveLength(2);
  });

  it('preserves product draft when going Back to Step 1 and switching to mc-v1', async () => {
    vi.stubGlobal(
      'URL',
      class extends URL {
        static createObjectURL() {
          return 'blob:product-preview';
        }
      },
    );
    const user = userEvent.setup();
    const calls = renderForm({
      'GET /api/v1/ad-videos/templates': {
        status: 200,
        body: {
          ...CATALOG,
          templates: CATALOG.templates.map((tpl) => ({ ...tpl, available: true })),
        },
      },
    });
    await fillRequired(user);

    await user.click(screen.getByRole('button', { name: 'Back' }));
    const mcCard = await screen.findByRole('button', { name: /MC presents the product/ });
    await user.click(mcCard);

    expect(await screen.findByLabelText('Product name *')).toHaveValue('Bình giữ nhiệt');
    expect(screen.getByRole('radio', { name: 'Female voice' })).toHaveAttribute(
      'aria-checked',
      'true',
    );

    await user.click(screen.getByRole('button', { name: 'Customize' }));
    await user.click(screen.getByRole('button', { name: /Minimal studio/ }));

    const preview = screen.getByRole('region', { name: 'Preview' });
    expect([...preview.querySelectorAll('img')]).toEqual([
      within(preview).getByAltText('Selected product photo preview'),
    ]);
    expect(within(preview).getByText('Young woman MC')).toBeInTheDocument();
    expect(within(preview).getByText('Minimal studio')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Create video' }));

    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    act(() => FakeXhr.instances[0]!.respond(200));

    expect(await screen.findByText('Ad video run r1')).toBeInTheDocument();
    const start = sent(calls).find((call) => call.path === '/api/v1/ad-videos/runs')!;
    expect(start.body).toEqual({
      productName: 'Bình giữ nhiệt',
      description: 'Giữ nhiệt 12 tiếng',
      uploadIds: ['up-1'],
      video: { aspectRatio: '9:16' },
      templateId: 'mc-v1',
      voiceGender: 'female',
      mcPresetId: 'mc-nu-tre',
      backgroundPresetId: 'bg-studio-minimal',
    });
  });

  it('supports custom Vietnamese sceneNote for background and music-only preview summary', async () => {
    const user = userEvent.setup();
    const calls = renderForm();
    await fillRequired(user);

    await user.click(screen.getByRole('radio', { name: 'Music only' }));
    const preview = screen.getByRole('region', { name: 'Preview' });
    expect(within(preview).getByText('Music only')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Customize' }));
    await user.click(screen.getByRole('tab', { name: 'Describe' }));
    await user.type(
      screen.getByPlaceholderText(/Warm wooden counter/),
      'Quầy gỗ sồi ánh nắng sáng',
    );
    await user.click(screen.getByRole('button', { name: 'Create video' }));

    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    act(() => FakeXhr.instances[0]!.respond(200));

    expect(await screen.findByText('Ad video run r1')).toBeInTheDocument();
    const start = sent(calls).find((call) => call.path === '/api/v1/ad-videos/runs')!;
    expect(start.body).toEqual({
      productName: 'Bình giữ nhiệt',
      description: 'Giữ nhiệt 12 tiếng',
      uploadIds: ['up-1'],
      video: { aspectRatio: '9:16' },
      templateId: 'showroom-v1',
      voiceGender: 'male',
      audioMode: 'music_only',
      sceneNote: 'Quầy gỗ sồi ánh nắng sáng',
    });
  });

  it('shows the upload-failed message and Retry restarts from /uploads', async () => {
    const user = userEvent.setup();
    const calls = renderForm();
    await fillRequired(user);

    await user.click(screen.getByRole('button', { name: 'Create video' }));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    act(() => FakeXhr.instances[0]!.failNetwork());

    expect(
      await screen.findByText("One of the uploads didn't finish. Try again."),
    ).toBeInTheDocument();
    expect(sent(calls).map((call) => call.path)).toEqual(['/api/v1/uploads']);

    await user.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(2));
    act(() => FakeXhr.instances[1]!.respond(200));

    expect(await screen.findByText('Ad video run r1')).toBeInTheDocument();
    expect(sent(calls).filter((call) => call.path === '/api/v1/uploads')).toHaveLength(2);
    expect(sent(calls).filter((call) => call.path === '/api/v1/ad-videos/runs')).toHaveLength(1);
  });

  it('shows a 503 from the run start on the form', async () => {
    const user = userEvent.setup();
    renderForm({
      'POST /api/v1/ad-videos/runs': {
        status: 503,
        body: { status: 503, detail: 'Ad video is currently disabled' },
      },
    });
    await fillRequired(user);

    await user.click(await screen.findByRole('button', { name: 'Create video' }));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    act(() => FakeXhr.instances[0]!.respond(200));

    expect(await screen.findByText('Ad video is currently disabled')).toBeInTheDocument();
  });

  describe('in Vietnamese', () => {
    beforeEach(async () => {
      await i18n.changeLanguage('vi');
    });
    afterEach(async () => {
      await i18n.changeLanguage('en');
    });

    it('renders minimalist Vietnamese template cards on Step 1', async () => {
      renderForm();

      expect(await screen.findByRole('button', { name: /Showroom sản phẩm/ })).toBeInTheDocument();
      expect(screen.getByRole('button', { name: /MC giới thiệu sản phẩm/ })).toBeInTheDocument();
      expect(screen.queryByText(/5s MC/)).not.toBeInTheDocument();
    });

    it('labels every field and names the picked image on Step 2', async () => {
      const user = userEvent.setup();
      renderForm();

      await user.click(await screen.findByRole('button', { name: /Showroom sản phẩm/ }));
      expect(
        await screen.findByRole('form', { name: 'Bắt đầu lượt chạy video quảng cáo' }),
      ).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Quay lại' })).toBeInTheDocument();
      expect(screen.getByLabelText('Tên sản phẩm *')).toBeInTheDocument();
      expect(screen.getByLabelText('Mô tả *')).toBeInTheDocument();
      const picker = screen.getByLabelText('Ảnh sản phẩm *');

      await user.upload(picker, [image('front.png')]);

      expect(screen.getByText('front.png')).toBeInTheDocument();
      expect(screen.getByText('1 / 3 ảnh')).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Tạo video' })).toBeInTheDocument();
    });
  });

  it('updates live 9:16 preview, supports image replacement/removal, and prefills draft state', async () => {
    const user = userEvent.setup();
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    });
    const fullSevenSteps: WorkflowResponse = {
      ...AD_VIDEO,
      estimatedCredits: 25,
      steps: [
        { id: 's1', stepOrder: 1, type: 'generate_script', mode: 'remote' },
        { id: 's2', stepOrder: 2, type: 'APPROVAL_CHECKPOINT', mode: 'inline' },
        { id: 's3', stepOrder: 3, type: 'generate_storyboard', mode: 'remote' },
        { id: 's4', stepOrder: 4, type: 'generate_speech', mode: 'remote' },
        { id: 's5', stepOrder: 5, type: 'generate_video', mode: 'remote' },
        { id: 's6', stepOrder: 6, type: 'generate_video', mode: 'remote' },
        { id: 's7', stepOrder: 7, type: 'render_video', mode: 'remote' },
      ],
    };

    stubApi({
      ...TEMPLATES_ROUTE,
      'GET /api/v1/workflows': { status: 200, body: [fullSevenSteps] },
      'GET /api/v1/capabilities': {
        status: 200,
        body: {
          mediaEnabled: true,
          adVideoEnabled: true,
          adVideoWorkflowId: AD_VIDEO_ID,
        },
      },
      [`GET /api/v1/workflows/${AD_VIDEO_ID}`]: { status: 200, body: fullSevenSteps },
    });

    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter
          initialEntries={[
            {
              pathname: `/workflows/${AD_VIDEO_ID}`,
              state: {
                productDraft: {
                  productName: 'Warm Flask',
                  description: 'Keeps coffee hot 12h.',
                },
              },
            },
          ]}
        >
          <Routes>
            <Route path="/workflows/:id" element={<WorkflowDetailPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByLabelText('Product name *')).toHaveValue('Warm Flask');
    expect(screen.getByLabelText('Description *')).toHaveValue('Keeps coffee hot 12h.');

    const preview = screen.getByRole('region', { name: 'Preview' });
    expect(within(preview).getByText('Warm Flask')).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: '7-step pipeline' })).not.toBeInTheDocument();
    expect(await screen.findByText('~700 credits')).toBeInTheDocument();

    const picker = screen.getByLabelText('Product image *');
    await user.upload(picker, [image('bottle.png')]);
    expect(screen.getByText('bottle.png')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Remove bottle.png' }));
    expect(screen.queryByText('bottle.png')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Call to action *')).not.toBeInTheDocument();
  });

  it('restores product images passed via productDraft state on retry', async () => {
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    });
    const baseFetch = globalThis.fetch;
    stubApi({
      ...TEMPLATES_ROUTE,
      'GET /api/v1/workflows': { status: 200, body: [AD_VIDEO] },
      'GET /api/v1/capabilities': {
        status: 200,
        body: {
          mediaEnabled: true,
          adVideoEnabled: true,
          adVideoWorkflowId: AD_VIDEO_ID,
        },
      },
      [`GET /api/v1/workflows/${AD_VIDEO_ID}`]: { status: 200, body: AD_VIDEO },
    });
    const stubbedFetch = globalThis.fetch;
    vi.stubGlobal(
      'fetch',
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = typeof input === 'string' ? input : input.toString();
        if (url.startsWith('http://minio.test/')) {
          return Promise.resolve(
            new Response(new Blob(['imgdata'], { type: 'image/jpeg' }), {
              status: 200,
              headers: { 'Content-Type': 'image/jpeg' },
            }),
          );
        }
        return stubbedFetch(input, init);
      }),
    );

    try {
      render(
        <QueryClientProvider client={queryClient}>
          <MemoryRouter
            initialEntries={[
              {
                pathname: `/workflows/${AD_VIDEO_ID}`,
                state: {
                  productDraft: {
                    productName: 'Royal M239',
                    description: 'Mũ bảo hiểm 1/2 đầu',
                    images: [
                      { name: 'image_1', mimeType: 'image/jpeg', url: 'http://minio.test/image_1' },
                      { name: 'image_2', mimeType: 'image/jpeg', url: 'http://minio.test/image_2' },
                    ],
                  },
                },
              },
            ]}
          >
            <Routes>
              <Route path="/workflows/:id" element={<WorkflowDetailPage />} />
            </Routes>
          </MemoryRouter>
        </QueryClientProvider>,
      );

      expect(await screen.findByText('image_1.jpg')).toBeInTheDocument();
      expect(screen.getByText('image_2.jpg')).toBeInTheDocument();
      expect(screen.getByText('2 / 3 photos')).toBeInTheDocument();
    } finally {
      vi.stubGlobal('fetch', baseFetch);
    }
  });

  describe('restoring the images of a previous run', () => {
    const baseFetch = globalThis.fetch;
    afterEach(() => {
      vi.stubGlobal('fetch', baseFetch);
    });

    /** Renders the form arriving with two images to restore; `answer` serves each image URL. */
    function renderRestoring(answer: (url: string) => Promise<Response>) {
      stubApi({
        ...TEMPLATES_ROUTE,
        'GET /api/v1/workflows': { status: 200, body: [AD_VIDEO] },
        'GET /api/v1/capabilities': {
          status: 200,
          body: {
            mediaEnabled: true,
            adVideoEnabled: true,
            adVideoWorkflowId: AD_VIDEO_ID,
          },
        },
        [`GET /api/v1/workflows/${AD_VIDEO_ID}`]: { status: 200, body: AD_VIDEO },
      });
      const stubbedFetch = globalThis.fetch;
      vi.stubGlobal(
        'fetch',
        vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
          const url = typeof input === 'string' ? input : input.toString();
          return url.startsWith('http://minio.test/') ? answer(url) : stubbedFetch(input, init);
        }),
      );
      const queryClient = new QueryClient({
        defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
      });
      render(
        <QueryClientProvider client={queryClient}>
          <MemoryRouter
            initialEntries={[
              {
                pathname: `/workflows/${AD_VIDEO_ID}`,
                state: {
                  productDraft: {
                    productName: 'Royal M239',
                    description: 'Mũ bảo hiểm 1/2 đầu',
                    images: [
                      { name: 'image_1', mimeType: 'image/jpeg', url: 'http://minio.test/image_1' },
                      { name: 'image_2', mimeType: 'image/jpeg', url: 'http://minio.test/image_2' },
                    ],
                  },
                },
              },
            ]}
          >
            <Routes>
              <Route path="/workflows/:id" element={<WorkflowDetailPage />} />
            </Routes>
          </MemoryRouter>
        </QueryClientProvider>,
      );
    }

    const jpeg = () =>
      new Response(new Blob(['imgdata'], { type: 'image/jpeg' }), {
        status: 200,
        headers: { 'Content-Type': 'image/jpeg' },
      });

    it('keeps the images that came back and says how many did not', async () => {
      renderRestoring((url) =>
        Promise.resolve(url.endsWith('image_2') ? new Response(null, { status: 403 }) : jpeg()),
      );

      expect(await screen.findByText('image_1.jpg')).toBeInTheDocument();
      expect(screen.queryByText('image_2.jpg')).not.toBeInTheDocument();
      expect(screen.getByText('1 / 3 photos')).toBeInTheDocument();
      expect(await screen.findByRole('alert')).toHaveTextContent(
        '1 photo from the previous run could not be restored. Add it again before you start.',
      );
      expect(screen.queryByText(/Restoring the product photos/)).not.toBeInTheDocument();
    });

    it('says so when no image came back', async () => {
      renderRestoring(() => Promise.reject(new TypeError('network down')));

      expect(await screen.findByRole('alert')).toHaveTextContent(
        '2 photos from the previous run could not be restored. Add them again before you start.',
      );
      expect(screen.getByText('0 / 3 photos')).toBeInTheDocument();
    });

    it('shows a loading line and holds the start button while the images are fetched', async () => {
      let release: (response: Response) => void = () => undefined;
      const pending = new Promise<Response>((resolve) => (release = resolve));
      renderRestoring((url) => (url.endsWith('image_1') ? pending : Promise.resolve(jpeg())));

      const loading = await screen.findByText(
        'Restoring the product photos from the previous run…',
      );
      expect(loading).toHaveAttribute('role', 'status');
      expect(screen.getByRole('button', { name: 'Create video' })).toBeDisabled();

      await act(async () => release(jpeg()));

      await waitFor(() => expect(loading).not.toBeInTheDocument());
      expect(screen.getByRole('button', { name: 'Create video' })).toBeEnabled();
      expect(screen.getByText('2 / 3 photos')).toBeInTheDocument();
      expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });

    it('ignores mc and background images when restoring productDraft images', async () => {
      stubApi({
        ...TEMPLATES_ROUTE,
        'GET /api/v1/workflows': { status: 200, body: [AD_VIDEO] },
        'GET /api/v1/capabilities': {
          status: 200,
          body: {
            mediaEnabled: true,
            adVideoEnabled: true,
            adVideoWorkflowId: AD_VIDEO_ID,
          },
        },
        [`GET /api/v1/workflows/${AD_VIDEO_ID}`]: { status: 200, body: AD_VIDEO },
      });
      const stubbedFetch = globalThis.fetch;
      vi.stubGlobal(
        'fetch',
        vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
          const url = typeof input === 'string' ? input : input.toString();
          return url.startsWith('http://minio.test/')
            ? Promise.resolve(jpeg())
            : stubbedFetch(input, init);
        }),
      );
      const queryClient = new QueryClient({
        defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
      });
      render(
        <QueryClientProvider client={queryClient}>
          <MemoryRouter
            initialEntries={[
              {
                pathname: `/workflows/${AD_VIDEO_ID}`,
                state: {
                  productDraft: {
                    productName: 'Redmi Watch 5 Lite',
                    description: 'Màn hình AMOLED',
                    images: [
                      { name: 'mc', mimeType: 'image/jpeg', url: 'http://minio.test/mc' },
                      { name: 'image_1', mimeType: 'image/jpeg', url: 'http://minio.test/image_1' },
                      {
                        name: 'background',
                        mimeType: 'image/jpeg',
                        url: 'http://minio.test/background',
                      },
                    ],
                  },
                },
              },
            ]}
          >
            <Routes>
              <Route path="/workflows/:id" element={<WorkflowDetailPage />} />
            </Routes>
          </MemoryRouter>
        </QueryClientProvider>,
      );

      expect(await screen.findByText('image_1.jpg')).toBeInTheDocument();
      expect(screen.queryByText('mc.jpg')).not.toBeInTheDocument();
      expect(screen.queryByText('background.jpg')).not.toBeInTheDocument();
      expect(screen.getByText('1 / 3 photos')).toBeInTheDocument();
    });
  });

  it('labels AssetPickerField tablist via aria-labelledby without label htmlFor on the div', async () => {
    const user = userEvent.setup();
    renderForm();
    await enterShowroom(user);

    await user.click(screen.getByRole('button', { name: 'Customize' }));
    const tablist = screen.getByRole('tablist', { name: 'Background (optional)' });
    const labelledBy = tablist.getAttribute('aria-labelledby');
    expect(labelledBy).toBeTruthy();
    const labelEl = document.getElementById(labelledBy!);
    expect(labelEl?.tagName).toBe('SPAN');
    expect(document.querySelector(`label[for="${tablist.id}"]`)).toBeNull();
  });

  it.each([{ productDraft: undefined }, { productDraft: null }])(
    'stays on Step 1 when location state has empty productDraft (%o)',
    async (locationState) => {
      const queryClient = new QueryClient({
        defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
      });
      stubApi({
        ...TEMPLATES_ROUTE,
        'GET /api/v1/workflows': { status: 200, body: [AD_VIDEO] },
        'GET /api/v1/capabilities': {
          status: 200,
          body: {
            mediaEnabled: true,
            adVideoEnabled: true,
            adVideoWorkflowId: AD_VIDEO_ID,
          },
        },
        [`GET /api/v1/workflows/${AD_VIDEO_ID}`]: { status: 200, body: AD_VIDEO },
      });

      render(
        <QueryClientProvider client={queryClient}>
          <MemoryRouter
            initialEntries={[{ pathname: `/workflows/${AD_VIDEO_ID}`, state: locationState }]}
          >
            <Routes>
              <Route path="/workflows/:id" element={<WorkflowDetailPage />} />
            </Routes>
          </MemoryRouter>
        </QueryClientProvider>,
      );

      expect(
        await screen.findByRole('region', { name: 'Choose an ad video format' }),
      ).toBeInTheDocument();
      expect(screen.queryByLabelText('Product name *')).not.toBeInTheDocument();
    },
  );
});

describe('AdVideoStartForm clip availability', () => {
  beforeEach(() => {
    setToken('t', false);
    vi.stubGlobal('scrollTo', vi.fn());
  });
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  const withAvailability = (clipAvailability: Record<string, unknown>) => ({
    'GET /api/v1/ad-videos/templates': { status: 200, body: { ...CATALOG, clipAvailability } },
  });

  it('disables the start button and describes it by the region text', async () => {
    const user = userEvent.setup();
    renderForm(withAvailability({ available: false, reason: 'REGION' }));
    await enterShowroom(user);

    const button = screen.getByRole('button', { name: 'Create video' });
    expect(button).toBeDisabled();
    const reason = document.getElementById(button.getAttribute('aria-describedby') ?? '');
    expect(reason).toHaveTextContent('Clip creation is not available in your region yet.');
  });

  it('shows the limit and the reopening time of a daily limit', async () => {
    const user = userEvent.setup();
    renderForm(
      withAvailability({
        available: false,
        reason: 'DAILY_LIMIT',
        limit: 5,
        reopensAt: '2026-12-18T17:00:00Z',
      }),
    );
    await enterShowroom(user);

    const button = screen.getByRole('button', { name: 'Create video' });
    expect(button).toBeDisabled();
    const reason = document.getElementById(button.getAttribute('aria-describedby') ?? '');
    expect(reason).toHaveTextContent('5');
    expect(reason).toHaveTextContent('00:00');
  });

  it('leaves the button enabled and shows no reason when clips are available', async () => {
    const user = userEvent.setup();
    renderForm(withAvailability({ available: true }));
    await enterShowroom(user);

    const button = screen.getByRole('button', { name: 'Create video' });
    expect(button).toBeEnabled();
    expect(button).not.toHaveAttribute('aria-describedby');
    expect(document.getElementById('ad-video-clip-reason')).toBeNull();
  });

  const COLD_START = 'The first run may wait an extra 5–10 minutes for a machine to start';

  it('shows the cold start line and links it to the start button', async () => {
    const user = userEvent.setup();
    renderForm(withAvailability({ available: true, coldStartNotice: true }));
    await enterShowroom(user);

    const button = screen.getByRole('button', { name: 'Create video' });
    expect(button).toBeEnabled();
    const notice = screen.getByText(COLD_START);
    expect(notice.id).not.toBe('');
    expect(button.getAttribute('aria-describedby')?.split(' ')).toEqual([notice.id]);
    expect(button.compareDocumentPosition(notice) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(screen.queryByText(/ahead of you|queue/i)).toBeNull();
  });

  it('links both the refusal reason and the cold start line to the start button', async () => {
    const user = userEvent.setup();
    renderForm(
      withAvailability({
        available: false,
        reason: 'DAILY_LIMIT',
        limit: 5,
        reopensAt: '2026-12-18T17:00:00Z',
        coldStartNotice: true,
      }),
    );
    await enterShowroom(user);

    const button = screen.getByRole('button', { name: 'Create video' });
    expect(button).toBeDisabled();
    const described = button.getAttribute('aria-describedby')?.split(' ') ?? [];
    expect(described).toEqual(['ad-video-clip-reason', screen.getByText(COLD_START).id]);
    for (const id of described) {
      expect(document.getElementById(id)).not.toBeNull();
    }
  });

  it('shows no cold start line when the catalogue does not ask for it', async () => {
    const user = userEvent.setup();
    renderForm(withAvailability({ available: true, coldStartNotice: false }));
    await enterShowroom(user);

    expect(screen.queryByText(COLD_START)).toBeNull();
    expect(screen.getByRole('button', { name: 'Create video' })).not.toHaveAttribute(
      'aria-describedby',
    );
  });
});
