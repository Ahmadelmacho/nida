use crate::models::IslamicOccasion;
use crate::prayer::HijriDate;
use chrono::{Duration, NaiveDate};

const SCAN_DAYS: i64 = 370;
const TASHRIQ_MONTH: u32 = 12;
const TASHRIQ_FIRST_DAY: u32 = 11;
const TASHRIQ_LAST_DAY: u32 = 13;

struct Occasion {
    id: &'static str,
    month: u32,
    day: u32,
    name: &'static str,
    arabic_name: &'static str,
    note: &'static str,
}

const OCCASIONS: [Occasion; 10] = [
    Occasion {
        id: "islamic_new_year",
        month: 1,
        day: 1,
        name: "Islamic New Year",
        arabic_name: "رأس السنة الهجرية",
        note: "The first day of Muharram and of the Hijri year.",
    },
    Occasion {
        id: "ashura",
        month: 1,
        day: 10,
        name: "Day of Ashura",
        arabic_name: "يوم عاشوراء",
        note: "Fasting this day is a sunnah. Many also fast the 9th of Muharram. The real date depends on the moon sighting.",
    },
    Occasion {
        id: "isra_miraj",
        month: 7,
        day: 27,
        name: "Isra and Mi'raj",
        arabic_name: "الإسراء والمعراج",
        note: "The Night Journey. This is the commonly observed date. The exact date is not established.",
    },
    Occasion {
        id: "mid_shaban",
        month: 8,
        day: 15,
        name: "Mid-Sha'ban",
        arabic_name: "ليلة النصف من شعبان",
        note: "The night of 15 Sha'ban. The night begins at sunset on the evening before this date.",
    },
    Occasion {
        id: "ramadan_start",
        month: 9,
        day: 1,
        name: "First of Ramadan",
        arabic_name: "بداية شهر رمضان",
        note: "The start of the month of fasting. The real start depends on the moon sighting.",
    },
    Occasion {
        id: "laylat_al_qadr",
        month: 9,
        day: 27,
        name: "Laylat al-Qadr",
        arabic_name: "ليلة القدر",
        note: "Sought in the odd nights of the last ten nights of Ramadan. The 27th is the most widely observed. The night begins at sunset on the evening before this date.",
    },
    Occasion {
        id: "eid_al_fitr",
        month: 10,
        day: 1,
        name: "Eid al-Fitr",
        arabic_name: "عيد الفطر",
        note: "The end of Ramadan. The Eid prayer is in the morning. The real date depends on the moon sighting.",
    },
    Occasion {
        id: "arafah",
        month: 12,
        day: 9,
        name: "Day of Arafah",
        arabic_name: "يوم عرفة",
        note: "Fasting this day is a sunnah for those who are not on Hajj. The real date depends on the moon sighting.",
    },
    Occasion {
        id: "eid_al_adha",
        month: 12,
        day: 10,
        name: "Eid al-Adha",
        arabic_name: "عيد الأضحى",
        note: "The Festival of Sacrifice. The Eid prayer is in the morning. The real date depends on the moon sighting.",
    },
    Occasion {
        id: "tashriq",
        month: TASHRIQ_MONTH,
        day: TASHRIQ_FIRST_DAY,
        name: "Days of Tashriq",
        arabic_name: "أيام التشريق",
        note: "The 11th to the 13th of Dhu al-Hijjah. Fasting is not allowed on these days.",
    },
];

fn find(month: u32, day: u32) -> Option<&'static Occasion> {
    let day = if month == TASHRIQ_MONTH && (TASHRIQ_FIRST_DAY..=TASHRIQ_LAST_DAY).contains(&day) {
        TASHRIQ_FIRST_DAY
    } else {
        day
    };
    OCCASIONS
        .iter()
        .find(|occasion| occasion.month == month && occasion.day == day)
}

pub fn occasion_for_hijri(month: u32, day: u32) -> Option<&'static str> {
    find(month, day).map(|occasion| occasion.name)
}

pub fn upcoming_occasions(today: NaiveDate, limit: usize) -> Vec<IslamicOccasion> {
    upcoming_occasions_with(today, limit, crate::prayer::hijri)
}

pub fn upcoming_occasions_with(
    today: NaiveDate,
    limit: usize,
    resolve: impl Fn(NaiveDate) -> HijriDate,
) -> Vec<IslamicOccasion> {
    let wanted = limit.min(OCCASIONS.len());
    let mut found: Vec<IslamicOccasion> = Vec::new();
    for days_until in 0..=SCAN_DAYS {
        if found.len() == wanted {
            break;
        }
        let Some(date) = today.checked_add_signed(Duration::days(days_until)) else {
            break;
        };
        let hijri = resolve(date);
        if let Some(occasion) = find(hijri.month, hijri.day)
            && !found.iter().any(|seen| seen.id == occasion.id)
        {
            found.push(IslamicOccasion {
                id: occasion.id.to_string(),
                name: occasion.name.to_string(),
                arabic_name: occasion.arabic_name.to_string(),
                hijri_month: hijri.month,
                hijri_day: hijri.day,
                hijri_label: hijri.label(),
                gregorian_iso: date.to_string(),
                gregorian_label: date.format("%b %-d, %Y").to_string(),
                days_until,
                is_today: days_until == 0,
                note: occasion.note.to_string(),
            });
        }
    }
    found
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::prayer::hijri_tabular;
    use std::collections::HashSet;

    fn date(year: i32, month: u32, day: u32) -> NaiveDate {
        NaiveDate::from_ymd_opt(year, month, day).unwrap()
    }

    #[test]
    fn names_resolve_from_the_hijri_month_and_day() {
        assert_eq!(occasion_for_hijri(9, 1), Some("First of Ramadan"));
        assert_eq!(occasion_for_hijri(1, 10), Some("Day of Ashura"));
        assert_eq!(occasion_for_hijri(1, 1), Some("Islamic New Year"));
        assert_eq!(occasion_for_hijri(7, 27), Some("Isra and Mi'raj"));
        assert_eq!(occasion_for_hijri(8, 15), Some("Mid-Sha'ban"));
        assert_eq!(occasion_for_hijri(9, 27), Some("Laylat al-Qadr"));
        assert_eq!(occasion_for_hijri(10, 1), Some("Eid al-Fitr"));
        assert_eq!(occasion_for_hijri(12, 9), Some("Day of Arafah"));
        assert_eq!(occasion_for_hijri(12, 10), Some("Eid al-Adha"));
        assert_eq!(occasion_for_hijri(12, 11), Some("Days of Tashriq"));
        assert_eq!(occasion_for_hijri(12, 12), Some("Days of Tashriq"));
        assert_eq!(occasion_for_hijri(12, 13), Some("Days of Tashriq"));
        assert_eq!(occasion_for_hijri(12, 14), None);
        assert_eq!(occasion_for_hijri(11, 12), None);
        assert_eq!(occasion_for_hijri(6, 26), None);
        assert_eq!(occasion_for_hijri(0, 0), None);
        assert_eq!(occasion_for_hijri(13, 1), None);
    }

    #[test]
    fn all_ten_occasions_resolve_within_a_year_from_any_start_day() {
        let first = date(2026, 12, 6);
        for offset in 0..400 {
            let today = first + Duration::days(offset);
            let list = upcoming_occasions(today, 10);
            assert_eq!(list.len(), 10, "{today}");
            let ids: HashSet<&str> = list.iter().map(|item| item.id.as_str()).collect();
            assert_eq!(ids.len(), 10, "{today}");
            for pair in list.windows(2) {
                assert!(pair[0].days_until <= pair[1].days_until, "{today}");
            }
            for item in &list {
                assert!((0..=366).contains(&item.days_until), "{today} {}", item.id);
                assert_eq!(item.is_today, item.days_until == 0);
                let gregorian: NaiveDate = item.gregorian_iso.parse().unwrap();
                assert_eq!(gregorian, today + Duration::days(item.days_until));
                let hijri = hijri_tabular(gregorian);
                assert_eq!((hijri.month, hijri.day), (item.hijri_month, item.hijri_day));
                assert_eq!(item.hijri_label, hijri.label());
                assert_eq!(
                    occasion_for_hijri(item.hijri_month, item.hijri_day),
                    Some(item.name.as_str())
                );
                assert!(!item.arabic_name.is_empty() && !item.note.is_empty());
                assert!(!item.note.contains('\u{2014}'));
            }
        }
    }

    #[test]
    fn labels_are_formatted_for_the_next_ramadan() {
        let list = upcoming_occasions(date(2026, 12, 6), 10);
        let ramadan = list.iter().find(|item| item.id == "ramadan_start").unwrap();
        let gregorian: NaiveDate = ramadan.gregorian_iso.parse().unwrap();
        assert_eq!(ramadan.name, "First of Ramadan");
        assert_eq!(ramadan.arabic_name, "بداية شهر رمضان");
        assert_eq!(ramadan.hijri_label, "1 Ramadan 1448 AH");
        assert!(gregorian >= date(2027, 2, 6) && gregorian <= date(2027, 2, 9));
        assert_eq!(
            ramadan.gregorian_label,
            format!("Feb {}, 2027", gregorian.format("%-d"))
        );
        assert_eq!(list[0].id, "isra_miraj");
    }

    #[test]
    fn an_occasion_on_the_start_day_is_today() {
        let list = upcoming_occasions(date(2026, 12, 6), 10);
        let ramadan = list.iter().find(|item| item.id == "ramadan_start").unwrap();
        let day: NaiveDate = ramadan.gregorian_iso.parse().unwrap();

        let on_the_day = upcoming_occasions(day, 10);
        assert_eq!(on_the_day[0].id, "ramadan_start");
        assert_eq!(on_the_day[0].days_until, 0);
        assert!(on_the_day[0].is_today);
        assert_eq!(on_the_day.iter().filter(|item| item.is_today).count(), 1);

        let day_after = upcoming_occasions(day + Duration::days(1), 10);
        let next_ramadan = day_after
            .iter()
            .find(|item| item.id == "ramadan_start")
            .unwrap();
        assert!(next_ramadan.days_until > 350);
        assert_eq!(next_ramadan.hijri_label, "1 Ramadan 1449 AH");
    }

    #[test]
    fn occasions_follow_the_resolved_hijri_date_and_carry_sighting_notes() {
        let today = date(2026, 12, 6);
        let official = |day: NaiveDate| hijri_tabular(day + Duration::days(1));
        let tabular = upcoming_occasions(today, 10);
        let shifted = upcoming_occasions_with(today, 10, official);
        assert_eq!(shifted.len(), 10);
        for item in &shifted {
            let before = tabular.iter().find(|other| other.id == item.id).unwrap();
            assert_eq!(item.days_until + 1, before.days_until, "{}", item.id);
            let gregorian: NaiveDate = item.gregorian_iso.parse().unwrap();
            assert_eq!(item.hijri_label, official(gregorian).label());
        }
        for id in ["ashura", "arafah", "eid_al_adha", "eid_al_fitr", "ramadan_start"] {
            let item = tabular.iter().find(|item| item.id == id).unwrap();
            assert!(item.note.contains("moon sighting"), "{id}");
        }

        let eid = tabular.iter().find(|item| item.id == "eid_al_adha").unwrap();
        let eid_day: NaiveDate = eid.gregorian_iso.parse().unwrap();
        for days_after in 1..=3 {
            let first = &upcoming_occasions(eid_day + Duration::days(days_after), 1)[0];
            assert_eq!(first.id, "tashriq");
            assert!(first.is_today);
            assert_eq!(first.hijri_day, 10 + days_after as u32);
        }
        assert_ne!(
            upcoming_occasions(eid_day + Duration::days(4), 1)[0].id,
            "tashriq"
        );
    }

    #[test]
    fn the_limit_cuts_the_list_from_the_nearest_occasion() {
        let today = date(2026, 12, 6);
        let all = upcoming_occasions(today, 10);
        let three = upcoming_occasions(today, 3);
        assert_eq!(three.len(), 3);
        for (short, full) in three.iter().zip(&all) {
            assert_eq!(short.id, full.id);
        }
        assert!(upcoming_occasions(today, 0).is_empty());
        assert_eq!(upcoming_occasions(today, 50).len(), 10);
    }
}
