package com.gregmking.soonersaid

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Starts and finishes from the top of the screen. */
class DictateTile : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        val busy = DictationService.recording.value
        tile.state = if (busy) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.contentDescription = getString(if (busy) R.string.stop else R.string.dictate)
        tile.updateTile()
    }

    override fun onClick() {
        if (isLocked) return unlockAndRun(::use)
        use()
    }

    private fun use() {
        if (!DictationService.toggle(shade = true)) startActivityAndCollapse(
            PendingIntent.getActivity(this, 0, DictateActivity.intent(this), PendingIntent.FLAG_IMMUTABLE),
        )
    }

    companion object {
        fun of(context: Context) = ComponentName(context, DictateTile::class.java)

        fun show(context: Context) = try {
            requestListeningState(context, of(context))
        } catch (_: RuntimeException) {
            // It isn't there.
        }
    }
}
