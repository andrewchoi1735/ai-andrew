package me.andrew.assistant

import android.content.Intent
import android.provider.AlarmClock
import org.json.JSONObject

/**
 * 시계 앱에 맞추는 일. 휴대폰에서 말하면 휴대폰이, 워치에서 말하면 워치가 받아(`/clock`) 자기 시계 앱에 연다.
 * 타이머는 `{seconds, label}`, 알람은 `{hour, minute, days[] (일=1…토=7), label}`. 화면을 띄우지 않고 바로 맞춘다.
 */
fun clockIntent(o: JSONObject): Intent = (
    if (o.has("seconds")) Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, o.getInt("seconds"))
    else Intent(AlarmClock.ACTION_SET_ALARM)
        .putExtra(AlarmClock.EXTRA_HOUR, o.getInt("hour"))
        .putExtra(AlarmClock.EXTRA_MINUTES, o.getInt("minute"))
        .apply {
            val days = o.optJSONArray("days")?.let { a -> (0 until a.length()).map { a.getInt(it) } }.orEmpty()
            if (days.isNotEmpty()) putExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
        }
    ).putExtra(AlarmClock.EXTRA_MESSAGE, o.optString("label")).putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
