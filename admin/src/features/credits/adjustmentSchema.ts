import { z } from 'zod';

export const REASON_MAX = 500;

/** The form holds a positive number and a direction; the request carries one signed amount. */
export function adjustmentSchema(limit: number) {
  return z.object({
    direction: z.enum(['add', 'remove']),
    amount: z
      .string()
      .trim()
      .regex(/^\d{1,15}$/, 'credits.form.amountInvalid')
      .refine((value) => Number(value) >= 1 && Number(value) <= limit, 'credits.form.amountInvalid'),
    reason: z.string().trim().min(1, 'credits.form.reasonRequired').max(REASON_MAX),
  });
}

export type AdjustmentFormValues = z.infer<ReturnType<typeof adjustmentSchema>>;

export function signedAmount(values: Pick<AdjustmentFormValues, 'direction' | 'amount'>): number {
  const amount = Number(values.amount);
  return values.direction === 'remove' ? -amount : amount;
}
