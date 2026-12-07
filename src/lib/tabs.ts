export type TabId = 'today' | 'tracker' | 'calendar' | 'settings';

export type SettingsSectionId = 'general' | 'location' | 'voices' | 'updates';

export interface NavigationDestination {
  tab: TabId;
  settingsSection?: SettingsSectionId;
}

export const TABS: { id: TabId; label: string }[] = [
  { id: 'today', label: 'Today' },
  { id: 'tracker', label: 'Tracker' },
  { id: 'calendar', label: 'Calendar' },
  { id: 'settings', label: 'Settings' }
];

export function resolveNavigationTarget(target: string): NavigationDestination {
  switch (target) {
    case 'today':
      return { tab: 'today' };
    case 'tracker':
      return { tab: 'tracker' };
    case 'calendar':
      return { tab: 'calendar' };
    case 'settings':
      return { tab: 'settings' };
    case 'alerts':
    case 'preferences':
      return { tab: 'settings', settingsSection: 'general' };
    case 'location':
      return { tab: 'settings', settingsSection: 'location' };
    case 'voices':
      return { tab: 'settings', settingsSection: 'voices' };
    case 'updates':
      return { tab: 'settings', settingsSection: 'updates' };
    default:
      return { tab: 'today' };
  }
}
