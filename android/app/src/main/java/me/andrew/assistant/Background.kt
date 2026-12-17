package me.andrew.assistant

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// 앱 밖에서 도는 것: 아침 알림과 홈 화면 위젯. 모델(맥)을 부르지 않고 휴대폰만 읽어서, 맥이 꺼져 있어도 된다.

/** 앱 밖의 휴대폰. 권한을 묻지 못하니 이미 허용된 것만 쓴다. 없으면 [Denied]. */
private fun quietPhone(context: Context) =
    AndroidPhone(context.applicationContext) { permissions -> permissions.all { context.checkSelfPermission(it) == PERMISSION_GRANTED } }

private fun settings(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

/** 앱을 연다. [listen]이면 열자마자 듣기 시작한다 (위젯의 마이크). */
private fun openApp(context: Context, listen: Boolean): PendingIntent = PendingIntent.getActivity(
    context, if (listen) 1 else 0,
    Intent(context, MainActivity::class.java).putExtra("listen", listen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

object Morning {
    /** 아침 알림 시각 (하루의 분). 꺼져 있으면 -1. */
    fun minutes(context: Context) = settings(context).getInt("morning", -1)

    fun set(context: Context, minutes: Int) {
        settings(context).edit().putInt("morning", minutes).apply()
        schedule(context)
    }

    /** 다음 아침 알림을 예약한다. 꺼져 있으면 지운다. */
    fun schedule(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val pending = PendingIntent.getBroadcast(context, 0, Intent(context, MorningReceiver::class.java).setAction(RING), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        alarms.cancel(pending)
        val minutes = minutes(context)
        if (minutes < 0) return
        val now = LocalDateTime.now()
        val today = now.toLocalDate().atTime(minutes / 60, minutes % 60)
        val at = if (today.isAfter(now)) today else today.plusDays(1)
        // ponytail: 정확한 알람 권한 없이 5분 창으로 예약한다. 몇 분 늦게 올 수 있다. 정시가 꼭 필요하면 SCHEDULE_EXACT_ALARM을 받는다.
        alarms.setWindow(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), 5 * 60_000L, pending)
    }

    /** 오늘 일정, 지난밤 잠, 어제 걸음을 읽어 알림을 띄운다. 읽지 못한 것은 빼고 보낸다. */
    suspend fun notify(context: Context) {
        val phone = quietPhone(context)
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val events = runCatching { phone.events(today.atStartOfDay(), today.plusDays(1).atStartOfDay()) }.getOrDefault(emptyList())
        val night = runCatching { phone.health(today).sleep }.getOrNull()
        val steps = runCatching { phone.health(today.minusDays(1)).steps }.getOrNull()
        val (title, body) = morning(events, night, steps, now)
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "아침 브리핑", NotificationManager.IMPORTANCE_DEFAULT))
        if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
        manager.notify(
            1,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_spark)
                .setColor(0xFF1F7F5C.toInt())
                .setContentTitle(title)
                .setContentText(body.lineSequence().first())
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(openApp(context, listen = false))
                .setAutoCancel(true)
                .build(),
        )
    }

    const val RING = "me.andrew.assistant.MORNING"
    private const val CHANNEL = "morning"
}

/** 아침 알림 시각, 휴대폰을 다시 켰을 때, 앱을 새로 깔았을 때 불린다. 알림을 보내고 다음 날을 다시 예약한다. */
class MorningReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.action == Morning.RING) Morning.notify(context)
                Morning.schedule(context)
                Widget.refresh(context)
            } finally {
                done.finish()
            }
        }
    }
}

/** 홈 화면 위젯: 다음 일정과 남은 시간, 오늘 남은 일정 수, 오늘 걸음, 마이크. 30분마다, 그리고 앱에서 답할 때마다 새로 그린다. */
class Widget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                refresh(context)
            } finally {
                done.finish()
            }
        }
    }

    companion object {
        suspend fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, Widget::class.java))
            if (ids.isEmpty()) return
            val phone = quietPhone(context)
            val now = LocalDateTime.now()
            val events = runCatching { phone.events(now, now.toLocalDate().plusDays(1).atStartOfDay()) }.getOrNull()
            val steps = runCatching { phone.health(now.toLocalDate()).steps }.getOrNull()
            val (headline, sub) = if (events == null) "캘린더를 볼 수 없어요" to "앱을 열어 권한을 허용해 주세요" else glance(events, now)
            val views = RemoteViews(context.packageName, R.layout.widget).apply {
                // 시각은 넣지 않는다: 30분마다 새로 그려 늘 늦은 시각이 보인다
                setTextViewText(R.id.date, now.format(DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN)))
                setTextViewText(R.id.headline, headline)
                setTextViewText(R.id.sub, sub)
                if (steps != null && steps >= 0) setTextViewText(R.id.steps, "%,d걸음".format(steps))
                setViewVisibility(R.id.steps, if (steps != null && steps >= 0) View.VISIBLE else View.GONE)
                setOnClickPendingIntent(R.id.body, openApp(context, listen = false))
                setOnClickPendingIntent(R.id.mic, openApp(context, listen = true))
            }
            manager.updateAppWidget(ids, views)
        }
    }
}
