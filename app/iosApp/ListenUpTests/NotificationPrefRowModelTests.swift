import Foundation
import ListenupContract
import Testing
@preconcurrency import Shared
@testable import ListenUp

/// The notification-preferences screen lists whatever types the server returns; a type this build
/// has no label for is dropped rather than shown blind.
@Suite("NotificationPrefRowModel")
struct NotificationPrefRowModelTests {
    private func dto(_ type: String) -> NotificationPreferenceDto {
        NotificationPreferenceDto(
            type: type, preference: NotificationPreference(inApp: true, push: true), pushEligible: true
        )
    }

    @Test func theHardcoverTypesHaveTheirOwnLabels() {
        #expect(NotificationPrefRowModel(from: dto("hardcover_reconnect"))?.displayName
            == String(localized: "notifications.type_hardcover_reconnect"))
        #expect(NotificationPrefRowModel(from: dto("hardcover_api_token_unusable"))?.displayName
            == String(localized: "notifications.type_hardcover_api_token_unusable"))
    }

    @Test func aTypeThisBuildDoesNotKnowIsDropped() {
        #expect(NotificationPrefRowModel(from: dto("from_the_future")) == nil)
    }
}
