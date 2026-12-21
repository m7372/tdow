package com.alameeere.download

import android.content.Context

object Themes {
    const val DARK = 0
    const val LIGHT = 1
    const val BLACK = 2

    fun get(ctx: Context) = ctx.getSharedPreferences("ui", 0).getInt("theme", DARK)
    fun set(ctx: Context, t: Int) = ctx.getSharedPreferences("ui", 0).edit().putInt("theme", t).apply()

    fun main(ctx: Context) = when (get(ctx)) {
        LIGHT -> R.style.Theme_AppLight
        BLACK -> R.style.Theme_AppBlack
        else -> R.style.Theme_App
    }

    fun share(ctx: Context) = when (get(ctx)) {
        LIGHT -> R.style.Theme_AppLight_Share
        BLACK -> R.style.Theme_AppBlack_Share
        else -> R.style.Theme_App_Share
    }
}
