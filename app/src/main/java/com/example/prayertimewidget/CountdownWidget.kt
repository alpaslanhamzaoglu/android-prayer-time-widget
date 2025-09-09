package com.example.prayertimewidget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.StrictMode
import android.util.Log
import android.widget.RemoteViews
import org.json.JSONObject
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

class CountdownWidget : AppWidgetProvider() {

    companion object {
        const val ACTION_REFRESH = "com.example.prayertime.REFRESH"
        const val LAT = "40.8742"
        const val LNG = "29.2336"
        const val METHOD = "13"
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            val manager = AppWidgetManager.getInstance(context)
            val widget = ComponentName(context, CountdownWidget::class.java)
            val ids = manager.getAppWidgetIds(widget)
            onUpdate(context, manager, ids)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_prayer)

            val prefs = context.getSharedPreferences("PrayerTimes", Context.MODE_PRIVATE)
            val storedDate = prefs.getString("date", null)
            val today = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault()).format(Date())

            val timeMap = mutableMapOf<String, String>()
            val times = listOf("Fajr", "Sunrise", "Dhuhr", "Asr", "Maghrib", "Isha")

            var useCached = false

            if (storedDate == today) {
                for (key in times) {
                    prefs.getString(key, null)?.let {
                        timeMap[key] = it
                    }
                }
                useCached = timeMap.size == times.size
            }

            if (!useCached) {
                val policy = StrictMode.ThreadPolicy.Builder().permitAll().build()
                StrictMode.setThreadPolicy(policy)

                val url = "https://api.aladhan.com/v1/timings/$today?latitude=$LAT&longitude=$LNG&method=$METHOD"
                try {
                    val response = URL(url).readText()
                    val data = JSONObject(response).getJSONObject("data").getJSONObject("timings")

                    for (key in times) {
                        val time = data.getString(key).substring(0, 5)
                        timeMap[key] = time
                    }

                    prefs.edit().apply {
                        putString("date", today)
                        for ((k, v) in timeMap) putString(k, v)
                        apply()
                    }
                } catch (e: Exception) {
                    views.setTextViewText(R.id.countdown_text, "Error fetching")
                    e.printStackTrace()
                    Log.e("PrayerWidget", "Fetch failed: ${e.localizedMessage}")
                }
            }

            if (timeMap.size == times.size) {
                views.setTextViewText(R.id.fajr_time, "Fajr\n${timeMap["Fajr"]}")
                views.setTextViewText(R.id.sunrise_time, "Sunrise\n${timeMap["Sunrise"]}")
                views.setTextViewText(R.id.dhuhr_time, "Dhuhr\n${timeMap["Dhuhr"]}")
                views.setTextViewText(R.id.asr_time, "Asr\n${timeMap["Asr"]}")
                views.setTextViewText(R.id.maghrib_time, "Maghrib\n${timeMap["Maghrib"]}")
                views.setTextViewText(R.id.isha_time, "Isha\n${timeMap["Isha"]}")

                val nextPrayerPair = getNextPrayerPair(timeMap)
                val nextPrayerName = nextPrayerPair.first
                val countdown = getCountdownTo(nextPrayerPair.second)
                views.setTextViewText(R.id.countdown_text, "$nextPrayerName in $countdown")

                // 🔁 Schedule next update automatically
                scheduleNextUpdate(context, nextPrayerPair.second)
            }

            val intent = Intent(context, CountdownWidget::class.java).apply { action = ACTION_REFRESH }
            val pendingIntent = PendingIntent.getBroadcast(
                context, 0, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            views.setOnClickPendingIntent(R.id.refresh_button, pendingIntent)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    private fun getCountdownTo(target: String): String {
        val format = SimpleDateFormat("HH:mm", Locale.getDefault())
        val now = Calendar.getInstance().time
        val parsedTarget = format.parse(target)
        val targetCalTemp = Calendar.getInstance().apply { time = parsedTarget!! }

        val targetCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, targetCalTemp.get(Calendar.HOUR_OF_DAY))
            set(Calendar.MINUTE, targetCalTemp.get(Calendar.MINUTE))
            set(Calendar.SECOND, 0)
        }

        if (targetCal.before(Calendar.getInstance())) {
            targetCal.add(Calendar.DATE, 1)
        }

        val diff = targetCal.timeInMillis - now.time
        val hours = diff / 3600000
        val minutes = (diff / 60000) % 60
        return String.format(Locale.getDefault(), "%02d:%02d", hours, minutes)
    }

    private fun getNextPrayerPair(times: Map<String, String>): Pair<String, String> {
        val now = Calendar.getInstance().time
        val format = SimpleDateFormat("HH:mm", Locale.getDefault())

        for ((name, value) in times) {
            val parsedTime = format.parse(value)
            val timeCal = Calendar.getInstance().apply { time = parsedTime!! }

            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, timeCal.get(Calendar.HOUR_OF_DAY))
                set(Calendar.MINUTE, timeCal.get(Calendar.MINUTE))
                set(Calendar.SECOND, 0)
            }

            if (cal.time.after(now)) return Pair(name, value)
        }
        return Pair("Fajr", times["Fajr"] ?: "00:00")
    }

    private fun scheduleNextUpdate(context: Context, nextTime: String) {
        val format = SimpleDateFormat("HH:mm", Locale.getDefault())
        val parsedTime = format.parse(nextTime)
        val nextCal = Calendar.getInstance().apply {
            time = parsedTime!!
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (before(Calendar.getInstance())) add(Calendar.DATE, 1)
        }

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        if (alarmManager.canScheduleExactAlarms()) {
            val intent = Intent(context, CountdownWidget::class.java).apply {
                action = ACTION_REFRESH
            }

            val pendingIntent = PendingIntent.getBroadcast(
                context,
                1,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                nextCal.timeInMillis,
                pendingIntent
            )

            Log.d("PrayerWidget", "Next refresh scheduled at: ${nextCal.time}")
        } else {
            Log.w("PrayerWidget", "Exact alarm permission not granted. Widget won't auto-refresh.")
        }
    }

}
