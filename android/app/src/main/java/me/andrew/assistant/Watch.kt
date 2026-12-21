package me.andrew.assistant

import com.google.android.gms.tasks.Tasks
import android.content.Context
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * 워치의 말을 받는다 (docs/watch.md W3). 워치가 `/ask`로 들은 말을 보내면 휴대폰의 비서가 같은 게이트로 처리하고,
 * 하는 일을 `/doing`으로, 답과 줄인 카드를 `/answer`로 돌려준다. 앱이 꺼져 있어도 깨어난다.
 * 워치에서 한 말은 휴대폰의 대화 목록에 "워치" 대화로 남는다 (파일 이름이 w로 시작한다).
 */
class WatchListener : WearableListenerService() {
    override fun onMessageReceived(e: MessageEvent) {
        if (e.path != "/ask") return
        val text = e.data.decodeToString().trim().take(500)
        if (text.isEmpty()) return
        val send = { path: String, body: String ->
            runCatching { Tasks.await(Wearable.getMessageClient(this).sendMessage(e.sourceNodeId, path, body.encodeToByteArray())) }
            Unit
        }
        // ponytail: 이 스레드에서 답이 끝날 때까지 붙잡는다 (워치의 말은 한 번에 하나). 2분이 넘으면 멈춘다.
        val answer = runBlocking { withTimeoutOrNull(120_000) { answer(text) { send("/doing", it) } } }
            ?: watchAnswer("휴대폰에서 답이 늦어져 멈췄어요. 다시 말해 주세요.", null)
        send("/answer", answer.toString())
        runBlocking { Widget.refresh(this@WatchListener) } // 일정이 바뀌었을 수 있다 (위젯과 워치의 쓱 보기 글)
    }

    private suspend fun answer(text: String, doing: (String) -> Unit): JSONObject {
        Assistant.start(this)
        if (Keys.model.isEmpty()) Keys.load(filesDir)
        val cards = mutableListOf<JSONObject>()
        val notices = mutableListOf<String>()
        var said = ""
        val sink = object : Screen {
            override fun card(surface: JSONObject, undo: (suspend () -> Unit)?) { cards += surface }
            override fun notice(text: String, undo: (suspend () -> Unit)?) { notices += text }
        }
        Assistant.turns.withLock {
            Assistant.watch = sink
            try {
                val agent = Assistant.watchAgent
                // 30분 안에 워치에서 하던 대화면 이어서 (휴대폰 화면과 같은 규칙)
                val dir = File(filesDir, "chats").apply { mkdirs() }
                val recent = dir.listFiles { f -> f.name.startsWith("w") }.orEmpty().maxByOrNull { it.lastModified() }
                    ?.takeIf { System.currentTimeMillis() - it.lastModified() < 30 * 60_000 }
                val stored = recent?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
                val h = agent.history
                repeat(h.length()) { h.remove(0) }
                stored?.optJSONArray("history")?.let { for (i in 0 until it.length()) h.put(it.get(i)) }

                if (!reachable(Assistant.server)) Assistant.servers.firstOrNull { reachable(it) }?.let { Assistant.server = it }
                val online = Keys.model.isNotEmpty() && reachable(Assistant.server)
                val local = offline(text, LocalTime.now())
                said = when {
                    !online && local != null -> {
                        agent.gate.execute(local.first, local.second.toString())
                        "맥에 닿지 않아 휴대폰에서 바로 했어요."
                    }
                    Keys.model.isEmpty() -> "휴대폰에 모델 열쇠가 없어요."
                    !online -> "맥에 닿지 않아요. 맥에서 서버를 켜 두어야 해요."
                    else -> try {
                        var last = ""
                        agent.send(text, say = { last = it }, doing = { doing(doingText(it)) })
                        last
                    } catch (_: Exception) {
                        "맥의 모델에 닿지 못했어요."
                    }
                }

                val items = stored?.optJSONArray("items") ?: JSONArray()
                items.put(JSONObject().put("said", text).put("mine", true).put("photo", ""))
                cards.forEach { items.put(JSONObject().put("card", it).put("undone", false)) }
                notices.forEach { items.put(JSONObject().put("notice", it).put("ok", true)) }
                if (said.isNotEmpty()) items.put(JSONObject().put("said", said).put("mine", false).put("photo", ""))
                (recent ?: File(dir, "w${System.currentTimeMillis()}.json"))
                    .writeText(JSONObject().put("items", items).put("history", agent.history).toString())
            } finally {
                Assistant.watch = null
            }
        }
        return watchAnswer(said.ifEmpty { notices.lastOrNull().orEmpty() }, cards.lastOrNull())
    }
}

/** 워치의 쓱 보기 글: 다음 일정(종일 빼고)의 제목과 시작 시각(epoch ms), 오늘 걸음(-1은 모름). 일정이 없으면 제목은 빈 문자열. */
fun watchGlance(events: List<Event>, steps: Long?, now: LocalDateTime): Triple<String, Long, Long> {
    val next = events.filter { !it.allDay && it.start.isAfter(now) }.minByOrNull { it.start }
    return Triple(
        next?.title?.ifBlank { "(제목 없음)" }.orEmpty(),
        next?.start?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: 0,
        steps ?: -1,
    )
}

/**
 * 쓱 보기 글을 워치에 넣는다 (`/glance` 데이터, docs/watch.md W1). 워치가 떨어져 있으면 이어질 때 간다.
 * 같은 글이면 Data Layer가 다시 보내지 않는다. 워치나 Play 서비스가 없으면 아무 일도 하지 않는다.
 */
suspend fun sendGlance(context: Context, g: Triple<String, Long, Long>) {
    val req = PutDataMapRequest.create("/glance").apply {
        dataMap.putString("title", g.first)
        dataMap.putLong("at", g.second)
        dataMap.putLong("steps", g.third)
    }.asPutDataRequest().setUrgent()
    runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Tasks.await(Wearable.getDataClient(context).putDataItem(req)) } }
}

/** 워치로 보내는 답: 비서의 말(길면 앞부분)과 마지막 카드를 줄인 것. */
fun watchAnswer(said: String, card: JSONObject?): JSONObject = JSONObject()
    .put("said", if (said.length <= 160) said else said.take(150).trimEnd() + "… 휴대폰에서 더 볼 수 있어요.")
    .apply { card?.let(::watchCard)?.let { put("card", it) } }

/**
 * A2UI 카드를 워치용 세 칸으로 줄인다: 이름표, 제목, 큰 값, 줄 셋까지. 워치는 카드 종류를 몰라도 된다.
 * 모르는 카드면 null.
 */
fun watchCard(surface: JSONObject): JSONObject? {
    val c = surface.optJSONObject("createSurface")?.optJSONArray("components")?.optJSONObject(0) ?: return null
    val title = c.optString("title")
    fun list(name: String) = c.optJSONArray(name)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
    fun more(lines: List<String>) = if (lines.size <= 3) lines else lines.take(2) + "외 ${lines.size - 2}개"
    val (label, value, lines) = when (c.optString("component")) {
        "ScheduleCard" -> {
            val items = list("items")
            val days = items.map { it.optString("day") }.distinct().size > 1
            Triple("일정", "", more(items.map { i ->
                val day = if (days) i.optString("day").takeLast(5).replace("-", "/") + " " else ""
                day + i.optString("start").ifEmpty { "종일" } + " " + i.optString("title")
            }).ifEmpty { listOf("일정 없음") })
        }
        "ListCard" -> Triple(
            mapOf("contacts" to "연락처", "calls" to "통화", "messages" to "문자", "search" to "검색", "orders" to "주문")[c.optString("kind")] ?: "목록",
            "", more(list("items").map { listOf(it.optString("time"), it.optString("title")).filter(String::isNotEmpty).joinToString(" ") }),
        )
        "HealthCard" -> {
            val day = list("days").lastOrNull()
            val steps = day?.optLong("steps", -1) ?: -1
            val sleep = day?.optJSONObject("sleep")?.optInt("minutes")?.let { "수면 ${it / 60}시간 ${it % 60}분" }
            val heart = day?.optJSONObject("heart")?.optInt("avg")?.let { "심박 평균 $it" }
            Triple("건강", if (steps >= 0) "%,d걸음".format(steps) else "", listOfNotNull(sleep, heart))
        }
        "DetailCard" -> Triple(
            kinds[c.optString("kind")] ?: "답", c.optString("value"),
            c.optJSONArray("lines")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty().take(3),
        )
        "TranslateCard" -> Triple("번역", "", list("lines").map { it.optString("t") }.take(3))
        else -> return null
    }
    return JSONObject().put("label", label).put("title", title).put("value", value).put("lines", JSONArray(lines))
}
