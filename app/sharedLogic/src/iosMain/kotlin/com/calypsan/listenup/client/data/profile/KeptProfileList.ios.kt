package com.calypsan.listenup.client.data.profile

import kotlinx.io.files.Path

internal actual fun keptProfileList(deviceDir: Path): KeptProfileList = ProfileListFile(deviceDir)
