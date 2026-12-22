import { setToken, type CatalogModel } from '@flow-cortex/api-client';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { ModelRowDialog } from './ModelRowDialog';

/** jsdom has no modal dialog; `showModal` marks it open and `close` fires the native close event. */
function stubModal() {
  const proto = HTMLDialogElement.prototype as unknown as Record<string, unknown>;
  const original = { showModal: proto.showModal, close: proto.close };
  Object.defineProperty(proto, 'showModal', {
    configurable: true,
    value(this: HTMLDialogElement) {
      this.setAttribute('open', '');
    },
  });
  Object.defineProperty(proto, 'close', {
    configurable: true,
    value(this: HTMLDialogElement) {
      this.removeAttribute('open');
      this.dispatchEvent(new Event('close'));
    },
  });
  return () => {
    Object.defineProperty(proto, 'showModal', { configurable: true, value: original.showModal });
    Object.defineProperty(proto, 'close', { configurable: true, value: original.close });
  };
}

const ENTRY: CatalogModel = {
  capability: 'text.generate',
  modelKey: 'gemini-3.8-flash',
  providerKey: 'gemini',
  mode: 'text',
  enabled: true,
  notImplemented: false,
  adapterStatus: 'READY',
  createdAt: '2026-11-20T00:00:00Z',
  updatedAt: '2026-11-20T00:00:00Z',
};

const PUT_ROUTE = 'PUT /api/v1/admin/ai/capabilities/text.generate/model';

function renderDialog(
  onClose: () => void,
  entry: CatalogModel = ENTRY,
  routes: Parameters<typeof stubApi>[0] = {},
) {
  setToken('t', false);
  const calls = stubApi({
    'GET /api/v1/admin/ai/model-descriptors': { status: 200, body: [] },
    ...routes,
  });
  renderRoute(
    '/',
    '/',
    <ModelRowDialog
      capability="text.generate"
      entry={entry}
      onSaved={() => {}}
      onClose={onClose}
    />,
  );
  return { dialog: screen.getByRole('dialog', { hidden: true }), calls };
}

describe('ModelRowDialog', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModal();
  });
  afterEach(() => restore());

  it('keeps the form open when the backdrop is clicked, so a half-typed edit is not lost', () => {
    const onClose = vi.fn();
    const { dialog } = renderDialog(onClose);

    fireEvent.click(dialog);

    expect(dialog).toHaveAttribute('open');
    expect(onClose).not.toHaveBeenCalled();
  });

  it('closes through Cancel', async () => {
    const onClose = vi.fn();
    renderDialog(onClose);

    await userEvent.click(screen.getByRole('button', { name: 'Cancel', hidden: true }));

    expect(onClose).toHaveBeenCalledOnce();
  });

  describe('tier', () => {
    const PREMIUM: CatalogModel = { ...ENTRY, tier: 'premium' };
    const tierSelect = () => screen.getByLabelText('Tier', { selector: 'select' });
    const saveButton = () => screen.getByRole('button', { name: 'Save', hidden: true });
    const putBody = (calls: ReturnType<typeof renderDialog>['calls']) =>
      calls.find((call) => call.method === 'PUT')?.body as Record<string, unknown> | undefined;

    it('editKeepsTheStoredTierWhenOnlyTheVendorLabelChanges', async () => {
      const { calls } = renderDialog(vi.fn(), PREMIUM, {
        [PUT_ROUTE]: { status: 200, body: PREMIUM },
      });

      await userEvent.type(screen.getByLabelText('Vendor label'), 'Acme');
      await userEvent.click(saveButton());

      await waitFor(() => expect(putBody(calls)).toBeDefined());
      expect(putBody(calls)).toMatchObject({ vendorLabel: 'Acme', tier: 'premium' });
    });

    it('choosingNoTierSendsNull', async () => {
      const { calls } = renderDialog(vi.fn(), PREMIUM, {
        [PUT_ROUTE]: { status: 200, body: ENTRY },
      });

      await userEvent.selectOptions(tierSelect(), 'No tier');
      await userEvent.click(saveButton());

      await waitFor(() => expect(putBody(calls)).toBeDefined());
      // The server reads an absent tier as none, as it does an absent label.
      expect(putBody(calls)?.tier ?? null).toBeNull();
    });

    it('theTierSelectOffersNoneAndTheFourTiers', () => {
      renderDialog(vi.fn());

      const options = within(tierSelect()).getAllByRole('option', { hidden: true });
      expect(options.map((option) => option.textContent)).toEqual([
        'No tier',
        'Economy',
        'Standard',
        'Premium',
        'Vietnamese-native',
      ]);
      expect(tierSelect()).toHaveValue('');
    });

    it('aServerTierErrorShowsOnTheSelect', async () => {
      renderDialog(vi.fn(), PREMIUM, {
        [PUT_ROUTE]: {
          status: 400,
          body: { status: 400, detail: 'Invalid', errors: { tier: 'tier is not one of the four' } },
        },
      });

      await userEvent.click(saveButton());

      expect(await screen.findByText('tier is not one of the four')).toBeInTheDocument();
      expect(tierSelect()).toHaveAttribute('aria-invalid', 'true');
    });
  });
});
