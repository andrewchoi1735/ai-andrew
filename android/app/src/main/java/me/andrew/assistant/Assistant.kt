package me.andrew.assistant

import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 앱에 하나뿐인 비서: 에이전트, 게이트, 모델, 휴대폰, 기억. 대화 화면이 닫혀도 남아 있어 워치의 말도 받을 수 있다 (docs/watch.md W2).
 * 화면은 [ui]로 붙었다 떨어진다. 붙은 화면이 없으면 카드와 알림은 버리고, 2등급은 승인할 곳이 없어 거절하고, 권한은 이미 허용된 것만 쓴다.
 */
object Assistant {
    /** 비서를 보여 주는 곳 (지금은 대화 화면). 카드·알림을 그리고, 2등급 승인 카드와 권한 창을 띄운다. */
    interface Ui : Screen {
        /** 승인 카드를 끝까지 밀어야 true (P1). */
        suspend fun approve(tool: Tool, input: JSONObject): Boolean
        /** 권한이 없으면 묻는다 (P4). */
        suspend fun permit(permissions: Array<String>): Boolean
    }

    @Volatile var ui: Ui? = null
    /** 지금 쓰는 맥. 대화 화면이 1분마다 닿는 첫 맥으로 바꾼다 (BuildConfig.MODEL_URLS, ~/.config/bonsai/servers). */
    val servers = BuildConfig.MODEL_URLS.split(" ")
    @Volatile var server = servers.first()

    lateinit var phone: AndroidPhone; private set
    lateinit var memory: Memory; private set
    lateinit var llm: Llm; private set
    lateinit var agent: Agent; private set

    @Synchronized
    fun start(context: Context) {
        if (::agent.isInitialized) return
        val app = context.applicationContext
        phone = AndroidPhone(app, { server }) { p -> ui?.permit(p) ?: p.all { app.checkSelfPermission(it) == PERMISSION_GRANTED } }
        memory = Memory(File(app.filesDir, "memory.json"))
        val screen = object : Screen {
            override fun card(surface: JSONObject, undo: (suspend () -> Unit)?) { ui?.card(surface, undo) }
            override fun notice(text: String, undo: (suspend () -> Unit)?) { ui?.notice(text, undo) }
        }
        val all = tools(phone, screen, memory)
        // 2등급은 앱이 그린 승인 카드를 끝까지 밀어야 실행된다 (P1). 모델은 이 카드를 만들 수도 답할 수도 없다.
        val gate = Gate(all) { tool, input -> ui?.approve(tool, input) ?: false }
        val ban = app.assets.open("cjk-tokens.json").bufferedReader().use { it.readText() }
        llm = Llm({ server }, Keys::model, JSONArray(all.map { it.definition() }), ban)
        agent = Agent({ m, g -> llm.chat(m, grow = g) }, gate, system = { SYSTEM + memory.prompt() },
            look = llm::look, korean = llm::korean, prefill = llm::warm)
    }

    /** 대화를 바꾼다: 저장해 둔 기록으로 갈아 끼운다. null이면 빈 기록. */
    fun resume(history: JSONArray?) {
        val h = agent.history
        repeat(h.length()) { h.remove(0) }
        history?.let { for (i in 0 until it.length()) h.put(it.get(i)) }
    }
}
