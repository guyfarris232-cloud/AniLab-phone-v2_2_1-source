package com.xo.anilab.ui

import android.content.Context
import com.xo.anilab.data.PlayerPrefs

/** Pick the default server (sub/dub #1/#2). Used for titles that have no remembered server yet. */
fun Context.pickDefaultServer(onChanged: () -> Unit) {
    val p = PlayerPrefs(this)
    val rows = listOf("sub" to 0, "sub" to 1, "dub" to 0, "dub" to 1).map { (lang, ord) ->
        val mark = if (p.defaultLang == lang && p.defaultOrdinal == ord) "✓  " else ""
        SheetRow(mark + "${lang.replaceFirstChar { it.uppercase() }}  •  Server ${ord + 1}") {
            p.defaultLang = lang
            p.defaultOrdinal = ord
            onChanged()
        }
    }
    showSheet("Default server", rows)
}

/** Pick the default quality (also used when downloading). */
fun Context.pickDefaultQuality(onChanged: () -> Unit) {
    val p = PlayerPrefs(this)
    val rows = listOf(0, 240, 360, 480, 720, 1080).map { h ->
        val mark = if (p.defaultHeight == h) "✓  " else ""
        SheetRow(mark + (if (h == 0) "Auto / best" else "${h}p")) {
            p.defaultHeight = h
            onChanged()
        }
    }
    showSheet("Default quality", rows)
}
