package me.andrew.assistant.wear

import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import me.andrew.assistant.Mood
import me.andrew.assistant.Pet
import me.andrew.assistant.clockIntent

/** 검은 바탕에 민트 한 색. 휴대폰의 민트(#1F7F5C)는 검은 바탕에서 어두워 밝은 쪽을 쓴다. */
private val Mint = Color(0xFF6ED3AC)
private val Scheme = ColorScheme(
    primary = Mint, onPrimary = Color(0xFF0B3326),
    primaryContainer = Color(0xFF1F7F5C), onPrimaryContainer = Color.White,
)

/** 워치 화면 하나: 처음, 기다리는 중, 답. */
sealed interface Screen {
    data object Home : Screen
    data class Wait(val doing: String) : Screen
    /** 휴대폰의 카드를 세 칸으로 줄인 것 (docs/watch.md의 watchCard). */
    data class Answer(val label: String, val title: String, val value: String, val said: String, val lines: List<String> = emptyList()) : Screen {
        companion object {
            /** 휴대폰의 `/answer` (Watch.kt의 watchAnswer). */
            fun of(o: JSONObject): Answer {
                val c = o.optJSONObject("card")
                val lines = c?.optJSONArray("lines")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                return Answer(c?.optString("label") ?: "앤드류", c?.optString("title").orEmpty(), c?.optString("value").orEmpty(), o.optString("said"), lines)
            }
        }
    }
}

class Main : ComponentActivity() {
    private var screen by mutableStateOf<Screen>(Screen.Home)
    private var glance by mutableStateOf(Glance("", 0, -1))
    private var listen by mutableStateOf(false)
    /** 휴대폰의 답을 기다리는 일. 답이 오면 멈춘다. */
    private var waiting: Job? = null
    private val messages by lazy { Wearable.getMessageClient(this) }
    /**
     * 휴대폰이 맞춰 달라는 알람·타이머를 워치의 시계 앱에 연다 (docs/watch.md "워치 시계"). "ok"라고 답해야 휴대폰이 맞췄다고 말한다.
     * 화면이 보일 때만: 뒤에 있으면 안드로이드가 시계 앱을 열지 않고도 알려 주지 않는다.
     */
    private val clock = MessageClient.RpcService { _, _, data -> Tasks.forResult((if (setClock(data.decodeToString())) "ok" else "").encodeToByteArray()) }
    private fun setClock(json: String) = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
        runCatching { startActivity(clockIntent(JSONObject(json))) }.isSuccess
    private val heard = MessageClient.OnMessageReceivedListener { e ->
        when (e.path) {
            "/doing" -> if (screen is Screen.Wait) screen = Screen.Wait(e.data.decodeToString())
            "/answer" -> {
                waiting?.cancel()
                screen = runCatching { Screen.Answer.of(JSONObject(e.data.decodeToString())) }.getOrElse { Screen.Answer("앤드류", "", "", "답을 읽지 못했어요.") }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 화면을 닫을 때까지 듣는다: 시계 앱이 잠깐 앞에 떠도 답을 놓치지 않게
        messages.addListener(heard)
        messages.addRpcService(clock, "/clock")
        take(intent)
        setContent { MaterialTheme(colorScheme = Scheme) { App() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    override fun onResume() {
        super.onResume()
        glance = Glance.read(this)
    }

    // ponytail: 답은 앱을 닫기 전까지만 받는다. 기다리다 닫으면 답은 휴대폰의 대화 목록에만 남는다
    override fun onDestroy() {
        messages.removeListener(heard)
        messages.removeRpcService(clock)
        super.onDestroy()
    }

    /** 들은 말을 휴대폰에 보낸다. 생각과 실행은 휴대폰이 한다 (docs/watch.md W3). */
    private fun ask(text: String) {
        screen = Screen.Wait("휴대폰에 묻는 중")
        waiting?.cancel()
        waiting = lifecycleScope.launch(Dispatchers.IO) {
            val phone = runCatching { Tasks.await(Wearable.getNodeClient(this@Main).connectedNodes).let { n -> n.firstOrNull { it.isNearby } ?: n.firstOrNull() } }.getOrNull()
            val sent = phone != null && runCatching { Tasks.await(messages.sendMessage(phone.id, "/ask", text.encodeToByteArray())) }.isSuccess
            if (!sent) {
                screen = Screen.Answer("휴대폰", "휴대폰에 닿지 않아요", "", "휴대폰과 블루투스로 이어져 있어야 해요.")
                return@launch
            }
            delay(270_000) // 휴대폰은 4분이 넘으면 스스로 멈추고 알린다 (승인을 2분 기다릴 수 있다)
            screen = Screen.Answer("휴대폰", "답이 오지 않아요", "", "휴대폰에서 대화 목록을 열어 보세요.")
        }
    }

    /** 타일의 [말하기]는 바로 듣는다. 예시(demo)는 에뮬레이터에서 화면을 보려고 둔다. */
    private fun take(i: Intent) {
        if (i.getBooleanExtra("demo", false)) Glance.write(this, Glance.Demo)
        screen = when (i.getStringExtra("screen")) {
            "wait" -> Screen.Wait("길 찾는 중")
            "answer" -> Screen.Answer("길찾기", "서울역", "4.2km", "지하철로 25분쯤이에요.", listOf("서울 중구 한강대로 405", "여기서 직선 4.2km"))
            else -> Screen.Home
        }
        listen = i.getBooleanExtra("talk", false)
        glance = Glance.read(this)
        // 디버그 빌드: 말하지 않고 글로 묻는다 (에뮬레이터에는 마이크가 없다). adb만 열 수 있는 입구(.Ask, src/debug)로 온 것만
        if (i.component?.className == "me.andrew.assistant.wear.Ask") {
            i.getStringExtra("ask")?.let(::ask)
            i.getStringExtra("clock")?.let { android.util.Log.i("Assistant", "clock ${setClock(it)}") }
        }
    }

    @Composable
    private fun App() {
        val haptic = LocalHapticFeedback.current
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val heard = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (heard.isNotBlank()) ask(heard)
        }
        val talk = {
            ask.launch(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "말해 보세요")
            )
        }
        // 기다리는 동안 화면을 켜 둔다. 꺼지면 타이머를 맞추지 못한다
        val view = LocalView.current
        LaunchedEffect(screen) { view.keepScreenOn = screen is Screen.Wait }
        LaunchedEffect(listen) { if (listen) { listen = false; talk() } }
        LaunchedEffect(screen) { if (screen is Screen.Answer) haptic.performHapticFeedback(HapticFeedbackType.Confirm) }
        AppScaffold(timeText = { TimeText() }) {
            when (val s = screen) {
                Screen.Home -> Home(glance, talk)
                is Screen.Wait -> Wait(s)
                is Screen.Answer -> Answer(s, talk)
            }
        }
    }
}

@Composable
private fun Home(g: Glance, talk: () -> Unit) {
    val list = rememberScalingLazyListState()
    ScreenScaffold(scrollState = list, edgeButton = { EdgeButton(onClick = talk, buttonSize = EdgeButtonSize.Small) { Text("말하기") } }) { pad ->
        ScalingLazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = pad, autoCentering = null, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
            item { Pet(Mood.Idle, size = 56.dp) }
            if (g.has) {
                item { Text("${g.clock} ${g.title}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                item { Text(g.until(), style = MaterialTheme.typography.bodySmall, color = Mint) }
            } else item { Text("남은 일정 없음", style = MaterialTheme.typography.bodyMedium) }
            if (g.steps >= 0) item {
                Row {
                    Text(g.stepsText, style = MaterialTheme.typography.bodySmall, color = Mint)
                    Text(" 걸음", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Wait(s: Screen.Wait) {
    var dots by remember { mutableStateOf(1) }
    LaunchedEffect(Unit) { while (true) { delay(400); dots = dots % 3 + 1 } }
    ScreenScaffold { pad ->
        Column(Modifier.fillMaxSize().padding(pad), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Pet(Mood.Think, size = 72.dp)
            Text(s.doing + " " + "•".repeat(dots), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = Mint)
        }
    }
}

@Composable
private fun Answer(s: Screen.Answer, talk: () -> Unit) {
    val list = rememberScalingLazyListState()
    // 아래 버튼은 이어서 묻기. 처음 화면은 뒤로 밀기로 (앱을 닫았다 열면 처음이다)
    ScreenScaffold(scrollState = list, edgeButton = { EdgeButton(onClick = talk, buttonSize = EdgeButtonSize.Small) { Text("말하기") } }) { pad ->
        ScalingLazyColumn(Modifier.fillMaxSize().padding(horizontal = 10.dp), state = list, contentPadding = pad, autoCentering = null, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
            item { Text(s.label, style = MaterialTheme.typography.labelSmall, color = Mint) }
            if (s.title.isNotEmpty()) item { Text(s.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
            if (s.value.isNotEmpty()) item { Text(s.value, color = Mint, fontSize = 30.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center) }
            s.lines.forEach { line -> item { Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
            if (s.said.isNotEmpty()) item { Text(s.said, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center) }
        }
    }
}
