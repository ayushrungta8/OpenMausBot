package com.openmausbot.companion.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import com.openmausbot.companion.R
import com.openmausbot.companion.avatar.AvatarImageRules
import com.openmausbot.companion.core.AvatarCrop
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.Chat

/**
 * An agent's identity image, or its mascot — the port of
 * `ios/App/BotAvatarView.swift`.
 *
 * The image is an app-owned attachment on the paired computer, fetched with this
 * phone's bearer token, so it never goes through a URL-loading composable that
 * could not attach one. Every way that can fail — no URL, the mascot crop, a
 * fetch that did not answer, bytes that would not decode — lands on the same
 * deterministic mascot, because an agent's identity must never become an empty
 * placeholder.
 */
@Composable
internal fun BotAvatar(
    bot: Bot,
    size: Dp,
    state: MausState = MausState.IDLE,
    animated: Boolean = true,
    /**
     * Left null where the name is already beside the face — the row would
     * otherwise be read out twice, which is why [MausAvatar] clears its own
     * semantics. Set it where the face stands alone.
     */
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
) {
    val crop = bot.avatarCrop ?: AvatarCrop.MASCOT
    val path = bot.avatarUrl
    val store = LocalCompanion.current.avatars

    // `BotAvatarView` keys its fetch on the attachment and the crop together, and
    // clears the rendered image whenever either changes. Keying the state itself
    // means a recycled row never paints the previous agent's face for a frame.
    val identity = remember(path, crop) { BotAvatarRules.identity(path, crop) }
    var image by remember(identity) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(identity) { mutableStateOf(false) }

    LaunchedEffect(identity) {
        if (crop == AvatarCrop.MASCOT || path == null) return@LaunchedEffect
        val decoded = store.bitmapFor(bot)
        if (decoded == null) {
            failed = true
            return@LaunchedEffect
        }
        image = decoded
    }

    // `BotAvatarView` puts its accessibility outside the image/mascot branch, so
    // the agent is announced whichever one draws — a missing attachment or a
    // failed fetch must not also cost the avatar its name.
    val named = if (contentDescription == null) {
        modifier
    } else {
        modifier.semantics { this.contentDescription = contentDescription }
    }

    val painted = image
    if (painted != null && AvatarImageRules.usesImage(crop, path, failed)) {
        val bitmap = remember(painted) { painted.asImageBitmap() }
        Image(
            bitmap = bitmap,
            // Named by [named] above; naming it here as well reads it twice.
            contentDescription = null,
            // `.resizable().scaledToFill().frame(size).clipShape(mask)`.
            contentScale = ContentScale.Crop,
            modifier = named.size(size).clip(BotAvatarRules.shape(crop, size)),
        )
    } else {
        val artworkFrame = StudioMascotSheet.frameIndex(bot.mascotBody, bot.color)
        if (artworkFrame != null) {
            StudioMascotAvatar(
                frame = artworkFrame,
                size = size,
                state = state,
                animated = animated,
                modifier = named,
            )
        } else {
            MausAvatar(
                color = bot.color,
                bodyId = bot.mascotBody,
                size = size,
                state = state,
                animated = animated,
                modifier = named,
            )
        }
    }
}

/** `ChatAvatarView`: a room has no identity image, only the blue mascot. */
@Composable
internal fun ChatAvatar(
    chat: Chat,
    size: Dp,
    state: MausState = MausState.IDLE,
    animated: Boolean = true,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
) {
    when (chat) {
        is Chat.BotChat -> BotAvatar(
            bot = chat.bot,
            size = size,
            state = state,
            animated = animated,
            contentDescription = contentDescription,
            modifier = modifier,
        )
        is Chat.RoomChat -> MausAvatar(
            color = "blue",
            size = size,
            state = state,
            animated = animated,
            modifier = modifier,
        )
    }
}

/**
 * The four-frame 3D mascot sheet shown for the default purple cursor and other
 * exact body-and-colour pairings. Custom colours and shapes keep the live
 * two-dimensional renderer, so a bot's own look is never replaced.
 */
internal object StudioMascotSheet {
    const val FRAME_COUNT: Int = 4

    fun frameIndex(bodyId: String?, color: String): Int? {
        val body = bodyId?.trim()?.takeIf { it.isNotEmpty() } ?: MausBodies.DEFAULT_ID
        val key = color.trim().lowercase()
        return when {
            body == MausBodies.DEFAULT_ID && key == "purple" -> 0
            body == "ghost" && key in setOf("green", "teal", "cyan") -> 1
            body == "flower" && key == "orange" -> 2
            (body == "cat" || body == "obj-cat") && key == "pink" -> 3
            else -> null
        }
    }
}

private class StudioMascotGeometry {
    val comet: Path = Path()
    val comets: MausCometField = MausCometField()
    val pose: MausBodyPose = MausBodyPose()
    val cometBrushes: Array<Brush> by lazy(LazyThreadSafetyMode.NONE) {
        Array(MausComets.colors.size) { index ->
            val palette = MausComets.colors[index]
            Brush.linearGradient(
                colorStops = arrayOf(
                    0f to Color(palette[0]),
                    0.52f to Color(palette[1]),
                    1f to Color(palette[2]).copy(alpha = 0.35f),
                ),
                start = Offset.Zero,
                end = Offset(1f, 0f),
            )
        }
    }
}

@Composable
private fun StudioMascotAvatar(
    frame: Int,
    size: Dp,
    state: MausState,
    animated: Boolean,
    modifier: Modifier = Modifier,
) {
    val image = ImageBitmap.imageResource(R.drawable.maus)
    val engine = remember { MausFaceEngine() }
    val geometry = remember { StudioMascotGeometry() }
    val clock = remember { MausFrameClock() }
    var moving by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(true) }

    LaunchedEffect(animated) {
        val durationScale = coroutineContext[MotionDurationScale]
        snapshotFlow { animated && shown && (durationScale?.scaleFactor ?: 1f) > 0f }
            .collectLatest { live ->
                moving = live
                if (!live) return@collectLatest
                while (true) withFrameNanos(clock.onFrame)
            }
    }

    Canvas(
        modifier = modifier
            .size(size)
            .onGloballyPositioned { shown = !it.boundsInWindow().isEmpty }
            .semantics { },
    ) {
        val now = clock.nanos.longValue
        val live = moving
        engine.setState(state, now)
        if (live) engine.advance(now) else engine.rest()

        val width = this.size.width
        val height = this.size.height
        val centre = Offset(width / 2f, height / 2f)
        val box = MausFaceData.FACE_BOX + MausSilhouette.FACE_MARGIN * 2f
        val fit = min(width, height) / box
        val elapsed = engine.elapsedMillis(now)
        val trail = MausComets.trails[engine.state]
        if (trail != null) {
            geometry.comets.update(trail, elapsed, MausFaceData.FACE_BOX / 2f, MausFaceData.FACE_BOX / 2f)
            withFaceBoxTransform(width, height, box, fit) {
                drawStudioComets(geometry, front = false)
            }
        }

        val pose = geometry.pose
        withTransform({
            if (live) {
                engine.motion.poseAt(elapsed, pose)
                translate(pose.dx * fit, pose.dy * fit)
                rotate(pose.rotationDegrees, centre)
                if (trail != null) scale(trail.bodyScale, trail.bodyScale, centre)
                scale(pose.scale, pose.scale, centre)
                scale(pose.squashX, pose.squashY, Offset(centre.x, height))
            } else if (trail != null) {
                scale(trail.bodyScale, trail.bodyScale, centre)
            }
        }) {
            val frameWidth = image.width / StudioMascotSheet.FRAME_COUNT
            val frameHeight = image.height
            val dstWidth = width.roundToInt().coerceAtLeast(1)
            val dstHeight = (width * frameHeight / frameWidth).roundToInt().coerceAtLeast(1)
            val top = ((height - dstHeight) / 2f).roundToInt()
            drawImage(
                image = image,
                srcOffset = IntOffset(frame * frameWidth, 0),
                srcSize = IntSize(frameWidth, frameHeight),
                dstOffset = IntOffset(0, top),
                dstSize = IntSize(dstWidth, dstHeight),
                filterQuality = FilterQuality.High,
            )
        }

        if (trail != null) {
            withFaceBoxTransform(width, height, box, fit) {
                drawStudioComets(geometry, front = true)
            }
        }
    }
}

private inline fun DrawScope.withFaceBoxTransform(
    width: Float,
    height: Float,
    box: Float,
    fit: Float,
    block: DrawScope.() -> Unit,
) {
    withTransform({
        translate((width - box * fit) / 2f, (height - box * fit) / 2f)
        scale(fit, fit, Offset.Zero)
        translate(MausSilhouette.FACE_MARGIN, MausSilhouette.FACE_MARGIN)
    }) {
        block()
    }
}

private fun DrawScope.drawStudioComets(geometry: StudioMascotGeometry, front: Boolean) {
    val field = geometry.comets
    for (index in 0 until field.count) {
        val piece = field.piece(index)
        if (piece.front != front) continue
        val axisX = piece.gradientEndX - piece.gradientStartX
        val axisY = piece.gradientEndY - piece.gradientStartY
        val span = axisX * axisX + axisY * axisY
        if (span < 1e-6f) continue

        val path = geometry.comet
        path.reset()
        for (point in 0 until piece.points) {
            val offsetX = piece.outline[point * 2] - piece.gradientStartX
            val offsetY = piece.outline[point * 2 + 1] - piece.gradientStartY
            val along = (offsetX * axisX + offsetY * axisY) / span
            val across = (offsetY * axisX - offsetX * axisY) / span
            if (point == 0) path.moveTo(along, across) else path.lineTo(along, across)
        }
        path.close()

        val length = kotlin.math.sqrt(span)
        withTransform({
            translate(piece.gradientStartX, piece.gradientStartY)
            rotate(atan2(axisY, axisX) * (180 / kotlin.math.PI).toFloat(), Offset.Zero)
            scale(length, length, Offset.Zero)
        }) {
            drawPath(path, geometry.cometBrushes[piece.colorIndex])
        }
    }
}

internal object BotAvatarRules {
    /**
     * What `BotAvatarView` keys `.task(id:)` on: the attachment and the crop
     * together, joined the same way, so changing either restarts the fetch and
     * clears whatever the previous identity had painted.
     */
    fun identity(avatarUrl: String?, crop: AvatarCrop): String =
        "${avatarUrl.orEmpty()}|${crop.name.lowercase()}"

    /** The mask each crop wears — `BotAvatarView.mask`. */
    fun shape(crop: AvatarCrop, size: Dp): Shape = when (crop) {
        AvatarCrop.CIRCLE -> CircleShape
        AvatarCrop.ROUNDED -> RoundedCornerShape(
            AvatarImageRules.roundedCornerRadius(size.value).dp,
        )
        AvatarCrop.SQUARE, AvatarCrop.MASCOT -> RectangleShape
    }
}
