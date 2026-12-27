package com.calypsan.listenup.client.core

import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSSearchPathDirectory

internal actual val filesSearchPath: NSSearchPathDirectory = NSDocumentDirectory

internal actual val recordsSearchPath: NSSearchPathDirectory = NSApplicationSupportDirectory
