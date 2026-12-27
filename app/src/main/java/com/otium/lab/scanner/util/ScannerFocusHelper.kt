package com.otium.lab.scanner.util

import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.camera.core.Camera
import androidx.camera.core.FocusMeteringAction
import androidx.camera.view.PreviewView
import java.util.concurrent.TimeUnit
import kotlin.math.hypot

fun installScannerTapToFocus(
    previewView: PreviewView,
    camera: () -> Camera?,
    onFocusTap: (Float, Float) -> Unit = { _, _ -> }
) {
    val touchSlop = ViewConfiguration.get(previewView.context).scaledTouchSlop.toFloat()
    var downX = 0f
    var downY = 0f
    var isDragging = false

    previewView.setOnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                isDragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - downX, event.y - downY) > touchSlop) {
                    isDragging = true
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!isDragging && event.pointerCount == 1) {
                    onFocusTap(event.x, event.y)
                    runCatching {
                        camera()?.let { cam ->
                            val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                            val action = FocusMeteringAction.Builder(
                                point,
                                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                            ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
                            cam.cameraControl.startFocusAndMetering(action)
                        }
                    }
                    view.performClick()
                }
            }
        }
        false
    }
}
