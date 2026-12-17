import { z } from 'zod';

/** Build-time UI flags, off unless set to `true`; read per call so tests can stub them. */

/** Demo only: XP/streak/rank and account deletion are placeholders — never enable in production. */
export const accountStatsEnabled = (): boolean =>
  import.meta.env.VITE_ACCOUNT_STATS_ENABLED === 'true';

/** Demo only: the runs list and integrations pages show placeholder data until their APIs exist — never enable in production. */
export const demoPagesEnabled = (): boolean => import.meta.env.VITE_DEMO_PAGES_ENABLED === 'true';

/** "Continue with Google" entry; needs the backend OAuth flow configured. */
export const oauthEnabled = (): boolean => import.meta.env.VITE_OAUTH_ENABLED === 'true';

const enabledFlagSchema = z.literal('true');

export const adVideoSceneRedoEnabled = (): boolean =>
  enabledFlagSchema.safeParse(import.meta.env.VITE_AD_VIDEO_SCENE_REDO_ENABLED).success;
