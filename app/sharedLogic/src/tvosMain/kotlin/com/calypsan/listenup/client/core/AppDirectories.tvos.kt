package com.calypsan.listenup.client.core

import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSSearchPathDirectory

/**
 * tvOS gives an app no folder of its own that lasts: only Caches and the temporary folder can be written, and it may
 * empty Caches whenever the app isn't running
 * (https://developer.apple.com/library/archive/documentation/General/Conceptual/AppleTV_PG/). Whatever is kept here
 * must be able to come back from the server.
 */
internal actual val filesSearchPath: NSSearchPathDirectory = NSCachesDirectory

internal actual val recordsSearchPath: NSSearchPathDirectory = NSCachesDirectory
