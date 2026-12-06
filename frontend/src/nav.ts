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
  { title: 'Banking', items: [{ to: '/', label: 'Overview' }] },
  { title: 'Account', items: [{ to: '/security', label: 'Security' }] },
];
