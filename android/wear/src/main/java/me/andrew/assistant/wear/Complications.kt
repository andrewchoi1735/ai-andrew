package me.andrew.assistant.wear

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService

private fun plain(s: String) = PlainComplicationText.Builder(s).build()

/** 시계 화면 조각: 다음 일정. 짧으면 "17:00" 위에 "팀 점심", 길면 "17:00 팀 점심". */
class NextSource : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest) = data(request.complicationType, Glance.read(this))
    override fun getPreviewData(type: ComplicationType) = data(type, Glance.Demo)

    private fun data(type: ComplicationType, g: Glance): ComplicationData? {
        val tap = open()
        if (!g.has) return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(plain("—"), plain("일정 없음")).setTapAction(tap).build()
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(plain("남은 일정 없음"), plain("일정 없음")).setTapAction(tap).build()
            else -> null
        }
        val said = plain("다음 일정 ${g.clock} ${g.title}")
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(plain(g.clock), said).setTitle(plain(g.title.take(6))).setTapAction(tap).build()
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(plain("${g.clock} ${g.title}"), said).setTitle(plain(g.until())).setTapAction(tap).build()
            else -> null
        }
    }
}

/** 시계 화면 조각: 오늘 걸음. 둥근 칸이면 목표까지 차오르는 고리. */
class StepsSource : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest) = data(request.complicationType, Glance.read(this))
    override fun getPreviewData(type: ComplicationType) = data(type, Glance.Demo)

    private fun data(type: ComplicationType, g: Glance): ComplicationData? {
        val said = plain("오늘 ${g.stepsText} 걸음")
        return when (type) {
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(g.steps.coerceIn(0, g.goal).toFloat(), 0f, g.goal.toFloat(), said)
                .setText(plain(g.stepsText)).setTapAction(open()).build() // 작은 둥근 칸에 제목을 넣으면 숫자와 겹친다
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(plain(g.stepsText), said).setTitle(plain("오늘 걸음")).setTapAction(open()).build()
            else -> null
        }
    }
}

private fun android.content.Context.open(): PendingIntent =
    PendingIntent.getActivity(this, 0, Intent(this, Main::class.java), PendingIntent.FLAG_IMMUTABLE)
