import Foundation
import Nuke
import Testing
import UIKit
@testable import ListenUpTV

@Suite("Memory for covers")
struct CoverMemoryTests {
    private static let gigabyte: UInt64 = 1024 * 1024 * 1024

    @Test(arguments: [2, 3, 4, 64])
    func noTelevisionHoldsMoreThanTheMost(gigabytes: UInt64) {
        #expect(CoverMemory.limit(physicalMemory: gigabytes * Self.gigabyte) == 150 * 1024 * 1024)
    }

    @Test func aSmallDeviceGivesNoMoreThanItsShare() {
        #expect(CoverMemory.limit(physicalMemory: 500_000_000) == 75_000_000)
    }

    @Test func aPageOfCoversAndOneEachWayFitAt4K() {
        let cover = 640 * 640 * 4
        #expect(CoverMemory.most / cover >= 3 * 20)
    }

    @Test func thePipelineKeepsToTheLimitItIsGiven() throws {
        let configuration = ListenUpImagePipeline.makeConfiguration(
            dataLoader: AuthenticatingDataLoader.shared, decodedImageLimit: 1000
        )
        let cache = try #require(configuration.imageCache as? ImageCache)
        #expect(cache.costLimit == 1000)
        #expect(cache !== ImageCache.shared)
    }

    @Test func aMemoryWarningEmptiesTheCache() {
        let cache = ImageCache(costLimit: 1_000_000)
        let center = NotificationCenter()
        CoverMemory.emptyOnWarning(ImagePipeline { $0.imageCache = cache }, center: center)
        cache[ImageCacheKey(key: "cover")] = ImageContainer(image: UIImage())
        #expect(cache.totalCount == 1)

        center.post(name: UIApplication.didReceiveMemoryWarningNotification, object: nil)
        #expect(cache.totalCount == 0)
    }
}
