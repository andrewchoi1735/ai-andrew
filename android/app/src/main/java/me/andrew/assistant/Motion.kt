package me.andrew.assistant

import androidx.compose.animation.core.spring
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// 움직임: 보여 주기용 인터랙션. 모두 Compose 기본 애니메이션만 쓴다 (라이브러리 없음).

private val Glow = Color(0xFF45B98D)

/** 아래에서 떠오르며 나타난다. [play]가 false면 그대로 둔다 (이미 본 대화를 다시 열 때). */
@Composable
fun Modifier.rise(play: Boolean = true, delayMs: Int = 0): Modifier {
    val v = remember { Animatable(if (play) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (v.value < 1f) {
            delay(delayMs.toLong())
            v.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
        }
    }
    return graphicsLayer {
        alpha = v.value
        translationY = (1f - v.value) * 28.dp.toPx()
    }
}

/** 지금 그리는 대화 항목이 방금 생긴 것인지. 카드 안의 줄들이 차례로 떠오를지 정한다 (다시 열거나 스크롤로 돌아오면 false). */
val LocalFresh = compositionLocalOf { false }

/** 카드 안 [i]번째 줄: 방금 생긴 카드면 차례로 떠오른다. */
@Composable
fun Modifier.cascade(i: Int): Modifier = rise(LocalFresh.current, 220 + i * 70)

/** 오른쪽에서 통통 튀듯 미끄러져 들어온다 (내 말). */
@Composable
fun Modifier.slideIn(play: Boolean): Modifier {
    val v = remember { Animatable(if (play) 0f else 1f) }
    LaunchedEffect(Unit) { if (v.value < 1f) v.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 320f)) }
    return graphicsLayer {
        alpha = v.value.coerceIn(0f, 1f)
        translationX = (1f - v.value) * 48.dp.toPx()
        val s = 0.92f + 0.08f * v.value
        scaleX = s
        scaleY = s
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 1f)
    }
}

/** 누르면 살짝 작아지고 짧게 진동하는 클릭. */
@Composable
fun Modifier.press(enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, tween(120), label = "press")
    val haptic = LocalHapticFeedback.current
    return graphicsLayer { scaleX = scale; scaleY = scale }.clickable(source, null, enabled) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
}

/** 새 카드 위를 빛이 한 번 비스듬히 쓸고 지나간다. [play]가 false면 아무것도 하지 않는다. */
@Composable
fun Modifier.shine(play: Boolean): Modifier {
    if (!play) return this
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(300)
        p.animateTo(1f, tween(1000, easing = FastOutSlowInEasing))
    }
    return drawWithContent {
        drawContent()
        if (p.value > 0f && p.value < 1f) {
            val x = size.width * (p.value * 1.8f - 0.4f)
            drawRect(Brush.linearGradient(listOf(Color.Transparent, Glow.copy(alpha = 0.14f), Color.Transparent), Offset(x - size.width * 0.3f, 0f), Offset(x + size.width * 0.3f, size.height)))
        }
    }
}

/** 글자가 하나씩 찍힌다. 길면 빨리 (전체 1.5초 안). [play]가 false면 한 번에. */
@Composable
/** [live]: 글이 아직 자라는 중 (스트리밍). 따라잡아도 커서를 남긴다. */
fun Typewriter(text: String, play: Boolean, modifier: Modifier = Modifier, style: TextStyle, live: Boolean = false) {
    var shown by remember { mutableIntStateOf(if (play) 0 else text.length) }
    LaunchedEffect(text) {
        val step = (1500L / text.length.coerceAtLeast(1)).coerceIn(8L, 28L)
        while (shown < text.length) {
            delay(step)
            shown += 1
        }
    }
    // 찍히는 동안 끝에 라임 커서
    Text(
        androidx.compose.ui.text.buildAnnotatedString {
            append(text.take(shown))
            if (shown < text.length || live) with(this) { pushStyle(androidx.compose.ui.text.SpanStyle(color = Glow)); append(" ▍"); pop() }
        },
        modifier, style = style,
    )
}

/** 기다리는 동안 윗줄 아래를 훑고 지나가는 빛. */
@Composable
fun ScanLine(modifier: Modifier = Modifier) {
    val x by rememberInfiniteTransition(label = "scan").animateFloat(-0.3f, 1.3f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "x")
    Canvas(modifier.fillMaxWidth().height(2.dp)) {
        val w = size.width
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Glow, Color.Transparent), startX = w * (x - 0.2f), endX = w * (x + 0.2f)))
    }
}

/** 통통 튀는 점 셋. */
@Composable
fun Dots(color: Color = LocalContentColor.current) {
    val t = rememberInfiniteTransition(label = "dots")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val y by t.animateFloat(0f, 1f, infiniteRepeatable(tween(520, delayMillis = i * 140, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "d$i")
            Box(Modifier.graphicsLayer { translationY = -y * 5.dp.toPx() }.size(5.dp).clip(RoundedCornerShape(50)).background(color))
        }
    }
}

/** 말하는 동안 움직이는 막대 넷 (이퀄라이저). */
@Composable
fun Equalizer(color: Color) {
    val t = rememberInfiniteTransition(label = "eq")
    Row(Modifier.height(12.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        listOf(380, 300, 450, 340).forEachIndexed { i, ms ->
            val h by t.animateFloat(0.25f, 1f, infiniteRepeatable(tween(ms, easing = LinearEasing), RepeatMode.Reverse), label = "e$i")
            Canvas(Modifier.width(2.dp).height(12.dp)) {
                drawRect(color, Offset(0f, size.height * (1 - h)), Size(size.width, size.height * h))
            }
        }
    }
}

/** 0에서 [target]까지 자란다. 막대와 숫자에 쓴다. */
@Composable
fun grow(target: Float, durationMs: Int = 900): Float {
    val v = remember { Animatable(0f) }
    LaunchedEffect(target) { v.animateTo(target, tween(durationMs, easing = FastOutSlowInEasing)) }
    return v.value
}

/**
 * 느린 시계: 처음 그린 때부터 지난 밀리초. 1초에 [fps]번만 바뀐다.
 * 무한 애니메이션(rememberInfiniteTransition)은 화면 주사율(120Hz)대로 다시 그려, 가만히 둬도 CPU 한 코어의 3분의 2를 쓰고 휴대폰이 뜨거워졌다 (2026-12-17).
 * 그리는 단계(Canvas, offset { })에서만 읽으면 다시 그리기만 하고 다시 구성하지 않는다. 화면이 멈추면(앱이 뒤로 가면) 함께 멈춘다.
 */
@Composable
fun slowClock(fps: Int = 24): androidx.compose.runtime.State<Long> {
    val ms = remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    val origin = remember { longArrayOf(-1L) }
    LaunchedEffect(fps) {
        val gap = 1000L / fps
        while (true) {
            androidx.compose.runtime.withFrameMillis { if (origin[0] < 0) origin[0] = it; ms.longValue = it - origin[0] }
            kotlinx.coroutines.delay(gap - 4)
        }
    }
    return ms
}
