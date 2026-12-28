package com.calypsan.listenup.core

import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSSearchPathDirectory

/**
 * tvOS lets an app write nowhere else, and may empty it while the app isn't running. The marker it takes is made again
 * from the older flag, which `NSUserDefaults` keeps, so nobody is signed out by it (`FreshInstallCheck`).
 */
internal actual val keychainRecordsSearchPath: NSSearchPathDirectory = NSCachesDirectory
