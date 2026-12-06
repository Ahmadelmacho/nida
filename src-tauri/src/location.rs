use crate::models::{CitySearchResult, LocationConfig};
use chrono_tz::Tz;
use serde::Deserialize;
use serde::de::DeserializeOwned;
use std::time::Duration;

const GEOCODING_URL: &str = "https://geocoding-api.open-meteo.com/v1/search";
const FORECAST_URL: &str = "https://api.open-meteo.com/v1/forecast";
const IP_LOCATION_URL: &str = "https://freeipapi.com/api/json";
const REQUEST_DEADLINE: Duration = Duration::from_secs(12);
const MAX_JSON_BYTES: usize = 512 * 1024;

#[derive(Deserialize)]
struct GeocodingResponse {
    #[serde(default)]
    results: Vec<GeocodingCity>,
}

#[derive(Deserialize)]
struct GeocodingCity {
    id: i64,
    name: String,
    admin1: Option<String>,
    country: Option<String>,
    latitude: f64,
    longitude: f64,
    timezone: Option<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct IpLocation {
    latitude: f64,
    longitude: f64,
    city_name: Option<String>,
    country_name: Option<String>,
}

#[derive(Deserialize)]
struct TimezoneResponse {
    timezone: String,
}

fn client(deadline: Option<Duration>) -> Result<reqwest::Client, String> {
    let builder = reqwest::Client::builder()
        .user_agent("Nida")
        .connect_timeout(Duration::from_secs(15))
        .read_timeout(Duration::from_secs(30));
    match deadline {
        Some(deadline) => builder.timeout(deadline),
        None => builder,
    }
    .build()
    .map_err(|e| e.to_string())
}

pub fn http() -> Result<reqwest::Client, String> {
    client(Some(REQUEST_DEADLINE))
}

pub fn download_http() -> Result<reqwest::Client, String> {
    client(None)
}

fn append_capped(body: &mut Vec<u8>, chunk: &[u8]) -> Result<(), String> {
    if body.len() + chunk.len() > MAX_JSON_BYTES {
        return Err("The server reply is too large".to_string());
    }
    body.extend_from_slice(chunk);
    Ok(())
}

pub async fn read_json<T: DeserializeOwned>(mut response: reqwest::Response) -> Result<T, String> {
    let mut body = Vec::new();
    while let Some(chunk) = response.chunk().await.map_err(|e| e.to_string())? {
        append_capped(&mut body, &chunk)?;
    }
    serde_json::from_slice(&body).map_err(|e| e.to_string())
}

fn cities_from(response: GeocodingResponse) -> Vec<CitySearchResult> {
    response
        .results
        .into_iter()
        .map(|city| CitySearchResult {
            id: city.id,
            name: city.name,
            admin1: city.admin1,
            country: city.country.unwrap_or_default(),
            latitude: city.latitude,
            longitude: city.longitude,
            timezone: city.timezone.unwrap_or_else(system_timezone),
        })
        .collect()
}

pub fn system_timezone() -> String {
    iana_time_zone::get_timezone().unwrap_or_else(|_| "UTC".to_string())
}

pub async fn search_cities(query: &str) -> Result<Vec<CitySearchResult>, String> {
    let query = query.trim();
    if query.chars().count() < 2 {
        return Ok(Vec::new());
    }
    let response = http()?
        .get(GEOCODING_URL)
        .query(&[
            ("name", query),
            ("count", "8"),
            ("language", "en"),
            ("format", "json"),
        ])
        .send()
        .await
        .and_then(|response| response.error_for_status())
        .map_err(|e| e.to_string())?;
    Ok(cities_from(read_json(response).await?))
}

async fn timezone_for(client: &reqwest::Client, latitude: f64, longitude: f64) -> Option<String> {
    let response = client
        .get(FORECAST_URL)
        .query(&[
            ("latitude", latitude.to_string()),
            ("longitude", longitude.to_string()),
            ("timezone", "auto".to_string()),
            ("forecast_days", "1".to_string()),
        ])
        .send()
        .await
        .ok()?;
    let found: TimezoneResponse = read_json(response).await.ok()?;
    found.timezone.parse::<Tz>().ok()?;
    Some(found.timezone)
}

pub async fn detect_location() -> Result<LocationConfig, String> {
    let client = http()?;
    let response = client
        .get(IP_LOCATION_URL)
        .send()
        .await
        .and_then(|response| response.error_for_status())
        .map_err(|e| e.to_string())?;
    let found: IpLocation = read_json(response).await?;
    if !(-90.0..=90.0).contains(&found.latitude) || !(-180.0..=180.0).contains(&found.longitude) {
        return Err("The location service returned an invalid position".to_string());
    }
    let timezone = match timezone_for(&client, found.latitude, found.longitude).await {
        Some(timezone) => timezone,
        None => system_timezone(),
    };
    Ok(LocationConfig {
        city: found.city_name.unwrap_or_default(),
        country: found.country_name.unwrap_or_default(),
        latitude: found.latitude,
        longitude: found.longitude,
        timezone,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn geocoding_reply_maps_to_city_results() {
        let reply = r#"{"results":[
            {"id":292223,"name":"Dubai","latitude":25.0657,"longitude":55.17128,"country":"United Arab Emirates","admin1":"Dubai","timezone":"Asia/Dubai","population":3478300},
            {"id":1,"name":"Nowhere","latitude":1.0,"longitude":2.0}
        ],"generationtime_ms":0.6}"#;
        let cities = cities_from(serde_json::from_str(reply).unwrap());
        assert_eq!(cities.len(), 2);
        assert_eq!(cities[0].name, "Dubai");
        assert_eq!(cities[0].timezone, "Asia/Dubai");
        assert_eq!(cities[0].admin1.as_deref(), Some("Dubai"));
        assert_eq!(cities[1].country, "");
        assert!(!cities[1].timezone.is_empty());

        let empty: GeocodingResponse =
            serde_json::from_str(r#"{"generationtime_ms":0.2}"#).unwrap();
        assert!(cities_from(empty).is_empty());
    }

    #[test]
    fn json_bodies_stop_at_the_size_cap() {
        let mut body = Vec::new();
        append_capped(&mut body, &vec![b' '; MAX_JSON_BYTES]).unwrap();
        assert_eq!(body.len(), 512 * 1024);
        assert!(append_capped(&mut body, b"1").is_err());
        assert_eq!(body.len(), MAX_JSON_BYTES);
    }

    #[test]
    fn ip_location_reply_is_parsed() {
        let reply = r#"{"ipVersion":4,"latitude":25.2,"longitude":55.27,"countryName":"United Arab Emirates","timeZones":["Asia/Dubai"],"cityName":"Dubai","isProxy":false}"#;
        let found: IpLocation = serde_json::from_str(reply).unwrap();
        assert_eq!(found.city_name.as_deref(), Some("Dubai"));
        assert_eq!(found.country_name.as_deref(), Some("United Arab Emirates"));
        assert_eq!(found.latitude, 25.2);
    }
}
