package com.calypsan.listenup.client.core

import platform.Foundation.NSSearchPathDirectory

/** The folder that holds the libraries, covers and logs. */
internal expect val filesSearchPath: NSSearchPathDirectory

/** The folder for the app's own records, which nobody is shown. */
internal expect val recordsSearchPath: NSSearchPathDirectory
