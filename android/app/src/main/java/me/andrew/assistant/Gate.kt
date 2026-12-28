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
)

/** 사용자가 휴대폰 권한을 허용하지 않았다. */
class Denied : Exception()

/** 승인 게이트. 도구 실행의 유일한 길이다 (루트 CLAUDE.md). */
class Gate(
    tools: List<Tool>,
    /** 2등급 도구를 실행해도 되는지 사용자에게 묻는다. 승인 카드를 끝까지 밀어야 true. */
    private val ask: suspend (Tool, JSONObject) -> Boolean,
) {
    private val tools = tools.associateBy { it.name }

    suspend fun execute(name: String, arguments: String): String {
        val tool = tools[name] ?: return "없는 도구입니다: $name"
        val input = runCatching { JSONObject(arguments) }.getOrNull()
            ?: return "입력이 JSON 객체가 아닙니다. 고쳐서 다시 부르세요."
        tool.validate(input)?.let { return "입력이 잘못됐습니다: $it. 고쳐서 다시 부르세요." }
        if (tool.tier >= 3) return "돈이 드는 일은 이 비서가 하지 않습니다."
        if (tool.tier == 2 && !ask(tool, input)) return "사용자가 승인 카드에서 취소했습니다. 다시 시도하지 말고 \"알겠어요, 취소했어요\"처럼 해요체 한 문장으로 답하세요."
        return try {
            tool.run(input)
        } catch (_: Denied) {
            "사용자가 휴대폰에서 접근을 허용하지 않았습니다."
        } catch (e: CancellationException) {
            throw e // 멈추기. 삼키면 모델이 남은 도구를 마저 부른다
        } catch (e: Exception) {
            // 오류 내용에는 개인 데이터가 섞일 수 있어 모델에 넘기지 않는다 (P3).
            "휴대폰에서 실행하지 못했습니다."
        }
    }
}
