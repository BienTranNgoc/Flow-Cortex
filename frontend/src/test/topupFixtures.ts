import type { FakeReply } from './fakeApi';

export const FEATURES = 'GET /api/v1/features';
export const PACKAGES = 'GET /api/v1/billing/topup-packages';

export const features = (overrides: Record<string, unknown> = {}): FakeReply => ({
  status: 200,
  body: { credits: true, simulatedTopups: true, ...overrides },
});

function pack(id: string, credits: number, priceVnd: number, sortOrder: number) {
  const vi = new Intl.NumberFormat('vi-VN').format(credits);
  const en = new Intl.NumberFormat('en-US').format(credits);
  return {
    id,
    name: `Nạp ${vi} credit`,
    nameEn: `Top up ${en} credits`,
    description: `Mô tả ${id}`,
    descriptionEn: `About ${id}`,
    eyebrow: `KHI ${id}`,
    eyebrowEn: `WHEN ${id}`,
    priceVnd,
    credits,
    groupKey: null,
    sortOrder,
  };
}

export const PACKS = [
  pack('p1', 10000, 60000, 1),
  pack('p2', 50000, 300000, 2),
  pack('p3', 100000, 600000, 3),
];

export const packages = (data: unknown[] = PACKS): FakeReply => ({ status: 200, body: { data } });

export function order(overrides: Record<string, unknown> = {}) {
  return {
    id: 'o1',
    packageId: 'p2',
    description: 'Nạp 50.000 credit',
    amount: 300000,
    credits: 50000,
    status: 'pending',
    serverTime: '2026-12-23T10:00:00Z',
    expiresAt: '2026-12-23T10:15:00Z',
    paidAt: null,
    late: false,
    transferCode: 'FCABCDEFGHJK',
    bankName: 'Ngân hàng thử nghiệm (999999)',
    accountNumber: '0000000000',
    accountName: 'TAI KHOAN THU NGHIEM',
    qrDataUrl: 'data:image/svg+xml;base64,PHN2Zy8+',
    hasNotice: false,
    mismatch: null,
    ...overrides,
  };
}
