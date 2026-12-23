package com.skt.music.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import com.skt.music.di.ServiceLocator
import kotlinx.coroutines.launch

/**
 * Base AppWidgetProvider for the OG Music Player 4x2 home screen widget.
 * Delegates all RemoteViews building and serialization to [MusicWidgetUpdater].
 */
open class MusicWidgetProvider : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        val updater = ServiceLocator.provideMusicWidgetUpdater(context.applicationContext)
        updater.start()
        updater.onWidgetsAdded()
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        val appContext = context.applicationContext
        val updater = ServiceLocator.provideMusicWidgetUpdater(appContext)
        updater.start()
        val pendingResult = runCatching { goAsync() }.getOrNull()
        updater.scope.launch {
            try {
                updater.updateSpecificWidgetsFull(appWidgetIds)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val appContext = context.applicationContext
        val updater = ServiceLocator.provideMusicWidgetUpdater(appContext)
        updater.start()
        val pendingResult = runCatching { goAsync() }.getOrNull()
        updater.onWidgetOptionsChanged(appWidgetId) {
            pendingResult?.finish()
        }
    }

    override fun onRestored(
        context: Context,
        oldWidgetIds: IntArray?,
        newWidgetIds: IntArray?
    ) {
        super.onRestored(context, oldWidgetIds, newWidgetIds)
        val appContext = context.applicationContext
        val updater = ServiceLocator.provideMusicWidgetUpdater(appContext)
        updater.start()
        if (oldWidgetIds != null) {
            updater.onWidgetsDeleted(oldWidgetIds)
        }
        val ids = newWidgetIds ?: return
        val pendingResult = runCatching { goAsync() }.getOrNull()
        updater.scope.launch {
            try {
                updater.updateSpecificWidgetsFull(ids)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        ServiceLocator.provideMusicWidgetUpdater(context.applicationContext)
            .onWidgetsDeleted(appWidgetIds)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        ServiceLocator.provideMusicWidgetUpdater(context.applicationContext)
            .onAllWidgetsRemovedIfNoneLeft()
    }
}

/** 4x1 slim pill bar widget provider. */
class SktSlimWidgetProvider : MusicWidgetProvider()

/** 2x2 square full-art widget provider. */
class SktSquareWidgetProvider : MusicWidgetProvider()

/** 4x3 live lyrics widget provider. */
class SktLyricsWidgetProvider : MusicWidgetProvider()
