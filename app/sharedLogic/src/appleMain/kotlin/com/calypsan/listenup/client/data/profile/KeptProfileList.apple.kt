package com.calypsan.listenup.client.data.profile

import kotlinx.io.files.Path

/** Where this kind of device keeps its profile list: somewhere that lasts. */
internal expect fun keptProfileList(deviceDir: Path): KeptProfileList
