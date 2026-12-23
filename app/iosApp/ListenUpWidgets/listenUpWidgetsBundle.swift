import SwiftUI
import WidgetKit

@main
struct ListenUpWidgetBundle: WidgetBundle {
    var body: some Widget {
        NowListeningWidget()
        NowListeningControl()
    }
}
