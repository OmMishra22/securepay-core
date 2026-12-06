export interface NavItem {
  to: string;
  label: string;
  /** Visible only with this permission; omitted = any signed-in user. */
  permission?: string;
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
      { to: '/activity', label: 'Activity', permission: 'PAYMENT_READ_OWN' },
    ],
  },
  {
    title: 'Administration',
    items: [
      { to: '/admin/users', label: 'Users', permission: 'USER_READ' },
      { to: '/admin/audit', label: 'Audit log', permission: 'AUDIT_READ' },
    ],
  },
  { title: 'Account', items: [{ to: '/security', label: 'Security' }] },
];
