package com.example.appfoco.receiver

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.appfoco.data.AppDatabase
import com.example.appfoco.data.entity.AppSettingsEntity
import com.example.appfoco.data.formatToBrazilianDate
import com.example.appfoco.data.getDaysDifference
import com.example.appfoco.widget.FocoAppWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MidnightAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = AppDatabase.getDatabase(context).appDao()
                val realToday = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date())

                val allOfensivas = dao.getAllOfensivas()
                var lostCountIncrement = 0

                for (of in allOfensivas) {
                    val habits = dao.getHabitsForOfensiva(of.id)
                    val tasks = dao.getTasksForOfensivaAndDate(of.id, of.lastActiveDate ?: realToday)
                    val rules = dao.getRulesForOfensiva(of.id)

                    val isProhibitedOnly = habits.isEmpty() && tasks.isEmpty() && rules.isNotEmpty()
                    val lastActive = formatToBrazilianDate(of.lastActiveDate)
                    val diffDays = getDaysDifference(lastActive, realToday)

                    if (diffDays < 0) {
                        // Date changed BACKWARD in phone settings by diffDays
                        val rolledBackStreak = maxOf(0, of.streakCount + diffDays)
                        val newProgressDate = if (rolledBackStreak > 0 && isProhibitedOnly) realToday else null
                        dao.insertOrUpdateOfensiva(
                            of.copy(
                                streakCount = rolledBackStreak,
                                isAlive = isProhibitedOnly && rolledBackStreak > 0,
                                lastProgressDate = newProgressDate,
                                lastActiveDate = realToday
                            )
                        )
                    } else if (diffDays > 0) {
                        // Date changed FORWARD by diffDays
                        if (isProhibitedOnly) {
                            val ruleLogsYesterday = dao.getRuleLogsForDate(lastActive)
                            val ruleBrokenYesterday = rules.any { r -> ruleLogsYesterday.any { it.ruleId == r.id && it.isBroken } }

                            val nextStreak = if (ruleBrokenYesterday) 1 else maxOf(1, of.streakCount + diffDays)
                            dao.insertOrUpdateOfensiva(
                                of.copy(
                                    streakCount = nextStreak,
                                    highestStreak = maxOf(of.highestStreak, nextStreak),
                                    isAlive = true,
                                    lastProgressDate = realToday,
                                    lastActiveDate = realToday
                                )
                            )
                        } else {
                            val completedYesterday = of.lastProgressDate == lastActive
                            if (!completedYesterday) {
                                if (of.streakCount > 0) {
                                    lostCountIncrement++
                                }
                                dao.insertOrUpdateOfensiva(
                                    of.copy(
                                        streakCount = 0,
                                        isAlive = false,
                                        lastProgressDate = null,
                                        lastActiveDate = realToday
                                    )
                                )
                            } else {
                                dao.insertOrUpdateOfensiva(
                                    of.copy(
                                        isAlive = false,
                                        lastActiveDate = realToday
                                    )
                                )
                            }
                        }
                    }
                }

                if (lostCountIncrement > 0) {
                    val settingsNow = dao.getSettings() ?: AppSettingsEntity()
                    dao.insertOrUpdateSettings(
                        settingsNow.copy(
                            totalLostOfensivasCount = settingsNow.totalLostOfensivasCount + lostCountIncrement
                        )
                    )
                }

                FocoAppWidgetProvider.triggerUpdate(context)
            } catch (_: Exception) {
            } finally {
                scheduleMidnightAlarm(context)
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_MIDNIGHT_UPDATE = "com.example.appfoco.ACTION_MIDNIGHT_UPDATE"

        fun scheduleMidnightAlarm(context: Context) {
            try {
                val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
                val intent = Intent(context, MidnightAlarmReceiver::class.java).apply {
                    action = ACTION_MIDNIGHT_UPDATE
                }
                val pendingIntent = PendingIntent.getBroadcast(
                    context,
                    1001,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val nextMidnight = Calendar.getInstance().apply {
                    add(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }

                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    nextMidnight.timeInMillis,
                    pendingIntent
                )
            } catch (_: Exception) {
            }
        }
    }
}
