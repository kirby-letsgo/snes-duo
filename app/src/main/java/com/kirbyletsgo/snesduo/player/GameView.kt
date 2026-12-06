package com.kirbyletsgo.snesduo.player

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView

@SuppressLint("ViewConstructor")
class GameView(context: Context, frames: FrameExchange) : GLSurfaceView(context) {
    val renderer = GameRenderer(frames)

    init {
        setEGLContextClientVersion(3)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }
}
