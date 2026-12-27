package com.otium.lab.scanner.util

import android.util.Rational
import android.view.Surface
import androidx.camera.core.ViewPort
import androidx.camera.view.PreviewView

fun scannerViewPort(previewView: PreviewView): ViewPort {
    previewView.viewPort?.let { return it }
    val ratio = if (previewView.width > 0 && previewView.height > 0) {
        Rational(previewView.width, previewView.height)
    } else {
        Rational(4, 3)
    }
    return ViewPort.Builder(
        ratio,
        previewView.display?.rotation ?: Surface.ROTATION_0
    ).build()
}
