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
import kotlinx.coroutines.delay
import me.andrew.assistant.Mood
import me.andrew.assistant.Pet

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
    data class Answer(val label: String, val title: String, val value: String, val said: String, val more: String = "휴대폰에서 보기") : Screen
}

class Main : ComponentActivity() {
    private var screen by mutableStateOf<Screen>(Screen.Home)
    private var glance by mutableStateOf(Glance("", 0, -1))
    private var listen by mutableStateOf(false)

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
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

    /** 타일의 [말하기]는 바로 듣는다. 예시(demo)는 에뮬레이터에서 화면을 보려고 둔다. */
    private fun take(i: Intent) {
        if (i.getBooleanExtra("demo", false)) Glance.write(this, Glance.Demo)
        screen = when (i.getStringExtra("screen")) {
            "wait" -> Screen.Wait("길 찾는 중")
            "answer" -> Screen.Answer("길찾기", "서울역", "4.2km", "지하철로 25분쯤이에요.", "지도 열기")
            else -> Screen.Home
        }
        listen = i.getBooleanExtra("talk", false)
        glance = Glance.read(this)
    }

    @Composable
    private fun App() {
        val haptic = LocalHapticFeedback.current
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val heard = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            // ponytail: 휴대폰에 묻는 길(W3)이 아직 없어 들은 말만 보인다
            if (heard.isNotBlank()) screen = Screen.Answer("들은 말", heard, "", "휴대폰에 묻는 건 다음 단계에서 붙여요.", "처음으로")
        }
        val talk = {
            ask.launch(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "말해 보세요")
            )
        }
        LaunchedEffect(listen) { if (listen) { listen = false; talk() } }
        LaunchedEffect(screen) { if (screen is Screen.Answer) haptic.performHapticFeedback(HapticFeedbackType.Confirm) }
        AppScaffold(timeText = { TimeText() }) {
            when (val s = screen) {
                Screen.Home -> Home(glance, talk)
                is Screen.Wait -> Wait(s)
                is Screen.Answer -> Answer(s) { screen = Screen.Home }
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
private fun Answer(s: Screen.Answer, back: () -> Unit) {
    val list = rememberScalingLazyListState()
    ScreenScaffold(scrollState = list, edgeButton = { EdgeButton(onClick = back, buttonSize = EdgeButtonSize.Small) { Text(s.more) } }) { pad ->
        ScalingLazyColumn(Modifier.fillMaxSize().padding(horizontal = 10.dp), state = list, contentPadding = pad, autoCentering = null, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
            item { Text(s.label, style = MaterialTheme.typography.labelSmall, color = Mint) }
            item { Text(s.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
            if (s.value.isNotEmpty()) item { Text(s.value, color = Mint, fontSize = 30.sp, fontWeight = FontWeight.Medium) }
            item { Text(s.said, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center) }
        }
    }
}
