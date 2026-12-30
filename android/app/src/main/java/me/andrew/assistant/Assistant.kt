package me.andrew.assistant

import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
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

    /** 워치가 묻는 차례 (W3). 카드를 모으고, 하는 일을 워치에 띄운다. */
    interface Watch : Screen {
        fun doing(text: String)
        /** 워치의 시계 앱에 알람이나 타이머를 맞춘다 ([clockIntent]의 입력). 워치가 맞췄다고 답해야 true. */
        suspend fun clock(o: JSONObject): Boolean
    }

    /** 붙어 있는 화면. 워치에서 시킨 2등급은 화면이 붙기를 기다린다 ([approveFromWatch]). */
    val uis = MutableStateFlow<Ui?>(null)
    var ui: Ui?
        get() = uis.value
        set(v) { uis.value = v }
    /**
     * 워치가 묻는 차례 동안 카드를 받는 곳 (W3). 이때는 대화 화면이 붙어 있어도 카드를 그리지 않고 권한도 묻지 않는다.
     * 2등급은 휴대폰 알림을 띄우고 휴대폰의 승인 카드를 기다린다 (W4).
     */
    @Volatile var watch: Watch? = null
    /** 한 번에 한 차례만 (휴대폰 화면과 워치가 같은 게이트와 맥을 쓴다). */
    val turns = Mutex()
    /** 지금 쓰는 맥. 대화 화면이 1분마다 닿는 첫 맥으로 바꾼다 (BuildConfig.MODEL_URLS, ~/.config/bonsai/servers). */
    val servers = BuildConfig.MODEL_URLS.split(" ")
    @Volatile var server = servers.first()

    lateinit var phone: AndroidPhone; private set
    lateinit var memory: Memory; private set
    lateinit var llm: Llm; private set
    lateinit var agent: Agent; private set
    /** 워치의 대화. 게이트와 모델은 같고 기록만 따로다. */
    lateinit var watchAgent: Agent; private set

    @Synchronized
    fun start(context: Context) {
        if (::agent.isInitialized) return
        val app = context.applicationContext
        phone = AndroidPhone(app, { server }) { p -> ui?.takeIf { watch == null }?.permit(p) ?: p.all { app.checkSelfPermission(it) == PERMISSION_GRANTED } }
        memory = Memory(File(app.filesDir, "memory.json"))
        val screen = object : Screen {
            override fun card(surface: JSONObject, undo: (suspend () -> Unit)?) { (watch ?: ui)?.card(surface, undo) }
            override fun notice(text: String, undo: (suspend () -> Unit)?) { (watch ?: ui)?.notice(text, undo) }
            override fun offer(text: String, label: String, action: suspend () -> Unit) { (watch ?: ui)?.offer(text, label, action) }
        }
        val all = tools(phone, screen, memory)
        // 2등급은 앱이 그린 승인 카드를 끝까지 밀어야 실행된다 (P1). 모델은 이 카드를 만들 수도 답할 수도 없다.
        // 워치에서 시킨 것도 휴대폰의 승인 카드로만 (W4): 워치에는 "휴대폰에서 밀어 주세요", 휴대폰에는 알림.
        val gate = Gate(all) { tool, input ->
            val w = watch
            if (w == null) ui?.approve(tool, input) == true
            else try {
                approveFromWatch(uis, tool, input) {
                    w.doing("휴대폰에서 밀어 주세요")
                    Approvals.show(app, approval(tool.name, input, phone))
                }
            } finally {
                Approvals.hide(app)
            }
        }
        val ban = app.assets.open("cjk-tokens.json").bufferedReader().use { it.readText() }
        llm = Llm({ server }, Keys::model, JSONArray(all.map { it.definition() }), ban) { overTailscale(app, it) }
        fun agent() = Agent({ m, g -> llm.chat(m, grow = g) }, gate, system = { SYSTEM + memory.prompt() },
            look = llm::look, korean = llm::korean, prefill = llm::warm)
        agent = agent()
        watchAgent = agent()
    }

    /** 대화를 바꾼다: 저장해 둔 기록으로 갈아 끼운다. null이면 빈 기록. */
    fun resume(history: JSONArray?) {
        val h = agent.history
        repeat(h.length()) { h.remove(0) }
        history?.let { for (i in 0 until it.length()) h.put(it.get(i)) }
    }
}
