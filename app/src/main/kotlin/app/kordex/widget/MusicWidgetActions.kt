/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package app.kordex.widget

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import app.kordex.playback.MusicService

class PlayPauseAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        sendWidgetAction(context, WidgetServiceActions.PLAY_PAUSE)
    }
}

class SkipNextAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        sendWidgetAction(context, WidgetServiceActions.SKIP_NEXT)
    }
}

class SkipPrevAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        sendWidgetAction(context, WidgetServiceActions.SKIP_PREV)
    }
}

class PlayQueueItemAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val mediaId = parameters[WidgetActionKeys.MediaId]?.takeIf { it.isNotBlank() } ?: return
        sendWidgetAction(context, WidgetServiceActions.PLAY_QUEUE_ITEM) {
            putExtra(WidgetServiceActions.EXTRA_MEDIA_ID, mediaId)
            putExtra(WidgetServiceActions.EXTRA_QUEUE_INDEX, parameters[WidgetActionKeys.QueueIndex] ?: NoQueueIndex)
        }
    }
}

class PlaySongAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val mediaId = parameters[WidgetActionKeys.MediaId]?.takeIf { it.isNotBlank() } ?: return
        sendWidgetAction(context, WidgetServiceActions.PLAY_SONG) {
            putExtra(WidgetServiceActions.EXTRA_MEDIA_ID, mediaId)
        }
    }
}

internal object WidgetServiceActions {
    const val PLAY_PAUSE = "app.kordex.WIDGET_PLAY_PAUSE"
    const val SKIP_NEXT = "app.kordex.WIDGET_SKIP_NEXT"
    const val SKIP_PREV = "app.kordex.WIDGET_SKIP_PREV"
    const val PLAY_QUEUE_ITEM = "app.kordex.WIDGET_PLAY_QUEUE_ITEM"
    const val PLAY_SONG = "app.kordex.WIDGET_PLAY_SONG"
    const val EXTRA_MEDIA_ID = "app.kordex.extra.WIDGET_MEDIA_ID"
    const val EXTRA_QUEUE_INDEX = "app.kordex.extra.WIDGET_QUEUE_INDEX"
}

private const val TAG = "MusicWidgetActions"

private inline fun sendWidgetAction(
    context: Context,
    action: String,
    configure: Intent.() -> Unit = {},
) {
    val intent = Intent(action).setClass(context, MusicService::class.java).apply(configure)
    runCatching {
        context.startService(intent)
    }.onFailure { error ->
        Log.e(TAG, "Failed to send widget action: $action", error)
    }
}
