package me.andrew.assistant.wear

import android.content.ComponentName
import android.content.Context
import androidx.wear.tiles.TileService
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester

/** 쓱 보기 글: 다음 일정과 오늘 걸음. 휴대폰이 위젯을 새로 그릴 때 `/glance`로 넣어 준다 (docs/watch.md W1). */
data class Glance(val title: String, val at: Long, val steps: Long, val goal: Long = 10_000) {
    /** 지난 일정은 다음 글이 올 때까지 "남은 일정 없음"으로 (곧 시작한다고 남아 있지 않게). */
    val has get() = title.isNotEmpty() && at > System.currentTimeMillis()
    val clock get() = "%tR".format(at)
    /** "2시간 36분 뒤", "곧" */
    fun until(now: Long = System.currentTimeMillis()): String {
        val m = (at - now) / 60_000
        return when {
            m < 1 -> "곧"
            m < 60 -> "${m}분 뒤"
            m % 60 == 0L -> "${m / 60}시간 뒤"
            else -> "${m / 60}시간 ${m % 60}분 뒤"
        }
    }
    val stepsText get() = if (steps < 0) "—" else "%,d".format(steps)

    companion object {
        val Demo get() = Glance("필라테스", System.currentTimeMillis() + 156 * 60_000, 3_120)

        fun read(c: Context) = c.getSharedPreferences("glance", Context.MODE_PRIVATE).run {
            Glance(getString("title", "")!!, getLong("at", 0), getLong("steps", -1), getLong("goal", 10_000))
        }

        fun write(c: Context, g: Glance) {
            c.getSharedPreferences("glance", Context.MODE_PRIVATE).edit()
                .putString("title", g.title).putLong("at", g.at).putLong("steps", g.steps).putLong("goal", g.goal).apply()
            TileService.getUpdater(c).requestUpdate(Tile::class.java)
            listOf(NextSource::class.java, StepsSource::class.java).forEach {
                ComplicationDataSourceUpdateRequester.create(c, ComponentName(c, it)).requestUpdateAll()
            }
        }
    }
}

/** 휴대폰이 넣은 `/glance`를 받아 저장하고 타일·시계 화면 조각을 새로 그린다. 앱이 꺼져 있어도 깨어난다. */
class GlanceListener : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == "/glance" }.lastOrNull()?.let {
            val m = DataMapItem.fromDataItem(it.dataItem).dataMap
            Glance.write(this, Glance(m.getString("title", ""), m.getLong("at"), m.getLong("steps", -1)))
        }
    }
}
