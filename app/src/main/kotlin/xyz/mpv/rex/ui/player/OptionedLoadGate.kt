package xyz.mpv.rex.ui.player

/**
 * Decides whether an optioned load runs now or waits for the SurfaceView to become valid.
 *
 * [xyz.mpv.rex.ui.player.MPVView.playFileWithOptions] defers the load into
 * `pendingOptionedLoad` when there is no surface, and `surfaceCreated()` is the only place
 * that flushes it. A backgrounded player never gets a surface again, so a mini-player
 * Next/Previous would be parked forever and playback would keep running on the outgoing file.
 * Callers that load on behalf of the user in that state pass `deferWhenSurfaceMissing = false`.
 */
internal object OptionedLoadGate {
  /**
   * @param surfaceValid whether `holder.surface.isValid` is true for the current view.
   * @param deferWhenSurfaceMissing whether a missing surface should park the load. `false` runs
   *   the load immediately, which is what background playback requires.
   * @return `true` to execute the load now, `false` to keep it pending until `surfaceCreated()`.
   */
  fun shouldLoadImmediately(
    surfaceValid: Boolean,
    deferWhenSurfaceMissing: Boolean,
  ): Boolean = surfaceValid || !deferWhenSurfaceMissing
}
