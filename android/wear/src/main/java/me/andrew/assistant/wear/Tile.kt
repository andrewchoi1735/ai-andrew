package me.andrew.assistant.wear

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.concurrent.futures.ResolvableFuture
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material3.ColorScheme
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.types.argb
import androidx.wear.protolayout.material3.materialScope
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import me.andrew.assistant.Mood
import me.andrew.assistant.drawPet
import java.io.ByteArrayOutputStream

/** 타일: 마스코트, 다음 일정과 남은 시간, 오늘 걸음, [말하기]. */
class Tile : TileService() {
    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val g = Glance.read(this)
        val talk = ModifiersBuilders.Clickable.Builder().setId("talk").setOnClick(
            ActionBuilders.LaunchAction.Builder().setAndroidActivity(
                ActionBuilders.AndroidActivity.Builder().setPackageName(packageName).setClassName(Main::class.java.name)
                    .addKeyToExtraMapping("talk", ActionBuilders.booleanExtra(true)).build()
            ).build()
        ).build()
        val layout = // 워치의 테마 색(보라)이 아니라 앱의 민트 (Main.kt의 Scheme과 같은 값)
        materialScope(this, req.deviceConfiguration, allowDynamicTheme = false, defaultColorScheme = Mint) {
            primaryLayout(
                titleSlot = { text((if (g.has) g.until() else "AI 앤드류").layoutString, color = colorScheme.primary) },
                mainSlot = {
                    LayoutElementBuilders.Column.Builder()
                        .addContent(LayoutElementBuilders.Image.Builder().setResourceId(PET).setWidth(dp(40f)).setHeight(dp(40f)).build())
                        .addContent(text((if (g.has) "${g.clock} ${g.title}" else "남은 일정 없음").layoutString, typography = Typography.TITLE_MEDIUM, maxLines = 1, color = colorScheme.onSurface))
                        .addContent(text("오늘 ${g.stepsText} 걸음".layoutString, typography = Typography.BODY_SMALL, color = 0xFFBFC7C3.toInt().argb))
                        .build()
                },
                bottomSlot = { textEdgeButton(onClick = talk, labelContent = { text("말하기".layoutString) }) },
            )
        }
        return done(
            TileBuilders.Tile.Builder().setResourcesVersion(VERSION).setFreshnessIntervalMillis(10 * 60_000)
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout)).build()
        )
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        done(ResourceBuilders.Resources.Builder().setVersion(VERSION).addIdToImageMapping(PET, petImage(96)).build())

    private fun <T : Any> done(v: T): ListenableFuture<T> = ResolvableFuture.create<T>().apply { set(v) }

    private companion object {
        const val PET = "pet"
        const val VERSION = "1"
        val Mint = ColorScheme(
            primary = 0xFF6ED3AC.toInt().argb, onPrimary = 0xFF0B3326.toInt().argb,
            primaryContainer = 0xFF1F7F5C.toInt().argb, onPrimaryContainer = 0xFFFFFFFF.toInt().argb,
            onSurface = 0xFFFFFFFF.toInt().argb, onSurfaceVariant = 0xFF6ED3AC.toInt().argb,
        )

        /** 휴대폰과 같은 마스코트를 그림 파일 없이 한 장으로 그린다 (Pet.kt). */
        fun petImage(px: Int): ResourceBuilders.ImageResource {
            val bmp = ImageBitmap(px, px)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bmp), Size(px.toFloat(), px.toFloat())) { drawPet(Mood.Happy) }
            val png = ByteArrayOutputStream().also { bmp.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            return ResourceBuilders.ImageResource.Builder().setInlineResource(
                ResourceBuilders.InlineImageResource.Builder().setData(png).setWidthPx(px).setHeightPx(px)
                    .setFormat(ResourceBuilders.IMAGE_FORMAT_UNDEFINED).build()
            ).build()
        }
    }
}
