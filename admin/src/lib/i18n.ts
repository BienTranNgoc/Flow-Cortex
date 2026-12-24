import { createAppI18n } from '@flow-cortex/i18n';
import enAdminAccounts from '../locales/en/adminAccounts.json';
import enAudit from '../locales/en/audit.json';
import enAuth from '../locales/en/auth.json';
import enAuthLook from '../locales/en/authLook.json';
import enChat from '../locales/en/chat.json';
import enCommon from '../locales/en/common.json';
import enCommunityReports from '../locales/en/communityReports.json';
import enContent from '../locales/en/content.json';
import enCredits from '../locales/en/credits.json';
import enDashboard from '../locales/en/dashboard.json';
import enFeatureSwitches from '../locales/en/featureSwitches.json';
import enMediaJobs from '../locales/en/mediaJobs.json';
import enModelCatalog from '../locales/en/modelCatalog.json';
import enOnboarding from '../locales/en/onboarding.json';
import enRoles from '../locales/en/roles.json';
import enPhoneVerification from '../locales/en/phoneVerification.json';
import enProviders from '../locales/en/providers.json';
import enPaymentReviews from '../locales/en/paymentReviews.json';
import enPaymentSettings from '../locales/en/paymentSettings.json';
import enRuns from '../locales/en/runs.json';
import enSettings from '../locales/en/settings.json';
import enSmsOutbox from '../locales/en/smsOutbox.json';
import enSupport from '../locales/en/support.json';
import enTrend from '../locales/en/trend.json';
import enUsers from '../locales/en/users.json';
import enWorkflowReports from '../locales/en/workflowReports.json';
import enWorkflows from '../locales/en/workflows.json';
import viAdminAccounts from '../locales/vi/adminAccounts.json';
import viAudit from '../locales/vi/audit.json';
import viAuth from '../locales/vi/auth.json';
import viAuthLook from '../locales/vi/authLook.json';
import viChat from '../locales/vi/chat.json';
import viCommon from '../locales/vi/common.json';
import viCommunityReports from '../locales/vi/communityReports.json';
import viContent from '../locales/vi/content.json';
import viCredits from '../locales/vi/credits.json';
import viDashboard from '../locales/vi/dashboard.json';
import viFeatureSwitches from '../locales/vi/featureSwitches.json';
import viMediaJobs from '../locales/vi/mediaJobs.json';
import viModelCatalog from '../locales/vi/modelCatalog.json';
import viOnboarding from '../locales/vi/onboarding.json';
import viRoles from '../locales/vi/roles.json';
import viPhoneVerification from '../locales/vi/phoneVerification.json';
import viProviders from '../locales/vi/providers.json';
import viPaymentReviews from '../locales/vi/paymentReviews.json';
import viPaymentSettings from '../locales/vi/paymentSettings.json';
import viRuns from '../locales/vi/runs.json';
import viSettings from '../locales/vi/settings.json';
import viSmsOutbox from '../locales/vi/smsOutbox.json';
import viSupport from '../locales/vi/support.json';
import viTrend from '../locales/vi/trend.json';
import viUsers from '../locales/vi/users.json';
import viWorkflowReports from '../locales/vi/workflowReports.json';
import viWorkflows from '../locales/vi/workflows.json';

export type { Locale } from '@flow-cortex/i18n';

const { i18n, activeLocale, setLocale } = createAppI18n({
  vi: {
    common: viCommon,
    auth: viAuth,
    authLook: viAuthLook,
    users: viUsers,
    adminAccounts: viAdminAccounts,
    roles: viRoles,
    audit: viAudit,
    providers: viProviders,
    modelCatalog: viModelCatalog,
    runs: viRuns,
    workflows: viWorkflows,
    workflowReports: viWorkflowReports,
    communityReports: viCommunityReports,
    mediaJobs: viMediaJobs,
    credits: viCredits,
    dashboard: viDashboard,
    smsOutbox: viSmsOutbox,
    phoneVerification: viPhoneVerification,
    settings: viSettings,
    featureSwitches: viFeatureSwitches,
    paymentReviews: viPaymentReviews,
    paymentSettings: viPaymentSettings,
    support: viSupport,
    onboarding: viOnboarding,
    chat: viChat,
    content: viContent,
    trend: viTrend,
  },
  en: {
    common: enCommon,
    auth: enAuth,
    authLook: enAuthLook,
    users: enUsers,
    adminAccounts: enAdminAccounts,
    roles: enRoles,
    audit: enAudit,
    providers: enProviders,
    modelCatalog: enModelCatalog,
    runs: enRuns,
    workflows: enWorkflows,
    workflowReports: enWorkflowReports,
    communityReports: enCommunityReports,
    mediaJobs: enMediaJobs,
    credits: enCredits,
    dashboard: enDashboard,
    smsOutbox: enSmsOutbox,
    phoneVerification: enPhoneVerification,
    settings: enSettings,
    featureSwitches: enFeatureSwitches,
    paymentReviews: enPaymentReviews,
    paymentSettings: enPaymentSettings,
    support: enSupport,
    onboarding: enOnboarding,
    chat: enChat,
    content: enContent,
    trend: enTrend,
  },
});

export default i18n;
export { activeLocale, setLocale };
