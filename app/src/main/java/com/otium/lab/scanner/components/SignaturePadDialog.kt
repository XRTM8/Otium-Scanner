package com.otium.lab.scanner.components

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.otium.lab.scanner.store.SignatureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@Composable
fun SignaturePadDialog(
    onConfirm: (Bitmap) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val signatureStore = remember { SignatureStore(context) }
    var savedFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var selectedColor by remember { mutableStateOf(Color(0xFF0F172A)) }
    var canvasWidth by remember { mutableIntStateOf(600) }
    var canvasHeight by remember { mutableIntStateOf(260) }

    LaunchedEffect(signatureStore) {
        savedFiles = withContext(Dispatchers.IO) { signatureStore.listSignatures() }
    }

    val inkColors = listOf(
        Color(0xFF0F172A), // Ink Black
        Color(0xFF1D4ED8), // Royal Blue
        Color(0xFFB91C1C)  // Stamp Red
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("التوقيع الإلكتروني", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (savedFiles.isNotEmpty()) {
                    Text("التوقيعات المحفوظة (اضغط للاختيار):", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(savedFiles, key = { it.absolutePath }) { file ->
                            val bmp by produceState<Bitmap?>(null, file) {
                                value = withContext(Dispatchers.IO) { signatureStore.loadBitmap(file) }
                            }
                            if (bmp != null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color.White)
                                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                                        .clickable { onConfirm(bmp!!) }
                                ) {
                                    Image(
                                        bitmap = bmp!!.asImageBitmap(),
                                        contentDescription = "توقيع محفوظ",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.size(width = 80.dp, height = 48.dp).padding(4.dp)
                                    )
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                val updated = withContext(Dispatchers.IO) {
                                                    signatureStore.deleteSignature(file)
                                                    signatureStore.listSignatures()
                                                }
                                                savedFiles = updated
                                            }
                                        },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "حذف", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                Text("أو ارسم توقيعاً جديداً:", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("لون الحبر:", fontSize = 12.sp)
                    inkColors.forEach { c ->
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable { selectedColor = c },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(c)
                                    .border(
                                        width = if (selectedColor == c) 3.dp else 1.dp,
                                        color = if (selectedColor == c) MaterialTheme.colorScheme.primary else Color.Gray,
                                        shape = CircleShape
                                    )
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                canvasWidth = size.width.coerceAtLeast(1)
                                canvasHeight = size.height.coerceAtLeast(1)
                                detectDragGestures(
                                    onDragStart = { offset -> currentStroke = listOf(offset) },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        currentStroke = currentStroke + change.position
                                    },
                                    onDragEnd = {
                                        if (currentStroke.size > 1) strokes.add(currentStroke)
                                        currentStroke = emptyList()
                                    },
                                    onDragCancel = { currentStroke = emptyList() }
                                )
                            }
                    ) {
                        val strokeStyle = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        (strokes + listOf(currentStroke)).forEach { pts ->
                            if (pts.size > 1) {
                                val p = Path().apply {
                                    moveTo(pts.first().x, pts.first().y)
                                    pts.drop(1).forEach { lineTo(it.x, it.y) }
                                }
                                drawPath(p, color = selectedColor, style = strokeStyle)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = strokes.isNotEmpty(),
                onClick = {
                    val bmp = renderSignatureBitmap(strokes, canvasWidth, canvasHeight, selectedColor.toArgb())
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            runCatching { signatureStore.saveSignature(bmp) }
                        }
                        onConfirm(bmp)
                    }
                }
            ) { Text("حفظ ووضع على الصفحة") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { strokes.clear(); currentStroke = emptyList() }) {
                    Text("مسح")
                }
                TextButton(onClick = onDismiss) {
                    Text("إلغاء")
                }
            }
        },
        shape = RoundedCornerShape(20.dp)
    )
}

private fun renderSignatureBitmap(
    strokes: List<List<Offset>>,
    width: Int,
    height: Int,
    colorArgb: Int
): Bitmap {
    val bmp = Bitmap.createBitmap(width.coerceAtLeast(100), height.coerceAtLeast(60), Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)
    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = colorArgb
        style = AndroidPaint.Style.STROKE
        strokeWidth = 7f
        strokeCap = AndroidPaint.Cap.ROUND
        strokeJoin = AndroidPaint.Join.ROUND
    }
    strokes.forEach { pts ->
        if (pts.size > 1) {
            val path = AndroidPath().apply {
                moveTo(pts.first().x, pts.first().y)
                pts.drop(1).forEach { lineTo(it.x, it.y) }
            }
            canvas.drawPath(path, paint)
        }
    }
    return bmp
}

@Composable
fun SignaturePlacementDialog(
    pageBitmap: Bitmap,
    signatureBitmap: Bitmap,
    onConfirm: (normX: Float, normY: Float, normW: Float, rotationDeg: Float) -> Unit,
    onDismiss: () -> Unit
) {
    var boxSize by remember { mutableStateOf(IntSize(1, 1)) }
    var normX by remember { mutableFloatStateOf(0.62f) }
    var normY by remember { mutableFloatStateOf(0.78f) }
    var normW by remember { mutableFloatStateOf(0.28f) }
    var rotationDeg by remember { mutableFloatStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            containerColor = Color.Black,
            topBar = {
                Row(
                    modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "إلغاء", tint = Color.White)
                    }
                    Text("اسحب أو كبّر بإصبعين", color = Color.White, fontWeight = FontWeight.Bold)
                    Button(onClick = { onConfirm(normX, normY, normW, rotationDeg) }) {
                        Text("تثبيت")
                    }
                }
            },
            bottomBar = {
                Surface(color = Color.Black.copy(alpha = 0.75f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("الحجم", color = Color.White, fontSize = 12.sp)
                        Spacer(Modifier.width(12.dp))
                        Slider(
                            value = normW,
                            onValueChange = { normW = it.coerceIn(0.12f, 0.75f) },
                            valueRange = 0.12f..0.75f,
                            modifier = Modifier.weight(1f)
                        )
                        if (kotlin.math.abs(rotationDeg) > 1f) {
                            TextButton(onClick = { rotationDeg = 0f }) {
                                Text("0°", color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        ) { padding ->
            Box(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                val aspect = (pageBitmap.width.toFloat() / pageBitmap.height.toFloat().coerceAtLeast(1f)).coerceIn(0.2f, 5f)
                val sigAspect = signatureBitmap.height.toFloat() / signatureBitmap.width.toFloat().coerceAtLeast(1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspect)
                        .onSizeChanged { boxSize = it }
                        .pointerInput(boxSize, sigAspect) {
                            detectTransformGestures { _, pan, zoom, rotation ->
                                if (boxSize.width > 0 && boxSize.height > 0) {
                                    val nextW = (normW * zoom).coerceIn(0.12f, 0.75f)
                                    val curMaxX = (1f - nextW).coerceAtLeast(0f)
                                    val curSigH = (boxSize.width * nextW * sigAspect).coerceAtLeast(20f)
                                    val curMaxY = (1f - curSigH / boxSize.height.toFloat()).coerceAtLeast(0f)
                                    normW = nextW
                                    normX = (normX + pan.x / boxSize.width).coerceIn(0f, curMaxX)
                                    normY = (normY + pan.y / boxSize.height).coerceIn(0f, curMaxY)
                                    rotationDeg = (rotationDeg + rotation).coerceIn(-45f, 45f)
                                }
                            }
                        }
                ) {
                    Image(
                        bitmap = pageBitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )
                    val sigPxW = (boxSize.width * normW).roundToInt().coerceAtLeast(30)
                    val sigPxH = (sigPxW * sigAspect).roundToInt().coerceAtLeast(20)
                    val maxNormX = (1f - normW).coerceAtLeast(0f)
                    val maxNormY = if (boxSize.height > 0) (1f - sigPxH.toFloat() / boxSize.height.toFloat()).coerceAtLeast(0f) else 0.92f
                    val posX = (normX.coerceIn(0f, maxNormX) * boxSize.width).roundToInt().coerceIn(0, (boxSize.width - sigPxW).coerceAtLeast(0))
                    val posY = (normY.coerceIn(0f, maxNormY) * boxSize.height).roundToInt().coerceIn(0, (boxSize.height - sigPxH).coerceAtLeast(0))

                    Image(
                        bitmap = signatureBitmap.asImageBitmap(),
                        contentDescription = "التوقيع",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .offset { IntOffset(posX, posY) }
                            .size(
                                width = with(androidx.compose.ui.platform.LocalDensity.current) { sigPxW.toDp() },
                                height = with(androidx.compose.ui.platform.LocalDensity.current) { sigPxH.toDp() }
                            )
                            .graphicsLayer(rotationZ = rotationDeg)
                            .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                    )
                }
            }
        }
    }
}
