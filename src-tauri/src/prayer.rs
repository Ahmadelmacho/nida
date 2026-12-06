use crate::models::{
    AppSettings, CalculationMethodId, DaySchedule, HighLatitudeRuleId, LocationConfig, MadhabId,
    MonthDayRow, MonthSchedule, PrayerEntry, PrayerId, SolarPoint, TimeFormat,
};
use chrono::{DateTime, Datelike, Duration, NaiveDate, NaiveDateTime, TimeZone, Timelike, Utc};
use chrono_tz::Tz;
use salah::{Coordinates, Madhab, Method, Parameters, Prayer, PrayerTimes, TimeAdjustment};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::f64::consts::PI;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};

const KAABA_LATITUDE: f64 = 21.4225;
const KAABA_LONGITUDE: f64 = 39.8262;
const TEHRAN_MAGHRIB_ANGLE: f64 = 4.5;
const HIJRI_MONTHS_AHEAD: u32 = 12;
const HIJRI_MAX_DRIFT_DAYS: i64 = 3;

const HIJRI_MONTHS: [&str; 12] = [
    "Muharram",
    "Safar",
    "Rabi al-Awwal",
    "Rabi al-Thani",
    "Jumada al-Awwal",
    "Jumada al-Thani",
    "Rajab",
    "Shaban",
    "Ramadan",
    "Shawwal",
    "Dhu al-Qadah",
    "Dhu al-Hijjah",
];

const HIJRI_MONTHS_SHORT: [&str; 12] = [
    "Muh", "Saf", "Rab I", "Rab II", "Jum I", "Jum II", "Raj", "Sha", "Ram", "Shw", "Qad", "Hij",
];

const HIJRI_MONTHS_ARABIC: [&str; 12] = [
    "محرم",
    "صفر",
    "ربيع الأول",
    "ربيع الآخر",
    "جمادى الأولى",
    "جمادى الآخرة",
    "رجب",
    "شعبان",
    "رمضان",
    "شوال",
    "ذو القعدة",
    "ذو الحجة",
];

pub type MutedSet = HashSet<(String, PrayerId)>;

#[derive(Debug, Clone, Copy)]
pub struct CalcInput {
    pub latitude: f64,
    pub longitude: f64,
    pub method: CalculationMethodId,
    pub madhab: MadhabId,
    pub high_latitude_rule: HighLatitudeRuleId,
    pub offsets: [i32; 6],
}

impl CalcInput {
    pub fn new(
        location: &LocationConfig,
        method: CalculationMethodId,
        madhab: MadhabId,
        high_latitude_rule: HighLatitudeRuleId,
        offsets: [i32; 6],
    ) -> Self {
        Self {
            latitude: location.latitude,
            longitude: location.longitude,
            method,
            madhab,
            high_latitude_rule,
            offsets,
        }
    }

    pub fn from_settings(settings: &AppSettings) -> Self {
        let offsets = PrayerId::all().map(|prayer| {
            settings
                .rules
                .get(&prayer)
                .map(|rule| rule.offset_minutes)
                .unwrap_or(0)
        });
        Self::new(
            &settings.location,
            settings.method,
            settings.madhab,
            settings.high_latitude_rule,
            offsets,
        )
    }
}

pub fn salah_method(method: CalculationMethodId) -> Method {
    match method {
        CalculationMethodId::UmmAlQura => Method::UmmAlQura,
        CalculationMethodId::MuslimWorldLeague => Method::MuslimWorldLeague,
        CalculationMethodId::NorthAmerica => Method::NorthAmerica,
        CalculationMethodId::Egyptian => Method::Egyptian,
        CalculationMethodId::Karachi => Method::Karachi,
        CalculationMethodId::Dubai => Method::Dubai,
        CalculationMethodId::Qatar => Method::Qatar,
        CalculationMethodId::Kuwait => Method::Kuwait,
        CalculationMethodId::Singapore => Method::Singapore,
        CalculationMethodId::Turkey => Method::Turkey,
        CalculationMethodId::Tehran => Method::Tehran,
        CalculationMethodId::Moonsighting => Method::MoonsightingCommittee,
    }
}

fn guarded(
    date: NaiveDate,
    coordinates: Coordinates,
    parameters: Parameters,
) -> Option<PrayerTimes> {
    std::panic::catch_unwind(|| PrayerTimes::new(date, coordinates, parameters)).ok()
}

fn night_portions(input: &CalcInput, parameters: &Parameters) -> (f64, f64) {
    if input.method == CalculationMethodId::Moonsighting {
        return (1.0 / 7.0, 1.0 / 7.0);
    }
    match input.high_latitude_rule {
        HighLatitudeRuleId::MiddleOfTheNight => (0.5, 0.5),
        HighLatitudeRuleId::SeventhOfTheNight => (1.0 / 7.0, 1.0 / 7.0),
        HighLatitudeRuleId::TwilightAngle => {
            (parameters.fajr_angle / 60.0, parameters.isha_angle / 60.0)
        }
    }
}

fn whole_minutes(seconds: f64) -> Duration {
    Duration::minutes((seconds / 60.0).round() as i64)
}

pub fn prayer_times(date: NaiveDate, input: &CalcInput) -> Option<[DateTime<Utc>; 6]> {
    let coordinates = Coordinates::new(input.latitude, input.longitude);
    let offsets = input.offsets.map(i64::from);
    let mut parameters = salah_method(input.method).parameters();
    parameters.madhab = match input.madhab {
        MadhabId::Shafi => Madhab::Shafi,
        MadhabId::Hanafi => Madhab::Hanafi,
    };
    parameters.adjustments = TimeAdjustment::new(
        offsets[0], offsets[1], offsets[2], offsets[3], offsets[4], offsets[5],
    );

    let main = guarded(date, coordinates, parameters);
    let plain = Parameters::new(0.0, 0.0);
    let safe = guarded(date, coordinates, plain)
        .zip(guarded(date.succ_opt()?, coordinates, plain))
        .map(|(today, tomorrow)| {
            let sunrise = today.time(Prayer::Sunrise);
            let sunset = today.time(Prayer::Maghrib);
            let night = tomorrow.time(Prayer::Sunrise).signed_duration_since(sunset);
            let night_seconds = night.num_seconds() as f64;
            let (fajr_portion, isha_portion) = night_portions(input, &parameters);
            let fajr_shift = offsets[0] + parameters.method_adjustments.fajr;
            let isha_shift = offsets[5] + parameters.method_adjustments.isha;
            (
                sunrise - whole_minutes(fajr_portion * night_seconds)
                    + Duration::minutes(fajr_shift),
                sunset
                    + whole_minutes(isha_portion * night_seconds)
                    + Duration::minutes(isha_shift),
            )
        });

    let mut times = match (main, safe) {
        (Some(main), safe) => {
            let mut times = [
                Prayer::Fajr,
                Prayer::Sunrise,
                Prayer::Dhuhr,
                Prayer::Asr,
                Prayer::Maghrib,
                Prayer::Isha,
            ]
            .map(|prayer| main.time(prayer));
            if let Some((safe_fajr, safe_isha)) = safe
                && input.method != CalculationMethodId::Moonsighting
            {
                times[0] = times[0].max(safe_fajr);
                if parameters.isha_interval == 0 {
                    times[5] = times[5].min(safe_isha);
                }
            }
            times
        }
        (None, Some((safe_fajr, safe_isha))) => {
            let mut relaxed = parameters;
            relaxed.fajr_angle = 0.0;
            relaxed.isha_angle = 0.0;
            let base = guarded(date, coordinates, relaxed)?;
            let isha = if parameters.isha_interval > 0 {
                base.time(Prayer::Isha)
            } else {
                safe_isha
            };
            [
                safe_fajr,
                base.time(Prayer::Sunrise),
                base.time(Prayer::Dhuhr),
                base.time(Prayer::Asr),
                base.time(Prayer::Maghrib),
                isha,
            ]
        }
        (None, None) => return None,
    };

    if input.method == CalculationMethodId::Tehran {
        let mut twilight = Parameters::new(0.0, TEHRAN_MAGHRIB_ANGLE);
        twilight.adjustments = TimeAdjustment::new(0, 0, 0, 0, 0, offsets[4]);
        if let Some(result) = guarded(date, coordinates, twilight) {
            times[4] = result.time(Prayer::Isha).min(times[5]);
        }
    }

    Some(times)
}

pub fn tz_of(location: &LocationConfig) -> Tz {
    location
        .timezone
        .parse()
        .ok()
        .or_else(|| iana_time_zone::get_timezone().ok()?.parse().ok())
        .unwrap_or(chrono_tz::UTC)
}

pub fn format_time(time: DateTime<Utc>, tz: Tz, format: TimeFormat) -> String {
    let local = time.with_timezone(&tz);
    match format {
        TimeFormat::H12 => local.format("%-I:%M %p").to_string(),
        TimeFormat::H24 => local.format("%H:%M").to_string(),
    }
}

pub fn qibla_bearing(latitude: f64, longitude: f64) -> f64 {
    let kaaba_latitude = KAABA_LATITUDE.to_radians();
    let phi = latitude.to_radians();
    let delta = (KAABA_LONGITUDE - longitude).to_radians();
    let y = delta.sin();
    let x = phi.cos() * kaaba_latitude.tan() - phi.sin() * delta.cos();
    y.atan2(x).to_degrees().rem_euclid(360.0)
}

pub fn qibla_compass(degrees: f64) -> String {
    const POINTS: [&str; 8] = ["N", "NE", "E", "SE", "S", "SW", "W", "NW"];
    let index = ((degrees + 22.5) / 45.0).floor() as usize % 8;
    POINTS[index].to_string()
}

pub fn solar_altitude(time: DateTime<Utc>, latitude: f64, longitude: f64) -> f64 {
    let hours = time.hour() as f64 + time.minute() as f64 / 60.0 + time.second() as f64 / 3600.0;
    let gamma = 2.0 * PI / 365.0 * (time.ordinal() as f64 - 1.0 + (hours - 12.0) / 24.0);
    let equation_of_time = 229.18
        * (0.000075 + 0.001868 * gamma.cos()
            - 0.032077 * gamma.sin()
            - 0.014615 * (2.0 * gamma).cos()
            - 0.040849 * (2.0 * gamma).sin());
    let declination = 0.006918 - 0.399912 * gamma.cos() + 0.070257 * gamma.sin()
        - 0.006758 * (2.0 * gamma).cos()
        + 0.000907 * (2.0 * gamma).sin()
        - 0.002697 * (3.0 * gamma).cos()
        + 0.00148 * (3.0 * gamma).sin();
    let true_solar_minutes = hours * 60.0 + equation_of_time + 4.0 * longitude;
    let hour_angle = (true_solar_minutes / 4.0 - 180.0).to_radians();
    let phi = latitude.to_radians();
    (phi.sin() * declination.sin() + phi.cos() * declination.cos() * hour_angle.cos())
        .clamp(-1.0, 1.0)
        .asin()
        .to_degrees()
}

fn local_instant(naive: NaiveDateTime, tz: Tz) -> DateTime<Utc> {
    let hour = Duration::hours(1);
    let resolved = tz.from_local_datetime(&naive);
    resolved
        .earliest()
        .or_else(|| resolved.latest())
        .or_else(|| {
            tz.from_local_datetime(&(naive + hour))
                .earliest()
                .map(|after_gap| after_gap - hour)
        })
        .map(|local| local.with_timezone(&Utc))
        .unwrap_or_else(|| Utc.from_utc_datetime(&naive))
}

pub fn solar_curve(date: NaiveDate, tz: Tz, latitude: f64, longitude: f64) -> Vec<SolarPoint> {
    let midnight = date.and_time(chrono::NaiveTime::MIN);
    (0..=1440u32)
        .step_by(15)
        .map(|minutes| {
            let altitude = solar_altitude(
                local_instant(midnight + Duration::minutes(minutes as i64), tz),
                latitude,
                longitude,
            );
            SolarPoint {
                minutes,
                altitude_deg: (altitude * 100.0).round() / 100.0,
            }
        })
        .collect()
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct HijriDate {
    pub year: i32,
    pub month: u32,
    pub day: u32,
}

impl HijriDate {
    fn month_index(&self) -> usize {
        (self.month.clamp(1, 12) - 1) as usize
    }

    pub fn month_name(&self) -> &'static str {
        HIJRI_MONTHS[self.month_index()]
    }

    pub fn label(&self) -> String {
        format!("{} {} {} AH", self.day, self.month_name(), self.year)
    }

    pub fn short_label(&self) -> String {
        format!("{} {}", self.day, HIJRI_MONTHS_SHORT[self.month_index()])
    }

    pub fn arabic_label(&self) -> String {
        format!(
            "{} {} {} هـ",
            arabic_digits(self.day as i64),
            HIJRI_MONTHS_ARABIC[self.month_index()],
            arabic_digits(self.year as i64)
        )
    }
}

fn arabic_digits(value: i64) -> String {
    value
        .to_string()
        .chars()
        .map(|c| match c.to_digit(10) {
            Some(digit) => char::from_u32(0x0660 + digit).unwrap_or(c),
            None => c,
        })
        .collect()
}

pub fn hijri_tabular(date: NaiveDate) -> HijriDate {
    let julian_day = date.num_days_from_ce() as i64 + 1_721_425;
    let mut l = julian_day - 1_948_440 + 10_632;
    let n = (l - 1) / 10_631;
    l = l - 10_631 * n + 354;
    let j = ((10_985 - l) / 5_316) * ((50 * l) / 17_719) + (l / 5_670) * ((43 * l) / 15_238);
    l = l - ((30 - j) / 15) * ((17_719 * j) / 50) - (j / 16) * ((15_238 * j) / 43) + 29;
    let month = (24 * l) / 709;
    let day = l - (709 * month) / 24;
    let year = 30 * n + j - 30;
    HijriDate {
        year: year as i32,
        month: month as u32,
        day: day as u32,
    }
}

pub type HijriCache = HashMap<NaiveDate, HijriDate>;

fn hijri_cache() -> &'static Mutex<HijriCache> {
    static CACHE: OnceLock<Mutex<HijriCache>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

pub fn hijri(date: NaiveDate) -> HijriDate {
    crate::lock(hijri_cache())
        .get(&date)
        .copied()
        .unwrap_or_else(|| hijri_tabular(date))
}

pub fn hijri_cache_path() -> PathBuf {
    crate::settings::app_dir().join("hijri_cache.json")
}

fn is_plausible_hijri(date: NaiveDate, hijri: HijriDate) -> bool {
    (-HIJRI_MAX_DRIFT_DAYS..=HIJRI_MAX_DRIFT_DAYS).any(|drift| {
        date.checked_add_signed(Duration::days(drift))
            .is_some_and(|near| hijri_tabular(near) == hijri)
    })
}

pub fn load_hijri_cache_from(path: &Path) -> HijriCache {
    let mut cache: HijriCache = std::fs::read(path)
        .ok()
        .and_then(|bytes| serde_json::from_slice(&bytes).ok())
        .unwrap_or_default();
    cache.retain(|date, hijri| is_plausible_hijri(*date, *hijri));
    cache
}

pub fn save_hijri_cache_to(path: &Path, cache: &HijriCache) -> Result<(), String> {
    let json = serde_json::to_vec(cache).map_err(|e| e.to_string())?;
    crate::settings::write_atomic(path, &json)
}

pub fn load_hijri_cache() {
    let stored = load_hijri_cache_from(&hijri_cache_path());
    crate::lock(hijri_cache()).extend(stored);
}

pub fn missing_hijri_months(cache: &HijriCache, today: NaiveDate) -> Vec<(i32, u32)> {
    (0..=HIJRI_MONTHS_AHEAD)
        .filter_map(|ahead| {
            let index = today.year() * 12 + today.month0() as i32 + ahead as i32;
            let (year, month) = (index.div_euclid(12), index.rem_euclid(12) as u32 + 1);
            let first = NaiveDate::from_ymd_opt(year, month, 1)?;
            (!cache.contains_key(&first)).then_some((year, month))
        })
        .collect()
}

pub fn hijri_needs_refresh(today: NaiveDate) -> bool {
    !missing_hijri_months(&crate::lock(hijri_cache()), today).is_empty()
}

fn parse_hijri_day(entry: &serde_json::Value) -> Option<(NaiveDate, HijriDate)> {
    let date = NaiveDate::parse_from_str(entry["gregorian"]["date"].as_str()?, "%d-%m-%Y").ok()?;
    let hijri = &entry["hijri"];
    let official = HijriDate {
        year: hijri["year"].as_str()?.parse().ok()?,
        month: hijri["month"]["number"].as_u64()? as u32,
        day: hijri["day"].as_str()?.parse().ok()?,
    };
    is_plausible_hijri(date, official).then_some((date, official))
}

fn parse_hijri_month(
    body: &serde_json::Value,
    year: i32,
    month: u32,
) -> Option<Vec<(NaiveDate, HijriDate)>> {
    let days: Vec<(NaiveDate, HijriDate)> = body["data"]
        .as_array()?
        .iter()
        .map(parse_hijri_day)
        .collect::<Option<_>>()?;
    let first = NaiveDate::from_ymd_opt(year, month, 1)?;
    let complete = first
        .iter_days()
        .take_while(|date| date.month() == month)
        .eq(days.iter().map(|(date, _)| *date));
    complete.then_some(days)
}

async fn fetch_hijri_month(
    client: &reqwest::Client,
    year: i32,
    month: u32,
) -> Option<Vec<(NaiveDate, HijriDate)>> {
    let url = format!("https://api.aladhan.com/v1/gToHCalendar/{month}/{year}?calendarMethod=UAQ");
    let response = client.get(url).send().await.ok()?;
    let body = crate::location::read_json::<serde_json::Value>(response)
        .await
        .ok()?;
    parse_hijri_month(&body, year, month)
}

pub async fn refresh_hijri_online(today: NaiveDate) -> bool {
    let missing = missing_hijri_months(&crate::lock(hijri_cache()), today);
    let Ok(client) = crate::location::http() else {
        return false;
    };
    let mut changed = false;
    for (year, month) in missing {
        let Some(days) = fetch_hijri_month(&client, year, month).await else {
            break;
        };
        crate::lock(hijri_cache()).extend(days);
        changed = true;
    }
    if changed {
        let snapshot = crate::lock(hijri_cache()).clone();
        let _ = save_hijri_cache_to(&hijri_cache_path(), &snapshot);
    }
    changed
}

fn entry(
    id: PrayerId,
    time: DateTime<Utc>,
    date: NaiveDate,
    tz: Tz,
    format: TimeFormat,
    now: DateTime<Utc>,
    muted: &MutedSet,
) -> PrayerEntry {
    let local = time.with_timezone(&tz);
    PrayerEntry {
        id,
        name: id.display_name().to_string(),
        arabic_name: id.arabic_name().to_string(),
        timestamp_ms: time.timestamp_millis(),
        minutes_from_midnight: local.num_seconds_from_midnight() as f64 / 60.0,
        formatted_time: format_time(time, tz, format),
        is_past: time <= now,
        is_next: false,
        is_muted: muted.contains(&(date.to_string(), id)),
    }
}

type DayTimes = (NaiveDate, [DateTime<Utc>; 6]);

fn nearby_days(input: &CalcInput, today: NaiveDate) -> Vec<DayTimes> {
    [today.pred_opt(), Some(today), today.succ_opt()]
        .into_iter()
        .flatten()
        .filter_map(|date| Some((date, prayer_times(date, input)?)))
        .collect()
}

fn earliest_salah(
    days: &[DayTimes],
    now: DateTime<Utc>,
) -> Option<(NaiveDate, PrayerId, DateTime<Utc>)> {
    days.iter()
        .flat_map(|(date, times)| {
            PrayerId::all()
                .into_iter()
                .zip(*times)
                .map(move |(id, time)| (*date, id, time))
        })
        .filter(|(_, id, time)| *id != PrayerId::Sunrise && *time > now)
        .min_by_key(|(_, _, time)| *time)
}

pub fn next_salah(
    settings: &AppSettings,
    now: DateTime<Utc>,
) -> Option<(NaiveDate, PrayerId, DateTime<Utc>)> {
    let today = now.with_timezone(&tz_of(&settings.location)).date_naive();
    earliest_salah(
        &nearby_days(&CalcInput::from_settings(settings), today),
        now,
    )
}

pub fn build_day_schedule(
    settings: &AppSettings,
    now: DateTime<Utc>,
    muted: &MutedSet,
) -> Option<DaySchedule> {
    let tz = tz_of(&settings.location);
    let local_now = now.with_timezone(&tz);
    let today = local_now.date_naive();
    let input = CalcInput::from_settings(settings);
    let days = nearby_days(&input, today);
    let times = days.iter().find(|(date, _)| *date == today)?.1;

    let mut prayers: Vec<PrayerEntry> = PrayerId::all()
        .into_iter()
        .zip(times)
        .map(|(id, time)| entry(id, time, today, tz, settings.time_format, now, muted))
        .collect();

    let next_prayer = earliest_salah(&days, now).map(|(date, id, time)| {
        if date == today
            && let Some(row) = prayers.iter_mut().find(|row| row.id == id)
        {
            row.is_next = true;
        }
        let mut next = entry(id, time, date, tz, settings.time_format, now, muted);
        next.is_next = true;
        next
    });
    let seconds_to_next = next_prayer
        .as_ref()
        .map(|prayer| {
            ((prayer.timestamp_ms - now.timestamp_millis()) as f64 / 1000.0).ceil() as i64
        })
        .unwrap_or(0);

    let hijri_date = hijri(today);
    let qibla_degrees = qibla_bearing(input.latitude, input.longitude);

    Some(DaySchedule {
        date_iso: today.to_string(),
        gregorian_label: today.format("%A, %B %-d, %Y").to_string(),
        hijri_label: hijri_date.label(),
        hijri_arabic: hijri_date.arabic_label(),
        qibla_degrees: (qibla_degrees * 10.0).round() / 10.0,
        qibla_compass: qibla_compass(qibla_degrees),
        now_minutes: local_now.num_seconds_from_midnight() as f64 / 60.0,
        prayers,
        next_prayer,
        seconds_to_next,
        solar_curve: solar_curve(today, tz, input.latitude, input.longitude),
    })
}

pub fn build_month_schedule(
    settings: &AppSettings,
    year: i32,
    month: u32,
    today: NaiveDate,
) -> Option<MonthSchedule> {
    let first = NaiveDate::from_ymd_opt(year, month, 1)?;
    let tz = tz_of(&settings.location);
    let input = CalcInput::from_settings(settings);

    let days: Vec<MonthDayRow> = first
        .iter_days()
        .take_while(|date| date.month() == month)
        .map(|date| {
            let labels = match prayer_times(date, &input) {
                Some(times) => times.map(|time| format_time(time, tz, settings.time_format)),
                None => std::array::from_fn(|_| "-".to_string()),
            };
            let [fajr, sunrise, dhuhr, asr, maghrib, isha] = labels;
            let hijri = hijri(date);
            MonthDayRow {
                date_iso: date.to_string(),
                day_number: date.day(),
                weekday_short: date.format("%a").to_string(),
                hijri_short: hijri.short_label(),
                fajr,
                sunrise,
                dhuhr,
                asr,
                maghrib,
                isha,
                is_today: date == today,
                occasion: crate::occasions::occasion_for_hijri(hijri.month, hijri.day)
                    .map(str::to_string),
            }
        })
        .collect();

    let start = hijri(first);
    let end = hijri(first + Duration::days(days.len() as i64 - 1));
    let hijri_span = if start.year != end.year {
        format!(
            "{} {} - {} {}",
            start.month_name(),
            start.year,
            end.month_name(),
            end.year
        )
    } else if start.month != end.month {
        format!("{} - {} {}", start.month_name(), end.month_name(), end.year)
    } else {
        format!("{} {}", start.month_name(), end.year)
    };

    Some(MonthSchedule {
        year,
        month,
        month_label: first.format("%B %Y").to_string(),
        hijri_span,
        days,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const DUBAI: (f64, f64, &str) = (25.2048, 55.2708, "Asia/Dubai");
    const LONDON: (f64, f64, &str) = (51.5074, -0.1278, "Europe/London");
    const NEW_YORK: (f64, f64, &str) = (40.7128, -74.0060, "America/New_York");
    const TOKYO: (f64, f64, &str) = (35.6762, 139.6503, "Asia/Tokyo");

    fn date(year: i32, month: u32, day: u32) -> NaiveDate {
        NaiveDate::from_ymd_opt(year, month, day).unwrap()
    }

    fn input(place: (f64, f64, &str), method: CalculationMethodId) -> CalcInput {
        CalcInput {
            latitude: place.0,
            longitude: place.1,
            method,
            madhab: MadhabId::Shafi,
            high_latitude_rule: HighLatitudeRuleId::MiddleOfTheNight,
            offsets: [0; 6],
        }
    }

    fn settings_for(place: (f64, f64, &str)) -> AppSettings {
        let mut settings = AppSettings::default();
        settings.location.latitude = place.0;
        settings.location.longitude = place.1;
        settings.location.timezone = place.2.to_string();
        settings
    }

    #[test]
    fn prayers_are_ordered_in_four_cities_for_every_method() {
        let methods = [
            CalculationMethodId::UmmAlQura,
            CalculationMethodId::MuslimWorldLeague,
            CalculationMethodId::NorthAmerica,
            CalculationMethodId::Egyptian,
            CalculationMethodId::Karachi,
            CalculationMethodId::Dubai,
            CalculationMethodId::Qatar,
            CalculationMethodId::Kuwait,
            CalculationMethodId::Singapore,
            CalculationMethodId::Turkey,
            CalculationMethodId::Tehran,
            CalculationMethodId::Moonsighting,
        ];
        for place in [DUBAI, LONDON, NEW_YORK, TOKYO] {
            let tz: Tz = place.2.parse().unwrap();
            for day in [
                date(2026, 12, 6),
                date(2026, 3, 20),
                date(2026, 6, 21),
                date(2026, 9, 23),
            ] {
                for method in methods {
                    let times = prayer_times(day, &input(place, method))
                        .unwrap_or_else(|| panic!("no times for {place:?} {day} {method:?}"));
                    for pair in times.windows(2) {
                        assert!(pair[0] < pair[1], "{place:?} {day} {method:?} {times:?}");
                    }
                    assert_eq!(
                        times[2].with_timezone(&tz).date_naive(),
                        day,
                        "{place:?} {day} {method:?}"
                    );
                }
            }
        }
    }

    #[test]
    fn prayer_dates_match_the_local_date_far_from_greenwich() {
        let places = [
            (-36.8485, 174.7633, "Pacific/Auckland"),
            (21.3069, -157.8583, "Pacific/Honolulu"),
            (-17.7134, 178.0650, "Pacific/Fiji"),
        ];
        for place in places {
            let tz: Tz = place.2.parse().unwrap();
            for day in [date(2026, 1, 15), date(2026, 7, 15)] {
                let times =
                    prayer_times(day, &input(place, CalculationMethodId::MuslimWorldLeague))
                        .unwrap();
                assert_eq!(
                    times[2].with_timezone(&tz).date_naive(),
                    day,
                    "{place:?} {day}"
                );
                assert_eq!(
                    times[0].with_timezone(&tz).date_naive(),
                    day,
                    "{place:?} {day}"
                );
            }
        }
    }

    #[test]
    fn dubai_times_are_close_to_the_published_ones() {
        let tz: Tz = DUBAI.2.parse().unwrap();
        let times =
            prayer_times(date(2026, 12, 6), &input(DUBAI, CalculationMethodId::Dubai)).unwrap();
        let minutes: Vec<u32> = times
            .iter()
            .map(|time| time.with_timezone(&tz).num_seconds_from_midnight() / 60)
            .collect();
        let expected = [
            5 * 60 + 27,
            6 * 60 + 46,
            12 * 60 + 13,
            15 * 60 + 11,
            17 * 60 + 33,
            18 * 60 + 52,
        ];
        for (got, want) in minutes.iter().zip(expected) {
            assert!(got.abs_diff(want) <= 6, "{minutes:?} against {expected:?}");
        }
    }

    #[test]
    fn london_summer_uses_the_high_latitude_rule() {
        let day = date(2026, 6, 21);
        let mut middle = input(LONDON, CalculationMethodId::MuslimWorldLeague);
        let mut seventh = middle;
        seventh.high_latitude_rule = HighLatitudeRuleId::SeventhOfTheNight;
        let mut angle = middle;
        angle.high_latitude_rule = HighLatitudeRuleId::TwilightAngle;
        middle.high_latitude_rule = HighLatitudeRuleId::MiddleOfTheNight;

        let middle = prayer_times(day, &middle).unwrap();
        let seventh = prayer_times(day, &seventh).unwrap();
        let angle = prayer_times(day, &angle).unwrap();

        assert!(seventh[0] > angle[0] && angle[0] > middle[0]);
        assert!(seventh[5] < angle[5] && angle[5] < middle[5]);
        assert_eq!(middle[1..5], seventh[1..5]);
    }

    #[test]
    fn tehran_maghrib_comes_after_sunset() {
        let place = (35.6892, 51.3890, "Asia/Tehran");
        let day = date(2026, 12, 6);
        let tehran = prayer_times(day, &input(place, CalculationMethodId::Tehran)).unwrap();
        let karachi = prayer_times(day, &input(place, CalculationMethodId::Karachi)).unwrap();
        let gap = (tehran[4] - karachi[4]).num_minutes();
        assert!((10..=30).contains(&gap), "gap {gap}");
        assert!(tehran[4] < tehran[5]);
    }

    #[test]
    fn qibla_bearing_is_accurate() {
        assert!((qibla_bearing(DUBAI.0, DUBAI.1) - 258.0).abs() < 1.5);
        assert!((qibla_bearing(NEW_YORK.0, NEW_YORK.1) - 58.0).abs() < 1.5);
        assert!((qibla_bearing(LONDON.0, LONDON.1) - 119.0).abs() < 1.5);
        assert_eq!(qibla_compass(qibla_bearing(DUBAI.0, DUBAI.1)), "W");
        assert_eq!(qibla_compass(qibla_bearing(NEW_YORK.0, NEW_YORK.1)), "NE");
        assert_eq!(qibla_compass(qibla_bearing(LONDON.0, LONDON.1)), "SE");
        assert_eq!(qibla_compass(359.9), "N");
        assert_eq!(qibla_compass(0.0), "N");
        assert_eq!(qibla_compass(193.0), "S");
    }

    #[test]
    fn solar_curve_is_up_at_noon_and_down_at_midnight() {
        for place in [DUBAI, LONDON, NEW_YORK, TOKYO] {
            let curve = solar_curve(
                date(2026, 12, 6),
                place.2.parse().unwrap(),
                place.0,
                place.1,
            );
            assert_eq!(curve.len(), 97);
            assert_eq!(curve[0].minutes, 0);
            assert_eq!(curve[96].minutes, 1440);
            assert!(
                curve[48].altitude_deg > 0.0,
                "{place:?} noon {}",
                curve[48].altitude_deg
            );
            assert!(
                curve[0].altitude_deg < 0.0,
                "{place:?} midnight {}",
                curve[0].altitude_deg
            );
        }
        let dubai = solar_curve(
            date(2026, 12, 6),
            DUBAI.2.parse().unwrap(),
            DUBAI.0,
            DUBAI.1,
        );
        let peak = dubai
            .iter()
            .map(|p| p.altitude_deg)
            .fold(f64::MIN, f64::max);
        assert!((peak - 42.2).abs() < 1.5, "peak {peak}");
    }

    #[test]
    fn minute_offsets_shift_only_their_prayer() {
        let day = date(2026, 12, 6);
        let base = input(DUBAI, CalculationMethodId::UmmAlQura);
        let mut shifted = base;
        shifted.offsets = [10, 0, -5, 0, 2, 0];
        let base = prayer_times(day, &base).unwrap();
        let shifted = prayer_times(day, &shifted).unwrap();
        assert_eq!(shifted[0] - base[0], Duration::minutes(10));
        assert_eq!(shifted[2] - base[2], Duration::minutes(-5));
        assert_eq!(shifted[4] - base[4], Duration::minutes(2));
        assert_eq!(shifted[1], base[1]);
        assert_eq!(shifted[3], base[3]);
    }

    #[test]
    fn hanafi_asr_is_later_than_shafi_asr() {
        for place in [DUBAI, LONDON, NEW_YORK, TOKYO] {
            let shafi = input(place, CalculationMethodId::MuslimWorldLeague);
            let mut hanafi = shafi;
            hanafi.madhab = MadhabId::Hanafi;
            let shafi = prayer_times(date(2026, 12, 6), &shafi).unwrap();
            let hanafi = prayer_times(date(2026, 12, 6), &hanafi).unwrap();
            assert!(hanafi[3] > shafi[3]);
            assert_eq!(hanafi[2], shafi[2]);
        }
    }

    #[test]
    fn next_prayer_wraps_to_tomorrow_fajr_after_isha() {
        let settings = settings_for(DUBAI);
        let muted = MutedSet::new();
        let times = prayer_times(date(2026, 12, 6), &CalcInput::from_settings(&settings)).unwrap();

        let before_asr = times[3] - Duration::seconds(90);
        let schedule = build_day_schedule(&settings, before_asr, &muted).unwrap();
        let next = schedule.next_prayer.unwrap();
        assert_eq!(next.id, PrayerId::Asr);
        assert_eq!(schedule.seconds_to_next, 90);
        assert_eq!(schedule.prayers.iter().filter(|p| p.is_next).count(), 1);
        assert!(schedule.prayers[2].is_past && !schedule.prayers[3].is_past);

        let after_isha = times[5] + Duration::minutes(1);
        let schedule = build_day_schedule(&settings, after_isha, &muted).unwrap();
        let next = schedule.next_prayer.unwrap();
        assert_eq!(schedule.date_iso, "2026-12-06");
        assert_eq!(next.id, PrayerId::Fajr);
        assert!(next.timestamp_ms > after_isha.timestamp_millis());
        assert!(schedule.seconds_to_next > 6 * 3600 && schedule.seconds_to_next < 14 * 3600);
        assert!(schedule.prayers.iter().all(|p| p.is_past && !p.is_next));
    }

    #[test]
    fn sunrise_is_listed_and_never_the_next_prayer() {
        let settings = settings_for(DUBAI);
        let muted = MutedSet::new();
        let times = prayer_times(date(2026, 12, 6), &CalcInput::from_settings(&settings)).unwrap();

        let after_fajr = times[0] + Duration::minutes(1);
        let schedule = build_day_schedule(&settings, after_fajr, &muted).unwrap();
        let next = schedule.next_prayer.unwrap();
        assert_eq!(schedule.prayers.len(), 6);
        assert_eq!(schedule.prayers[1].id, PrayerId::Sunrise);
        assert!(!schedule.prayers[1].is_past && !schedule.prayers[1].is_next);
        assert_eq!(next.id, PrayerId::Dhuhr);
        assert!(schedule.prayers[2].is_next);
        assert_eq!(schedule.prayers.iter().filter(|p| p.is_next).count(), 1);
        assert_eq!(
            next_salah(&settings, after_fajr),
            Some((date(2026, 12, 6), PrayerId::Dhuhr, times[2]))
        );
    }

    #[test]
    fn next_prayer_can_be_the_isha_of_yesterday_after_midnight() {
        let mut settings = settings_for(LONDON);
        settings
            .rules
            .get_mut(&PrayerId::Isha)
            .unwrap()
            .offset_minutes = 100;
        let tz: Tz = LONDON.2.parse().unwrap();
        let input = CalcInput::from_settings(&settings);
        let yesterday = prayer_times(date(2026, 6, 21), &input).unwrap();
        let today = prayer_times(date(2026, 6, 22), &input).unwrap();
        let now = yesterday[5] - Duration::minutes(10);
        assert_eq!(now.with_timezone(&tz).date_naive(), date(2026, 6, 22));
        assert!(yesterday[5] < today[0]);

        let mut muted = MutedSet::new();
        muted.insert(("2026-06-21".to_string(), PrayerId::Isha));
        let schedule = build_day_schedule(&settings, now, &muted).unwrap();
        let next = schedule.next_prayer.unwrap();

        assert_eq!(schedule.date_iso, "2026-06-22");
        assert_eq!(next.id, PrayerId::Isha);
        assert_eq!(next.timestamp_ms, yesterday[5].timestamp_millis());
        assert_eq!(schedule.seconds_to_next, 600);
        assert!(next.is_muted);
        assert!(schedule.prayers.iter().all(|p| !p.is_next && !p.is_muted));
        assert_eq!(
            next_salah(&settings, now),
            Some((date(2026, 6, 21), PrayerId::Isha, yesterday[5]))
        );
    }

    #[test]
    fn solar_curve_follows_the_clock_on_dst_days() {
        let tz: Tz = NEW_YORK.2.parse().unwrap();
        let clock = |day: NaiveDate, hour: u32| {
            let local = tz
                .from_local_datetime(&day.and_hms_opt(hour, 0, 0).unwrap())
                .single()
                .unwrap();
            let altitude = solar_altitude(local.with_timezone(&Utc), NEW_YORK.0, NEW_YORK.1);
            (altitude * 100.0).round() / 100.0
        };
        for day in [date(2026, 3, 8), date(2026, 11, 1)] {
            let curve = solar_curve(day, tz, NEW_YORK.0, NEW_YORK.1);
            assert_eq!(curve.len(), 97);
            assert_eq!(curve[48].minutes, 720);
            assert_eq!(curve[48].altitude_deg, clock(day, 12), "{day} noon");
            assert_eq!(curve[72].altitude_deg, clock(day, 18), "{day} evening");
            assert_eq!(curve[0].altitude_deg, clock(day, 0), "{day} midnight");
            assert!(curve[48].altitude_deg > 0.0 && curve[0].altitude_deg < 0.0);
        }
        let spring = solar_curve(date(2026, 3, 8), tz, NEW_YORK.0, NEW_YORK.1);
        for pair in spring.windows(2).take(16) {
            assert!((pair[1].altitude_deg - pair[0].altitude_deg).abs() < 5.0);
        }
    }

    #[test]
    fn muted_prayers_are_marked_for_their_own_date() {
        let settings = settings_for(DUBAI);
        let times = prayer_times(date(2026, 12, 6), &CalcInput::from_settings(&settings)).unwrap();
        let mut muted = MutedSet::new();
        muted.insert(("2026-12-06".to_string(), PrayerId::Maghrib));
        muted.insert(("2026-12-07".to_string(), PrayerId::Fajr));

        let schedule =
            build_day_schedule(&settings, times[5] + Duration::minutes(1), &muted).unwrap();
        assert!(schedule.prayers[4].is_muted);
        assert!(!schedule.prayers[0].is_muted);
        assert!(schedule.next_prayer.unwrap().is_muted);
    }

    #[test]
    fn times_format_in_12h_and_24h() {
        let tz: Tz = "Asia/Dubai".parse().unwrap();
        let evening = Utc.with_ymd_and_hms(2026, 12, 6, 13, 29, 0).unwrap();
        let morning = Utc.with_ymd_and_hms(2026, 12, 6, 1, 5, 0).unwrap();
        assert_eq!(format_time(evening, tz, TimeFormat::H12), "5:29 PM");
        assert_eq!(format_time(evening, tz, TimeFormat::H24), "17:29");
        assert_eq!(format_time(morning, tz, TimeFormat::H12), "5:05 AM");
        assert_eq!(format_time(morning, tz, TimeFormat::H24), "05:05");
    }

    #[test]
    fn hijri_date_is_close_to_umm_al_qura() {
        let today = hijri_tabular(date(2026, 12, 6));
        assert_eq!((today.year, today.month), (1448, 6));
        assert!((25..=27).contains(&today.day), "day {}", today.day);

        let ramadan = hijri_tabular(date(2024, 3, 11));
        assert!(
            ramadan
                == HijriDate {
                    year: 1445,
                    month: 9,
                    day: 1
                }
                || ramadan
                    == HijriDate {
                        year: 1445,
                        month: 8,
                        day: 30
                    }
                || ramadan
                    == HijriDate {
                        year: 1445,
                        month: 8,
                        day: 29
                    }
        );

        let sample = HijriDate {
            year: 1448,
            month: 6,
            day: 26,
        };
        assert_eq!(sample.label(), "26 Jumada al-Thani 1448 AH");
        assert_eq!(sample.short_label(), "26 Jum II");
        assert_eq!(sample.arabic_label(), "٢٦ جمادى الآخرة ١٤٤٨ هـ");
    }

    fn official_month(year: i32, month: u32, shift_days: i64) -> serde_json::Value {
        let days: Vec<serde_json::Value> = date(year, month, 1)
            .iter_days()
            .take_while(|day| day.month() == month)
            .map(|day| {
                let hijri = hijri_tabular(day + Duration::days(shift_days));
                serde_json::json!({
                    "hijri": {
                        "day": format!("{:02}", hijri.day),
                        "month": { "number": hijri.month },
                        "year": hijri.year.to_string()
                    },
                    "gregorian": { "date": day.format("%d-%m-%Y").to_string() }
                })
            })
            .collect();
        serde_json::json!({ "code": 200, "data": days })
    }

    #[test]
    fn official_hijri_month_is_parsed_only_when_complete_and_plausible() {
        let body = official_month(2026, 12, 1);
        let days = parse_hijri_month(&body, 2026, 12).unwrap();
        assert_eq!(days.len(), 31);
        assert_eq!(days[5].0, date(2026, 12, 6));
        assert_eq!(days[5].1, hijri_tabular(date(2026, 12, 7)));

        assert_eq!(parse_hijri_month(&body, 2026, 11), None);
        assert_eq!(parse_hijri_month(&body, 2027, 12), None);
        assert_eq!(
            parse_hijri_month(&serde_json::json!({ "code": 404 }), 2026, 12),
            None
        );
        assert_eq!(
            parse_hijri_month(&serde_json::json!({ "data": [] }), 2026, 12),
            None
        );
        assert_eq!(
            parse_hijri_month(&official_month(2026, 12, 40), 2026, 12),
            None
        );

        let mut short = body.clone();
        short["data"].as_array_mut().unwrap().pop();
        assert_eq!(parse_hijri_month(&short, 2026, 12), None);
        let mut broken = body.clone();
        broken["data"][3]["hijri"]["day"] = serde_json::json!("x");
        assert_eq!(parse_hijri_month(&broken, 2026, 12), None);
    }

    #[test]
    fn the_hijri_cache_lists_missing_months_and_survives_a_restart() {
        let today = date(2026, 12, 6);
        let mut cache = HijriCache::new();
        let missing = missing_hijri_months(&cache, today);
        assert_eq!(missing.len(), 13);
        assert_eq!(missing[0], (2026, 12));
        assert_eq!(missing[1], (2027, 1));
        assert_eq!(missing[12], (2027, 12));

        cache.extend(parse_hijri_month(&official_month(2026, 12, 1), 2026, 12).unwrap());
        cache.extend(parse_hijri_month(&official_month(2027, 2, -1), 2027, 2).unwrap());
        let missing = missing_hijri_months(&cache, today);
        assert_eq!(missing.len(), 11);
        assert!(!missing.contains(&(2026, 12)) && !missing.contains(&(2027, 2)));
        assert_eq!(
            missing_hijri_months(&cache, date(2027, 1, 31))[0],
            (2027, 1)
        );

        let dir = std::env::temp_dir().join(format!("nida-hijri-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let path = dir.join("hijri_cache.json");
        assert!(load_hijri_cache_from(&path).is_empty());
        save_hijri_cache_to(&path, &cache).unwrap();
        assert_eq!(load_hijri_cache_from(&path), cache);

        cache.insert(
            date(2027, 6, 1),
            HijriDate {
                year: 1300,
                month: 1,
                day: 1,
            },
        );
        save_hijri_cache_to(&path, &cache).unwrap();
        let restored = load_hijri_cache_from(&path);
        assert_eq!(restored.len(), cache.len() - 1);
        assert!(!restored.contains_key(&date(2027, 6, 1)));

        std::fs::write(&path, [0xff, 0xfe, b'{']).unwrap();
        assert!(load_hijri_cache_from(&path).is_empty());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn month_schedule_has_one_row_per_day() {
        let settings = settings_for(DUBAI);
        let month = build_month_schedule(&settings, 2026, 12, date(2026, 12, 6)).unwrap();
        assert_eq!(month.days.len(), 31);
        assert_eq!(month.month_label, "December 2026");
        assert_eq!(month.days.iter().filter(|d| d.is_today).count(), 1);
        assert!(month.days[5].is_today);
        assert_eq!(month.days[5].weekday_short, "Sun");
        assert!(month.days[0].fajr.ends_with("AM"));
        assert!(month.hijri_span.contains("1448"));
        assert!(!month.hijri_span.contains('\u{2014}'));
        assert!(month.days.iter().all(|d| d.occasion.is_none()));
        let january = build_month_schedule(&settings, 2027, 1, date(2026, 12, 6)).unwrap();
        let occasions: Vec<&str> = january
            .days
            .iter()
            .filter_map(|d| d.occasion.as_deref())
            .collect();
        assert_eq!(occasions, vec!["Isra and Mi'raj", "Mid-Sha'ban"]);
        assert_eq!(
            build_month_schedule(&settings, 2028, 2, date(2026, 12, 6))
                .unwrap()
                .days
                .len(),
            29
        );
        assert!(build_month_schedule(&settings, 2026, 13, date(2026, 12, 6)).is_none());
    }
}
