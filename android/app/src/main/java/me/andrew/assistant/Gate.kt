package me.andrew.assistant

import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** 모델이 부를 수 있는 일 하나. [tier]는 GOAL.md P2의 등급이다. */
class Tool(
    val name: String,
    val tier: Int,
    val description: String,
    val params: JSONObject,
    /** 입력이 틀리면 모델에게 돌려줄 이유. 맞으면 null. */
    val validate: (JSONObject) -> String?,
    /** 실행하고 모델에게 돌려줄 결과 글. */
    val run: suspend (JSONObject) -> String,
    /** 남이 쓴 글(문자, 검색 결과, 초대받은 일정)을 모델에 넘기는 도구. */
    val outside: Boolean = false,
    /** 2등급이 아니어도 승인 카드를 띄울 입력. 두 번째 인자는 이번 차례에 바깥 글을 읽었는지. */
    val asks: (JSONObject, Boolean) -> Boolean = { _, _ -> false },
)

/** 사용자가 휴대폰 권한을 허용하지 않았다. */
class Denied : Exception()

/** 워치에서 말한 알람·타이머를 워치의 시계에 맞추지 못했다 (화면이 꺼졌거나 시계 앱이 받지 않는다). */
class NoWatchClock : Exception()

/** 승인 게이트. 도구 실행의 유일한 길이다 (루트 CLAUDE.md). */
class Gate(
    tools: List<Tool>,
    /** 2등급 도구를 실행해도 되는지 사용자에게 묻는다. 승인 카드를 끝까지 밀어야 true. */
    private val ask: suspend (Tool, JSONObject) -> Boolean,
) {
    private val tools = tools.associateBy { it.name }
    /** 이번 차례에 바깥 글을 읽었는지. 속은 모델이 바로 할 수 있는 일을 줄인다 (P5). */
    @Volatile private var outside = false

    /** 새 차례 (사용자가 말할 때마다). [outside]면 사용자가 남이 쓴 글을 함께 보냈다 (공유). */
    fun turn(outside: Boolean = false) { this.outside = outside }

    /** 승인 카드를 밀어야 하는 도구인지. */
    fun waits(name: String) = tools[name]?.tier == 2

    suspend fun execute(name: String, arguments: String): String {
        val tool = tools[name] ?: return "없는 도구입니다: $name"
        val input = runCatching { JSONObject(arguments) }.getOrNull()
            ?: return "입력이 JSON 객체가 아닙니다. 고쳐서 다시 부르세요."
        tool.validate(input)?.let { return "입력이 잘못됐습니다: $it. 고쳐서 다시 부르세요." }
        if (tool.tier >= 3) return "돈이 드는 일은 이 비서가 하지 않습니다."
        if ((tool.tier == 2 || tool.asks(input, outside)) && !ask(tool, input)) return "사용자가 승인 카드에서 취소했습니다. 다시 시도하지 말고 \"알겠어요, 취소했어요\"처럼 해요체 한 문장으로 답하세요."
        if (tool.outside) outside = true
        return try {
            tool.run(input)
        } catch (_: Denied) {
            DENIED
        } catch (_: NoWatchClock) {
            NO_WATCH_CLOCK
        } catch (e: CancellationException) {
            throw e // 멈추기. 삼키면 모델이 남은 도구를 마저 부른다
        } catch (e: Exception) {
            // 오류 내용에는 개인 데이터가 섞일 수 있어 모델에 넘기지 않는다 (P3).
            "휴대폰에서 실행하지 못했습니다."
        }
    }

    companion object {
        const val DENIED = "사용자가 휴대폰에서 접근을 허용하지 않았습니다."
        const val NO_WATCH_CLOCK = "워치의 시계에 맞추지 못했습니다. 휴대폰에도 맞추지 않았습니다. 다시 시도하지 말고, 맞추지 못했으니 워치 화면을 켜 둔 채 다시 말해 달라고 해요체로 답하세요."
    }
}
