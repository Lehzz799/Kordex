/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.tiles

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import app.kordex.overlay.KordexOverlayService
import app.kordex.playback.MusicService

@RequiresApi(Build.VERSION_CODES.N)
class ShuffleLikedTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "Shuffle Liked"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent =
            Intent(KordexOverlayService.ACTION_KORDEX_SHUFFLE_LIKED).apply {
                setClass(this@ShuffleLikedTileService, MusicService::class.java)
            }
        runCatching { startService(intent) }
    }
}
