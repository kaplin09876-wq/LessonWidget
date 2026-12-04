package ru.example.lessonwidget.ui

import android.app.AlarmManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.example.lessonwidget.R
import ru.example.lessonwidget.data.ScheduleRepository
import ru.example.lessonwidget.domain.DefaultSchedule
import ru.example.lessonwidget.domain.Presenter
import ru.example.lessonwidget.domain.Schedule
import ru.example.lessonwidget.domain.ScheduleEngine
import ru.example.lessonwidget.domain.ScheduleParser
import ru.example.lessonwidget.widget.WidgetUpdater
import java.time.ZonedDateTime

class MainActivity : AppCompatActivity() {

    private var saved: Schedule? = null
    private lateinit var btnExact: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val json = findViewById<EditText>(R.id.json)
        val errors = findViewById<TextView>(R.id.errors)
        val pTitle = findViewById<TextView>(R.id.pv_title)
        val pDetail = findViewById<TextView>(R.id.pv_detail)
        val pNext = findViewById<TextView>(R.id.pv_next)
        val pBar = findViewById<ProgressBar>(R.id.pv_progress)
        btnExact = findViewById(R.id.btn_exact)

        fun validate(): Schedule? {
            val r = ScheduleParser.parse(json.text.toString())
            errors.text = if (r.errors.isEmpty()) "✓ Расписание корректно"
            else r.errors.joinToString("\n") { "• $it" }
            return r.schedule
        }

        findViewById<Button>(R.id.btn_check).setOnClickListener { validate() }
        findViewById<Button>(R.id.btn_sample).setOnClickListener { json.setText(DefaultSchedule.JSON) }
        findViewById<Button>(R.id.btn_save).setOnClickListener {
            val schedule = validate() ?: return@setOnClickListener
            lifecycleScope.launch {
                ScheduleRepository.save(applicationContext, json.text.toString())
                saved = schedule
                WidgetUpdater.updateAll(applicationContext)
                Toast.makeText(this@MainActivity, "Сохранено", Toast.LENGTH_SHORT).show()
            }
        }
        btnExact.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 31) {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")),
                )
            }
        }

        lifecycleScope.launch {
            val text = ScheduleRepository.loadJson(applicationContext)
            if (savedInstanceState == null) json.setText(text)
            saved = ScheduleParser.parse(text).schedule
            // Секундный таймер — только пока экран открыт (STARTED).
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val snap = ScheduleEngine.snapshot(saved, ZonedDateTime.now())
                    val t = Presenter.texts(snap.state, live = true)
                    pTitle.text = t.title
                    pDetail.text = t.detail
                    pNext.text = t.next
                    pBar.max = t.max
                    pBar.progress = t.progress
                    delay(1000 - System.currentTimeMillis() % 1000)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val am = getSystemService(AlarmManager::class.java)
        btnExact.visibility =
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) View.VISIBLE else View.GONE
    }
}
