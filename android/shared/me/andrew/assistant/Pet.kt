package me.andrew.assistant

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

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
private val HeartPink = Color(0xFFFF7F8E)

/**
 * 머리에 새싹이 난 동글동글한 생물. 120×120 칸에 그린 그림을 [size]로 늘린다.
 * 천천히 숨 쉬고(몸이 조금 납작해졌다 돌아온다) 가끔 눈을 깜빡인다. 그림 파일 없이 직접 그린다.
 * 1초에 24번만 다시 그린다 (`slowClock`, 배터리).
 */
@Composable
fun Pet(mood: Mood, modifier: Modifier = Modifier, size: Dp = 160.dp) {
    val clock = slowClock(24)
    Canvas(modifier.size(size).semantics { contentDescription = mood.label }) {
        Pen(this, this.size.minDimension / 120f).pet(mood, Pose.idle(clock.value))
    }
}

/** 움직이지 않는 한 장 (워치 타일의 그림). */
fun DrawScope.drawPet(mood: Mood) = Pen(this, size.minDimension / 120f).pet(mood, Pose.idle(0))

/** 몸짓 (표정 위에 잠깐 얹는다). */
private enum class Act(val ms: Long, val fast: Boolean = false) {
    None(0), Joy(1100, true), Dizzy(2200, true), Pleased(1800), Yawn(1700), Hop(700, true), Look(2200), Wiggle(1300),
    Walk(1800, true), Fall(420, true), Land(320, true), Wake(800, true), Drag(0, true),
}

/** 다시 붙일 얼굴. null이면 [Mood]의 얼굴. */
private enum class Expr { Joy, Pleased, Dizzy, Yawn, Surprised }

/** 한 순간의 자세. 길이는 120칸 단위. */
private data class Pose(
    val breath: Float, val blink: Float, val bob: Float,
    val sx: Float = 1f, val sy: Float = 1f, val lift: Float = 0f, val tilt: Float = 0f,
    val eyeX: Float = 0f, val eyeY: Float = 0f, val leaf: Float = 0f,
    val expr: Expr? = null, val open: Float = 0f, val spin: Float = 0f, val hearts: Float = -1f,
) {
    companion object {
        /** 숨쉬기(3.2초), 깜빡임(4.5초마다 0.36초), 꾸밈의 흔들림(1.4초). 시각만으로 정해진다. */
        fun idle(ms: Long): Pose {
            val breath = (1f - cos(2f * PI.toFloat() * (ms % 3200) / 3200f)) / 2f
            val c = (ms % 4500) / 4500f
            val blink = if (c > 0.92f) 1f - 0.9f * (1f - abs(c - 0.96f) / 0.04f) else 1f
            val bob = (1f - cos(2f * PI.toFloat() * (ms % 1400) / 1400f)) / 2f
            return Pose(breath, blink, bob)
        }
    }
}

/** 0→1→0 한 번 (점프, 기지개). */
private fun arc(p: Float) = 4f * p * (1f - p)

/**
 * 첫 화면의 마스코트: 만지면 반응하고 혼자 논다.
 * 톡 치면 통 튀며 웃고, 1.5초 안에 네 번 치면 어지러워하고, 좌우로 쓰다듬으면(끌다가 방향을 두 번 바꾸면) 눈을 감고 하트를 띄운다.
 * 끌어서 옮기면 놓은 자리에서 떨어져 통 튄다. 길게 누르면 [onTalk] (말로 묻기).
 * 가만히 두면 4~8초마다 두리번거리기·폴짝·새싹 흔들기·하품·걸어가기 중 하나를 하고, 오래 두면(밤이면 더 빨리) 존다. 깨우면 놀란다.
 * [mood]가 Idle이 아니면(듣는 중, 맥에 닿지 않아 졸음) 혼자 놀지 않는다. 움직이는 동안만 1초에 60번, 평소에는 24번 그린다.
 */
@Composable
fun LivelyPet(mood: Mood, size: Dp, onTalk: () -> Unit, modifier: Modifier = Modifier, night: Boolean = false, hello: Boolean = true) {
    var act by remember { mutableStateOf(Act.None) }
    val clock = slowClock(if (act.fast) 60 else 24)
    var at by remember { mutableLongStateOf(0L) }
    var asleep by remember { mutableStateOf(false) }
    var touched by remember { mutableLongStateOf(0L) }
    var x by remember { mutableFloatStateOf(0f) }
    var y by remember { mutableFloatStateOf(0f) }
    var fromX by remember { mutableFloatStateOf(0f) }
    var toX by remember { mutableFloatStateOf(0f) }
    var fromY by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableFloatStateOf(0f) }
    val taps = remember { ArrayDeque<Long>() }
    val haptic = LocalHapticFeedback.current
    val talk by rememberUpdatedState(onTalk)
    val moodNow by rememberUpdatedState(mood)
    val px = with(LocalDensity.current) { size.toPx() }
    val maxX = ((width - px) / 2f).coerceAtLeast(0f)

    fun start(a: Act) { act = a; at = clock.value }
    fun progress(now: Long) = if (act.ms == 0L) 0f else ((now - at).toFloat() / act.ms).coerceIn(0f, 1f)
    fun tap() {
        val now = clock.value
        touched = now
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (asleep) { asleep = false; start(Act.Wake); return }
        taps.addLast(now)
        while (taps.isNotEmpty() && now - taps.first() > 1500) taps.removeFirst()
        if (taps.size >= 4) { taps.clear(); start(Act.Dizzy) } else if (act != Act.Dizzy) start(Act.Joy)
    }

    // 몸짓이 끝나면 돌아온다. 걷기는 도착한 자리에, 떨어지기는 통 튀기로 이어진다
    LaunchedEffect(act, at) {
        if (act == Act.None || act == Act.Drag) return@LaunchedEffect
        delay(act.ms)
        when (act) {
            Act.Walk -> { x = toX; start(Act.None) }
            Act.Fall -> { y = 0f; start(Act.Land) }
            else -> start(Act.None)
        }
    }
    // 혼자 놀기와 졸기
    LaunchedEffect(Unit) {
        if (hello) { delay(450); start(Act.Joy) }
        while (true) {
            delay(Random.nextLong(4000, 8000))
            if (act != Act.None || moodNow != Mood.Idle || asleep) continue
            if (clock.value - touched > (if (night) 20_000 else 45_000)) { asleep = true; continue }
            val choices = buildList {
                repeat(3) { add(Act.Look) }; repeat(2) { add(Act.Hop) }; repeat(2) { add(Act.Wiggle) }
                repeat(if (night) 3 else 1) { add(Act.Yawn) }
                if (maxX > px * 0.15f) repeat(3) { add(Act.Walk) }
            }
            val next = choices.random()
            if (next == Act.Walk) {
                fromX = x
                // 지금 자리에서 적어도 몸 반 개만큼 떨어진 곳으로
                toX = generateSequence { Random.nextFloat() * 2f * maxX - maxX }.first { abs(it - x) > minOf(px * 0.5f, maxX * 0.6f) }
            }
            start(next)
        }
    }

    val shown = if (asleep && mood == Mood.Idle) Mood.Sleep else mood
    Box(
        modifier.fillMaxWidth().height(size).onSizeChanged { width = it.width.toFloat() },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            Modifier
                .size(size)
                .offset {
                    val p = progress(clock.value)
                    val ox = if (act == Act.Walk) fromX + (toX - fromX) * (1f - cos(PI.toFloat() * p)) / 2f else x
                    val oy = if (act == Act.Fall) fromY * (1f - p * p) else y
                    IntOffset(ox.roundToInt(), oy.roundToInt())
                }
                .semantics {
                    contentDescription = shown.label
                    onClick("마스코트 쓰다듬기") { tap(); true }
                    onLongClick("말로 묻기") { talk(); true }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { tap() },
                        onLongPress = {
                            touched = clock.value
                            asleep = false
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            start(Act.None)
                            talk()
                        },
                    )
                }
                .pointerInput(maxX) {
                    // 방향이 바뀐 횟수. 0.8초 안에 이어서 끌면(좌우로 빠르게 쓰다듬기) 앞의 끌기와 이어 센다
                    var flips = 0
                    var sign = 0
                    var ended = -10_000L
                    detectDragGestures(
                        onDragStart = {
                            touched = clock.value
                            asleep = false
                            if (clock.value - ended > 800) { flips = 0; sign = 0 }
                            if (act != Act.Pleased) start(Act.Drag)
                        },
                        onDragEnd = {
                            touched = clock.value
                            ended = clock.value
                            when {
                                act == Act.Pleased -> {}
                                y < -8f -> { fromY = y; y = 0f; start(Act.Fall) }
                                else -> start(Act.Land)
                            }
                        },
                        onDragCancel = { y = 0f; start(Act.None) },
                    ) { change, amount ->
                        change.consume()
                        touched = clock.value
                        val s = if (amount.x > 2f) 1 else if (amount.x < -2f) -1 else 0
                        if (s != 0 && sign != 0 && s != sign) flips++
                        if (s != 0) sign = s
                        if (flips >= 2) {
                            // 쓰다듬기: 옮기지 않고 기뻐한다. 계속 쓰다듬으면 이어진다
                            if (act != Act.Pleased || clock.value - at > 1200) start(Act.Pleased)
                        } else if (act == Act.Drag) {
                            x = (x + amount.x).coerceIn(-maxX, maxX)
                            y = (y + amount.y).coerceIn(-px * 0.9f, 0f)
                        }
                    }
                },
        ) {
            val now = clock.value
            val base = Pose.idle(now)
            val p = progress(now)
            val pose = when (act) {
                Act.Joy -> {
                    val q = (p / 0.45f).coerceAtMost(1f)
                    val land = if (p in 0.45f..0.65f) sin(PI.toFloat() * (p - 0.45f) / 0.2f) else 0f
                    base.copy(lift = 18f * arc(q) * (if (p < 0.45f) 1f else 0f), sx = 1f + 0.08f * land, sy = 1f - 0.08f * land, expr = Expr.Joy)
                }
                Act.Dizzy -> base.copy(tilt = 9f * sin(now / 110f), expr = Expr.Dizzy, spin = now / 3f)
                Act.Pleased -> base.copy(tilt = 4f * sin(now / 260f), expr = Expr.Pleased, hearts = ((now - at) % 1200) / 1200f, leaf = 8f * sin(now / 140f))
                Act.Yawn -> base.copy(expr = Expr.Yawn, open = sin(PI.toFloat() * p), sy = 1f + 0.05f * sin(PI.toFloat() * p), sx = 1f - 0.03f * sin(PI.toFloat() * p))
                Act.Hop -> base.copy(lift = 10f * arc(p))
                Act.Look -> base.copy(eyeX = -5f * sin(2f * PI.toFloat() * p), eyeY = -1f)
                Act.Wiggle -> base.copy(leaf = 20f * sin(p * 6f * PI.toFloat()) * (1f - p))
                Act.Walk -> {
                    val step = abs(sin(p * PI.toFloat() * 6f))
                    base.copy(lift = 6f * step, tilt = 4f * sin(p * PI.toFloat() * 6f), eyeX = if (toX > fromX) 3f else -3f)
                }
                Act.Fall -> base.copy(expr = Expr.Surprised, sy = 1.05f, sx = 0.97f)
                Act.Land -> { val s = sin(PI.toFloat() * p); base.copy(sx = 1f + 0.12f * s, sy = 1f - 0.12f * s) }
                Act.Wake -> base.copy(expr = Expr.Surprised, lift = 8f * arc(p))
                Act.Drag -> base.copy(expr = Expr.Surprised, sy = 1.04f, sx = 0.97f, tilt = (x / px) * 6f)
                Act.None -> base
            }
            Pen(this, this.size.minDimension / 120f).pet(shown, pose)
        }
    }
}

/** 몸 전체. 그림자, 몸(숨쉬기와 몸짓), 새싹, 볼, 얼굴, 꾸밈. */
private fun Pen.pet(mood: Mood, pose: Pose) {
    oval(60f, 111f, 30f * (1f - pose.lift / 60f), 4.5f, Color(0xFF1F3D32), 0.10f * (1f - pose.lift / 40f).coerceAtLeast(0.3f))
    scope.translate(0f, -pose.lift * u) {
        scope.rotate(pose.tilt, pivot = p(60f, 106f)) {
            scope.scale((1f + 0.03f * pose.breath) * pose.sx, (1f - 0.03f * pose.breath) * pose.sy, pivot = p(60f, 106f)) {
                drawPath(path { m(60f, 20f); c(89f, 20f, 106f, 42f, 106f, 68f); c(106f, 94f, 87f, 106f, 60f, 106f); c(33f, 106f, 14f, 94f, 14f, 68f); c(14f, 42f, 31f, 20f, 60f, 20f); close() }, Body)
                oval(60f, 84f, 27f, 16f, Color.White, 0.38f)
                rotate(-30f, pivot = p(40f, 44f)) { oval(40f, 44f, 9f, 5f, Color.White, 0.45f) }
                rotate(pose.leaf, pivot = p(60f, 21f)) {
                    drawPath(path { m(60f, 21f); c(59f, 14f, 55f, 9f, 47f, 8f); c(48f, 15f, 53f, 19f, 60f, 21f); close() }, LeafDark)
                    drawPath(path { m(60f, 21f); c(61f, 13f, 66f, 8f, 75f, 7f); c(74f, 15f, 68f, 19f, 60f, 21f); close() }, LeafLight)
                }
                val blush = if (pose.expr == Expr.Pleased || pose.expr == Expr.Joy) 1f else 0.75f
                oval(37f, 74f, 6.5f, 3.8f, Cheek, blush)
                oval(83f, 74f, 6.5f, 3.8f, Cheek, blush)
                if (pose.expr != null) expr(pose) else face(mood, pose)
            }
        }
        when (pose.expr) {
            Expr.Joy -> extras(Mood.Happy, pose.bob)
            Expr.Pleased -> hearts(pose.hearts)
            Expr.Dizzy -> dizzy(pose.spin)
            null -> extras(mood, pose.bob)
            else -> {}
        }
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

/** 눈과 입. 몸과 함께 숨 쉰다. 두리번거릴 때는 [Pose.eyeX]만큼 본다. */
private fun Pen.face(mood: Mood, pose: Pose) {
    when (mood) {
        Mood.Happy -> happyFace()
        Mood.Sleep -> {
            line(path { m(40f, 62f); q(46f, 67f, 52f, 62f) }, Face, 3.2f)
            line(path { m(68f, 62f); q(74f, 67f, 80f, 62f) }, Face, 3.2f)
            oval(60f, 75f, 2.6f, 2.2f, Face)
        }
        else -> {
            // 뜬 눈: 생각할 때는 위를, 살펴볼 때는 옆을 본다
            val dx = pose.eyeX + when (mood) { Mood.Look -> 4f; Mood.Think -> -3f; else -> 0f }
            val dy = pose.eyeY + if (mood == Mood.Think) -5f else 0f
            eyes(dx, dy, pose.blink)
            when (mood) {
                Mood.Listen -> oval(60f, 75f, 3.6f, 4.2f, Face)
                Mood.Think -> line(path { m(55f, 75f); q(60f, 73f, 66f, 74f) }, Face, 3f)
                else -> line(path { m(54f, 72f); q(60f, 78f, 66f, 72f) }, Face, 3f)
            }
        }
    }
}

private fun Pen.eyes(dx: Float, dy: Float, blink: Float, big: Float = 1f) {
    oval(46f + dx, 62f + dy, 5.2f * big, 7f * blink * big, Face)
    oval(74f + dx, 62f + dy, 5.2f * big, 7f * blink * big, Face)
    if (blink > 0.6f) {
        oval(47.8f + dx, 59.2f + dy, 1.8f * big, 1.8f * big, Color.White)
        oval(75.8f + dx, 59.2f + dy, 1.8f * big, 1.8f * big, Color.White)
    }
}

private fun Pen.happyFace() {
    line(path { m(40f, 63f); q(46f, 55f, 52f, 63f) }, Face, 3.4f)
    line(path { m(68f, 63f); q(74f, 55f, 80f, 63f) }, Face, 3.4f)
    fill(path { m(52f, 71f); q(60f, 83f, 68f, 71f); close() }, Face)
    fill(path { m(56f, 76f); q(60f, 80f, 64f, 76f); q(60f, 74f, 56f, 76f); close() }, Color(0xFFFF8C7E))
}

/** 몸짓의 얼굴: 웃음, 흐뭇함(눈을 감고 살짝 웃음), 어지러움(빙글빙글 눈), 하품, 놀람. */
private fun Pen.expr(pose: Pose) {
    when (pose.expr) {
        Expr.Joy -> happyFace()
        Expr.Pleased -> {
            line(path { m(40f, 62f); q(46f, 56f, 52f, 62f) }, Face, 3.2f)
            line(path { m(68f, 62f); q(74f, 56f, 80f, 62f) }, Face, 3.2f)
            line(path { m(53f, 72f); q(60f, 79f, 67f, 72f) }, Face, 3f)
        }
        Expr.Dizzy -> {
            for (cx in listOf(46f, 74f)) {
                line(path {
                    // 바깥에서 안으로 도는 소용돌이
                    for (i in 0..18) {
                        val a = i * 0.7f + pose.spin / 40f * (if (cx < 60f) 1f else -1f)
                        val r = 6.5f * (1f - i / 20f)
                        val px = cx + r * cos(a); val py = 62f + r * sin(a)
                        if (i == 0) m(px, py) else l(px, py)
                    }
                }, Face, 2.2f)
            }
            line(path { m(52f, 75f); q(56f, 71f, 60f, 75f); q(64f, 79f, 68f, 75f) }, Face, 2.8f)
        }
        Expr.Yawn -> {
            line(path { m(40f, 62f); q(46f, 66f, 52f, 62f) }, Face, 3.2f)
            line(path { m(68f, 62f); q(74f, 66f, 80f, 62f) }, Face, 3.2f)
            oval(60f, 76f, 4f + 2f * pose.open, 2f + 6f * pose.open, Face)
            oval(60f, 79f + 2f * pose.open, 2.5f + pose.open, 1f + 2f * pose.open, Color(0xFFFF8C7E))
        }
        Expr.Surprised -> {
            eyes(0f, -1f, 1f, big = 1.15f)
            oval(60f, 76f, 3f, 3.6f, Face)
        }
        null -> {}
    }
}

/** 쓰다듬을 때 머리 위로 떠오르는 하트 둘. [t]는 0~1. */
private fun Pen.hearts(t: Float) {
    if (t < 0f) return
    fun heart(cx: Float, cy: Float, r: Float, alpha: Float) = fill(path {
        m(cx, cy + r); c(cx - r * 1.6f, cy - r * 0.2f, cx - r * 0.6f, cy - r * 1.4f, cx, cy - r * 0.5f)
        c(cx + r * 0.6f, cy - r * 1.4f, cx + r * 1.6f, cy - r * 0.2f, cx, cy + r); close()
    }, HeartPink, alpha)
    heart(96f, 30f - 16f * t, 6f, 1f - t)
    val t2 = (t + 0.5f) % 1f
    heart(22f, 34f - 16f * t2, 4.5f, 1f - t2)
}

/** 어지러울 때 머리 둘레를 도는 별 셋. */
private fun Pen.dizzy(spin: Float) {
    for (i in 0..2) {
        val a = spin / 60f + i * 2.094f
        val cx = 60f + 30f * cos(a); val cy = 16f + 7f * sin(a)
        fill(path {
            val r = 4.5f
            m(cx, cy - r); l(cx + r * 0.3f, cy - r * 0.3f); l(cx + r, cy); l(cx + r * 0.3f, cy + r * 0.3f)
            l(cx, cy + r); l(cx - r * 0.3f, cy + r * 0.3f); l(cx - r, cy); l(cx - r * 0.3f, cy - r * 0.3f); close()
        }, Star)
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
