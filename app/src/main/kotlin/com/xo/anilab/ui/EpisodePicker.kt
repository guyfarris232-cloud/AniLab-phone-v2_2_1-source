package com.xo.anilab.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.xo.anilab.data.EpisodeRange
import com.xo.anilab.data.kyoto.KyotoEpisode

/** Turns [4,5,6,8,9,10] into "4-6, 8-10". */
private fun compact(nums: List<Int>): String {
    if (nums.isEmpty()) return ""
    val sorted = nums.distinct().sorted()
    val parts = ArrayList<String>()
    var start = sorted[0]
    var prev = start
    for (n in sorted.drop(1) + Int.MAX_VALUE) {
        if (n == prev + 1) { prev = n; continue }
        parts += if (start == prev) "$start" else "$start-$prev"
        start = n
        prev = n
    }
    return parts.joinToString(", ")
}

/**
 * Type episodes the way you'd say them: "1,3,6, 8-10", "5-" (5 to the end) or "all".
 * Digits typed in Persian/Arabic are understood too. [onGo] gets positions in [episodes] and whether to make a ZIP.
 */
fun Context.showEpisodePicker(episodes: List<KyotoEpisode>, onGo: (indices: List<Int>, zip: Boolean) -> Unit) {
    val d = Dialog(this)
    d.requestWindowFeature(Window.FEATURE_NO_TITLE)

    val card = LinearLayout(this)
    card.orientation = LinearLayout.VERTICAL
    card.setPadding(dp(20), dp(18), dp(20), dp(16))
    card.background = GradientDrawable().apply { setColor(C.SURFACE); cornerRadius = dpf(16f) }

    card.addView(TextView(this).apply {
        text = "Select episodes"
        textSize = 18f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(C.TEXT)
    })

    val nums = episodes.mapIndexed { i, e -> e.number.trim().toIntOrNull() ?: (i + 1) }
    val avail = bodyText("Available: ${compact(nums)}", 13f, C.MUTED)
    avail.setPadding(0, dp(4), 0, dp(12))
    card.addView(avail)

    val input = EditText(this)
    input.hint = "e.g.  1,3,6, 8-10"
    input.setHintTextColor(C.MUTED)
    input.setTextColor(C.TEXT)
    input.textSize = 18f
    input.setSingleLine(true)
    input.inputType = InputType.TYPE_CLASS_TEXT
    input.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
    input.setPadding(dp(14), dp(12), dp(14), dp(12))
    input.background = GradientDrawable().apply {
        setColor(C.SURFACE2)
        cornerRadius = dpf(10f)
        setStroke(dp(1), 0x33FFFFFF)
    }
    card.addView(input, LinearLayout.LayoutParams(MATCH, WRAP))

    val preview = bodyText("Separate with commas. A dash means a range: 8-10. \"5-\" means 5 to the end. \"all\" picks everything.", 13f, C.MUTED)
    preview.setPadding(dp(2), dp(10), dp(2), dp(14))
    card.addView(preview)

    var result = EpisodeRange.parse("", episodes)

    val buttons = LinearLayout(this)
    buttons.orientation = LinearLayout.HORIZONTAL
    buttons.gravity = Gravity.END
    val cancel = focusButton("Cancel") { d.dismiss() }
    val zipBtn = focusButton("As ZIP") { if (result.ok) { d.dismiss(); onGo(result.indices, true) } }
    val goBtn = focusButton("Download", primary = true) { if (result.ok) { d.dismiss(); onGo(result.indices, false) } }
    listOf(cancel, zipBtn, goBtn).forEach {
        it.textSize = 14f
        it.setPadding(dp(14), dp(10), dp(14), dp(10))
        buttons.addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) })
    }
    card.addView(buttons, LinearLayout.LayoutParams(MATCH, WRAP))

    fun refresh() {
        val text = input.text.toString()
        result = EpisodeRange.parse(text, episodes)
        val ok = result.ok
        zipBtn.alpha = if (ok) 1f else 0.35f
        goBtn.alpha = if (ok) 1f else 0.35f
        zipBtn.isEnabled = ok
        goBtn.isEnabled = ok
        if (text.isBlank()) {
            preview.setTextColor(C.MUTED)
            preview.text = "Separate with commas. A dash means a range: 8-10. \"5-\" means 5 to the end. \"all\" picks everything."
            return
        }
        val picked = result.indices.map { nums[it] }
        val sb = StringBuilder()
        if (ok) {
            sb.append("${result.indices.size} episode${if (result.indices.size == 1) "" else "s"}: ${compact(picked)}")
            preview.setTextColor(C.ACCENT2)
        } else {
            sb.append(result.error ?: "")
            preview.setTextColor(0xFFFF6B6B.toInt())
        }
        if (ok && result.notFound.isNotEmpty()) sb.append("\nNot in this list: ${result.notFound.joinToString(", ")}")
        if (ok && result.invalid.isNotEmpty()) sb.append("\nIgnored: ${result.invalid.joinToString(", ")}")
        preview.text = sb.toString()
    }
    input.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) { refresh() }
    })
    input.setOnEditorActionListener { _, actionId, _ ->
        if (actionId == EditorInfo.IME_ACTION_DONE && result.ok) { d.dismiss(); onGo(result.indices, false); true } else false
    }
    refresh()

    val scroll = ScrollView(this)
    scroll.addView(card)
    d.setContentView(scroll)
    d.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setGravity(Gravity.CENTER)
        val w = minOf(resources.displayMetrics.widthPixels * 9 / 10, dp(480))
        setLayout(w, WindowManager.LayoutParams.WRAP_CONTENT)
        addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setDimAmount(0.65f)
        setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }
    d.show()
}
