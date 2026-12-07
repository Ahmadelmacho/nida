import AppIntents
import Foundation
import WidgetKit

struct TogglePrayerMarkIntent: AppIntent {
    static let title: LocalizedStringResource = "Mark Prayer"
    static let description: IntentDescription? = IntentDescription("Cycles the tracker mark for one of today's prayers.")
    static let isDiscoverable: Bool = false

    @Parameter(title: "Prayer")
    var prayerRaw: String

    init() {}

    init(prayer: PrayerId) {
        prayerRaw = prayer.rawValue
    }

    func perform() async throws -> some IntentResult {
        if let prayer = PrayerId(rawValue: prayerRaw) {
            let store = SharedStore.shared
            store.cycleMark(dateIso: store.todayIso(), prayer: prayer)
            WidgetCenter.shared.reloadAllTimelines()
        }
        return .result()
    }
}
