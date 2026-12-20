export interface NavItem {
  to: string;
  label: string;
  /** Visible only with this permission (or any one of several); omitted = any signed-in user. */
  permission?: string | string[];
}
export interface NavGroup {
  title: string;
  items: NavItem[];
}

// Only routes that exist are listed. Later units append their pages here.
export const NAV: NavGroup[] = [
  {
    title: 'Banking',
    items: [
      { to: '/', label: 'Overview' },
      { to: '/send', label: 'Send money', permission: 'PAYMENT_CREATE_OWN' },
      { to: '/add-money', label: 'Add money', permission: 'FUNDING_REQUEST_OWN' },
      { to: '/activity', label: 'Activity', permission: 'PAYMENT_READ_OWN' },
      { to: '/notifications', label: 'Notifications', permission: 'NOTIFICATION_READ_OWN' },
    ],
  },
  {
    title: 'Operations',
    items: [
      { to: '/ops/payments', label: 'Payments', permission: 'PAYMENT_READ_ANY' },
      { to: '/ops/funding', label: 'Funding', permission: ['FUNDING_REQUEST', 'FUNDING_APPROVE'] },
      { to: '/ops/approvals', label: 'Approvals', permission: ['PAYMENT_REVERSE_REQUEST', 'PAYMENT_REVERSE_APPROVE'] },
      { to: '/ops/reconciliation', label: 'Reconciliation', permission: 'RECONCILIATION_READ' },
    ],
  },
  {
    title: 'Administration',
    items: [
      { to: '/admin/users', label: 'Users', permission: 'USER_READ' },
      { to: '/admin/config', label: 'Configuration', permission: ['CONFIG_READ', 'CONFIG_REQUEST', 'CONFIG_APPROVE'] },
      { to: '/admin/audit', label: 'Audit log', permission: 'AUDIT_READ' },
    ],
  },
  { title: 'Account', items: [{ to: '/security', label: 'Security' }] },
];
