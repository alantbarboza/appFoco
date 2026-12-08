package com.example.appfoco.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import com.example.appfoco.R
import com.example.appfoco.data.AppDatabase
import com.example.appfoco.data.entity.DailyOfensivaLogEntity
import com.example.appfoco.data.formatToBrazilianDate
import com.example.appfoco.data.getDaysDifference
import com.example.appfoco.ui.WidgetSplashActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FocoAppWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                for (appWidgetId in appWidgetIds) {
                    updateWidgetForId(context, appWidgetManager, appWidgetId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        for (appWidgetId in appWidgetIds) {
            WidgetConfigureActivity.deleteWidgetSelection(context, appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action
        if (action == ACTION_UPDATE_WIDGET ||
            action == AppWidgetManager.ACTION_APPWIDGET_UPDATE ||
            action == Intent.ACTION_DATE_CHANGED ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED
        ) {
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val dao = AppDatabase.getDatabase(context).appDao()
                    val realToday = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date())

                    val allOfensivas = dao.getAllOfensivas()
                    for (of in allOfensivas) {
                        val habits = dao.getHabitsForOfensiva(of.id)
                        val tasks = dao.getTasksForOfensivaAndDate(of.id, realToday)
                        val rules = dao.getRulesForOfensiva(of.id)

                        val isProhibitedOnly = habits.isEmpty() && tasks.isEmpty() && rules.isNotEmpty()
                        val lastActive = formatToBrazilianDate(of.lastActiveDate)
                        val diffDays = getDaysDifference(lastActive, realToday)
                        val daysFromCreation = if (of.createdDate.isNotBlank()) getDaysDifference(of.createdDate, realToday) else 0

                        if (daysFromCreation < 0) {
                            val uncreated = of.copy(
                                streakCount = 0,
                                isAlive = false,
                                lastProgressDate = null,
                                lastActiveDate = realToday
                            )
                            dao.insertOrUpdateOfensiva(uncreated)
                            dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(of.id, realToday, 0, false))
                        } else {
                            val existingLog = dao.getOfensivaLogForDate(of.id, realToday)
                            if (existingLog != null) {
                                val targetProgress = if (existingLog.isAlive) realToday else null
                                val restored = of.copy(
                                    streakCount = existingLog.streakCount,
                                    isAlive = existingLog.isAlive,
                                    lastProgressDate = targetProgress,
                                    lastActiveDate = realToday
                                )
                                dao.insertOrUpdateOfensiva(restored)
                            } else if (diffDays < 0) {
                                val targetStreak = maxOf(0, of.streakCount + diffDays)
                                val targetAlive = targetStreak > 0
                                val targetProgress = if (targetAlive) realToday else null
                                val rolledBack = of.copy(
                                    streakCount = targetStreak,
                                    isAlive = targetAlive,
                                    lastProgressDate = targetProgress,
                                    lastActiveDate = realToday
                                )
                                dao.insertOrUpdateOfensiva(rolledBack)
                                dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(of.id, realToday, targetStreak, targetAlive))
                            } else if (diffDays > 0) {
                                if (isProhibitedOnly) {
                                    val ruleLogsYesterday = dao.getRuleLogsForDate(lastActive)
                                    val ruleBrokenYesterday = rules.any { r -> ruleLogsYesterday.any { it.ruleId == r.id && it.isBroken } }

                                    val nextStreak = if (ruleBrokenYesterday) 1 else maxOf(1, of.streakCount + diffDays)
                                    val updated = of.copy(
                                        streakCount = nextStreak,
                                        highestStreak = maxOf(of.highestStreak, nextStreak),
                                        isAlive = true,
                                        lastProgressDate = realToday,
                                        lastActiveDate = realToday
                                    )
                                    dao.insertOrUpdateOfensiva(updated)
                                    dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(of.id, realToday, nextStreak, true))
                                } else {
                                    val completedYesterday = (diffDays == 1) && (of.lastProgressDate == lastActive)
                                    if (!completedYesterday) {
                                        val zeroed = of.copy(
                                            streakCount = 0,
                                            isAlive = false,
                                            lastProgressDate = null,
                                            lastActiveDate = realToday
                                        )
                                        dao.insertOrUpdateOfensiva(zeroed)
                                        dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(of.id, realToday, 0, false))
                                    } else {
                                        val startUnlit = of.copy(
                                            isAlive = false,
                                            lastActiveDate = realToday
                                        )
                                        dao.insertOrUpdateOfensiva(startUnlit)
                                        dao.insertOrUpdateOfensivaLog(DailyOfensivaLogEntity(of.id, realToday, startUnlit.streakCount, false))
                                    }
                                }
                            }
                        }
                    }

                    val appWidgetManager = AppWidgetManager.getInstance(context)
                    val appWidgetIds = appWidgetManager.getAppWidgetIds(
                        ComponentName(context, FocoAppWidgetProvider::class.java)
                    )
                    for (appWidgetId in appWidgetIds) {
                        updateWidgetForId(context, appWidgetManager, appWidgetId)
                    }
                } catch (_: Exception) {
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    companion object {
        const val ACTION_UPDATE_WIDGET = "com.example.appfoco.ACTION_UPDATE_WIDGET"

        fun isOfensivaUsedByAnyWidget(context: Context, ofensivaId: Long): Boolean {
            try {
                val appWidgetManager = AppWidgetManager.getInstance(context)
                val appWidgetIds = appWidgetManager.getAppWidgetIds(
                    ComponentName(context, FocoAppWidgetProvider::class.java)
                )
                for (widgetId in appWidgetIds) {
                    val boundId = WidgetConfigureActivity.getWidgetSelection(context, widgetId)
                    if (boundId == ofensivaId) {
                        return true
                    }
                }
            } catch (_: Exception) {
            }
            return false
        }

        suspend fun updateWidgetUI(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
            for (appWidgetId in appWidgetIds) {
                updateWidgetForId(context, appWidgetManager, appWidgetId)
            }
        }

        suspend fun updateWidgetForId(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
            val dao = AppDatabase.getDatabase(context).appDao()
            val currentDate = formatToBrazilianDate(SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date()))

            val ofensivas = dao.getAllOfensivas()
            val savedOfensivaId = WidgetConfigureActivity.getWidgetSelection(context, appWidgetId)
            val selectedOfensiva = ofensivas.find { it.id == savedOfensivaId } ?: ofensivas.firstOrNull()

            val views = RemoteViews(context.packageName, R.layout.widget_foco)

            if (selectedOfensiva == null) {
                views.setInt(R.id.widget_root, "setBackgroundResource", R.drawable.widget_bg_pending)
                views.setTextViewText(R.id.widget_fire_icon, "")
                views.setTextViewText(R.id.widget_streak_count, "")
                views.setTextViewText(R.id.widget_streak_label, "sem ofensivas\nconfiguradas")
                views.setTextColor(R.id.widget_streak_label, Color.parseColor("#B0B0B0"))
            } else {
                val freshOfensiva = dao.getOfensivaById(selectedOfensiva.id) ?: selectedOfensiva
                val habits = dao.getHabitsForOfensiva(freshOfensiva.id)
                val tasks = dao.getTasksForOfensivaAndDate(freshOfensiva.id, currentDate)
                val rules = dao.getRulesForOfensiva(freshOfensiva.id)

                val isProhibitedOnly = habits.isEmpty() && tasks.isEmpty() && rules.isNotEmpty()

                val isBurning = if (isProhibitedOnly) {
                    freshOfensiva.isAlive
                } else {
                    freshOfensiva.isAlive && freshOfensiva.lastProgressDate == currentDate
                }

                val fireEmoji = if (isBurning) "🔥" else ""
                val streakCount = freshOfensiva.streakCount
                val labelText = freshOfensiva.name

                val bgResource = if (isBurning) R.drawable.widget_bg_active else R.drawable.widget_bg_pending
                val streakTextColor = if (isBurning) Color.parseColor("#FFEA00") else Color.parseColor("#FF3D00")
                val labelTextColor = if (isBurning) Color.parseColor("#FFF3E0") else Color.parseColor("#B0B0B0")

                views.setInt(R.id.widget_root, "setBackgroundResource", bgResource)
                views.setTextViewText(R.id.widget_fire_icon, fireEmoji)
                views.setTextViewText(R.id.widget_streak_count, streakCount.toString())
                views.setTextColor(R.id.widget_streak_count, streakTextColor)
                views.setTextColor(R.id.widget_streak_label, labelTextColor)
                views.setTextViewText(R.id.widget_streak_label, labelText)
            }

            val intent = Intent(context, WidgetSplashActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }

            val pendingIntent = PendingIntent.getActivity(
                context, appWidgetId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        fun triggerUpdate(context: Context) {
            try {
                val appWidgetManager = AppWidgetManager.getInstance(context)
                val componentName = ComponentName(context, FocoAppWidgetProvider::class.java)
                val appWidgetIds = appWidgetManager.getAppWidgetIds(componentName)

                if (appWidgetIds.isNotEmpty()) {
                    CoroutineScope(Dispatchers.IO).launch {
                        for (appWidgetId in appWidgetIds) {
                            updateWidgetForId(context, appWidgetManager, appWidgetId)
                        }
                    }
                }

                val intent = Intent(context, FocoAppWidgetProvider::class.java).apply {
                    action = ACTION_UPDATE_WIDGET
                }
                context.sendBroadcast(intent)
            } catch (_: Exception) {
            }
        }
    }
}
