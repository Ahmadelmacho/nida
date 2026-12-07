import SwiftUI
import WidgetKit

@main
struct NidaWidgetsBundle: WidgetBundle {
    var body: some Widget {
        NextPrayerWidget()
        DailyScheduleWidget()
        PrayerTrackerWidget()
    }
}
