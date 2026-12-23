import { createAppI18n } from '@flow-cortex/i18n';
import enAssets from '../locales/en/assets.json';
import enAuth from '../locales/en/auth.json';
import enBilling from '../locales/en/billing.json';
import enChat from '../locales/en/chat.json';
import enCommon from '../locales/en/common.json';
import enCommunity from '../locales/en/community.json';
import enCredits from '../locales/en/credits.json';
import enDashboard from '../locales/en/dashboard.json';
import enDrive from '../locales/en/drive.json';
import enDriveItems from '../locales/en/driveItems.json';
import enDriveMemory from '../locales/en/driveMemory.json';
import enEntities from '../locales/en/entities.json';
import enIntegrations from '../locales/en/integrations.json';
import enLegal from '../locales/en/legal.json';
import enOnboarding from '../locales/en/onboarding.json';
import enRunHistory from '../locales/en/runHistory.json';
import enNotifications from '../locales/en/notifications.json';
import enSupport from '../locales/en/support.json';
import enCvCheck from '../locales/en/cvCheck.json';
import enWorkflow from '../locales/en/workflow.json';
import enWorkflowBuilder from '../locales/en/workflowBuilder.json';
import enVersions from '../locales/en/versions.json';
import enSchedules from '../locales/en/schedules.json';
import enBatches from '../locales/en/batches.json';
import enRunResume from '../locales/en/runResume.json';
import enWorkflowActions from '../locales/en/workflowActions.json';
import enDub from '../locales/en/dub.json';
import enPassport from '../locales/en/passport.json';
import enWording from '../locales/en/wording.json';
import enAudience from '../locales/en/audience.json';
import enSharing from '../locales/en/sharing.json';
import enReviews from '../locales/en/reviews.json';
import enTrash from '../locales/en/trash.json';
import enShowcase from '../locales/en/showcase.json';
import enDataStore from '../locales/en/dataStore.json';
import viAssets from '../locales/vi/assets.json';
import viAuth from '../locales/vi/auth.json';
import viBilling from '../locales/vi/billing.json';
import viChat from '../locales/vi/chat.json';
import viCommon from '../locales/vi/common.json';
import viCommunity from '../locales/vi/community.json';
import viCredits from '../locales/vi/credits.json';
import viCvCheck from '../locales/vi/cvCheck.json';
import viDashboard from '../locales/vi/dashboard.json';
import viDrive from '../locales/vi/drive.json';
import viDriveItems from '../locales/vi/driveItems.json';
import viDriveMemory from '../locales/vi/driveMemory.json';
import viEntities from '../locales/vi/entities.json';
import viIntegrations from '../locales/vi/integrations.json';
import viLegal from '../locales/vi/legal.json';
import viOnboarding from '../locales/vi/onboarding.json';
import viRunHistory from '../locales/vi/runHistory.json';
import viNotifications from '../locales/vi/notifications.json';
import viSupport from '../locales/vi/support.json';
import viWorkflow from '../locales/vi/workflow.json';
import viWorkflowBuilder from '../locales/vi/workflowBuilder.json';
import viVersions from '../locales/vi/versions.json';
import viSchedules from '../locales/vi/schedules.json';
import viBatches from '../locales/vi/batches.json';
import viRunResume from '../locales/vi/runResume.json';
import viWorkflowActions from '../locales/vi/workflowActions.json';
import viDub from '../locales/vi/dub.json';
import viPassport from '../locales/vi/passport.json';
import viWording from '../locales/vi/wording.json';
import viAudience from '../locales/vi/audience.json';
import viSharing from '../locales/vi/sharing.json';
import viReviews from '../locales/vi/reviews.json';
import viTrash from '../locales/vi/trash.json';
import viShowcase from '../locales/vi/showcase.json';
import viDataStore from '../locales/vi/dataStore.json';

export type { Locale } from '@flow-cortex/i18n';

const { i18n, activeLocale, setLocale } = createAppI18n({
  vi: {
    common: viCommon,
    auth: viAuth,
    workflow: viWorkflow,
    credits: viCredits,
    dashboard: viDashboard,
    runHistory: viRunHistory,
    support: viSupport,
    onboarding: viOnboarding,
    chat: viChat,
    notifications: viNotifications,
    drive: viDrive,
    driveItems: viDriveItems,
    driveMemory: viDriveMemory,
    integrations: viIntegrations,
    billing: viBilling,
    cvCheck: viCvCheck,
    legal: viLegal,
    workflowBuilder: viWorkflowBuilder,
    versions: viVersions,
    schedules: viSchedules,
    batches: viBatches,
    runResume: viRunResume,
    workflowActions: viWorkflowActions,
    assets: viAssets,
    entities: viEntities,
    dub: viDub,
    passport: viPassport,
    wording: viWording,
    audience: viAudience,
    sharing: viSharing,
    reviews: viReviews,
    community: viCommunity,
    trash: viTrash,
    showcase: viShowcase,
    dataStore: viDataStore,
  },
  en: {
    common: enCommon,
    auth: enAuth,
    workflow: enWorkflow,
    credits: enCredits,
    dashboard: enDashboard,
    runHistory: enRunHistory,
    support: enSupport,
    onboarding: enOnboarding,
    chat: enChat,
    notifications: enNotifications,
    drive: enDrive,
    driveItems: enDriveItems,
    driveMemory: enDriveMemory,
    integrations: enIntegrations,
    billing: enBilling,
    cvCheck: enCvCheck,
    legal: enLegal,
    workflowBuilder: enWorkflowBuilder,
    versions: enVersions,
    schedules: enSchedules,
    batches: enBatches,
    runResume: enRunResume,
    workflowActions: enWorkflowActions,
    assets: enAssets,
    entities: enEntities,
    dub: enDub,
    passport: enPassport,
    wording: enWording,
    audience: enAudience,
    sharing: enSharing,
    reviews: enReviews,
    community: enCommunity,
    trash: enTrash,
    showcase: enShowcase,
    dataStore: enDataStore,
  },
});

export default i18n;
export { activeLocale, setLocale };
