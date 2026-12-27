package com.otium.lab.scanner.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.otium.lab.scanner.model.NormalizedQuad

@Composable
fun DocumentCropOverlay(
    quad: NormalizedQuad,
    imageWidth: Int,
    imageHeight: Int,
    primaryColor: Color,
    onQuadChange: (NormalizedQuad) -> Unit,
    modifier: Modifier = Modifier,
    previewBitmap: Bitmap? = null
) {
    var activeHandle by remember { mutableIntStateOf(-1) }
    val currentQuad by rememberUpdatedState(quad)

    Canvas(
        modifier = modifier.fillMaxSize().pointerInput(imageWidth, imageHeight) {
            detectDragGestures(
                onDragStart = { touchOffset ->
                    val (offsetX, offsetY, dispW, dispH) = calculateBounds(size.width, size.height, imageWidth, imageHeight)
                    val pts = listOf(
                        toScreen(currentQuad.topLeft, offsetX, offsetY, dispW, dispH),
                        toScreen(currentQuad.topRight, offsetX, offsetY, dispW, dispH),
                        toScreen(currentQuad.bottomRight, offsetX, offsetY, dispW, dispH),
                        toScreen(currentQuad.bottomLeft, offsetX, offsetY, dispW, dispH)
                    )
                    val cornerHit = pts.indexOfFirst { (it - touchOffset).getDistance() <= 36.dp.toPx() }
                    if (cornerHit != -1) {
                        activeHandle = cornerHit
                    } else {
                        val mids = listOf(
                            Offset((pts[0].x + pts[1].x) / 2f, (pts[0].y + pts[1].y) / 2f),
                            Offset((pts[1].x + pts[2].x) / 2f, (pts[1].y + pts[2].y) / 2f),
                            Offset((pts[2].x + pts[3].x) / 2f, (pts[2].y + pts[3].y) / 2f),
                            Offset((pts[3].x + pts[0].x) / 2f, (pts[3].y + pts[0].y) / 2f)
                        )
                        val midHit = mids.indexOfFirst { (it - touchOffset).getDistance() <= 34.dp.toPx() }
                        activeHandle = if (midHit != -1) 4 + midHit else -1
                    }
                },
                onDrag = { change, dragAmount ->
                    if (activeHandle != -1) {
                        change.consume()
                        val (_, _, dispW, dispH) = calculateBounds(size.width, size.height, imageWidth, imageHeight)
                        if (dispW > 0 && dispH > 0) {
                            val dx = dragAmount.x / dispW
                            val dy = dragAmount.y / dispH
                            val q = currentQuad
                            onQuadChange(
                                when (activeHandle) {
                                    0 -> q.copy(topLeft = Offset((q.topLeft.x + dx).coerceIn(0f, 1f), (q.topLeft.y + dy).coerceIn(0f, 1f)))
                                    1 -> q.copy(topRight = Offset((q.topRight.x + dx).coerceIn(0f, 1f), (q.topRight.y + dy).coerceIn(0f, 1f)))
                                    2 -> q.copy(bottomRight = Offset((q.bottomRight.x + dx).coerceIn(0f, 1f), (q.bottomRight.y + dy).coerceIn(0f, 1f)))
                                    3 -> q.copy(bottomLeft = Offset((q.bottomLeft.x + dx).coerceIn(0f, 1f), (q.bottomLeft.y + dy).coerceIn(0f, 1f)))
                                    4 -> q.copy(
                                        topLeft = Offset((q.topLeft.x + dx).coerceIn(0f, 1f), (q.topLeft.y + dy).coerceIn(0f, 1f)),
                                        topRight = Offset((q.topRight.x + dx).coerceIn(0f, 1f), (q.topRight.y + dy).coerceIn(0f, 1f))
                                    )
                                    5 -> q.copy(
                                        topRight = Offset((q.topRight.x + dx).coerceIn(0f, 1f), (q.topRight.y + dy).coerceIn(0f, 1f)),
                                        bottomRight = Offset((q.bottomRight.x + dx).coerceIn(0f, 1f), (q.bottomRight.y + dy).coerceIn(0f, 1f))
                                    )
                                    6 -> q.copy(
                                        bottomRight = Offset((q.bottomRight.x + dx).coerceIn(0f, 1f), (q.bottomRight.y + dy).coerceIn(0f, 1f)),
                                        bottomLeft = Offset((q.bottomLeft.x + dx).coerceIn(0f, 1f), (q.bottomLeft.y + dy).coerceIn(0f, 1f))
                                    )
                                    else -> q.copy(
                                        bottomLeft = Offset((q.bottomLeft.x + dx).coerceIn(0f, 1f), (q.bottomLeft.y + dy).coerceIn(0f, 1f)),
                                        topLeft = Offset((q.topLeft.x + dx).coerceIn(0f, 1f), (q.topLeft.y + dy).coerceIn(0f, 1f))
                                    )
                                }
                            )
                        }
                    }
                },
                onDragEnd = { activeHandle = -1 },
                onDragCancel = { activeHandle = -1 }
            )
        }
    ) {
        val (offsetX, offsetY, dispW, dispH) = calculateBounds(size.width.toInt(), size.height.toInt(), imageWidth, imageHeight)
        if (dispW <= 0 || dispH <= 0) return@Canvas

        val pts = listOf(
            toScreen(quad.topLeft, offsetX, offsetY, dispW, dispH),
            toScreen(quad.topRight, offsetX, offsetY, dispW, dispH),
            toScreen(quad.bottomRight, offsetX, offsetY, dispW, dispH),
            toScreen(quad.bottomLeft, offsetX, offsetY, dispW, dispH)
        )

        val accentColor = if (quad.isValid()) primaryColor else Color(0xFFEF4444)

        val polyPath = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (i in 1..3) lineTo(pts[i].x, pts[i].y)
            close()
        }
        drawPath(polyPath, color = accentColor, style = Stroke(width = 3.dp.toPx()))

        // Draw edge midpoint handles (top=4, right=5, bottom=6, left=7)
        val midPairs = listOf(0 to 1, 1 to 2, 2 to 3, 3 to 0)
        midPairs.forEachIndexed { edgeIdx, (aIdx, bIdx) ->
            val a = pts[aIdx]
            val b = pts[bIdx]
            val mid = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = kotlin.math.hypot(dx, dy).coerceAtLeast(1f)
            val halfBar = (if (activeHandle == 4 + edgeIdx) 15.dp else 11.dp).toPx()
            val ux = dx / len
            val uy = dy / len
            val start = Offset(mid.x - ux * halfBar, mid.y - uy * halfBar)
            val end = Offset(mid.x + ux * halfBar, mid.y + uy * halfBar)
            drawLine(color = Color.Black.copy(alpha = 0.45f), start = start, end = end, strokeWidth = 8.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(color = Color.White, start = start, end = end, strokeWidth = 5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(color = accentColor, start = start, end = end, strokeWidth = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }

        val handleRadius = 11.dp.toPx()
        pts.forEachIndexed { index, pt ->
            val isSelected = index == activeHandle
            val r = if (isSelected) handleRadius * 1.25f else handleRadius
            drawCircle(color = Color.Black.copy(alpha = 0.35f), radius = r, center = pt)
            drawCircle(color = Color.White, radius = r, center = pt, style = Stroke(width = 2.5.dp.toPx()))
            drawCircle(color = accentColor, radius = 3.dp.toPx(), center = pt)
        }

        if (activeHandle in 0..3 && previewBitmap != null && !previewBitmap.isRecycled) {
            val activePt = pts[activeHandle]
            val loupeRadius = 46.dp.toPx()
            val loupeX = activePt.x.coerceIn(loupeRadius + 12f, size.width - loupeRadius - 12f)
            val loupeY = if (activePt.y - 88.dp.toPx() > loupeRadius + 12f) activePt.y - 88.dp.toPx() else activePt.y + 88.dp.toPx()
            val loupeCenter = Offset(loupeX, loupeY)

            val norm = when (activeHandle) { 0 -> quad.topLeft; 1 -> quad.topRight; 2 -> quad.bottomRight; else -> quad.bottomLeft }
            val boxHalf = (previewBitmap.width * 0.08f).toInt().coerceIn(24, 72)
            val cropLeft = ((norm.x * previewBitmap.width).toInt() - boxHalf).coerceIn(0, (previewBitmap.width - boxHalf * 2).coerceAtLeast(0))
            val cropTop = ((norm.y * previewBitmap.height).toInt() - boxHalf).coerceIn(0, (previewBitmap.height - boxHalf * 2).coerceAtLeast(0))
            val cropW = (boxHalf * 2).coerceAtMost(previewBitmap.width - cropLeft)
            val cropH = (boxHalf * 2).coerceAtMost(previewBitmap.height - cropTop)

            if (cropW > 0 && cropH > 0) {
                val imgBitmap = previewBitmap.asImageBitmap()
                drawContext.canvas.save()
                drawContext.canvas.clipPath(Path().apply { addOval(Rect(loupeCenter, loupeRadius)) })
                drawImage(
                    image = imgBitmap,
                    srcOffset = IntOffset(cropLeft, cropTop),
                    srcSize = IntSize(cropW, cropH),
                    dstOffset = IntOffset((loupeCenter.x - loupeRadius).toInt(), (loupeCenter.y - loupeRadius).toInt()),
                    dstSize = IntSize((loupeRadius * 2).toInt(), (loupeRadius * 2).toInt())
                )
                drawContext.canvas.restore()
            }

            drawCircle(color = Color.White, radius = loupeRadius, center = loupeCenter, style = Stroke(width = 3.dp.toPx()))
            drawCircle(color = primaryColor, radius = loupeRadius - 2.dp.toPx(), center = loupeCenter, style = Stroke(width = 1.5.dp.toPx()))
            drawLine(color = primaryColor, start = Offset(loupeCenter.x - 10.dp.toPx(), loupeCenter.y), end = Offset(loupeCenter.x + 10.dp.toPx(), loupeCenter.y), strokeWidth = 2.dp.toPx())
            drawLine(color = primaryColor, start = Offset(loupeCenter.x, loupeCenter.y - 10.dp.toPx()), end = Offset(loupeCenter.x, loupeCenter.y + 10.dp.toPx()), strokeWidth = 2.dp.toPx())
        }
    }
}

private fun calculateBounds(boxW: Int, boxH: Int, imgW: Int, imgH: Int): FloatArray {
    if (imgW <= 0 || imgH <= 0) return floatArrayOf(0f, 0f, 0f, 0f)
    val scale = minOf(boxW.toFloat() / imgW.toFloat(), boxH.toFloat() / imgH.toFloat())
    val dispW = imgW * scale
    val dispH = imgH * scale
    return floatArrayOf((boxW - dispW) / 2f, (boxH - dispH) / 2f, dispW, dispH)
}

private fun toScreen(norm: Offset, ox: Float, oy: Float, dw: Float, dh: Float): Offset = Offset(ox + norm.x * dw, oy + norm.y * dh)
