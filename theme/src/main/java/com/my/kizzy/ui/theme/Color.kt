package com.my.kizzy.ui.theme

import androidx.compose.ui.graphics.Color
import com.my.kizzy.domain.model.logs.LogLevel

val DISCORD_LIGHT_DARK = Color(0xFF282B30)
val DISCORD_GREY = Color(0xFF36393E)
val DISCORD_BLURPLE = Color(0xFF5663F1)

val AXION_BACKGROUND = Color(0xFF09090F)
val AXION_SURFACE = Color(0xFF15121F)
val AXION_PURPLE = Color(0xFF8B5CF6)
val AXION_LAVENDER = Color(0xFFA78BFA)

object LogColors {
    private val error = android.graphics.Color.parseColor("#F44336")
    private val info = android.graphics.Color.parseColor("#4CAF50")
    private val warn = android.graphics.Color.parseColor("#FFC107")
    private val debug = android.graphics.Color.parseColor("#2196F3")
    fun LogLevel.color() = Color(when (this) {
        LogLevel.INFO -> info
        LogLevel.DEBUG -> debug
        LogLevel.WARN -> warn
        LogLevel.ERROR -> error
    })
}
