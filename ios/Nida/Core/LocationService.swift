import Combine
import CoreLocation
import Foundation

enum LocationError: LocalizedError {
    case denied
    case unavailable
    case busy

    var errorDescription: String? {
        switch self {
        case .denied: return "Location access is off. Turn it on in Settings, or search for your city."
        case .unavailable: return "Your location could not be found. Search for your city instead."
        case .busy: return "A location request is already running."
        }
    }
}

@MainActor
final class LocationService: NSObject, ObservableObject, CLLocationManagerDelegate {
    @Published private(set) var headingDegrees: Double?
    @Published private(set) var authorizationStatus: CLAuthorizationStatus

    private struct SearchResponse: Decodable {
        let results: [SearchRow]?
    }

    private struct SearchRow: Decodable {
        let id: Int
        let name: String
        let admin1: String?
        let country: String?
        let latitude: Double
        let longitude: Double
        let timezone: String?
    }

    private static let searchEndpoint = "https://geocoding-api.open-meteo.com/v1/search"
    private static let searchLimit = 10
    private static let minimumQueryLength = 2

    private let manager: CLLocationManager
    private var pending: CheckedContinuation<CLLocationCoordinate2D, Error>?

    override init() {
        let manager = CLLocationManager()
        self.manager = manager
        authorizationStatus = manager.authorizationStatus
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyKilometer
    }

    func detectLocation() async throws -> LocationConfig {
        let coordinate = try await requestCoordinate()
        let location = CLLocation(latitude: coordinate.latitude, longitude: coordinate.longitude)
        let placemark = try? await CLGeocoder().reverseGeocodeLocation(location).first
        return LocationConfig(
            city: placemark?.locality ?? placemark?.administrativeArea ?? "Current location",
            country: placemark?.country ?? "",
            latitude: coordinate.latitude,
            longitude: coordinate.longitude,
            timezone: placemark?.timeZone?.identifier ?? TimeZone.current.identifier
        )
    }

    func startHeadingUpdates() {
        guard CLLocationManager.headingAvailable() else { return }
        if manager.authorizationStatus == .notDetermined {
            manager.requestWhenInUseAuthorization()
        }
        manager.headingFilter = 1
        manager.startUpdatingHeading()
    }

    func stopHeadingUpdates() {
        manager.stopUpdatingHeading()
        headingDegrees = nil
    }

    func searchCities(query: String) async throws -> [CitySearchResult] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count >= Self.minimumQueryLength else { return [] }
        do {
            return try await searchOnline(trimmed)
        } catch {
            return Self.offlineMatches(trimmed)
        }
    }

    static func offlineMatches(_ query: String) -> [CitySearchResult] {
        let needle = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !needle.isEmpty else { return [] }
        return offlineCities.filter {
            $0.name.lowercased().contains(needle) || $0.country.lowercased().contains(needle)
        }
    }

    private func searchOnline(_ query: String) async throws -> [CitySearchResult] {
        guard var components = URLComponents(string: Self.searchEndpoint) else { throw URLError(.badURL) }
        components.queryItems = [
            URLQueryItem(name: "name", value: query),
            URLQueryItem(name: "count", value: String(Self.searchLimit)),
            URLQueryItem(name: "language", value: "en"),
            URLQueryItem(name: "format", value: "json")
        ]
        guard let url = components.url else { throw URLError(.badURL) }
        let (data, response) = try await URLSession.shared.data(from: url)
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        let rows = try JSONDecoder().decode(SearchResponse.self, from: data).results ?? []
        return rows.compactMap { row in
            guard let timezone = row.timezone, TimeZone(identifier: timezone) != nil else { return nil }
            return CitySearchResult(
                id: row.id,
                name: row.name,
                admin1: row.admin1,
                country: row.country ?? "",
                latitude: row.latitude,
                longitude: row.longitude,
                timezone: timezone
            )
        }
    }

    private func requestCoordinate() async throws -> CLLocationCoordinate2D {
        guard pending == nil else { throw LocationError.busy }
        switch manager.authorizationStatus {
        case .denied, .restricted:
            throw LocationError.denied
        default:
            break
        }
        return try await withCheckedThrowingContinuation { continuation in
            pending = continuation
            if manager.authorizationStatus == .notDetermined {
                manager.requestWhenInUseAuthorization()
            } else {
                manager.requestLocation()
            }
        }
    }

    private func resolve(_ result: Result<CLLocationCoordinate2D, Error>) {
        pending?.resume(with: result)
        pending = nil
    }

    private func authorizationChanged(_ status: CLAuthorizationStatus) {
        authorizationStatus = status
        guard pending != nil else { return }
        switch status {
        case .authorizedWhenInUse, .authorizedAlways:
            manager.requestLocation()
        case .denied, .restricted:
            resolve(.failure(LocationError.denied))
        default:
            break
        }
    }

    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        Task { @MainActor in
            self.authorizationChanged(status)
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let coordinate = locations.last?.coordinate else { return }
        Task { @MainActor in
            self.resolve(.success(coordinate))
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        Task { @MainActor in
            self.resolve(.failure(LocationError.unavailable))
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateHeading newHeading: CLHeading) {
        let degrees = newHeading.trueHeading >= 0 ? newHeading.trueHeading : newHeading.magneticHeading
        Task { @MainActor in
            self.headingDegrees = degrees
        }
    }

    private static func city(
        _ id: Int,
        _ name: String,
        _ country: String,
        _ latitude: Double,
        _ longitude: Double,
        _ timezone: String
    ) -> CitySearchResult {
        CitySearchResult(
            id: id,
            name: name,
            admin1: nil,
            country: country,
            latitude: latitude,
            longitude: longitude,
            timezone: timezone
        )
    }

    static let offlineCities: [CitySearchResult] = [
        city(1, "Dubai", "United Arab Emirates", 25.2048, 55.2708, "Asia/Dubai"),
        city(2, "Abu Dhabi", "United Arab Emirates", 24.4539, 54.3773, "Asia/Dubai"),
        city(3, "Makkah", "Saudi Arabia", 21.4225, 39.8262, "Asia/Riyadh"),
        city(4, "Madinah", "Saudi Arabia", 24.4672, 39.6111, "Asia/Riyadh"),
        city(5, "Riyadh", "Saudi Arabia", 24.7136, 46.6753, "Asia/Riyadh"),
        city(6, "Jeddah", "Saudi Arabia", 21.4858, 39.1925, "Asia/Riyadh"),
        city(7, "Doha", "Qatar", 25.2854, 51.5310, "Asia/Qatar"),
        city(8, "Kuwait City", "Kuwait", 29.3759, 47.9774, "Asia/Kuwait"),
        city(9, "Manama", "Bahrain", 26.2285, 50.5860, "Asia/Bahrain"),
        city(10, "Muscat", "Oman", 23.5880, 58.3829, "Asia/Muscat"),
        city(11, "Cairo", "Egypt", 30.0444, 31.2357, "Africa/Cairo"),
        city(12, "Amman", "Jordan", 31.9454, 35.9284, "Asia/Amman"),
        city(13, "Jerusalem", "Palestine", 31.7683, 35.2137, "Asia/Jerusalem"),
        city(14, "Beirut", "Lebanon", 33.8938, 35.5018, "Asia/Beirut"),
        city(15, "Baghdad", "Iraq", 33.3152, 44.3661, "Asia/Baghdad"),
        city(16, "Tehran", "Iran", 35.6892, 51.3890, "Asia/Tehran"),
        city(17, "Istanbul", "Turkey", 41.0082, 28.9784, "Europe/Istanbul"),
        city(18, "Karachi", "Pakistan", 24.8607, 67.0011, "Asia/Karachi"),
        city(19, "Lahore", "Pakistan", 31.5204, 74.3587, "Asia/Karachi"),
        city(20, "Delhi", "India", 28.6139, 77.2090, "Asia/Kolkata"),
        city(21, "Dhaka", "Bangladesh", 23.8103, 90.4125, "Asia/Dhaka"),
        city(22, "Jakarta", "Indonesia", -6.2088, 106.8456, "Asia/Jakarta"),
        city(23, "Kuala Lumpur", "Malaysia", 3.1390, 101.6869, "Asia/Kuala_Lumpur"),
        city(24, "Singapore", "Singapore", 1.3521, 103.8198, "Asia/Singapore"),
        city(25, "Casablanca", "Morocco", 33.5731, -7.5898, "Africa/Casablanca"),
        city(26, "Algiers", "Algeria", 36.7538, 3.0588, "Africa/Algiers"),
        city(27, "Tunis", "Tunisia", 36.8065, 10.1815, "Africa/Tunis"),
        city(28, "Lagos", "Nigeria", 6.5244, 3.3792, "Africa/Lagos"),
        city(29, "London", "United Kingdom", 51.5074, -0.1278, "Europe/London"),
        city(30, "Paris", "France", 48.8566, 2.3522, "Europe/Paris"),
        city(31, "Berlin", "Germany", 52.5200, 13.4050, "Europe/Berlin"),
        city(32, "New York", "United States", 40.7128, -74.0060, "America/New_York"),
        city(33, "Chicago", "United States", 41.8781, -87.6298, "America/Chicago"),
        city(34, "Los Angeles", "United States", 34.0522, -118.2437, "America/Los_Angeles"),
        city(35, "Toronto", "Canada", 43.6532, -79.3832, "America/Toronto"),
        city(36, "Sydney", "Australia", -33.8688, 151.2093, "Australia/Sydney")
    ]
}
