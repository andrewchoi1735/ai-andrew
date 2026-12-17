package me.andrew.assistant

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** 마스코트의 표정. 앱의 상태를 얼굴로 알린다 (시안: 마스코트 표정). */
enum class Mood(val label: String) {
    Idle("마스코트"),
    Listen("듣는 중인 마스코트"),
    Think("생각 중인 마스코트"),
    Happy("기뻐하는 마스코트"),
    Sleep("졸고 있는 마스코트"),
    Look("다른 앱을 살펴보는 마스코트"),
}

private val Body = Color(0xFF9FE3C3)
private val Face = Color(0xFF17332A)
private val LeafDark = Color(0xFF2E9E73)
private val LeafLight = Color(0xFF45B98D)
private val Cheek = Color(0xFFFF9F93)
private val Star = Color(0xFFFFC857)

/**
 * 머리에 새싹이 난 동글동글한 생물. 120×120 칸에 그린 그림을 [size]로 늘린다.
 * 천천히 숨 쉬고(몸이 조금 납작해졌다 돌아온다) 가끔 눈을 깜빡인다. 그림 파일 없이 직접 그린다.
 */
@Composable
fun Pet(mood: Mood, modifier: Modifier = Modifier, size: Dp = 160.dp) {
    val t = rememberInfiniteTransition(label = "pet")
    val breath by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breath")
    val clock by t.animateFloat(0f, 1f, infiniteRepeatable(tween(4500, easing = LinearEasing)), label = "blink")
    val bob by t.animateFloat(0f, 1f, infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bob")
    // 4.5초에 한 번, 0.36초 동안 눈을 감았다 뜬다
    val blink = if (clock > 0.92f) 1f - 0.9f * (1f - abs(clock - 0.96f) / 0.04f) else 1f
    Canvas(modifier.size(size).semantics { contentDescription = mood.label }) {
        val d = Pen(this, this.size.minDimension / 120f)
        d.oval(60f, 111f, 30f, 4.5f, Color(0xFF1F3D32), 0.10f)
        scale(1f + 0.03f * breath, 1f - 0.03f * breath, pivot = d.p(60f, 106f)) {
            drawPath(d.path { m(60f, 20f); c(89f, 20f, 106f, 42f, 106f, 68f); c(106f, 94f, 87f, 106f, 60f, 106f); c(33f, 106f, 14f, 94f, 14f, 68f); c(14f, 42f, 31f, 20f, 60f, 20f); close() }, Body)
            d.oval(60f, 84f, 27f, 16f, Color.White, 0.38f)
            rotate(-30f, pivot = d.p(40f, 44f)) { d.oval(40f, 44f, 9f, 5f, Color.White, 0.45f) }
            drawPath(d.path { m(60f, 21f); c(59f, 14f, 55f, 9f, 47f, 8f); c(48f, 15f, 53f, 19f, 60f, 21f); close() }, LeafDark)
            drawPath(d.path { m(60f, 21f); c(61f, 13f, 66f, 8f, 75f, 7f); c(74f, 15f, 68f, 19f, 60f, 21f); close() }, LeafLight)
            d.oval(37f, 74f, 6.5f, 3.8f, Cheek, 0.75f)
            d.oval(83f, 74f, 6.5f, 3.8f, Cheek, 0.75f)
            d.face(mood, blink)
        }
        d.extras(mood, bob)
    }
}

/** 120×120 칸의 좌표로 그리는 붓. [u]는 한 칸의 픽셀 크기. */
private class Pen(val scope: DrawScope, val u: Float) {
    fun p(x: Float, y: Float) = Offset(x * u, y * u)
    fun oval(cx: Float, cy: Float, rx: Float, ry: Float, color: Color, alpha: Float = 1f) =
        scope.drawOval(color, p(cx - rx, cy - ry), Size(rx * 2 * u, ry * 2 * u), alpha)
    fun ring(cx: Float, cy: Float, r: Float, color: Color, width: Float) =
        scope.drawCircle(color, r * u, p(cx, cy), style = Stroke(width * u))
    fun line(path: Path, color: Color, width: Float, alpha: Float = 1f) =
        scope.drawPath(path, color, alpha, Stroke(width * u, cap = StrokeCap.Round))
    fun fill(path: Path, color: Color, alpha: Float = 1f) = scope.drawPath(path, color, alpha)
    fun path(block: Builder.() -> Unit) = Builder().apply(block).path

    inner class Builder {
        val path = Path()
        fun m(x: Float, y: Float) = path.moveTo(x * u, y * u)
        fun l(x: Float, y: Float) = path.lineTo(x * u, y * u)
        fun q(x1: Float, y1: Float, x: Float, y: Float) = path.quadraticTo(x1 * u, y1 * u, x * u, y * u)
        fun c(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) = path.cubicTo(x1 * u, y1 * u, x2 * u, y2 * u, x * u, y * u)
        fun close() = path.close()
    }
}

/** 눈과 입. 몸과 함께 숨 쉰다. */
private fun Pen.face(mood: Mood, blink: Float) {
    when (mood) {
        Mood.Happy -> {
            line(path { m(40f, 63f); q(46f, 55f, 52f, 63f) }, Face, 3.4f)
            line(path { m(68f, 63f); q(74f, 55f, 80f, 63f) }, Face, 3.4f)
            fill(path { m(52f, 71f); q(60f, 83f, 68f, 71f); close() }, Face)
            fill(path { m(56f, 76f); q(60f, 80f, 64f, 76f); q(60f, 74f, 56f, 76f); close() }, Color(0xFFFF8C7E))
        }
        Mood.Sleep -> {
            line(path { m(40f, 62f); q(46f, 67f, 52f, 62f) }, Face, 3.2f)
            line(path { m(68f, 62f); q(74f, 67f, 80f, 62f) }, Face, 3.2f)
            oval(60f, 75f, 2.6f, 2.2f, Face)
        }
        else -> {
            // 뜬 눈: 생각할 때는 위를, 살펴볼 때는 옆을 본다
            val dx = when (mood) { Mood.Look -> 4f; Mood.Think -> -3f; else -> 0f }
            val dy = if (mood == Mood.Think) -5f else 0f
            oval(46f + dx, 62f + dy, 5.2f, 7f * blink, Face)
            oval(74f + dx, 62f + dy, 5.2f, 7f * blink, Face)
            if (blink > 0.6f) {
                oval(47.8f + dx, 59.2f + dy, 1.8f, 1.8f, Color.White)
                oval(75.8f + dx, 59.2f + dy, 1.8f, 1.8f, Color.White)
            }
            when (mood) {
                Mood.Listen -> oval(60f, 75f, 3.6f, 4.2f, Face)
                Mood.Think -> line(path { m(55f, 75f); q(60f, 73f, 66f, 74f) }, Face, 3f)
                else -> line(path { m(54f, 72f); q(60f, 78f, 66f, 72f) }, Face, 3f)
            }
        }
    }
}

/** 몸 밖의 것: 소리 물결, 생각 풍선, Zz, 반짝임, 돋보기. [bob]으로 조금씩 움직인다. */
private fun Pen.extras(mood: Mood, bob: Float) {
    when (mood) {
        Mood.Listen -> {
            line(path { m(110f, 54f); q(115f, 62f, 110f, 70f) }, LeafDark, 3f, 0.6f + 0.4f * bob)
            line(path { m(116f, 47f); q(125f, 62f, 116f, 77f) }, LeafDark, 3f, 0.2f + 0.4f * bob)
        }
        Mood.Think -> {
            oval(98f, 22f, 13f, 13f, Color.White)
            ring(98f, 22f, 13f, Color(0xFFD5DED8), 1.5f)
            listOf(92f, 98f, 104f).forEachIndexed { i, x -> oval(x, if (i == (bob * 2.99f).toInt()) 20f else 22f, 2.2f, 2.2f, LeafDark) }
            oval(86f, 38f, 3f, 3f, Color.White)
            ring(86f, 38f, 3f, Color(0xFFD5DED8), 1.2f)
        }
        Mood.Sleep -> {
            val up = bob * 3f
            val grey = Color(0xFF7C8A83)
            line(path { m(94f, 22f - up); l(101f, 22f - up); l(94f, 30f - up); l(101f, 30f - up) }, grey, 2.2f)
            line(path { m(104f, 6f - up); l(113f, 6f - up); l(104f, 17f - up); l(113f, 17f - up) }, grey, 2.6f)
        }
        Mood.Happy -> {
            fun star(cx: Float, cy: Float, r: Float) = fill(path {
                m(cx, cy - r); l(cx + r * 0.25f, cy - r * 0.25f); l(cx + r, cy); l(cx + r * 0.25f, cy + r * 0.25f)
                l(cx, cy + r); l(cx - r * 0.25f, cy + r * 0.25f); l(cx - r, cy); l(cx - r * 0.25f, cy - r * 0.25f); close()
            }, Star, 0.5f + 0.5f * bob)
            star(104f, 32f, 8f)
            star(16f, 23.5f, 5.5f)
        }
        Mood.Look -> {
            val dx = bob * 2f
            oval(98f + dx, 88f, 10f, 10f, Color.White, 0.7f)
            ring(98f + dx, 88f, 10f, Face, 4f)
            line(path { m(105f + dx, 95f); l(113f + dx, 103f) }, Face, 5f)
        }
        Mood.Idle -> {}
    }
}
