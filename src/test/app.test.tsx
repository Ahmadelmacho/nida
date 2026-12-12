import { act, cleanup, fireEvent, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import App from '../App';
import { OdometerClock } from '../components/OdometerClock';
import { SnoozeBanner } from '../components/SnoozeBanner';
import { formatDaylightDuration } from '../components/SolarArc';
import { monthToCsv } from '../lib/csv';
import { createDefaultSettings, emit, resetFallback } from '../lib/fallback';
import { buildDaySchedule, buildMonthSchedule, buildUpcomingOccasions } from '../lib/fallbackSchedule';
import { formatClock, formatCountdown } from '../lib/format';
import { useSchedule, useSnoozes, useTracker } from '../lib/hooks';
import { useTabShortcuts, useZoom } from '../lib/shortcuts';
import type { TabId } from '../lib/tabs';
import { nida, onUpdateStatus } from '../lib/tauri';
import { formatReleaseHighlight, parseReleaseNotes } from '../lib/updates';
import type {
  ActiveAlertPayload,
  LocationConfig,
  MonthSchedule,
  TrackerRange,
  UpdateStatus,
  VoiceCatalogItem
} from '../types/nida';
import { CalendarView } from '../views/CalendarView';
import { prayerWindowProgress } from '../views/TodayView';
import { TrackerView } from '../views/TrackerView';

const DUBAI_MORNING = new Date('2026-06-15T06:00:00Z');
const DECEMBER_SIXTH = new Date('2026-12-06T08:00:00Z');
const OCCASION_IDS = [
  'isra_miraj',
  'mid_shaban',
  'ramadan_start',
  'laylat_al_qadr',
  'eid_al_fitr',
  'arafah',
  'eid_al_adha',
  'tashriq',
  'islamic_new_year',
  'ashura'
];

const freezeClockAtDubaiMorning = (): void => {
  vi.useFakeTimers({ toFake: ['Date'] });
  vi.setSystemTime(DUBAI_MORNING);
};

const openTab = async (label: string): Promise<void> => {
  const nav = await screen.findByRole('navigation', { name: 'Sections' });
  fireEvent.click(within(nav).getByRole('button', { name: label }));
};

const openSettingsSection = async (label: string): Promise<void> => {
  await openTab('Settings');
  const sections = await screen.findByRole('group', { name: 'Settings sections' });
  fireEvent.click(within(sections).getByRole('button', { name: label }));
};

const loadedTodayPrayers = async (): Promise<HTMLElement> => {
  const today = screen.getByRole('region', { name: "Today's prayers" });
  await waitFor(() => within(today).getAllByRole('button').forEach((button) => expect(button).toBeEnabled()));
  return today;
};

const updateStatus = (latestVersion: string | null): UpdateStatus => ({
  available: latestVersion !== null,
  currentVersion: '0.2.5',
  latestVersion,
  notes: null
});

function SnoozeHarness() {
  const { snoozes, cancelSnooze } = useSnoozes();
  return <SnoozeBanner snoozes={snoozes} onCancel={cancelSnooze} />;
}

beforeEach(() => {
  resetFallback({ onboarded: true });
  window.location.hash = '';
  window.localStorage.clear();
});

afterEach(() => {
  cleanup();
  resetFallback();
  vi.restoreAllMocks();
  vi.useRealTimers();
});

describe('OdometerClock', () => {
  it('formats hours, minutes and seconds', () => {
    render(<OdometerClock totalSeconds={6138} />);
    const timer = screen.getByRole('timer', { name: '1h 42m 18s' });
    expect(timer.textContent).toBe('1h42m18s');
  });

  it('drops the hour group under one hour and never goes negative', () => {
    expect(formatCountdown(138)).toBe('02m 18s');
    expect(formatCountdown(-20)).toBe('00m 00s');
    render(<OdometerClock totalSeconds={138} size="compact" />);
    expect(screen.getByRole('timer', { name: '02m 18s' }).textContent).toBe('02m18s');
  });

  it('rolls a digit when the countdown ticks', () => {
    const { rerender, container } = render(<OdometerClock totalSeconds={10} />);
    rerender(<OdometerClock totalSeconds={9} />);
    expect(screen.getByRole('timer', { name: '00m 09s' })).toBeInTheDocument();
    expect(container.querySelectorAll('.odometer-face-out')).toHaveLength(2);
  });
});

describe('fallback prayer calculation', () => {
  it('orders the six times through the day and points London at the Qibla', () => {
    const settings = {
      ...createDefaultSettings(),
      location: { city: 'London', country: 'United Kingdom', latitude: 51.5074, longitude: -0.1278, timezone: 'Europe/London' }
    };
    const schedule = buildDaySchedule(settings, new Set(), new Date('2026-06-15T14:00:00Z'));
    const minutes = schedule.prayers.map((prayer) => prayer.minutesFromMidnight);
    expect(schedule.prayers.map((prayer) => prayer.id)).toEqual(['fajr', 'sunrise', 'dhuhr', 'asr', 'maghrib', 'isha']);
    expect([...minutes].sort((first, second) => first - second)).toEqual(minutes);
    expect(schedule.dateIso).toBe('2026-06-15');
    expect(schedule.nowMinutes).toBeCloseTo(15 * 60, 0);
    expect(Math.abs(schedule.prayers[2].minutesFromMidnight - 781)).toBeLessThan(4);
    expect(Math.abs(schedule.qiblaDegrees - 119)).toBeLessThan(1.5);
    expect(schedule.solarCurve).toHaveLength(145);
    expect(schedule.nextPrayer?.id).toBe('asr');
    expect(schedule.qiblaCompass).toBe('SE');
    expect(buildDaySchedule(createDefaultSettings(), new Set(), DUBAI_MORNING).qiblaCompass).toBe('W');
  });

  it('defaults to the bundled Abdul Basit and Kuwait Fajr voices', async () => {
    const settings = createDefaultSettings();
    expect([settings.regularVoiceId, settings.fajrVoiceId]).toEqual(['abdul_basit', 'kuwait_fajr']);
    const voices = await nida.listVoices();
    [settings.regularVoiceId, settings.fajrVoiceId].forEach((voiceId) =>
      expect(voices.find((voice) => voice.id === voiceId)).toMatchObject({ bundled: true, downloaded: true })
    );
  });

  it('finds the ten Islamic occasions of the coming year in date order', () => {
    const occasions = buildUpcomingOccasions(createDefaultSettings(), 10, DECEMBER_SIXTH);
    expect(occasions.map((occasion) => occasion.id)).toEqual(OCCASION_IDS);
    const distances = occasions.map((occasion) => occasion.daysUntil);
    expect([...distances].sort((first, second) => first - second)).toEqual(distances);
    const ramadan = occasions[2];
    expect(ramadan.name).toBe('First of Ramadan');
    expect(ramadan.hijriLabel).toBe('1 Ramadan 1448 AH');
    expect(ramadan.gregorianIso >= '2027-02-06' && ramadan.gregorianIso <= '2027-02-09').toBe(true);
    expect(ramadan.gregorianLabel).toMatch(/^Feb \d, 2027$/);
    expect(ramadan.isToday).toBe(false);
    expect(buildUpcomingOccasions(createDefaultSettings(), 3, DECEMBER_SIXTH)).toHaveLength(3);
    expect(buildUpcomingOccasions(createDefaultSettings(), 0, DECEMBER_SIXTH)).toEqual([]);

    const [year, month, day] = ramadan.gregorianIso.split('-').map(Number);
    const onTheDay = buildUpcomingOccasions(createDefaultSettings(), 1, new Date(Date.UTC(year, month - 1, day, 8)));
    expect(onTheDay[0]).toMatchObject({ id: 'ramadan_start', daysUntil: 0, isToday: true });
    const row = buildMonthSchedule(createDefaultSettings(), year, month, DECEMBER_SIXTH).days[day - 1];
    expect(row.occasion).toBe('First of Ramadan');
  });

  it('formats clock times in both formats', () => {
    expect(formatClock(0, '12h')).toBe('12:00 AM');
    expect(formatClock(927, '12h')).toBe('3:27 PM');
    expect(formatClock(927, '24h')).toBe('15:27');
  });

  it('computes prayer window progress accurately after Isha, between Fajr and Sunrise, and during the day', () => {
    const settings = createDefaultSettings();
    const afterIsha = buildDaySchedule(settings, new Set(), new Date('2026-06-15T18:00:00Z'));
    const afterIshaProgress = prayerWindowProgress(afterIsha, afterIsha.secondsToNext);
    expect(afterIshaProgress).not.toBeNull();
    expect(afterIshaProgress!.startLabel).toMatch(/^Isha /);
    expect(afterIshaProgress!.endLabel).toMatch(/^Fajr /);
    expect(afterIshaProgress!.ratio).toBeGreaterThan(0.05);
    expect(afterIshaProgress!.ratio).toBeLessThan(0.6);

    const fajrWindow = buildDaySchedule(settings, new Set(), new Date('2026-06-15T00:30:00Z'));
    const fajrProgress = prayerWindowProgress(fajrWindow, fajrWindow.secondsToNext);
    expect(fajrProgress).not.toBeNull();
    expect(fajrProgress!.startLabel).toMatch(/^Fajr /);
    expect(fajrProgress!.endLabel).toMatch(/^Dhuhr /);
    expect(fajrProgress!.ratio).toBeGreaterThan(0);
    expect(fajrProgress!.ratio).toBeLessThan(0.5);

    const beforeFajr = buildDaySchedule(settings, new Set(), new Date('2026-06-14T22:00:00Z'));
    const beforeFajrProgress = prayerWindowProgress(beforeFajr, beforeFajr.secondsToNext);
    expect(beforeFajrProgress).not.toBeNull();
    expect(beforeFajrProgress!.startLabel).toBe('Midnight');
    expect(beforeFajrProgress!.endLabel).toMatch(/^Fajr /);
    expect(beforeFajrProgress!.ratio).toBeGreaterThan(0.3);
    expect(beforeFajrProgress!.ratio).toBeLessThan(0.8);
  });

  it('computes daylight duration from the solar curve across midnight and polar extremes', () => {
    const schedule = buildDaySchedule(createDefaultSettings(), new Set(), DUBAI_MORNING);
    expect(formatDaylightDuration(schedule.solarCurve)).toMatch(/^\d+h \d{2}m daylight$/);
    expect(
      formatDaylightDuration([
        { minutes: 0, altitudeDeg: 10 },
        { minutes: 1440, altitudeDeg: 10 }
      ])
    ).toBe('24h 00m daylight');
    expect(
      formatDaylightDuration([
        { minutes: 0, altitudeDeg: -10 },
        { minutes: 1440, altitudeDeg: -10 }
      ])
    ).toBeNull();
    expect(
      formatDaylightDuration([
        { minutes: 0, altitudeDeg: 5 },
        { minutes: 60, altitudeDeg: -5 },
        { minutes: 180, altitudeDeg: -5 },
        { minutes: 300, altitudeDeg: 5 },
        { minutes: 1440, altitudeDeg: 5 }
      ])
    ).toBe('20h 30m daylight');
  });
});

describe('MainWindow', () => {
  it('renders the Today view with the hero, the timetable and the solar arc', async () => {
    freezeClockAtDubaiMorning();
    const { container } = render(<App />);
    const hero = await screen.findByRole('region', { name: 'Next prayer' });
    expect(within(hero).getByRole('timer')).toBeInTheDocument();
    expect(within(hero).getByRole('button', { name: /^Qibla \d+° [NESW]+$/ })).toBeInTheDocument();

    const timetable = screen.getByRole('list', { name: "Today's prayer times" });
    expect(within(timetable).getAllByRole('button', { name: / at / })).toHaveLength(6);
    expect(within(timetable).getAllByRole('button', { name: /^Mark \w+ prayer$/ })).toHaveLength(5);

    const slider = screen.getByRole('slider', { name: 'Scrub through the day' });
    expect(timetable.compareDocumentPosition(slider) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(container.querySelectorAll('.solar-arc-prayer')).toHaveLength(6);
    expect(container.querySelector('.solar-arc-elapsed')?.getAttribute('d')).toMatch(/^M0\.0 /);
    expect(slider.getAttribute('aria-valuetext')).toMatch(/^Now /);

    fireEvent.keyDown(slider, { key: 'Home' });
    expect(slider.getAttribute('aria-valuenow')).toBe('0');
    expect(slider.getAttribute('aria-valuetext')).toMatch(/nearest Fajr/);
    expect(container.querySelector('.solar-arc-crosshair')).not.toBeNull();

    fireEvent.keyDown(slider, { key: 'Escape' });
    expect(container.querySelector('.solar-arc-crosshair')).toBeNull();
  });

  it('mutes a prayer from its timetable row and tests the adhan', async () => {
    freezeClockAtDubaiMorning();
    render(<App />);
    const row = await screen.findByRole('button', { name: /^Dhuhr at .*alert sound on$/ });
    fireEvent.click(row);
    expect(await screen.findByRole('button', { name: /^Dhuhr at .*alert sound muted$/ })).toBeInTheDocument();
    expect((await nida.getTodaySchedule()).prayers[2].isMuted).toBe(true);

    fireEvent.click(screen.getByRole('button', { name: 'Test adhan' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Stop adhan' }));
    expect(await screen.findByRole('button', { name: 'Test adhan' })).toBeInTheDocument();
  });

  it('disables the mute toggle on prayers that passed today', async () => {
    freezeClockAtDubaiMorning();
    render(<App />);
    const fajr = await screen.findByRole('button', { name: /^Fajr at .*passed today, mute not available$/ });
    expect(fajr).toBeDisabled();
    expect(screen.getByRole('button', { name: /^Sunrise at .*passed today, mute not available$/ })).toBeDisabled();
    expect(screen.getByRole('button', { name: /^Dhuhr at .*alert sound on$/ })).toBeEnabled();

    fireEvent.click(fajr);
    await act(async () => {
      await nida.getAudioState();
    });
    expect((await nida.getTodaySchedule()).prayers.filter((prayer) => prayer.isMuted)).toEqual([]);
  });

  it('opens the Qibla dialog with the bearing and closes on outside click while blocking tab shortcuts', async () => {
    render(<App />);
    fireEvent.click(await screen.findByRole('button', { name: /^Qibla / }));
    const dialog = screen.getByRole('dialog', { name: 'Qibla direction' });
    expect(dialog).toHaveAttribute('open');
    expect(screen.getByRole('img', { name: /^Compass dial with the Qibla at / })).toBeInTheDocument();
    expect(screen.getByText('Bearing')).toBeInTheDocument();

    fireEvent.keyDown(window, { key: 'Tab', shiftKey: true });
    expect(dialog).toHaveAttribute('open');
    expect(screen.getByRole('region', { name: 'Next prayer' })).toBeInTheDocument();

    const inner = dialog.querySelector('.qibla-dialog-inner');
    expect(inner).not.toBeNull();
    fireEvent.pointerDown(inner!);
    fireEvent.click(dialog);
    expect(dialog).toHaveAttribute('open');

    fireEvent.pointerDown(dialog);
    fireEvent.click(dialog);
    await waitFor(() => expect(dialog).not.toHaveAttribute('open'));
  });

  it('switches voices, filters the list and saves the volume', async () => {
    render(<App />);
    await openSettingsSection('Voices');
    const regular = await screen.findByLabelText('Regular adhan');
    fireEvent.change(regular, { target: { value: 'mishary_alafasy' } });
    await waitFor(async () => expect((await nida.getSettings()).regularVoiceId).toBe('mishary_alafasy'));

    const list = screen.getByRole('list', { name: 'Voice list' });
    const everyVoice = within(list).getAllByRole('listitem').length;
    fireEvent.click(screen.getByRole('button', { name: 'Fajr' }));
    const fajrVoices = within(screen.getByRole('list', { name: 'Voice list' })).getAllByRole('listitem');
    expect(fajrVoices.length).toBeLessThan(everyVoice);
    fajrVoices.forEach((item) => expect(item.textContent).toMatch(/Fajr/));

    fireEvent.click(screen.getByRole('button', { name: 'Custom' }));
    expect(screen.getByText(/You have no custom voices yet/)).toBeInTheDocument();

    const volume = screen.getByLabelText(/Volume/);
    fireEvent.change(volume, { target: { value: '40' } });
    expect(screen.getByText('40%')).toBeInTheDocument();
    await waitFor(async () => expect((await nida.getSettings()).volume).toBe(40));
  });

  it('keeps an imported voice when a preference save is pending', async () => {
    render(<App />);
    await openSettingsSection('Voices');
    fireEvent.change(await screen.findByLabelText(/Volume/), { target: { value: '40' } });
    await act(async () => {
      await nida.importCustomVoice('Home recording', 'regular', 'C:/adhan.ogg');
    });
    await waitFor(async () => expect((await nida.getSettings()).volume).toBe(40));
    expect((await nida.getSettings()).customVoices.map((voice) => voice.name)).toEqual(['Home recording']);
  });

  it('does not offer to play or download a custom voice whose file is missing', async () => {
    const missing: VoiceCatalogItem = {
      id: 'custom_lost',
      name: 'Lost recording',
      origin: 'Custom',
      kind: 'regular',
      bundled: false,
      downloaded: false,
      custom: true,
      sizeKb: 0,
      localPath: null
    };
    vi.spyOn(nida, 'listVoices').mockResolvedValue([missing]);
    render(<App />);
    await openSettingsSection('Voices');
    expect(await screen.findByRole('button', { name: 'The file for Lost recording is missing' })).toBeDisabled();
    expect(screen.getByText('File missing')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Download Lost recording' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Delete Lost recording' })).toBeInTheDocument();
  });

  it('previews and downloads a voice', async () => {
    render(<App />);
    await openSettingsSection('Voices');
    fireEvent.click(await screen.findByRole('button', { name: 'Play Masjid an-Nabawi' }));
    expect(await screen.findByRole('button', { name: 'Stop Masjid an-Nabawi' })).toBeInTheDocument();

    expect(screen.getByRole('button', { name: 'Download Masjid al-Aqsa to play it' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: 'Download Masjid al-Aqsa' }));
    expect(await screen.findByRole('progressbar', { name: 'Downloading Masjid al-Aqsa' })).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: 'Delete Masjid al-Aqsa' }, { timeout: 3000 })).toBeInTheDocument();
  });

  it('updates alert rules and preferences from Settings', async () => {
    render(<App />);
    await openSettingsSection('Alerts & General');
    const table = await screen.findByRole('table');
    expect(within(table).getAllByRole('row')).toHaveLength(7);
    expect(table.closest('.table-scroll-wrap')).not.toBeNull();
    expect(within(table).getByRole('columnheader', { name: 'Offset (min)' })).toBeInTheDocument();
    expect(screen.getByLabelText('Quiet during fullscreen apps')).toBeChecked();
    expect(screen.queryByLabelText(/fade-in/i)).toBeNull();

    fireEvent.change(screen.getByLabelText('Fajr early alert'), { target: { value: '30' } });
    fireEvent.change(screen.getByLabelText('Asr at prayer time'), { target: { value: 'chime' } });
    fireEvent.change(screen.getByLabelText('Isha offset in minutes'), { target: { value: '-5' } });
    fireEvent.click(screen.getByLabelText('Dhuhr dua after adhan'));
    fireEvent.click(screen.getByLabelText('Start minimized in tray'));
    expect(screen.getByLabelText('System notifications instead of adhan')).not.toBeChecked();
    fireEvent.click(screen.getByLabelText('System notifications instead of adhan'));

    await waitFor(async () => {
      const saved = await nida.getSettings();
      expect(saved.rules.fajr.preReminderMinutes).toBe(30);
      expect(saved.rules.asr.action).toBe('chime');
      expect(saved.rules.isha.offsetMinutes).toBe(-5);
      expect(saved.rules.dhuhr.playDuaAfter).toBe(true);
      expect(saved.startMinimized).toBe(false);
      expect(saved.notificationsOnly).toBe(true);
    });

    fireEvent.change(screen.getByLabelText('Isha offset in minutes'), { target: { value: '99' } });
    expect(screen.getByLabelText('Isha offset in minutes')).toHaveAttribute('aria-invalid', 'true');

    await openSettingsSection('Updates & About');
    fireEvent.click(screen.getByRole('button', { name: 'Check for updates' }));
    expect(await screen.findByText('Nida 0.2.5 is up to date.')).toBeInTheDocument();
  });

  it('checks for updates in-place from the right-click menu without changing tabs', async () => {
    render(<App />);
    await openTab('Tracker');
    expect(await screen.findByRole('heading', { name: 'Prayer Tracker' })).toBeInTheDocument();

    fireEvent.contextMenu(document.body, { clientX: 40, clientY: 40 });
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Check for updates' }));

    const toast = await screen.findByRole('complementary', { name: 'Update status' });
    expect(toast).toHaveTextContent('Nida 0.2.5 is up to date.');
    expect(screen.getByRole('heading', { name: 'Prayer Tracker' })).toBeInTheDocument();

    fireEvent.click(within(toast).getByRole('button', { name: 'Dismiss update notification' }));
    await waitFor(() => expect(screen.queryByRole('complementary', { name: 'Update status' })).toBeNull());

    const seen: UpdateStatus[] = [];
    const stop = onUpdateStatus((status) => seen.push(status));
    act(() => emit('update-status', updateStatus('0.3.0')));
    const availableToast = await screen.findByRole('complementary', { name: 'Update status' });
    expect(availableToast).toHaveTextContent('Version 0.3.0 is available. You have 0.2.5.');
    expect(screen.getByRole('button', { name: 'Update to Nida 0.3.0' })).toBeInTheDocument();

    fireEvent.click(within(availableToast).getByRole('button', { name: 'Details' }));
    const updateDialog = screen.getByRole('dialog', { name: 'Nida 0.3.0 is ready' });
    expect(updateDialog).toHaveAttribute('open');
    fireEvent.click(within(updateDialog).getByRole('button', { name: 'Download & install' }));
    await waitFor(() =>
      expect(updateDialog).toHaveTextContent('The update is installed. Restart Nida to use it.')
    );
    expect(within(updateDialog).getByRole('button', { name: 'Restart Nida now' })).toBeInTheDocument();
    fireEvent.pointerDown(updateDialog);
    fireEvent.click(updateDialog);
    await waitFor(() => expect(updateDialog).not.toHaveAttribute('open'));

    act(() => emit('update-status', updateStatus('0.4.0')));
    const freshToast = await screen.findByRole('complementary', { name: 'Update status' });
    expect(freshToast).toHaveTextContent('Version 0.4.0 is available. You have 0.2.5.');
    expect(within(freshToast).getByRole('button', { name: 'Install' })).toBeInTheDocument();

    stop();
    expect(seen).toEqual([updateStatus('0.3.0'), updateStatus('0.4.0')]);
  });

  it('formats markdown release notes cleanly in the update toast and details dialog', async () => {
    const rawNotes = [
      "## What's Changed",
      '- **Lower idle CPU usage on desktop:** Hidden main, tray, and alert windows',
      '  stop painting in the tray.',
      '- **Docs:** Refreshed `README.md` screenshots.',
      '',
      '## Downloads',
      '### Windows',
      '- **Installer:** `Nida-Windows-x64-setup.exe`',
      '### Checksums',
      '- `SHA256SUMS.txt`'
    ].join('\n');

    expect(parseReleaseNotes(rawNotes)).toEqual([
      {
        title: 'Lower idle CPU usage on desktop',
        text: 'Hidden main, tray, and alert windows stop painting in the tray.'
      },
      {
        title: 'Docs',
        text: 'Refreshed README.md screenshots.'
      }
    ]);
    expect(formatReleaseHighlight(rawNotes)).toBe('Lower idle CPU usage on desktop (+1 more)');
    expect(parseReleaseNotes('## Faster tray startup')).toEqual([{ text: 'Faster tray startup' }]);
    expect(formatReleaseHighlight('## Faster tray startup')).toBe('Faster tray startup');

    render(<App />);
    await screen.findByRole('region', { name: 'Next prayer' });
    act(() =>
      emit('update-status', {
        ...updateStatus('0.3.0'),
        notes: rawNotes
      })
    );

    const toast = await screen.findByRole('complementary', { name: 'Update status' });
    expect(toast).toHaveTextContent('Lower idle CPU usage on desktop (+1 more)');
    expect(toast.textContent).not.toMatch(/##|Downloads|SHA256SUMS|\*\*/);

    fireEvent.click(within(toast).getByRole('button', { name: 'Details' }));
    const dialog = screen.getByRole('dialog', { name: 'Nida 0.3.0 is ready' });
    const items = within(dialog).getAllByRole('listitem');
    expect(items).toHaveLength(2);
    expect(items[0]).toHaveTextContent('Lower idle CPU usage on desktop: Hidden main, tray, and alert windows stop painting in the tray.');
    expect(items[1]).toHaveTextContent('Docs: Refreshed README.md screenshots.');
    expect(dialog.textContent).not.toMatch(/##|Downloads|SHA256SUMS|\*\*/);
  });

  it('routes legacy and tray navigate events into the right Settings section', async () => {
    render(<App />);
    await screen.findByRole('region', { name: 'Next prayer' });

    act(() => emit('navigate', 'voices'));
    expect(await screen.findByLabelText('Regular adhan')).toBeInTheDocument();

    act(() => emit('navigate', 'location'));
    expect(await screen.findByLabelText('Search for a city')).toBeInTheDocument();

    act(() => emit('navigate', 'updates'));
    expect(await screen.findByRole('button', { name: 'Check for updates' })).toBeInTheDocument();

    act(() => emit('navigate', 'alerts'));
    expect(await screen.findByLabelText('Fajr early alert')).toBeInTheDocument();
  });

  it('sends a test notification from Settings and reports the real error', async () => {
    render(<App />);
    await openSettingsSection('Alerts & General');
    fireEvent.click(await screen.findByRole('button', { name: 'Send test notification' }));
    expect(
      await screen.findByText(
        'Notification requested. If nothing appeared, check Windows Focus Assist or Notifications settings.'
      )
    ).toHaveAttribute('role', 'status');

    vi.spyOn(nida, 'sendTestNotification').mockRejectedValueOnce('Notifications are turned off for Nida.');
    fireEvent.click(screen.getByRole('button', { name: 'Send test notification' }));
    expect(await screen.findByText('Notifications are turned off for Nida.')).toHaveAttribute('role', 'alert');
    expect(screen.queryByText(/^Notification requested/)).toBeNull();
  });

  it('shows four top-level tabs and opens the Tracker', async () => {
    render(<App />);
    const nav = await screen.findByRole('navigation', { name: 'Sections' });
    expect(within(nav).getAllByRole('button').map((button) => button.textContent)).toEqual([
      'Today',
      'Tracker',
      'Calendar',
      'Settings'
    ]);
    await openTab('Tracker');
    expect(await screen.findByRole('heading', { name: 'Prayer Tracker' })).toBeInTheDocument();
    expect(screen.getByRole('region', { name: "Today's prayers" })).toBeInTheDocument();
  });

  it('renders the month calendar, marks today and changes month', async () => {
    render(<App />);
    fireEvent.click(await screen.findByRole('button', { name: 'Calendar' }));
    const table = await screen.findByRole('table');
    const today = new Date();
    const daysInMonth = new Date(today.getFullYear(), today.getMonth() + 1, 0).getDate();
    const bodyRows = within(table).getAllByRole('row').slice(1);
    expect(bodyRows.length).toBeGreaterThanOrEqual(28);
    expect(bodyRows.length).toBeLessThanOrEqual(31);
    expect(table.querySelectorAll('tr[aria-current="date"]')).toHaveLength(1);
    expect(table.closest('.table-scroll-wrap')).not.toBeNull();
    const todayButton = within(screen.getByRole('group', { name: 'Month' })).getByRole('button', { name: 'Today' });
    expect(todayButton).toBeDisabled();

    const label = table.ownerDocument.querySelector('.calendar-heading strong')?.textContent ?? '';
    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    await waitFor(() =>
      expect(document.querySelector('.calendar-heading strong')?.textContent).not.toBe(label)
    );
    expect(document.querySelectorAll('tr[aria-current="date"]')).toHaveLength(0);
    expect(todayButton).toBeEnabled();

    fireEvent.click(todayButton);
    await waitFor(() => expect(document.querySelector('.calendar-heading strong')?.textContent).toBe(label));
    expect(todayButton).toBeDisabled();
    expect(daysInMonth).toBeGreaterThan(27);
  });

  it('drops a slow calendar retry when the month changes', async () => {
    render(<App />);
    await screen.findByRole('region', { name: 'Next prayer' });
    const [year, month] = (await nida.getTodaySchedule()).dateIso.split('-').map(Number);
    const currentMonth = buildMonthSchedule(createDefaultSettings(), year, month);
    let finishRetry: (value: MonthSchedule) => void = () => undefined;
    const loadMonth = vi
      .spyOn(nida, 'getMonthSchedule')
      .mockRejectedValueOnce('The month could not be calculated.')
      .mockReturnValueOnce(
        new Promise<MonthSchedule>((resolve) => {
          finishRetry = resolve;
        })
      );

    await openTab('Calendar');
    expect(await screen.findByText('The month could not be calculated.')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Recalculate month' }));
    expect(await screen.findByText('Calculating the month')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    await screen.findByRole('table');
    const nextLabel = document.querySelector('.calendar-heading strong')?.textContent;
    expect(nextLabel).not.toBe(currentMonth.monthLabel);
    expect(loadMonth).toHaveBeenCalledTimes(3);

    await act(async () => {
      finishRetry(currentMonth);
    });
    expect(document.querySelector('.calendar-heading strong')?.textContent).toBe(nextLabel);
    expect(screen.getByRole('table')).toBeInTheDocument();
    expect(screen.queryByText('Calculating the month')).toBeNull();
  });

  it('reports a CSV export only after the file is saved', async () => {
    const createUrl = vi.fn((): string => {
      throw new Error('The CSV file could not be prepared.');
    });
    URL.createObjectURL = createUrl;
    URL.revokeObjectURL = vi.fn();
    const clickLink = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
    render(<App />);
    fireEvent.click(await screen.findByRole('button', { name: 'Calendar' }));
    await screen.findByRole('table');

    fireEvent.click(screen.getByRole('button', { name: 'Export CSV' }));
    expect(await screen.findByText('The CSV file could not be prepared.')).toHaveAttribute('role', 'alert');
    expect(screen.queryByText(/^Exported /)).toBeNull();
    expect(clickLink).not.toHaveBeenCalled();

    createUrl.mockImplementation(() => 'blob:nida-month');
    fireEvent.click(screen.getByRole('button', { name: 'Export CSV' }));
    expect(await screen.findByText(/^Exported nida-\d{4}-\d{2}\.csv$/)).toHaveAttribute('role', 'status');
    expect(clickLink).toHaveBeenCalledTimes(1);
  });

  it('exports a month as CSV text', () => {
    const month = buildMonthSchedule(createDefaultSettings(), 2026, 2, new Date('2026-02-10T08:00:00Z'));
    const lines = monthToCsv(month).split('\r\n');
    expect(month.days).toHaveLength(28);
    expect(month.days.filter((day) => day.isToday).map((day) => day.dayNumber)).toEqual([10]);
    expect(lines).toHaveLength(29);
    expect(lines[0]).toBe('Date,Weekday,Hijri,Fajr,Sunrise,Dhuhr,Asr,Maghrib,Isha');
    expect(lines[1].startsWith('2026-02-01,Sun,')).toBe(true);
  });

  it('searches for a city and validates manual coordinates', async () => {
    render(<App />);
    await openSettingsSection('Location');
    fireEvent.change(await screen.findByLabelText('Search for a city'), { target: { value: 'lond' } });
    fireEvent.click(await screen.findByRole('button', { name: /^London/ }));
    await waitFor(async () => expect((await nida.getSettings()).location.timezone).toBe('Europe/London'));
    expect(screen.getByText('London, United Kingdom')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('Search for a city'), { target: { value: 'zzzz' } });
    expect(await screen.findByText(/No city matches "zzzz"/)).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('Latitude'), { target: { value: '120' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save coordinates' }));
    expect(screen.getByText('Enter a latitude from -90 to 90.')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('Latitude'), { target: { value: '21.4225' } });
    fireEvent.change(screen.getByLabelText('Longitude'), { target: { value: '39.8262' } });
    fireEvent.change(screen.getByLabelText('Timezone'), { target: { value: 'Asia/Riyadh' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save coordinates' }));
    await waitFor(async () => expect((await nida.getSettings()).location.city).toBe('Custom location'));

    expect(screen.getByLabelText('Calculation method').querySelectorAll('option')).toHaveLength(12);
  });

  it('ignores a slow location detection after the user picks a city', async () => {
    let finishDetection: (location: LocationConfig) => void = () => undefined;
    vi.spyOn(nida, 'detectLocation').mockReturnValue(
      new Promise<LocationConfig>((resolve) => {
        finishDetection = resolve;
      })
    );
    render(<App />);
    await openSettingsSection('Location');
    fireEvent.click(await screen.findByRole('button', { name: 'Auto-detect location' }));
    expect(screen.getByRole('button', { name: 'Detecting location' })).toBeDisabled();

    const search = screen.getByLabelText('Search for a city');
    fireEvent.change(search, { target: { value: 'lond' } });
    expect(screen.getByRole('button', { name: 'Auto-detect location' })).toBeEnabled();
    expect(await screen.findByRole('button', { name: /^London/ })).toBeInTheDocument();

    fireEvent.change(search, { target: { value: 'londo' } });
    expect(screen.queryByRole('button', { name: /^London/ })).toBeNull();
    fireEvent.click(await screen.findByRole('button', { name: /^London/ }));

    await act(async () => {
      finishDetection({
        city: 'Makkah',
        country: 'Saudi Arabia',
        latitude: 21.4225,
        longitude: 39.8262,
        timezone: 'Asia/Riyadh'
      });
    });
    await waitFor(async () => expect((await nida.getSettings()).location.city).toBe('London'));
    expect(screen.getByText('London, United Kingdom')).toBeInTheDocument();
    expect(screen.queryByText('Makkah, Saudi Arabia')).toBeNull();
  });

  it('ignores a location detection that finishes after the picker closes', async () => {
    let finishDetection: (location: LocationConfig) => void = () => undefined;
    vi.spyOn(nida, 'detectLocation').mockReturnValue(
      new Promise<LocationConfig>((resolve) => {
        finishDetection = resolve;
      })
    );
    render(<App />);
    await openSettingsSection('Location');
    fireEvent.click(await screen.findByRole('button', { name: 'Auto-detect location' }));
    await openTab('Today');
    await act(async () => {
      finishDetection({
        city: 'Makkah',
        country: 'Saudi Arabia',
        latitude: 21.4225,
        longitude: 39.8262,
        timezone: 'Asia/Riyadh'
      });
    });
    await openSettingsSection('Alerts & General');
    fireEvent.click(await screen.findByLabelText('Start minimized in tray'));
    await waitFor(async () => expect((await nida.getSettings()).startMinimized).toBe(false));
    expect((await nida.getSettings()).location.city).toBe('Dubai');
  });

  it('switches between the Dark and Light themes', async () => {
    render(<App />);
    fireEvent.click(await screen.findByRole('button', { name: 'Switch to Light theme' }));
    await waitFor(() => expect(document.documentElement.dataset.mode).toBe('light'));
    expect(screen.getByRole('button', { name: 'Switch to Dark theme' })).toHaveTextContent('Light');
    expect(document.body.textContent).not.toMatch(/Charcoal|Paper/);
  });

  it('shows the first-run setup until it is finished', async () => {
    resetFallback();
    render(<App />);
    expect(await screen.findByRole('heading', { name: 'Where do you pray?' })).toBeInTheDocument();
    expect(screen.queryByRole('navigation')).toBeNull();

    fireEvent.click(screen.getByRole('button', { name: 'Continue to voice' }));
    expect(screen.getByRole('heading', { name: 'Pick your muezzin' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Finish setup' }));

    expect(await screen.findByRole('region', { name: 'Next prayer' })).toBeInTheDocument();
    await waitFor(async () => expect((await nida.getSettings()).onboarded).toBe(true));
  });
});

describe('TrackerView', () => {
  const at = (time: string) => buildDaySchedule(createDefaultSettings(), new Set(), new Date(`2026-12-02T${time}Z`));

  it('updates an open tracker at Dhuhr without waiting for a minute refresh', async () => {
    const dhuhr = at('06:00').nextPrayer!;
    vi.useFakeTimers();
    vi.setSystemTime(dhuhr.timestampMs - 1000);
    const { result } = renderHook(() => {
      const { schedule } = useSchedule();
      return useTracker('2026-12-02', '2026-12-02', schedule);
    });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(999);
    });
    expect(result.current.loading).toBe(false);
    expect(result.current.markFor('2026-12-02', 'fajr')).toBeUndefined();
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1);
    });
    expect(result.current.markFor('2026-12-02', 'fajr')).toBe('missed');
  });

  it('uses the next obligatory prayer as the deadline, including across midnight', async () => {
    const { rerender } = render(<TrackerView todayIso="2026-12-02" schedule={at('00:00')} />);
    const today = await loadedTodayPrayers();
    expect(screen.getByRole('button', { name: /^Isha, Tuesday,? 1 December, not marked$/ })).toBeEnabled();
    expect(screen.getByRole('status')).toHaveTextContent('9 missed');

    rerender(<TrackerView todayIso="2026-12-02" schedule={at('06:00')} />);
    expect(screen.getByRole('button', { name: /^Isha, Tuesday,? 1 December, missed$/ })).toBeEnabled();
    expect(within(today).getByRole('button', { name: 'Fajr today, not marked' })).toBeEnabled();

    rerender(<TrackerView todayIso="2026-12-02" schedule={at('09:00')} />);
    expect(screen.getByRole('status')).toHaveTextContent('11 missed');
    expect(within(today).getByRole('button', { name: 'Dhuhr today, not marked' })).toBeEnabled();
    expect((await nida.getTrackerRange('2026-11-30', '2026-12-02')).entries).toEqual([]);
    fireEvent.click(within(today).getByRole('button', { name: 'Fajr today, missed' }));
    expect(screen.getByRole('status')).toHaveTextContent('1 on time · 0 late · 10 missed');
    await waitFor(async () =>
      expect((await nida.getTrackerRange('2026-12-02', '2026-12-02')).entries).toEqual([
        { dateIso: '2026-12-02', prayerId: 'fajr', status: 'on_time' }
      ])
    );
  });

  it('keeps Maghrib open when an adjusted Isha falls after midnight', async () => {
    const beforeFajr = at('00:00');
    const afterMidnight = {
      ...beforeFajr,
      nextPrayer: { ...beforeFajr.prayers.find((prayer) => prayer.id === 'isha')!, isNext: true },
      prayers: beforeFajr.prayers.map((prayer) => ({ ...prayer, isNext: false }))
    };
    const { rerender } = render(<TrackerView todayIso="2026-12-02" schedule={afterMidnight} />);
    await loadedTodayPrayers();
    expect(screen.getByRole('button', { name: /^Maghrib, Tuesday,? 1 December, not marked$/ })).toBeEnabled();
    rerender(<TrackerView todayIso="2026-12-02" schedule={beforeFajr} />);
    expect(screen.getByRole('button', { name: /^Maghrib, Tuesday,? 1 December, missed$/ })).toBeEnabled();
  });

  it('ticks a saved missed prayer immediately', async () => {
    await nida.setPrayerMark('2026-12-02', 'fajr', 'missed');
    render(<TrackerView todayIso="2026-12-02" schedule={at('09:00')} />);
    const today = await loadedTodayPrayers();
    fireEvent.click(within(today).getByRole('button', { name: 'Fajr today, missed' }));
    expect(within(today).getByRole('button', { name: 'Fajr today, on time' })).toBeEnabled();
  });

  it('lets an unexpired prayer return to unmarked', async () => {
    const { unmount } = render(<TrackerView todayIso="2026-12-02" schedule={at('06:00')} />);
    const today = await loadedTodayPrayers();
    const summary = screen.getByRole('status');
    expect(within(today).getAllByRole('button')).toHaveLength(5);
    expect(summary).toHaveTextContent('0 on time · 0 late · 10 missed');

    fireEvent.click(within(today).getByRole('button', { name: 'Fajr today, not marked' }));
    expect(await within(today).findByRole('button', { name: 'Fajr today, on time' })).toBeInTheDocument();
    expect(summary).toHaveTextContent('1 on time · 0 late · 10 missed');
    const cell = screen.getByRole('button', { name: /^Fajr, Wednesday,? 2 December, on time$/ });
    expect(cell.querySelector('.pcheck')?.getAttribute('data-status')).toBe('on_time');
    await waitFor(async () =>
      expect((await nida.getTrackerRange('2026-12-02', '2026-12-02')).entries).toEqual([
        { dateIso: '2026-12-02', prayerId: 'fajr', status: 'on_time' }
      ])
    );

    unmount();
    render(<TrackerView todayIso="2026-12-02" schedule={at('06:00')} />);
    const reopened = screen.getByRole('region', { name: "Today's prayers" });
    let current = 'on time';
    for (const next of ['late', 'not marked', 'on time']) {
      fireEvent.click(await within(reopened).findByRole('button', { name: `Fajr today, ${current}` }));
      expect(await within(reopened).findByRole('button', { name: `Fajr today, ${next}` })).toBeInTheDocument();
      current = next;
    }
    await waitFor(async () =>
      expect((await nida.getTrackerRange('2026-12-02', '2026-12-02')).entries.map((entry) => entry.status)).toEqual([
        'on_time'
      ])
    );
  });

  it('marks any day of the week from the table, but no day after today', async () => {
    render(<TrackerView todayIso="2026-12-02" schedule={at('06:00')} />);
    const table = screen.getByRole('table');
    expect(within(table).getAllByRole('columnheader')).toHaveLength(8);
    expect(within(table).getAllByRole('button')).toHaveLength(35);
    expect(table.querySelectorAll('th[aria-current="date"]')).toHaveLength(1);
    expect(screen.getByRole('button', { name: /^Isha, Thursday,? 3 December, not marked$/ })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Next' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'This week' })).toBeDisabled();
    await loadedTodayPrayers();

    const monday = screen.getByRole('button', { name: /^Asr, Monday,? 30 November, missed$/ });
    fireEvent.click(monday);
    fireEvent.click(monday);
    expect(await screen.findByRole('button', { name: /^Asr, Monday,? 30 November, late$/ })).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('0 on time · 1 late · 9 missed');

    await act(async () => {
      await nida.setPrayerMark('2026-12-01', 'isha', 'missed');
    });
    expect(await screen.findByRole('button', { name: /^Isha, Tuesday,? 1 December, missed$/ })).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Previous' }));
    expect(await screen.findByRole('button', { name: /^Asr, Monday,? 23 November, missed$/ })).toBeEnabled();
    expect(screen.getByRole('status')).toHaveTextContent('0 on time · 0 late · 35 missed');
    expect(screen.getByRole('button', { name: 'Next' })).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: 'This week' }));
    expect(await screen.findByRole('button', { name: /^Asr, Monday,? 30 November, late$/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'This week' })).toBeDisabled();
    expect(screen.getByText('Late')).toBeInTheDocument();
    expect(screen.queryByText(/Prayed late/i)).toBeNull();
  });

  it('puts a mark back when the save fails', async () => {
    render(<TrackerView todayIso="2026-12-02" schedule={at('06:00')} />);
    const today = await loadedTodayPrayers();
    vi.spyOn(nida, 'setPrayerMark').mockRejectedValueOnce('The tracker file is locked.');
    fireEvent.click(within(today).getByRole('button', { name: 'Dhuhr today, not marked' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The prayer tracker did not respond.');
    expect(within(today).getByRole('button', { name: 'Dhuhr today, not marked' })).toBeInTheDocument();
    expect((await nida.getTrackerRange('2026-12-02', '2026-12-02')).entries).toEqual([]);

    fireEvent.click(within(today).getByRole('button', { name: 'Dhuhr today, not marked' }));
    expect(await within(today).findByRole('button', { name: 'Dhuhr today, on time' })).toBeInTheDocument();
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('ignores taps until the saved marks load, so a saved mark is never overwritten', async () => {
    await nida.setPrayerMark('2026-12-02', 'fajr', 'late');
    const saved = await nida.getTrackerRange('2026-11-30', '2026-12-06');
    let finishLoad: (range: TrackerRange) => void = () => undefined;
    vi.spyOn(nida, 'getTrackerRange').mockReturnValueOnce(
      new Promise<TrackerRange>((resolve) => {
        finishLoad = resolve;
      })
    );
    const saveMark = vi.spyOn(nida, 'setPrayerMark');
    const { result } = renderHook(() => useTracker('2026-11-30', '2026-12-06', at('06:00')));
    expect(result.current).toMatchObject({ loading: true, loadError: null, failed: false });

    await act(async () => {
      await result.current.cycleMark('2026-12-02', 'fajr');
      await result.current.setMark('2026-12-02', 'fajr', 'missed');
    });
    expect(saveMark).not.toHaveBeenCalled();
    expect(result.current.markFor('2026-12-02', 'fajr')).toBeUndefined();
    expect(result.current.loading).toBe(true);

    await act(async () => {
      finishLoad(saved);
    });
    expect(result.current.loading).toBe(false);
    expect(result.current.markFor('2026-12-02', 'fajr')).toBe('late');

    await act(async () => {
      await result.current.cycleMark('2026-12-02', 'fajr');
    });
    expect(saveMark).toHaveBeenCalledWith('2026-12-02', 'fajr', null);
  });

  it('blocks the circles and offers a retry when the saved marks do not load', async () => {
    vi.spyOn(nida, 'getTrackerRange').mockRejectedValueOnce('The tracker file is locked.');
    const saveMark = vi.spyOn(nida, 'setPrayerMark');
    render(<TrackerView todayIso="2026-12-02" schedule={at('06:00')} />);
    const today = screen.getByRole('region', { name: "Today's prayers" });
    within(today).getAllByRole('button').forEach((button) => expect(button).toBeDisabled());

    expect(await screen.findByRole('alert')).toHaveTextContent('The tracker file is locked.');
    const fajr = within(today).getByRole('button', { name: 'Fajr today, not marked' });
    const monday = screen.getByRole('button', { name: /^Asr, Monday,? 30 November, not marked$/ });
    expect(fajr).toBeDisabled();
    expect(monday).toBeDisabled();
    fireEvent.click(fajr);
    fireEvent.click(monday);
    expect(saveMark).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    await waitFor(() => expect(fajr).toBeEnabled());
    expect(monday).toBeEnabled();
    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.getByRole('button', { name: /^Isha, Thursday,? 3 December, not marked$/ })).toBeDisabled();
  });
});

describe('CalendarView occasions', () => {
  it('lists upcoming Islamic occasions and names them on the calendar rows', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(DECEMBER_SIXTH);
    render(<CalendarView todayIso="2026-12-06" refreshKey="" />);
    const strip = await screen.findByRole('region', { name: 'Upcoming Islamic occasions' });
    expect(within(strip).getAllByRole('listitem')).toHaveLength(4);
    expect(within(strip).getByText('First of Ramadan').closest('li')?.textContent).toMatch(
      /^First of Ramadan1 Ramadan 1448 AH · Feb \d, 2027 · in \d+ days$/
    );

    fireEvent.click(within(strip).getByRole('button', { name: 'View all' }));
    const names = within(strip)
      .getAllByRole('listitem')
      .map((item) => item.querySelector('.occasion-name')?.textContent);
    expect(names).toHaveLength(10);
    expect(names).toEqual(expect.arrayContaining(['Eid al-Fitr', 'Day of Arafah', 'Eid al-Adha', 'Laylat al-Qadr']));
    expect(within(strip).getByText(/The real start depends on the moon sighting/)).toBeInTheDocument();
    fireEvent.click(within(strip).getByRole('button', { name: 'Show fewer' }));
    expect(within(strip).getAllByRole('listitem')).toHaveLength(4);

    const heading = (): string => document.querySelector('.calendar-heading strong')?.textContent ?? '';
    await waitFor(() => expect(heading()).toBe('December 2026'));
    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    await waitFor(() => expect(heading()).toBe('January 2027'));
    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    await waitFor(() => expect(heading()).toBe('February 2027'));
    const row = within(screen.getByRole('table')).getByText(/First of Ramadan/).closest('tr');
    expect(row?.textContent).toMatch(/1 Ram/);
  });

  it('shows the calendar without the strip when occasions do not load', async () => {
    vi.spyOn(nida, 'getUpcomingOccasions').mockRejectedValue('The occasions could not be calculated.');
    render(<CalendarView todayIso="2026-12-06" refreshKey="" />);
    expect(await screen.findByRole('table')).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Upcoming Islamic occasions' })).toBeNull();
  });
});

describe('SnoozeBanner', () => {
  it('shows a live snooze and cancels it', async () => {
    render(<SnoozeHarness />);
    expect(screen.queryByRole('status', { name: 'Active snoozes' })).toBeNull();
    await act(async () => {
      await nida.snoozeAlert(5);
    });
    const banner = await screen.findByRole('status', { name: 'Active snoozes' });
    expect(banner).toHaveTextContent(/Snoozed: \w+ in \d+m \d\ds/);
    expect(await nida.getActiveAlert()).toBeNull();

    fireEvent.click(within(banner).getByRole('button', { name: /^Cancel \w+ snooze$/ }));
    await waitFor(() => expect(screen.queryByRole('status', { name: 'Active snoozes' })).toBeNull());
    expect(await nida.listSnoozes()).toEqual([]);
  });
});

describe('keyboard shortcuts', () => {
  it('zooms with Ctrl and plus, minus, zero or the wheel, inside the limits', () => {
    const { result, unmount } = renderHook(() => useZoom('main'));
    const press = (key: string, ctrlKey = true): boolean => fireEvent.keyDown(window, { key, ctrlKey });
    expect(result.current.zoom).toBe(1);

    expect(press('=')).toBe(false);
    expect(press('+')).toBe(false);
    expect(result.current.zoom).toBe(1.2);
    expect(press('0')).toBe(false);
    expect(result.current.zoom).toBe(1);
    expect(press('=', false)).toBe(true);
    expect(result.current.zoom).toBe(1);

    ['-', '-', '-', '-'].forEach((key) => press(key));
    expect(result.current.zoom).toBe(0.75);
    press('=');
    expect(result.current.zoom).toBe(0.8);
    Array.from({ length: 12 }).forEach(() => press('='));
    expect(result.current.zoom).toBe(1.5);

    expect(fireEvent.wheel(window, { deltaY: 120, ctrlKey: true })).toBe(false);
    expect(result.current.zoom).toBe(1.4);
    expect(fireEvent.wheel(window, { deltaY: -120, ctrlKey: true })).toBe(false);
    expect(fireEvent.wheel(window, { deltaY: -120 })).toBe(true);
    expect(result.current.zoom).toBe(1.5);

    const pinch = (deltaY: number, times: number): void =>
      Array.from({ length: times }).forEach(() => fireEvent.wheel(window, { deltaY, ctrlKey: true }));
    pinch(10, 9);
    expect(result.current.zoom).toBe(1.5);
    pinch(10, 1);
    expect(result.current.zoom).toBe(1.4);
    pinch(10, 20);
    expect(result.current.zoom).toBe(1.2);
    pinch(-250, 1);
    expect(result.current.zoom).toBe(1.4);
    pinch(-25, 2);
    expect(result.current.zoom).toBe(1.5);
    press('-');

    expect(window.localStorage.getItem('nida.zoom.main')).toBe('1.4');
    expect(document.documentElement.style.zoom).toBe('1.4');
    unmount();
    expect(renderHook(() => useZoom('main')).result.current.zoom).toBe(1.4);
    expect(renderHook(() => useZoom('tray')).result.current.zoom).toBe(1);
  });

  it('cycles tabs left-to-right with Shift+Tab and Ctrl+Tab, backward with Ctrl+Shift+Tab, and jumps with Ctrl+digit', () => {
    const { result, rerender } = renderHook(
      ({ enabled }: { enabled?: boolean }) => {
        const [tab, setTab] = useState<TabId>('today');
        useTabShortcuts(tab, setTab, enabled);
        return tab;
      },
      { initialProps: {} }
    );
    const press = (
      key: string,
      modifiers: { ctrlKey?: boolean; shiftKey?: boolean } = { ctrlKey: true },
      code = key
    ): boolean => fireEvent.keyDown(window, { key, code, ...modifiers });

    expect(press('Tab')).toBe(false);
    expect(result.current).toBe('tracker');
    expect(press('Tab', { ctrlKey: true, shiftKey: true })).toBe(false);
    expect(result.current).toBe('today');
    press('Tab', { ctrlKey: true, shiftKey: true });
    expect(result.current).toBe('settings');
    press('Tab');
    expect(result.current).toBe('today');

    expect(press('(', { ctrlKey: true }, 'Digit3')).toBe(false);
    expect(result.current).toBe('calendar');
    press('é', { ctrlKey: true }, 'Digit2');
    expect(result.current).toBe('tracker');
    expect(press('9', { ctrlKey: true }, 'Digit9')).toBe(false);
    expect(result.current).toBe('settings');
    press('1', { ctrlKey: true }, 'Numpad1');
    expect(result.current).toBe('today');
    press('4', { ctrlKey: true }, 'Digit4');
    expect(result.current).toBe('settings');
    expect(press('5', { ctrlKey: true }, 'Digit5')).toBe(true);
    expect(press('5', { ctrlKey: true }, 'KeyT')).toBe(true);
    expect(press('3', { ctrlKey: true, shiftKey: true }, 'Digit3')).toBe(true);
    expect(press('4', {}, 'Digit4')).toBe(true);

    expect(press('Tab', { shiftKey: true })).toBe(false);
    expect(result.current).toBe('today');
    expect(press('Tab', { shiftKey: true })).toBe(false);
    expect(result.current).toBe('tracker');
    expect(press('Tab', { ctrlKey: true })).toBe(false);
    expect(result.current).toBe('calendar');

    const input = document.createElement('input');
    document.body.appendChild(input);
    expect(fireEvent.keyDown(input, { key: 'Tab', shiftKey: true })).toBe(true);
    expect(result.current).toBe('calendar');
    input.remove();

    rerender({ enabled: false });
    expect(press('Tab')).toBe(true);
    expect(press('1', { ctrlKey: true }, 'Digit1')).toBe(true);
    expect(result.current).toBe('calendar');
    rerender({ enabled: true });
    expect(press('1', { ctrlKey: true }, 'Digit1')).toBe(false);
    expect(result.current).toBe('today');
  });
});

describe('TrayPopoverWindow', () => {
  it('mutes and restores the next prayer from the tray without changing its mark', async () => {
    freezeClockAtDubaiMorning();
    window.location.hash = '#/tray';
    render(<App />);
    const list = await screen.findByRole('list', { name: "Today's prayers" });
    const rows = within(list).getAllByRole('listitem');
    expect(rows).toHaveLength(5);
    expect(list.textContent).not.toMatch(/Sunrise/);
    expect(screen.getByRole('timer')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Open Nida' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Stop adhan' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Mute Dhuhr' }));
    const unmute = await screen.findByRole('button', { name: 'Unmute Dhuhr' });
    expect((await nida.getTodaySchedule()).nextPrayer?.isMuted).toBe(true);
    expect(within(list).getByRole('button', { name: /^Mark Dhuhr at .+, muted$/ })).toBeEnabled();
    fireEvent.click(unmute);
    expect(await screen.findByRole('button', { name: 'Mute Dhuhr' })).toBeEnabled();
    expect((await nida.getTodaySchedule()).nextPrayer?.isMuted).toBe(false);
  });

  it('offers Stop adhan while audio plays', async () => {
    window.location.hash = '#/tray';
    await nida.testAdhan('dhuhr');
    render(<App />);
    fireEvent.click(await screen.findByRole('button', { name: 'Stop adhan' }));
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Stop adhan' })).toBeNull());
  });

  it('tracks prayers directly from the tray popover and syncs external marks', async () => {
    freezeClockAtDubaiMorning();
    window.location.hash = '#/tray';
    render(<App />);
    const list = await screen.findByRole('list', { name: "Today's prayers" });
    await waitFor(() => within(list).getAllByRole('button').forEach((button) => expect(button).toBeEnabled()));

    const fajrButton = within(list).getByRole('button', { name: /^Mark Fajr at / });
    fireEvent.click(fajrButton);
    await waitFor(() =>
      expect(within(list).getByRole('button', { name: /^Fajr at .+, marked on time, click to change$/ })).toBeInTheDocument()
    );

    fireEvent.click(within(list).getByRole('button', { name: /^Fajr at .+, marked on time, click to change$/ }));
    await waitFor(() =>
      expect(within(list).getByRole('button', { name: /^Fajr at .+, marked late, click to change$/ })).toBeInTheDocument()
    );

    const schedule = await nida.getTodaySchedule();
    const range = await nida.getTrackerRange(schedule.dateIso, schedule.dateIso);
    expect(range.entries).toEqual(expect.arrayContaining([{ dateIso: schedule.dateIso, prayerId: 'fajr', status: 'late' }]));

    await nida.setPrayerMark(schedule.dateIso, 'dhuhr', 'on_time');
    await waitFor(() =>
      expect(within(list).getByRole('button', { name: /^Dhuhr at .+, marked on time, click to change$/ })).toBeInTheDocument()
    );

    await nida.toggleMutePrayer('asr');
    await waitFor(() =>
      expect(within(list).getByRole('button', { name: /^Mark Asr at .+, muted$/ })).toBeInTheDocument()
    );
  });

  it('blocks stale tray marks while a focus schedule refresh is pending across midnight', async () => {
    window.location.hash = '#/tray';
    const settings = createDefaultSettings();
    const yesterday = buildDaySchedule(settings, new Set(), new Date('2026-06-14T18:00:00Z'));
    const today = buildDaySchedule(settings, new Set(), new Date('2026-06-15T06:00:00Z'));

    let resolveNext!: (schedule: typeof today) => void;
    let calls = 0;
    vi.spyOn(nida, 'getTodaySchedule').mockImplementation(() => {
      calls += 1;
      if (calls === 1) {
        return Promise.resolve(yesterday);
      }
      return new Promise((resolve) => {
        resolveNext = resolve;
      });
    });
    const setMarkSpy = vi.spyOn(nida, 'setPrayerMark');

    render(<App />);
    const list = await screen.findByRole('list', { name: "Today's prayers" });
    await waitFor(() => within(list).getAllByRole('button').forEach((button) => expect(button).toBeEnabled()));

    act(() => {
      window.dispatchEvent(new Event('focus'));
    });

    const fajrButton = within(list).getByRole('button', { name: /^Fajr at .+, marked missed/ });
    expect(fajrButton).toBeDisabled();
    fireEvent.click(fajrButton);
    expect(setMarkSpy).not.toHaveBeenCalled();

    await act(async () => {
      resolveNext(today);
    });
    await waitFor(() => expect(within(list).getByRole('button', { name: /^Mark Fajr at / })).toBeEnabled());
    fireEvent.click(within(list).getByRole('button', { name: /^Mark Fajr at / }));
    await waitFor(() => expect(setMarkSpy).toHaveBeenCalledWith(today.dateIso, 'fajr', 'on_time'));
  });

  it('distinguishes a failed tray focus reload from a save failure and clears it on retry', async () => {
    window.location.hash = '#/tray';
    render(<App />);
    const list = await screen.findByRole('list', { name: "Today's prayers" });
    await waitFor(() => within(list).getAllByRole('button').forEach((button) => expect(button).toBeEnabled()));

    const originalRange = nida.getTrackerRange.bind(nida);
    const rangeSpy = vi
      .spyOn(nida, 'getTrackerRange')
      .mockRejectedValueOnce(new Error('disk busy'))
      .mockImplementation(originalRange);

    act(() => {
      window.dispatchEvent(new Event('focus'));
    });

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Could not load marks.');
    expect(alert).not.toHaveTextContent('Could not save prayer mark.');

    fireEvent.click(within(alert).getByRole('button', { name: 'Retry' }));
    await waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
    expect(rangeSpy).toHaveBeenCalledTimes(2);
  });
});

describe('FloatingAlertWindow', () => {
  it('renders the alert with progress, stop, snooze and the dua', async () => {
    window.location.hash = '#/alert';
    await nida.testAdhan('dhuhr');
    const { container } = render(<App />);
    expect(await screen.findByRole('heading', { level: 1 })).toBeInTheDocument();
    expect(await screen.findByRole('progressbar', { name: 'Adhan progress' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Snooze 5m' })).toBeInTheDocument();
    expect(screen.getByText('Dua after the adhan')).toBeInTheDocument();
    expect(container.querySelector('details [lang="ar"]')?.textContent).toMatch(/الدعوة التامة/);

    fireEvent.click(screen.getByRole('button', { name: 'Stop adhan' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Dismiss alert' }));
    expect(await screen.findByText('No alert is waiting.')).toBeInTheDocument();
    expect(await nida.getActiveAlert()).toBeNull();
  });

  it('offers Dismiss alert when the alert owns no audio while another sound plays', async () => {
    window.location.hash = '#/alert';
    const silent: ActiveAlertPayload = {
      kind: 'pre_reminder',
      prayerId: 'asr',
      prayerName: 'Asr',
      prayerArabic: 'العصر',
      timeLabel: '3:27 PM',
      voiceName: null,
      message: 'Asr is in 10 minutes.',
      isPlayingAudio: false
    };
    vi.spyOn(nida, 'getActiveAlert').mockResolvedValue(silent);
    await nida.playVoicePreview('madinah_haram');
    render(<App />);
    expect(await screen.findByRole('button', { name: 'Dismiss alert' })).toBeInTheDocument();
    await act(async () => {
      await nida.getAudioState();
    });
    expect((await nida.getAudioState()).isPlaying).toBe(true);
    expect(screen.getByText('Asr is in 10 minutes.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Dismiss alert' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Stop adhan' })).toBeNull();
    expect(screen.queryByRole('progressbar')).toBeNull();
  });
});

describe('AccountModal and Sync', () => {
  it('signs in with a 6-digit email code, remembers the email on sign out, and lets the user forget it', async () => {
    render(<App />);
    const signInBtn = await screen.findByRole('button', { name: 'Sign in to sync' });
    fireEvent.click(signInBtn);

    const dialog = screen.getByRole('dialog', { name: 'Sign in to Nida' });
    const emailInput = within(dialog).getByLabelText('Email address');
    fireEvent.change(emailInput, { target: { value: 'ahmad@example.com' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Send 6-digit code' }));

    const otpInput = await within(dialog).findByLabelText('6-digit verification code');
    fireEvent.change(otpInput, { target: { value: '123456' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Verify and sign in' }));

    expect(await within(dialog).findByText('ahmad@example.com')).toBeInTheDocument();
    expect(within(dialog).getByText('Live · synced')).toBeInTheDocument();

    fireEvent.click(within(dialog).getByRole('button', { name: 'Sign out' }));
    expect(await within(dialog).findByText('Last signed in with email')).toBeInTheDocument();
    expect(within(dialog).getByText('ahmad@example.com')).toBeInTheDocument();

    fireEvent.click(within(dialog).getByRole('button', { name: 'Forget' }));
    await waitFor(() => expect(within(dialog).queryByText('Last signed in with email')).toBeNull());
  });

  it('shows waiting state for Google sign-in and allows cancelling', async () => {
    render(<App />);
    fireEvent.click(await screen.findByRole('button', { name: 'Sign in to sync' }));
    const dialog = screen.getByRole('dialog', { name: 'Sign in to Nida' });

    fireEvent.click(within(dialog).getByRole('button', { name: 'Continue with Google' }));
    expect(await within(dialog).findByText(/Complete Google sign-in in your browser/)).toBeInTheDocument();

    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel Google sign-in' }));
    expect(await within(dialog).findByRole('button', { name: 'Continue with Google' })).toBeInTheDocument();
  });

  it('closes the Nida Sync dialog when clicking outside the box, not when clicking inside', async () => {
    render(<App />);
    fireEvent.click(await screen.findByRole('button', { name: 'Sign in to sync' }));
    const dialog = screen.getByRole('dialog', { name: 'Sign in to Nida' });
    expect(dialog).toHaveAttribute('open');

    const inner = dialog.querySelector('.account-dialog-inner');
    expect(inner).not.toBeNull();
    fireEvent.pointerDown(inner!);
    fireEvent.click(inner!);
    expect(dialog).toHaveAttribute('open');

    fireEvent.pointerDown(inner!);
    fireEvent.click(dialog);
    expect(dialog).toHaveAttribute('open');

    fireEvent.pointerDown(inner!);
    fireEvent.pointerDown(dialog);
    fireEvent.click(dialog);
    await waitFor(() => expect(dialog).not.toHaveAttribute('open'));
  });
});
