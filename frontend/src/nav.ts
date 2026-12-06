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
      { to: '/deposit', label: 'Add funds', permission: 'DEPOSIT_OWN' },
      { to: '/activity', label: 'Activity', permission: 'PAYMENT_READ_OWN' },
    ],
  },
  { title: 'Account', items: [{ to: '/security', label: 'Security' }] },
];
