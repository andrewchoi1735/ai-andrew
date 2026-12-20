package me.andrew.assistant.wear

import android.content.ComponentName
import android.content.Context
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester

/** 쓱 보기 글: 다음 일정과 오늘 걸음. 휴대폰이 넣어 준다 (지금은 예시만, docs/watch.md W1). */
data class Glance(val title: String, val at: Long, val steps: Long, val goal: Long = 10_000) {
    val has get() = title.isNotEmpty()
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
