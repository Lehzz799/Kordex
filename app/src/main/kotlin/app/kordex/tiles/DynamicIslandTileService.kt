/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.tiles

import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import app.kordex.constants.DynamicIslandEnabledKey
import app.kordex.overlay.KordexOverlayService
import app.kordex.utils.dataStore

@RequiresApi(Build.VERSION_CODES.N)
class DynamicIslandTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        scope.launch {
            val enabled = applicationContext.dataStore.data.first()[DynamicIslandEnabledKey] ?: false
            updateTile(enabled)
        }
    }

    override fun onClick() {
        super.onClick()
        scope.launch {
            if (!Settings.canDrawOverlays(this@DynamicIslandTileService)) {
                val intent =
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:$packageName"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startActivityAndCollapse(
                        android.app.PendingIntent.getActivity(
                            this@DynamicIslandTileService,
                            0,
                            intent,
                            android.app.PendingIntent.FLAG_IMMUTABLE,
                        ),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(intent)
                }
                return@launch
            }

            val next = !(applicationContext.dataStore.data.first()[DynamicIslandEnabledKey] ?: false)
            applicationContext.dataStore.edit { prefs ->
                prefs[DynamicIslandEnabledKey] = next
            }
            KordexOverlayService.syncRunningState(this@DynamicIslandTileService, next)
            updateTile(next)
        }
    }

    private fun updateTile(enabled: Boolean) {
        qsTile?.apply {
            state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "Dynamic Island"
            updateTile()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
