package dev.localnotes.system

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.localnotes.R
import dev.localnotes.widget.QuickCaptureActivity

/** Quick Settings tile that opens the quick-note pop-up after unlocking if locked. */
class QuickNoteTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = getString(R.string.quick_note_title)
            contentDescription = getString(R.string.quick_note_title)
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            unlockAndRun { launchQuickCapture() }
        } else {
            launchQuickCapture()
        }
    }

    private fun launchQuickCapture() {
        val intent = Intent(this, QuickCaptureActivity::class.java)
            .putExtra(QuickCaptureActivity.EXTRA_MODE, QuickCaptureActivity.MODE_TEXT)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val pendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        startActivityAndCollapse(pendingIntent)
    }

    companion object {
        private const val REQUEST_CODE = 2001
    }
}
