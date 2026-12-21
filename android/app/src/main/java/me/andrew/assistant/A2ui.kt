package me.andrew.assistant

import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

// A2UI: 모델이 선언한 카드를 정해진 카탈로그로 그린다. 형식은 루트 CLAUDE.md "A2UI 카드".

private val surfaces = AtomicInteger()

/** 카드 도구의 입력을 A2UI createSurface 메시지로 감싼다. */
fun surface(component: String, props: JSONObject): JSONObject {
    val root = JSONObject(props.toString()).put("id", "root").put("component", component)
    return JSONObject().put("version", "1.0").put(
        "createSurface",
        JSONObject()
            .put("surfaceId", "s${surfaces.incrementAndGet()}")
            .put("catalogId", "assistant/catalog/v1")
            .put("components", JSONArray().put(root)),
    )
}

data class Slot(val day: LocalDate, val start: String, val end: String, val title: String, val place: String, val eventId: Long? = null)
data class Schedule(val title: String, val items: List<Slot>, val note: String = "", val badges: List<String> = emptyList()) {
    companion object {
        private val hhmm = Regex("([01]\\d|2[0-3]):[0-5]\\d")

        /** 카드 속성을 확인한다. 맞으면 (카드, null), 틀리면 (null, 이유). 모델이 만든 값이라 무엇이 와도 예외를 던지지 않는다. */
        fun from(props: JSONObject): Pair<Schedule?, String?> {
            val title = props.optString("title")
            if (title.isBlank() || title.length > 40) return null to "title은 1~40자여야 합니다"
            val note = props.optString("note")
            if (note.length > 40) return null to "note는 40자까지입니다"
            val badges = props.optJSONArray("badges")?.let { b -> (0 until b.length()).map { b.optString(it) } }.orEmpty()
            if (badges.size > 3 || badges.any { it.isBlank() || it.length > 10 }) return null to "badges는 10자 이하 3개까지입니다"
            val raw = props.optJSONArray("items") ?: return null to "items가 없습니다"
            if (raw.length() !in 1..20) return null to "items는 1~20개여야 합니다"
            val items = (0 until raw.length()).map { i ->
                val o = raw.optJSONObject(i) ?: return null to "items[$i]가 객체가 아닙니다"
                val day = runCatching { LocalDate.parse(o.optString("day")) }.getOrNull()
                    ?: return null to "items[$i].day는 2026-11-28 형식이어야 합니다"
                val start = o.optString("start")
                val end = o.optString("end")
                val timed = start.matches(hhmm) && end.matches(hhmm)
                if (!timed && (start.isNotEmpty() || end.isNotEmpty())) {
                    return null to "items[$i]의 start와 end는 둘 다 HH:MM이거나 둘 다 빈 문자열이어야 합니다"
                }
                val name = o.optString("title")
                if (name.isBlank() || name.length > 60) return null to "items[$i].title은 1~60자여야 합니다"
                val place = o.optString("place")
                if (place.length > 40) return null to "items[$i].place는 40자까지입니다"
                val id = o.optLong("eventId", -1).takeIf { it > 0 }
                Slot(day, start, end, name, place, id)
            }
            return Schedule(title, items, note, badges) to null
        }
    }
}

/** 통화나 문자 한 줄. [warn]이면 붉게(부재중). [number]를 누르면 휴대폰의 전화·문자 앱이 열린다 (걸거나 보내지는 않는다). */
data class Line(val time: String, val title: String, val sub: String, val number: String, val warn: Boolean, val link: String = "")
/** 앱이 만드는 목록 카드 (통화 기록, 문자, 연락처, 검색 결과). [kind]는 "calls", "messages", "contacts", "search". */
data class Listing(val kind: String, val title: String, val lines: List<Line>) {
    companion object {
        fun from(props: JSONObject): Pair<Listing?, String?> {
            val kind = props.optString("kind")
            if (kind !in setOf("calls", "messages", "contacts", "search")) return null to "kind는 calls, messages, contacts, search 가운데 하나입니다"
            val title = props.optString("title")
            if (title.isBlank() || title.length > 40) return null to "title은 1~40자여야 합니다"
            val raw = props.optJSONArray("items") ?: return null to "items가 없습니다"
            if (raw.length() !in 1..20) return null to "items는 1~20개여야 합니다"
            val lines = (0 until raw.length()).map { i ->
                val o = raw.optJSONObject(i) ?: return null to "items[$i]가 객체가 아닙니다"
                Line(o.optString("time").take(12), o.optString("title").take(40).ifBlank { "(알 수 없음)" }, o.optString("sub").take(300), o.optString("number").take(20), o.optBoolean("warn"),
                    // 웹 주소만 연다 (intent: 같은 다른 길은 받지 않는다).
                    o.optString("link").takeIf { it.startsWith("https://") || it.startsWith("http://") }.orEmpty())
            }
            return Listing(kind, title, lines) to null
        }
    }
}

/** 번역 카드: 원문(o)과 번역(t)을 줄마다. 사진 번역이면 [photo]. */
data class Translation(val from: String, val to: String, val lines: List<Pair<String, String>>, val photo: String) {
    /** 소리로 읽을 번역문 (줄을 이어서). */
    val spoken get() = lines.joinToString(". ") { it.second }

    companion object {
        fun from(props: JSONObject): Translation? {
            val a = props.optJSONArray("lines") ?: return null
            val lines = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optString("o").take(300) to it.optString("t").take(300) }
                .filter { it.second.isNotBlank() }.take(20)
            if (lines.isEmpty()) return null
            return Translation(props.optString("from").take(10), props.optString("to").take(10), lines, props.optString("photo"))
        }

        /** A2UI 메시지에서 번역 카드를 꺼낸다. 번역 카드가 아니면 null. */
        fun of(surface: JSONObject): Translation? =
            surface.optJSONObject("createSurface")?.optJSONArray("components")?.optJSONObject(0)
                ?.takeIf { it.optString("component") == "TranslateCard" }?.let(::from)
    }
}

/** A2UI 메시지 하나를 그린다. 모르는 카드나 형식이 틀린 카드는 글 한 줄로 대신한다. [undo]가 있으면 되돌리기 버튼을 단다. */
@Composable
fun SurfaceView(surface: JSONObject, undo: (() -> Unit)? = null, undone: Boolean = false, listen: (() -> Unit)? = null) {
    val root = surface.optJSONObject("createSurface")?.optJSONArray("components")?.optJSONObject(0)
    val schedule = if (root?.optString("component") == "ScheduleCard") Schedule.from(root).first else null
    val listing = if (root?.optString("component") == "ListCard") Listing.from(root).first else null
    val health = if (root?.optString("component") == "HealthCard") healthDays(root) else null
    val detail = if (root?.optString("component") == "DetailCard") Detail.from(root) else null
    val translation = if (root?.optString("component") == "TranslateCard") Translation.from(root) else null
    if (schedule != null) ScheduleCard(schedule, undo, undone, listen)
    else if (listing != null) ListCard(listing, listen)
    else if (health != null) HealthCard(root!!.optString("title"), root.optString("note"), health, listen)
    else if (detail != null) DetailCard(detail, undo, undone, listen)
    else if (translation != null) TranslateCard(translation, listen)
    else Text("이 카드는 그릴 수 없어요.", style = MaterialTheme.typography.bodySmall)
}

/** 휴대폰의 캘린더 앱에서 그 일정을, 일정 id가 없으면 그 날짜와 시각을 연다. */
fun openCalendar(context: Context, slot: Slot) {
    val uri = slot.eventId?.let { ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, it) }
        ?: CalendarContract.CONTENT_URI.buildUpon().appendPath("time").also {
            val at = slot.day.atTime(if (slot.start.isEmpty()) LocalTime.of(9, 0) else LocalTime.parse(slot.start))
            ContentUris.appendId(it, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        }.build()
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // 캘린더 앱이 없으면 아무것도 하지 않는다.
    }
}

/** 카드를 소리로 읽을 글. 그릴 수 없는 카드면 null. */
fun readout(surface: JSONObject, today: LocalDate = LocalDate.now()): String? {
    val root = surface.optJSONObject("createSurface")?.optJSONArray("components")?.optJSONObject(0) ?: return null
    Listing.from(root).first?.let { l -> return l.title + ". " + l.lines.joinToString(". ") { "${it.title}, ${it.sub}" } + "." }
    Detail.from(root)?.let { d -> return listOf(d.title, d.value).plus(d.lines).joinToString(". ") + "." }
    healthDays(root)?.let { days ->
        val d = days.last()
        return root.optString("title") + ". " + listOfNotNull(
            d.sleepMinutes?.let { "수면 ${it / 60}시간 ${it % 60}분" },
            d.steps?.let { "걸음 ${"%,d".format(it)}보" },
            d.heartAvg?.let { "심박 평균 $it" },
        ).joinToString(", ") + "."
    }
    val s = Schedule.from(root).first ?: return null
    val days = s.items.groupBy { it.day }.toSortedMap().map { (day, slots) ->
        val weekday = day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.KOREAN)
        val near = relative(day, today).ifEmpty { "${day.monthValue}월 ${day.dayOfMonth}일" }
        "$near $weekday, " + slots.sortedBy { it.start }.joinToString(", ") { (if (it.start.isEmpty()) "종일" else spokenTime(it.start)) + " " + it.title }
    }
    return (listOf(s.title, s.note).filter { it.isNotEmpty() } + days).joinToString(". ") + "."
}

/** 소리로 읽기 좋게: "13:30" → "오후 1시 30분", "월·화" → "월, 화", 꾸밈 기호는 뺀다. */
fun speakable(text: String): String = text
    .replace(Regex("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b")) { spokenTime(it.value.padStart(5, '0')) }
    .replace("·", ", ")
    .replace(Regex("\\s*→\\s*"), "에서 ")
    .replace(Regex("[*#`_]"), "")

/** "13:30" → "오후 1시 30분". */
private fun spokenTime(hhmm: String): String {
    val t = LocalTime.parse(hhmm)
    val hour = (t.hour + 11) % 12 + 1
    return (if (t.hour < 12) "오전 " else "오후 ") + "${hour}시" + if (t.minute > 0) " ${t.minute}분" else ""
}

/** 오늘, 내일, 모레는 말로. 나머지는 빈 문자열. */
private fun relative(day: LocalDate, today: LocalDate = LocalDate.now()): String = when (day.toEpochDay() - today.toEpochDay()) {
    0L -> "오늘"
    1L -> "내일"
    2L -> "모레"
    -1L -> "어제"
    else -> ""
}

/** 한국 캘린더처럼 일요일은 빨강, 토요일은 파랑. 흰 바탕에서 읽히는 진한 색. */
@Composable
private fun dayColor(day: LocalDate): Color = when (day.dayOfWeek) {
    DayOfWeek.SUNDAY -> MaterialTheme.colorScheme.error
    DayOfWeek.SATURDAY -> Color(0xFF2F6FD6)
    else -> MaterialTheme.colorScheme.onSurface
}

/** 카드와 목록의 작은 꼬리표 ("일정 3개", "확인이 필요해요"). */
@Composable
fun Hud(text: String, color: Color = MaterialTheme.colorScheme.primary, modifier: Modifier = Modifier) =
    Text(text, modifier, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)

@Composable
private fun ScheduleCard(s: Schedule, undo: (() -> Unit)?, undone: Boolean, listen: (() -> Unit)?) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .alpha(if (undone) 0.5f else 1f)
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .border(1.dp, Brush.linearGradient(listOf(colors.primary.copy(alpha = 0.6f), colors.outlineVariant, colors.outlineVariant)), shape)
            .padding(start = 18.dp, end = 18.dp, top = 16.dp),
    ) {
        Hud("일정")
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (undone) "되돌렸어요" else s.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (s.note.isNotEmpty()) Text(s.note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            s.badges.forEach { badge ->
                Text(
                    badge,
                    Modifier
                        .padding(start = 6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(colors.primary.copy(alpha = 0.1f))
                        .border(1.dp, colors.primary.copy(alpha = 0.45f), RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary,
                )
            }
        }
        var row = 0 // 줄마다 차례로 떠오르게
        s.items.groupBy { it.day }.toSortedMap().forEach { (day, slots) ->
            Spacer(Modifier.height(16.dp))
            Row {
                DateTile(day)
                Column(Modifier.padding(start = 14.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val near = relative(day)
                    val weekday = day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.KOREAN)
                    Text(if (near.isEmpty()) weekday else "$near · $weekday", style = MaterialTheme.typography.labelLarge, color = colors.primary)
                    slots.sortedBy { it.start }.forEach { slot ->
                        Box(Modifier.cascade(row++)) { SlotRow(slot, undone) { openCalendar(context, slot) } }
                    }
                }
            }
        }
        if (undone) {
            Spacer(Modifier.height(16.dp))
        } else {
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (undo != null) TextButton(onClick = undo) { Text("되돌리기", color = colors.onSurfaceVariant) }
                if (listen != null) TextButton(onClick = listen) { Text("듣기", color = colors.onSurfaceVariant) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { openCalendar(context, s.items.minBy { it.day }) }) {
                    Text("캘린더에서 보기  ›", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** 달력 한 장처럼 보이는 날짜: 월, 큰 날짜, 요일. 오늘은 테두리가 빛난다. */
@Composable
private fun DateTile(day: LocalDate) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .width(52.dp)
            .clip(shape)
            .background(colors.surfaceContainerHigh)
            .border(1.dp, if (day == LocalDate.now()) colors.primary else colors.outlineVariant, shape)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("${day.monthValue}월", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        Text("${day.dayOfMonth}", fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, color = dayColor(day))
        Text(day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.KOREAN), style = MaterialTheme.typography.labelSmall, color = dayColor(day))
    }
}

/** 일정 한 줄: 빛나는 막대, 시각, 제목과 장소. 누르면 캘린더 앱이 열린다. 되돌린 일정은 줄을 긋고 열지 않는다. */
@Composable
private fun SlotRow(slot: Slot, undone: Boolean, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !undone, onClick = onOpen)
            .padding(vertical = 4.dp),
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(2.dp))
                .background(Brush.verticalGradient(listOf(colors.primary, colors.primary.copy(alpha = 0.2f)))),
        )
        Column(Modifier.padding(start = 10.dp).width(52.dp)) {
            if (slot.start.isEmpty()) {
                Text("종일", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            } else {
                Text(slot.start, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(slot.end, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                slot.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textDecoration = if (undone) TextDecoration.LineThrough else null,
            )
            if (slot.place.isNotEmpty()) {
                Text(slot.place, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!undone) Text("›", Modifier.align(Alignment.CenterVertically).padding(horizontal = 4.dp), color = colors.onSurfaceVariant)
    }
}

/** 연락처, 통화 기록, 문자 목록. 줄마다 [전화] [문자] [카톡] 버튼이 있다. */
@Composable
private fun ListCard(l: Listing, listen: (() -> Unit)?) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .border(1.dp, Brush.linearGradient(listOf(colors.primary.copy(alpha = 0.6f), colors.outlineVariant, colors.outlineVariant)), shape)
            .padding(start = 18.dp, end = 18.dp, top = 16.dp),
    ) {
        Hud(mapOf("contacts" to "연락처", "calls" to "통화 기록", "messages" to "문자", "search" to "검색 결과")[l.kind].orEmpty() + " ${l.lines.size}개")
        Text(l.title, Modifier.padding(top = 4.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val kakao = remember { context.packageManager.getLaunchIntentForPackage(KAKAO) != null }
        l.lines.forEachIndexed { i, line ->
            Row(Modifier.cascade(i).fillMaxWidth().padding(vertical = 8.dp)) {
                if (line.time.isNotEmpty()) Text(line.time, Modifier.width(76.dp), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Text(line.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = if (line.warn) colors.error else colors.onSurface)
                    if (line.sub.isNotEmpty()) Text(
                        line.sub,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        
                    )
                    // 사용자가 직접 누르는 버튼이다. 모델의 도구가 아니므로 승인 카드를 거치지 않는다 (연락처 앱에서 누르는 것과 같다).
                    if (line.number.isNotEmpty() || line.link.isNotEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (line.link.isNotEmpty()) Action("열기", colors.primary) { open(context, Intent(Intent.ACTION_VIEW, android.net.Uri.parse(line.link))) }
                        if (line.number.isNotEmpty()) {
                            Action("전화", colors.primary) { phoneCall(context, line.number) }
                            if (l.kind != "search") Action("문자", colors.onSurface) { open(context, Intent(Intent.ACTION_SENDTO, android.net.Uri.fromParts("smsto", line.number, null))) }
                            if (kakao && l.kind != "search") Action("카톡", Color(0xFF7A5C00)) { context.packageManager.getLaunchIntentForPackage(KAKAO)?.let { open(context, it) } }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth()) {
            if (listen != null) TextButton(onClick = listen) { Text("듣기", color = colors.onSurfaceVariant) }
        }
    }
}

// ponytail: 카카오톡은 번호로 1:1 채팅을 여는 길을 열어 두지 않았다. 앱만 연다. 공식 SDK(앱 키 필요)를 쓰면 친구 고르기까지 갈 수 있다.
private const val KAKAO = "com.kakao.talk"
// 휴대폰의 삼성 날씨 앱. 다른 앱에 날씨 데이터를 열어 주지 않아서, 카드의 숫자는 Open-Meteo로 만들고 자세한 건 이 앱을 연다.
private const val SAMSUNG_WEATHER = "com.sec.android.daemonapp"

private fun open(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // 그 일을 할 앱이 없으면 아무것도 하지 않는다.
    }
}

/** 번호를 넣은 다이얼 화면만 연다. 잘못 눌러도 걸리지 않게, 통화 버튼은 사용자가 전화 앱에서 누른다. */
private fun phoneCall(context: Context, number: String) =
    open(context, Intent(Intent.ACTION_DIAL, android.net.Uri.fromParts("tel", number, null)))

/** 카드 안의 작은 알약 버튼. */
@Composable
private fun Action(label: String, color: Color, onClick: () -> Unit) {
    Text(
        label,
        Modifier
            .clip(RoundedCornerShape(50))
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(50))
            .press(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        color = color,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
    )
}

/** HealthCard의 하루. 앱이 만든 카드라도 형식이 틀리면 null로 받아 글로 대신한다. */
data class HealthDay(
    val day: LocalDate, val steps: Long?, val sleepMinutes: Long?, val sleepFrom: String, val sleepTo: String,
    val deep: Long, val rem: Long, val light: Long, val awake: Long,
    val heartAvg: Long?, val heartMin: Long?, val heartMax: Long?, val workouts: List<Pair<String, Long>>,
)

fun healthDays(props: JSONObject): List<HealthDay>? = runCatching {
    val a = props.getJSONArray("days")
    (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        val sleep = o.optJSONObject("sleep")
        val heart = o.optJSONObject("heart")
        val w = o.optJSONArray("workouts") ?: JSONArray()
        HealthDay(
            LocalDate.parse(o.getString("day")), o.optLong("steps", -1).takeIf { it >= 0 },
            sleep?.optLong("minutes"), sleep?.optString("start").orEmpty(), sleep?.optString("end").orEmpty(),
            sleep?.optLong("deep") ?: 0, sleep?.optLong("rem") ?: 0, sleep?.optLong("light") ?: 0, sleep?.optLong("awake") ?: 0,
            heart?.optLong("avg"), heart?.optLong("min"), heart?.optLong("max"),
            (0 until w.length()).map { w.getJSONObject(it).let { x -> x.optString("name") to x.optLong("minutes") } },
        )
    }
}.getOrNull()?.takeIf { it.isNotEmpty() && it.size <= 7 }

private val Deep = Color(0xFF3D6FE0)
private val Light = Color(0xFF6EA8FF)
private val Awake = Color(0xFFFF9F43)

private fun hhmm(minutes: Long) = "${minutes / 60}:%02d".format(minutes % 60)

/** 건강 카드: 수면·걸음·심박 타일, 수면 단계 막대, 운동, 여러 날이면 날마다 막대. */
@Composable
private fun HealthCard(title: String, note: String, days: List<HealthDay>, listen: (() -> Unit)?) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)
    val d = days.last()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .border(1.dp, Brush.linearGradient(listOf(colors.primary.copy(alpha = 0.6f), colors.outlineVariant, colors.outlineVariant)), shape)
            .padding(start = 18.dp, end = 18.dp, top = 16.dp),
    ) {
        Hud("건강 · " + d.day.format(java.time.format.DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN)))
        Text(title, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile("잠", d.sleepMinutes?.let(::hhmm) ?: "—", if (d.sleepMinutes != null) "${d.sleepFrom} → ${d.sleepTo}" else "기록 없음", Modifier.weight(1f))
            // 걸음은 0부터 세어 올라간다
            val counted = grow(d.steps?.toFloat() ?: 0f, 1100)
            Tile("걸음", d.steps?.let { "%,d".format(counted.toLong()) } ?: "—", d.steps?.let { if (it >= 10_000) "만 보 넘었어요" else "만 보까지 %,d".format(10_000 - it) } ?: "기록 없음", Modifier.weight(1f))
            Tile("심박", d.heartAvg?.toString() ?: "—", if (d.heartAvg != null) "${d.heartMin}~${d.heartMax} 사이" else "기록 없음", Modifier.weight(1f))
        }
        val staged = d.deep + d.light + d.rem + d.awake
        if (staged > 0) {
            Row(Modifier.padding(top = 14.dp).fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp))) {
                listOf(d.deep to Deep, d.light to Light, d.rem to colors.primary, d.awake to Awake).filter { it.first > 0 }.forEach { (m, c) ->
                    Box(Modifier.weight(m.toFloat()).fillMaxHeight().background(c))
                }
            }
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf("깊은 잠" to (d.deep to Deep), "얕은 잠" to (d.light to Light), "렘" to (d.rem to colors.primary), "깸" to (d.awake to Awake)).forEach { (name, v) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(6.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(v.second))
                        Text(" $name ${hhmm(v.first)}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
        d.workouts.forEach { (name, minutes) ->
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("운동", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                Text("  $name", style = MaterialTheme.typography.bodyMedium)
                Text("  ${minutes}분", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
        if (days.size > 1) {
            Bars("걸음 · ${days.size}일", days.map { it.day to (it.steps ?: 0L) }) { if (it >= 1000) "%.1fk".format(it / 1000.0) else "$it" }
            Bars("잠 · ${days.size}일", days.map { it.day to (it.sleepMinutes ?: 0L) }) { hhmm(it) }
        }
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (listen != null) TextButton(onClick = listen) { Text("듣기", color = colors.onSurfaceVariant) }
            Spacer(Modifier.weight(1f))
            // 삼성 헬스가 없는 폰(픽셀 등)은 기록이 모이는 Health Connect 화면을 연다
            val samsung = remember { context.packageManager.getLaunchIntentForPackage("com.sec.android.app.shealth") }
            TextButton(onClick = { if (samsung != null) open(context, samsung)
                else if (Intent("android.health.connect.action.HEALTH_HOME_SETTINGS").resolveActivity(context.packageManager) != null) open(context, Intent("android.health.connect.action.HEALTH_HOME_SETTINGS"))
                else open(context, Intent(android.health.connect.HealthConnectManager.ACTION_MANAGE_HEALTH_PERMISSIONS)) }) {
                Text(if (samsung != null) "삼성 헬스에서 보기  ›" else "Health Connect에서 보기  ›", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun Tile(label: String, value: String, sub: String, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(colors.surfaceContainerHigh).padding(horizontal = 10.dp, vertical = 10.dp)) {
        Hud(label, colors.onSurfaceVariant)
        Text(value, Modifier.padding(top = 4.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(sub, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 날마다 막대 하나. 가장 큰 값이 꽉 찬다. */
@Composable
private fun Bars(label: String, values: List<Pair<LocalDate, Long>>, format: (Long) -> String) {
    val colors = MaterialTheme.colorScheme
    val top = values.maxOf { it.second }.coerceAtLeast(1)
    Hud(label, colors.onSurfaceVariant, Modifier.padding(top = 16.dp, bottom = 6.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        values.forEach { (day, v) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (v > 0) format(v) else "", fontSize = 9.sp, color = colors.onSurfaceVariant, maxLines = 1)
                val tall = grow(v.toFloat() / top) // 막대는 0에서 자란다
                Box(
                    Modifier
                        .padding(top = 2.dp)
                        .fillMaxWidth()
                        .height((48f * tall).coerceAtLeast(2f).dp)
                        .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                        .background(Brush.verticalGradient(listOf(colors.primary, colors.primary.copy(alpha = 0.35f)))),
                )
                Text(day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.KOREAN), style = MaterialTheme.typography.labelSmall, color = dayColor(day))
            }
        }
    }
}

/** 앱 안의 사진 파일을 화면용으로 연다. 못 열면 아무것도 그리지 않는다. */
@Composable
fun Picture(path: String, modifier: Modifier) {
    val bitmap = remember(path) { android.graphics.BitmapFactory.decodeFile(path)?.asImageBitmap() } ?: return
    androidx.compose.foundation.Image(bitmap, null, modifier, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
}

/** 한 가지를 크게: 알람, 타이머, 위치, 사진 속 대상. 앱이 만든다. */
data class Detail(
    val kind: String, val title: String, val value: String, val lines: List<String>, val endsAt: Long, val lat: Double?, val lon: Double?,
    val photo: String = "", val confidence: String = "", val seconds: Long = 0, val by: String = "",
) {
    companion object {
        fun from(props: JSONObject): Detail? {
            val kind = props.optString("kind").takeIf { it in setOf("alarm", "timer", "location", "photo", "route", "weather", "date", "taxi", "mac") } ?: return null
            val lines = props.optJSONArray("lines")?.let { a -> (0 until a.length()).map { a.optString(it).take(60) } }.orEmpty().take(4)
            return Detail(
                kind, props.optString("title").take(30).ifBlank { return null }, props.optString("value").take(30), lines,
                props.optLong("endsAt", 0), props.optDouble("lat").takeIf { !it.isNaN() }, props.optDouble("lon").takeIf { !it.isNaN() },
                props.optString("photo"), props.optString("confidence").take(4), props.optLong("seconds", 0),
                props.optString("by").takeIf { it in setOf("public", "car", "walk") } ?: "public",
            )
        }
    }
}

@Composable
private fun DetailCard(d: Detail, undo: (() -> Unit)?, undone: Boolean, listen: (() -> Unit)?) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .alpha(if (undone) 0.5f else 1f)
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .border(1.dp, Brush.linearGradient(listOf(colors.primary.copy(alpha = 0.6f), colors.outlineVariant, colors.outlineVariant)), shape)
            .padding(start = 18.dp, end = 18.dp, top = 16.dp),
    ) {
        Hud(kinds[d.kind].orEmpty() + if (undone) " · 되돌림" else "")
        if (d.kind == "photo") {
            PhotoBody(d)
            DetailFooter(d, undo = null, undone = false, listen = listen)
            return@Column
        }
        Text(if (undone) "되돌렸어요" else d.title, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        // 타이머는 남은 시간이 1초마다 줄어든다.
        var left by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(d.endsAt - System.currentTimeMillis()) }
        if (d.kind == "timer" && d.endsAt > 0 && !undone) androidx.compose.runtime.LaunchedEffect(d.endsAt) {
            while (left > 0) {
                kotlinx.coroutines.delay(250)
                left = d.endsAt - System.currentTimeMillis()
            }
        }
        val value = when {
            d.kind != "timer" || d.endsAt <= 0 || undone -> d.value
            left <= 0 -> "끝"
            else -> (left / 1000 + 1).let { sec -> if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec % 3600 / 60, sec % 60) else "%02d:%02d".format(sec / 60, sec % 60) }
        }
        Text(
            value,
            Modifier.padding(top = 10.dp),
            fontSize = if (d.kind in words) 26.sp else 44.sp,
            lineHeight = if (d.kind in words) 32.sp else 48.sp,
            fontWeight = FontWeight.Bold,
            
            color = if (d.kind == "timer" && left <= 0 && d.endsAt > 0 && !undone) colors.error else colors.primary,
            textDecoration = if (undone) TextDecoration.LineThrough else null,
        )
        // 타이머: 남은 시간만큼 줄어드는 막대
        if (d.kind == "timer" && d.seconds > 0 && !undone) {
            val part = (left.toFloat() / (d.seconds * 1000f)).coerceIn(0f, 1f)
            Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(colors.surfaceContainerHigh)) {
                Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(Brush.horizontalGradient(listOf(colors.primary.copy(alpha = 0.4f), colors.primary))))
            }
        }
        d.lines.forEachIndexed { i, it -> Text(it, Modifier.cascade(i).padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
        DetailFooter(d, undo, undone, listen)
    }
}

/** 사진 카드: 찍은 사진, 이름, 확신 정도, 알아본 특징. */
@Composable
private fun PhotoBody(d: Detail) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (d.photo.isNotEmpty()) Picture(d.photo, Modifier.size(88.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp)))
        Column(Modifier.padding(start = if (d.photo.isNotEmpty()) 14.dp else 0.dp).weight(1f)) {
            Text(d.value, fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, color = colors.primary)
            if (d.confidence.isNotEmpty()) {
                val tone = when (d.confidence) { "높음" -> colors.primary; "보통" -> Color(0xFFB7791F); else -> Color(0xFFC2410C) }
                Text(
                    "확신 ${d.confidence}",
                    Modifier.padding(top = 6.dp).clip(RoundedCornerShape(50)).border(1.dp, tone.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 3.dp),
                    color = tone, style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
    d.lines.forEachIndexed { i, fact ->
        Row(Modifier.cascade(i).padding(top = 8.dp)) {
            Hud("•")
            Text(fact, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun DetailFooter(d: Detail, undo: (() -> Unit)?, undone: Boolean, listen: (() -> Unit)?) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    run {
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (undo != null && !undone) TextButton(onClick = undo) { Text("되돌리기", color = colors.onSurfaceVariant) }
            if (listen != null) TextButton(onClick = listen) { Text("듣기", color = colors.onSurfaceVariant) }
            Spacer(Modifier.weight(1f))
            if (d.kind == "route") RouteButtons(d)
            else if (d.kind == "weather") context.packageManager.getLaunchIntentForPackage(SAMSUNG_WEATHER)?.let { app ->
                TextButton(onClick = { open(context, app) }) { Text("날씨 앱에서 보기  ›", fontWeight = FontWeight.SemiBold) }
            }
            else if (!undone && d.kind != "date" && d.kind != "mac") TextButton(onClick = {
                open(context, when (d.kind) {
                    "alarm" -> Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
                    "timer" -> Intent(android.provider.AlarmClock.ACTION_SHOW_TIMERS)
                    // 사진 속 대상을 휴대폰의 검색 앱에서 더 찾아본다. 사용자가 누를 때만 이름이 검색으로 나간다.
                    "photo" -> Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, d.value)
                    "taxi" -> Intent(Intent.ACTION_VIEW, android.net.Uri.parse(taxiUri(d.lat ?: 0.0, d.lon ?: 0.0))).setPackage("com.kakao.taxi")
                    else -> Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:${d.lat},${d.lon}?q=${d.lat},${d.lon}"))
                })
            }) {
                Text(when (d.kind) { "location" -> "지도에서 보기  ›"; "taxi" -> "카카오 T 열기  ›"; "photo" -> "검색해 보기  ›"; else -> "시계에서 보기  ›" }, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** 값이 숫자가 아니라 글(주소)인 카드: 작게, 고정폭 아님. */
/** 카드 꼬리표. */
internal val kinds = mapOf(
    "alarm" to "알람", "timer" to "타이머", "location" to "위치", "photo" to "사진", "route" to "길찾기",
    "weather" to "날씨", "date" to "날짜", "taxi" to "택시", "mac" to "맥",
)

private val words = setOf("location", "route", "date", "taxi", "mac")

/** 길찾기: 깔려 있는 지도 앱마다 버튼. 출발은 지도 앱이 아는 지금 위치. 둘 다 없으면 다른 지도 앱(geo:)으로. */
@Composable
private fun RouteButtons(d: Detail) {
    val context = LocalContext.current
    val name = android.net.Uri.encode(d.title)
    val naver = "nmap://route/${d.by}?dlat=${d.lat}&dlng=${d.lon}&dname=$name&appname=${context.packageName}"
    val kakao = "kakaomap://route?ep=${d.lat},${d.lon}&by=" + when (d.by) { "car" -> "CAR"; "walk" -> "FOOT"; else -> "PUBLICTRANSIT" }
    val apps = listOf("네이버 지도" to "com.nhn.android.nmap" to naver, "카카오맵" to "net.daum.android.map" to kakao)
        .filter { (app, _) -> runCatching { context.packageManager.getPackageInfo(app.second, 0) }.isSuccess }
    if (apps.isEmpty()) TextButton(onClick = { open(context, Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:${d.lat},${d.lon}?q=${d.lat},${d.lon}($name)"))) }) {
        Text("지도에서 보기  ›", fontWeight = FontWeight.SemiBold)
    }
    apps.forEach { (app, url) ->
        TextButton(onClick = { open(context, Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) }) { Text(app.first + "  ›", fontWeight = FontWeight.SemiBold) }
    }
}

/** 번역 카드: 언어 방향, (사진이면) 사진, 줄마다 원문(작게)과 번역(크게), 듣기와 복사. */
@Composable
private fun TranslateCard(t: Translation, listen: (() -> Unit)?) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .border(1.dp, Brush.linearGradient(listOf(colors.primary.copy(alpha = 0.6f), colors.outlineVariant, colors.outlineVariant)), shape)
            .padding(start = 18.dp, end = 18.dp, top = 16.dp),
    ) {
        Hud(if (t.from == "photo") "사진 번역" else "번역")
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${if (t.from == "photo") "사진 속 글" else languageName(t.from)} → ${languageName(t.to)}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (t.photo.isNotEmpty()) Picture(t.photo, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).border(1.dp, colors.outlineVariant, RoundedCornerShape(12.dp)))
        }
        val single = t.lines.size == 1
        t.lines.forEachIndexed { i, (original, translated) ->
            if (i > 0) HorizontalDivider(Modifier.padding(vertical = 2.dp), color = colors.outlineVariant)
            Column(Modifier.cascade(i).padding(vertical = 10.dp)) {
                if (original.isNotBlank()) Text(original, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                Text(
                    translated,
                    Modifier.padding(top = 4.dp),
                    fontSize = if (single) 22.sp else 17.sp,
                    lineHeight = if (single) 30.sp else 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (single) colors.primary else colors.onSurface,
                )
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (listen != null) TextButton(onClick = listen) { Text("듣기", color = colors.onSurfaceVariant) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = {
                val clip = context.getSystemService(android.content.ClipboardManager::class.java)
                clip.setPrimaryClip(android.content.ClipData.newPlainText("번역", t.lines.joinToString("\n") { it.second }))
            }) { Text("번역 복사  ›", fontWeight = FontWeight.SemiBold) }
        }
    }
}

