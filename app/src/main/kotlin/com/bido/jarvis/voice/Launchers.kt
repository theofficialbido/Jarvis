package com.bido.jarvis.voice

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import com.bido.jarvis.R

private fun listenIntent(ctx: Context) = Intent(ctx, AssistActivity::class.java)
    .setAction(AssistActivity.ACTION_LISTEN)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/** Quick Settings tile: pull down the shade, tap, talk. */
class JarvisTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "Jarvis"
            updateTile()
        }
    }

    override fun onClick() {
        val go = Runnable {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, listenIntent(this), PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(listenIntent(this))
            }
        }
        if (isLocked) unlockAndRun(go) else go.run()
    }
}

/** One-tap home-screen button. */
class JarvisWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
        val tap = PendingIntent.getActivity(ctx, 1, listenIntent(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val views = RemoteViews(ctx.packageName, R.layout.widget_jarvis).apply { setOnClickPendingIntent(R.id.widget_talk, tap) }
        ids.forEach { manager.updateAppWidget(it, views) }
    }
}
