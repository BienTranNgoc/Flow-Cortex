// The dev profile's demo accounts, with the same overrides as tests/e2e-helpers.ts.
export const MEMBER = {
  email: process.env.E2E_MEMBER_EMAIL || 'member1@flowcortex.dev',
  password: process.env.E2E_MEMBER_PASSWORD || 'MemberPass123!',
};

export const ADMIN = {
  email: process.env.E2E_ADMIN_EMAIL || 'admin1@flowcortex.dev',
  password: process.env.E2E_ADMIN_PASSWORD || 'AdminPass123!',
  totpSecret: process.env.E2E_ADMIN_TOTP_SECRET || 'JBSWY3DPEHPK3PXP',
};
