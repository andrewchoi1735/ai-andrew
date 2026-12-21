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
internal fun openApp(context: Context, listen: Boolean): PendingIntent = PendingIntent.getActivity(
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
    fun schedule(context: Context) = daily(context, RING, 0, minutes(context))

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

/**
 * 나중에 확인해 알리기(`watch` 도구). 휴대폰의 `settings`에 JSON으로 두고(P3) 시각마다 [MorningReceiver]를 깨운다.
 * 아침 알림처럼 정확한 알람 권한 없이 5분 창으로 예약한다. 휴대폰을 다시 켜면 남은 것을 다시 예약한다.
 */
object Watches {
    const val CHECK = "me.andrew.assistant.WATCH"
    private const val CHANNEL = "watch"

    private fun all(context: Context): List<Watch> = runCatching {
        val a = org.json.JSONArray(settings(context).getString("watches", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { Watch(it.getLong("id"), it.getString("what"), LocalDateTime.parse(it.getString("at")), it.optString("place"), it.optInt("goal")) }
    }.getOrDefault(emptyList())

    private fun save(context: Context, list: List<Watch>) = settings(context).edit().putString(
        "watches",
        org.json.JSONArray(list.map { org.json.JSONObject().put("id", it.id).put("what", it.what).put("at", it.at.toString()).put("place", it.place).put("goal", it.goal) }).toString(),
    ).apply()

    private fun pending(context: Context, id: Long) = PendingIntent.getBroadcast(
        context, 0, Intent(context, MorningReceiver::class.java).setAction(CHECK).setData(android.net.Uri.parse("watch:$id")).putExtra("id", id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun add(context: Context, w: Watch) {
        save(context, all(context) + w)
        schedule(context)
    }

    fun remove(context: Context, id: Long) {
        context.getSystemService(AlarmManager::class.java).cancel(pending(context, id))
        save(context, all(context).filter { it.id != id })
    }

    /** 남은 것을 모두 다시 예약한다. 휴대폰이 꺼져 있어 지난 것은 바로 온다. */
    fun schedule(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        all(context).forEach { alarms.setWindow(AlarmManager.RTC_WAKEUP, it.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), 5 * 60_000L, pending(context, it.id)) }
    }

    /** 그 시각이 됐다: 확인하고 알린 뒤 지운다. */
    suspend fun check(context: Context, id: Long) {
        val w = all(context).firstOrNull { it.id == id } ?: return
        save(context, all(context).filter { it.id != id })
        val phone = quietPhone(context)
        val forecast = if (w.what == "날씨") runCatching { phone.geocode(w.place)?.let { phone.forecast(it.lat, it.lon) } }.getOrNull() else null
        val steps = if (w.what == "걸음") runCatching { phone.health(LocalDateTime.now().toLocalDate()).steps }.getOrNull() else null
        val (title, body) = watchText(w, forecast, steps) ?: return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "알려 주기", NotificationManager.IMPORTANCE_DEFAULT))
        if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
        manager.notify(
            (id % 100_000).toInt() + 100,
            Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_spark).setColor(0xFF1F7F5C.toInt())
                .setContentTitle(title).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(openApp(context, listen = false)).setAutoCancel(true).build(),
        )
    }
}

/** 하루에 한 번 [minutes](하루의 분)에 [action]으로 [MorningReceiver]를 깨운다. -1이면 지운다. */
private fun daily(context: Context, action: String, code: Int, minutes: Int) {
    val alarms = context.getSystemService(AlarmManager::class.java)
    val pending = PendingIntent.getBroadcast(context, code, Intent(context, MorningReceiver::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    alarms.cancel(pending)
    if (minutes < 0) return
    val now = LocalDateTime.now()
    val today = now.toLocalDate().atTime(minutes / 60, minutes % 60)
    val at = if (today.isAfter(now)) today else today.plusDays(1)
    // ponytail: 정확한 알람 권한 없이 5분 창으로 예약한다. 몇 분 늦게 올 수 있다. 정시가 꼭 필요하면 SCHEDULE_EXACT_ALARM을 받는다.
    alarms.setWindow(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), 5 * 60_000L, pending)
}

/**
 * 저녁의 하루 정리. 대화의 차례마다 거친 단계("캘린더 봤어요")를 [log]로 오늘 날짜와 함께 `settings`에 쌓고(P3, 날짜가 바뀌면 비운다),
 * 정한 시각에 [recap]으로 묶어 알린다. 한 일이 없는 날은 보내지 않는다. 맥 없이 돈다.
 */
object Evening {
    const val RING = "me.andrew.assistant.EVENING"
    private const val CHANNEL = "evening"

    fun minutes(context: Context) = settings(context).getInt("evening", -1)

    fun set(context: Context, minutes: Int) {
        settings(context).edit().putInt("evening", minutes).apply()
        schedule(context)
    }

    fun schedule(context: Context) = daily(context, RING, 2, minutes(context))

    /** 오늘 한 일. 다른 날의 기록이면 빈 목록. */
    fun done(context: Context): List<String> {
        val p = settings(context)
        if (p.getString("doneDay", "") != LocalDateTime.now().toLocalDate().toString()) return emptyList()
        return p.getString("done", "").orEmpty().lines().filter { it.isNotBlank() }
    }

    fun log(context: Context, steps: List<String>) {
        if (steps.isEmpty()) return
        settings(context).edit().putString("doneDay", LocalDateTime.now().toLocalDate().toString())
            .putString("done", (done(context) + steps).takeLast(200).joinToString("\n")).apply()
    }

    /** [force]면 한 일이 없어도 보낸다 (설정 화면의 "지금 받아 보기"). */
    suspend fun notify(context: Context, force: Boolean = false) {
        val now = LocalDateTime.now()
        val tomorrow = now.toLocalDate().plusDays(1)
        val events = runCatching { quietPhone(context).events(tomorrow.atStartOfDay(), tomorrow.plusDays(1).atStartOfDay()) }.getOrDefault(emptyList())
        val (title, body) = recap(done(context), events, now) ?: if (force) "오늘 한 일" to "아직 맡기신 일이 없어요." else return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "하루 정리", NotificationManager.IMPORTANCE_DEFAULT))
        if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
        manager.notify(
            2,
            Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_spark).setColor(0xFF1F7F5C.toInt())
                .setContentTitle(title).setContentText(body.lineSequence().first()).setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(openApp(context, listen = false)).setAutoCancel(true).build(),
        )
    }
}

/** 워치 글을 다시 넣을 때 [MorningReceiver]를 깨운다. null이면 지운다 (워치가 없는 휴대폰을 깨우지 않는다). */
private fun glanceAgain(context: Context, at: Long?) {
    val alarms = context.getSystemService(AlarmManager::class.java)
    val pending = PendingIntent.getBroadcast(context, 4, Intent(context, MorningReceiver::class.java).setAction(GLANCE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    alarms.cancel(pending)
    // ponytail: 5분 창. 일정이 시작하고 몇 분 늦게 바뀔 수 있다
    if (at != null) alarms.setWindow(AlarmManager.RTC_WAKEUP, at, 5 * 60_000L, pending)
}

const val GLANCE = "me.andrew.assistant.GLANCE"

/** 아침 알림 시각, 워치 글 시각, 알려 주기 시각, 휴대폰을 다시 켰을 때, 앱을 새로 깔았을 때 불린다. 알림을 보내고 다음 것을 다시 예약한다. */
class MorningReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.action == Morning.RING) Morning.notify(context)
                if (intent.action == Evening.RING) Evening.notify(context)
                if (intent.action == Watches.CHECK) Watches.check(context, intent.getLongExtra("id", -1))
                else Watches.schedule(context)
                Morning.schedule(context)
                Evening.schedule(context)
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
            val phone = quietPhone(context)
            val now = LocalDateTime.now()
            val events = runCatching { phone.events(now, now.toLocalDate().plusDays(1).atStartOfDay()) }.getOrNull()
            val steps = runCatching { phone.health(now.toLocalDate()).steps }.getOrNull()
            // 워치의 타일과 시계 화면 조각도 같은 때 같은 글로 (캘린더를 못 읽으면 워치의 글을 지우지 않는다).
            // 짝지은 워치가 있으면 위젯이 없어도 다음 일정이 시작할 때나 30분 뒤에 다시 부른다
            if (events != null) {
                val g = watchGlance(events, steps, now)
                sendGlance(context, g)
                glanceAgain(context, if (hasWatch(context)) nextGlance(g, System.currentTimeMillis()) else null)
            }
            if (ids.isEmpty()) return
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
