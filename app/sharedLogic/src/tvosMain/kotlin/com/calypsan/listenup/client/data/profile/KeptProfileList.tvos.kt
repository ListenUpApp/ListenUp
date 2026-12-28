package com.calypsan.listenup.client.data.profile

import kotlinx.io.files.Path

/** Not a file: tvOS may empty the only folder an app can write to. */
internal actual fun keptProfileList(deviceDir: Path): KeptProfileList = ProfileListDefaults()
