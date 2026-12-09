package com.museek.app

import android.app.Application
import com.museek.app.controller.MuseekController

/**
 * Process-scoped Application holding the singleton MuseekController so screen rotations,
 * theme changes, or backgrounding MainActivity never interrupt playback telemetry,
 * user play count tracking, or YouTube watch history syncing.
 */
class MuseekApp : Application() {
    val controller: MuseekController by lazy { MuseekController(this) }
}
