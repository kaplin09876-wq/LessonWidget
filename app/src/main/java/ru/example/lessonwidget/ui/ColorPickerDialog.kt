package ru.example.lessonwidget.ui

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Простой выбор цвета: три ползунка RGB + предпросмотр + HEX. Возвращает непрозрачный цвет. */
object ColorPickerDialog {

    fun show(ctx: Context, title: String, initial: Int, onPicked: (Int) -> Unit) {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), 0)
        }
        val preview = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48))
        }
        val hex = TextView(ctx).apply { setPadding(0, dp(8), 0, dp(8)) }
        root.addView(preview)
        root.addView(hex)

        fun channel(label: String, value: Int): SeekBar {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(TextView(ctx).apply { text = label; width = dp(24) })
            val bar = SeekBar(ctx).apply {
                max = 255
                progress = value
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(bar)
            root.addView(row)
            return bar
        }

        val r = channel("R", Color.red(initial))
        val g = channel("G", Color.green(initial))
        val b = channel("B", Color.blue(initial))

        fun current() = Color.rgb(r.progress, g.progress, b.progress)
        fun update() {
            preview.setBackgroundColor(current())
            hex.text = String.format("#%06X", 0xFFFFFF and current())
        }
        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) = update()
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        }
        r.setOnSeekBarChangeListener(listener)
        g.setOnSeekBarChangeListener(listener)
        b.setOnSeekBarChangeListener(listener)
        update()

        MaterialAlertDialogBuilder(ctx)
            .setTitle(title)
            .setView(root)
            .setPositiveButton("Выбрать") { _, _ -> onPicked(current()) }
            .setNegativeButton("Отмена", null)
            .show()
    }
}
