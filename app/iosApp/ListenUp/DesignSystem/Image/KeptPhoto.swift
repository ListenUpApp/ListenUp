import Nuke
import NukeUI
import SwiftUI
import UIKit

/// A round photo from a file on this device, or `initials` when the file can't be read. Plain while it is being read:
/// initials would only flash by.
struct KeptPhoto<Initials: View>: View {
    let photo: FacePhotoValue
    let size: CGFloat
    @ViewBuilder var initials: Initials

    @Environment(\.displayScale) private var displayScale

    var body: some View {
        // A new photo is a new file, so its path is all the cache needs to tell them apart. Private: the file goes
        // when its person is removed from this device, and a resized one in the disk cache would not.
        LazyImage(request: AuthenticatedImageRequest.localFile(
            photo.path,
            processors: AuthenticatedImageRequest.processors(
                targetPixels: FramedImageGeometry.targetPixels(base: size * displayScale, frame: photo.frame)
            ),
            isPrivate: true
        )) { state in
            if let image = state.imageContainer?.image {
                FramedImage(image: image, frame: photo.frame)
            } else if state.error != nil {
                initials
            } else {
                Color.gray.opacity(0.3)
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
    }
}
