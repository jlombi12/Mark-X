package com.example.mark2.capture

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.mark2.R

/**
 * Android Quick Settings Tile ("Quick Note to Mark"):
 * Pull down the shade -> tap to open Mark's lightweight Obsidian/Burnt-Orange capture overlay.
 */
class MarkQuickCaptureTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            label = getString(R.string.qs_tile_quick_note)
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, QuickCaptureOverlayActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(QuickCaptureOverlayActivity.EXTRA_CAPTURE_MODE, QuickCaptureOverlayActivity.MODE_TEXT)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            99104,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        startActivityAndCollapse(pendingIntent)
    }
}
