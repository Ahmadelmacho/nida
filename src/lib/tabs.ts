export type TabId = 'today' | 'tracker' | 'voices' | 'alerts' | 'calendar' | 'location';

export const TABS: { id: TabId; label: string }[] = [
  { id: 'today', label: 'Today' },
  { id: 'tracker', label: 'Tracker' },
  { id: 'voices', label: 'Voices' },
  { id: 'alerts', label: 'Alerts' },
  { id: 'calendar', label: 'Calendar' },
  { id: 'location', label: 'Location' }
];
