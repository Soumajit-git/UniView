package com.example.uniview.ui.viewer.renderers

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.abs

@Composable
internal fun ZoomableDocumentViewport(
    modifier: Modifier = Modifier,
    minScale: Float = 1f,
    maxScale: Float = 4f,
    onScaleChanged: (Float) -> Unit = {},
    overlayContent: (@Composable BoxScope.(scale: Float) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    var scale by rememberSaveable { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(scale) {
        onScaleChanged(scale)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(minScale, maxScale) {
                val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
                val doubleTapSlop = (viewConfiguration.touchSlop * 5f).coerceAtLeast(100f)
                var lastTapTime = 0L
                var lastTapPos = Offset.Unspecified
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downPos = down.position
                    var moved = false
                    var multiTouch = false
                    var upPos = downPos
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size > 1) {
                            multiTouch = true
                        }
                        event.changes.firstOrNull { it.id == down.id }?.let { ch ->
                            if ((ch.position - downPos).getDistance() > viewConfiguration.touchSlop) {
                                moved = true
                            }
                            upPos = ch.position
                        }
                        if (pressed.isEmpty()) break
                    }
                    if (!moved && !multiTouch) {
                        val now = System.currentTimeMillis()
                        if (lastTapPos != Offset.Unspecified &&
                            now - lastTapTime <= doubleTapTimeout &&
                            (upPos - lastTapPos).getDistance() <= doubleTapSlop
                        ) {
                            lastTapTime = 0L
                            lastTapPos = Offset.Unspecified
                            if (scale > 1.15f) {
                                scale = 1f
                                panX = 0f
                                panY = 0f
                            } else {
                                val viewportWidthPx = size.width.toFloat()
                                val viewportHeightPx = size.height.toFloat()
                                val center = Offset(viewportWidthPx / 2f, viewportHeightPx / 2f)
                                val targetScale = 2.1f.coerceIn(minScale, maxScale)
                                val focalFromCenter = upPos - center
                                val maxPanX = (viewportWidthPx * (targetScale - 1f)) / 2f
                                val maxPanY = (viewportHeightPx * (targetScale - 1f)) / 2f
                                scale = targetScale
                                panX = (focalFromCenter.x * (1f - targetScale)).coerceIn(-maxPanX, maxPanX)
                                panY = (focalFromCenter.y * (1f - targetScale)).coerceIn(-maxPanY, maxPanY)
                            }
                        } else {
                            lastTapTime = now
                            lastTapPos = upPos
                        }
                    }
                }
            }
            .pointerInput(minScale, maxScale) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var zoomGesture = false
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        val viewportWidthPx = size.width.toFloat()
                        val viewportHeightPx = size.height.toFloat()
                        val center = Offset(viewportWidthPx / 2f, viewportHeightPx / 2f)
                        if (pointerCount >= 2) {
                            zoomGesture = true
                            val oldScale = scale
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newScale = (oldScale * zoomChange).coerceIn(minScale, maxScale)
                            scale = newScale
                            if (newScale > 1.01f) {
                                val centroid = event.calculateCentroid(useCurrent = true)
                                val focalFromCenter = if (centroid != Offset.Unspecified) {
                                    centroid - center
                                } else {
                                    Offset.Zero
                                }
                                val ratio = if (oldScale > 0f) newScale / oldScale else 1f
                                val maxPanX = (viewportWidthPx * (newScale - 1f)) / 2f
                                val maxPanY = (viewportHeightPx * (newScale - 1f)) / 2f
                                val targetX = panX * ratio + focalFromCenter.x * (1f - ratio) + panChange.x
                                val targetY = panY * ratio + focalFromCenter.y * (1f - ratio) + panChange.y
                                panX = targetX.coerceIn(-maxPanX, maxPanX)
                                panY = targetY.coerceIn(-maxPanY, maxPanY)
                            } else {
                                panX = 0f
                                panY = 0f
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (pointerCount == 1 && scale > 1.05f && !zoomGesture) {
                            val panChange = event.calculatePan()
                            if (abs(panChange.x) > 0.5f || abs(panChange.y) > 0.5f) {
                                val maxPanX = (viewportWidthPx * (scale - 1f)) / 2f
                                val maxPanY = (viewportHeightPx * (scale - 1f)) / 2f
                                val nextX = (panX + panChange.x).coerceIn(-maxPanX, maxPanX)
                                val nextY = (panY + panChange.y).coerceIn(-maxPanY, maxPanY)
                                val changed = nextX != panX || nextY != panY
                                panX = nextX
                                panY = nextY
                                if (changed) {
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = panX
                    translationY = panY
                }
        ) {
            content()
        }
        if (overlayContent != null) {
            ZoomOverlayContainer(
                scaleProvider = { scale },
                overlayContent = overlayContent
            )
        }
    }
}

@Composable
private fun BoxScope.ZoomOverlayContainer(
    scaleProvider: () -> Float,
    overlayContent: @Composable BoxScope.(scale: Float) -> Unit
) {
    Box(modifier = Modifier.matchParentSize()) {
        overlayContent(scaleProvider())
    }
}
