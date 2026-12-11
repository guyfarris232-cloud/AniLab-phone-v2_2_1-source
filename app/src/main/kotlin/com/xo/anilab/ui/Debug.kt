package com.xo.anilab.ui

import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object DebugLog {
    private const val TAG = "AniLabKyoto"
    private const val MAX = 400
    private val lines = CopyOnWriteArrayList<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Synchronized
    fun d(tag: String, msg: String) {
        val line = "${fmt.format(Date())} [$tag] $msg"
        Log.d(TAG, line)
        lines.add(line)
        while (lines.size > MAX) lines.removeAt(0)
    }

    @Synchronized
    fun e(tag: String, msg: String, t: Throwable? = null) {
        val line = "${fmt.format(Date())} [E][$tag] $msg" + (t?.let { " :: ${it.javaClass.simpleName}: ${it.message}" } ?: "")
        Log.e(TAG, line, t)
        lines.add(line)
        while (lines.size > MAX) lines.removeAt(0)
    }

    fun dump(): String = buildString {
        appendLine("=== AniLabTV+Kyoto Debug ===")
        appendLine("device=${Build.MANUFACTURER} ${Build.MODEL} sdk=${Build.VERSION.SDK_INT}")
        appendLine("pkg=com.xo.anilab")
        appendLine("time=${Date()}")
        appendLine()
        lines.forEach { appendLine(it) }
    }

    fun clear() { lines.clear() }

    fun show(context: Context) {
        val tv = TextView(context).apply {
            text = dump()
            setTextIsSelectable(true)
            textSize = 11f
            setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
            setTextColor(0xFFEAEAEA.toInt())
            setBackgroundColor(0xFF101010.toInt())
            typeface = android.graphics.Typeface.MONOSPACE
        }
        val scroll = ScrollView(context).apply { addView(tv) }
        AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Debug log")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .setNeutralButton("Clear") { _, _ -> clear() }
            .show()
    }
}
