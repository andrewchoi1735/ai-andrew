package me.andrew.assistant

import com.google.android.gms.tasks.Tasks
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * 워치의 말을 받는다 (docs/watch.md W3). 워치가 `/ask`로 들은 말을 보내면 휴대폰의 비서가 같은 게이트로 처리하고,
 * 하는 일을 `/doing`으로, 답과 줄인 카드를 `/answer`로 돌려준다. 알람과 타이머는 `/clock`으로 워치에 맞춘다. 앱이 꺼져 있어도 깨어난다.
 * 워치에서 한 말은 휴대폰의 대화 목록에 "워치" 대화로 남는다 (파일 이름이 w로 시작한다).
 */
class WatchListener : WearableListenerService() {
    /** 지금 하는 워치 대화의 파일. */
    private var file: File? = null

    override fun onMessageReceived(e: MessageEvent) {
        if (e.path != "/ask") return
        val text = e.data.decodeToString().trim().take(500)
        if (text.isEmpty()) return
        val send = { path: String, body: String ->
            runCatching { Tasks.await(Wearable.getMessageClient(this).sendMessage(e.sourceNodeId, path, body.encodeToByteArray())) }
            Unit
        }
        // ponytail: 이 스레드에서 답이 끝날 때까지 붙잡는다 (워치의 말은 한 번에 하나). 4분이 넘으면 멈춘다 (승인을 2분 기다릴 수 있다).
        val setClock = { o: JSONObject ->
            runCatching { Tasks.await(Wearable.getMessageClient(this).sendRequest(e.sourceNodeId, "/clock", o.toString().encodeToByteArray()), 15, TimeUnit.SECONDS) }
                .getOrNull()?.decodeToString() == "ok"
        }
        val answer = runBlocking { withTimeoutOrNull(240_000) { answer(text, setClock) { send("/doing", it) } } }
            ?: watchAnswer("휴대폰에서 답이 늦어져 멈췄어요. 다시 말해 주세요.", null)
        send("/answer", answer.toString())
        // 기록이 차면 앞부분을 요약으로 바꾸고, 기억이 바뀌었으면 새 기억으로, 답을 보낸 뒤 맥의 캐시를 채워 둔다 (휴대폰 화면과 같다)
        runBlocking {
            val a = Assistant.watchAgent
            if (a.crowded) Assistant.turns.withLock { runCatching { a.compact { saveHistory(a) } } } else if (a.stale) runCatching { a.warm() }
        }
        runBlocking { Widget.refresh(this@WatchListener) } // 일정이 바뀌었을 수 있다 (위젯과 워치의 쓱 보기 글)
    }

    /** 요약으로 바꾼 기록을 대화 파일에 넣는다. 다음 말이 파일에서 기록을 다시 읽어, 넣지 않으면 요약이 버려지고 말할 때마다 다시 요약했다. */
    private fun saveHistory(a: Agent) {
        file?.let { it.writeText(JSONObject(it.readText()).put("history", a.history).toString()) }
    }

    private suspend fun answer(text: String, setClock: (JSONObject) -> Boolean, doing: (String) -> Unit): JSONObject {
        Assistant.start(this)
        if (Keys.model.isEmpty()) Keys.load(filesDir)
        val cards = mutableListOf<JSONObject>()
        val notices = mutableListOf<String>()
        var said = ""
        val sink = object : Assistant.Watch {
            override fun card(surface: JSONObject, undo: (suspend () -> Unit)?) { cards += surface }
            override fun notice(text: String, undo: (suspend () -> Unit)?) { notices += text }
            override fun doing(text: String) = doing(text)
            override suspend fun clock(o: JSONObject) = setClock(o)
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

                if (!Assistant.llm.reachable(Assistant.server)) Assistant.servers.firstOrNull { Assistant.llm.reachable(it) }?.let { Assistant.server = it }
                val online = Keys.model.isNotEmpty() && Assistant.llm.reachable(Assistant.server)
                // 기록 길이를 그 맥의 문맥에 맞춘다 (휴대폰 화면의 비서와 따로 든다)
                if (online) runCatching { agent.fit(Assistant.llm.context()) }
                val local = offline(text, LocalTime.now())
                said = when {
                    !online && local != null -> {
                        offlineSaid(agent.gate.execute(local.first, local.second.toString())).second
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
                (recent ?: File(dir, "w${System.currentTimeMillis()}.json")).also { file = it }
                    .writeText(JSONObject().put("items", items).put("history", agent.history).toString())
            } finally {
                Assistant.watch = null
            }
        }
        return watchAnswer(said.ifEmpty { notices.lastOrNull().orEmpty() }, cards.lastOrNull())
    }
}

/**
 * 워치에서 시킨 2등급 (docs/watch.md W4). [ask]로 워치에 알리고 휴대폰에 알림을 띄운 뒤, 휴대폰의 대화 화면이 붙으면
 * 그 화면의 승인 카드를 끝까지 밀어야만 true. [wait] 안에 밀지 않으면 false. 워치에서는 승인하지 않는다 (P1).
 */
suspend fun approveFromWatch(uis: Flow<Assistant.Ui?>, tool: Tool, input: JSONObject, wait: Long = 120_000, ask: suspend () -> Unit): Boolean {
    ask()
    return withTimeoutOrNull(wait) { uis.filterNotNull().first().approve(tool, input) } ?: false
}

/** 워치에서 시킨 2등급의 휴대폰 알림. 누르면 앱이 열리고 승인 카드가 뜬다. 잠금 화면에는 받는 사람을 보이지 않는다. */
object Approvals {
    private const val CHANNEL = "approval"
    private const val ID = 3

    fun show(context: Context, a: Approval) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "승인 요청", NotificationManager.IMPORTANCE_HIGH))
        if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
        val open = openApp(context, listen = false)
        fun base() = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_spark).setColor(0xFF1F7F5C.toInt())
            .setContentIntent(open).setAutoCancel(true).setTimeoutAfter(120_000).setCategory(Notification.CATEGORY_REMINDER)
        manager.notify(
            ID,
            base().setContentTitle(a.question).setContentText("워치에서 부탁했어요. 눌러서 승인 카드를 끝까지 밀어야 해요.")
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(base().setContentTitle("승인할 일이 있어요").setContentText("휴대폰을 열어 확인해 주세요.").build())
                .build(),
        )
    }

    fun hide(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ID)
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

/** 워치 글을 다시 넣을 때 (epoch ms): 다음 일정이 시작하면 그다음 일정으로 바꿔야 하니 그때, 아니면 걸음을 위해 30분 뒤. */
fun nextGlance(g: Triple<String, Long, Long>, now: Long): Long =
    if (g.second > now) minOf(g.second, now + 30 * 60_000L) else now + 30 * 60_000L

/** 짝지은 워치가 지금 이어져 있는지. Play 서비스가 없으면 false. */
suspend fun hasWatch(context: Context): Boolean = runCatching {
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Tasks.await(Wearable.getNodeClient(context).connectedNodes).isNotEmpty() }
}.getOrDefault(false)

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
    val c = root(surface) ?: return null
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
            mapOf("contacts" to "연락처", "calls" to "통화", "messages" to "문자", "notes" to "알림", "search" to "검색", "orders" to "주문")[c.optString("kind")] ?: "목록",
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
