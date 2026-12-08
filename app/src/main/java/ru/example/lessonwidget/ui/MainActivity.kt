package ru.example.lessonwidget.ui

import android.Manifest
import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.example.lessonwidget.R
import ru.example.lessonwidget.data.AppearanceRepository
import ru.example.lessonwidget.data.ImageStore
import ru.example.lessonwidget.data.ScheduleRepository
import ru.example.lessonwidget.domain.DefaultSchedule
import ru.example.lessonwidget.domain.Presenter
import ru.example.lessonwidget.domain.Schedule
import ru.example.lessonwidget.domain.ScheduleEngine
import ru.example.lessonwidget.domain.ScheduleParser
import ru.example.lessonwidget.domain.WidgetAppearance
import ru.example.lessonwidget.notify.NotificationHelper
import ru.example.lessonwidget.widget.ScheduleWidgetProvider
import ru.example.lessonwidget.widget.WidgetUpdater
import java.time.ZonedDateTime

class MainActivity : AppCompatActivity() {

    private var saved: Schedule? = null
    private var ap = WidgetAppearance()
    private lateinit var btnExact: Button
    private var renderAppearance: () -> Unit = {}

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(
                    this, "Без разрешения уведомления об уроках показываться не будут", Toast.LENGTH_LONG,
                ).show()
            }
        }

    // Системный Photo Picker: разрешения на доступ к галерее не нужны.
    private val pickPhoto =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) importImage(uri, isPhoto = true)
        }
    private val pickSticker =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) importImage(uri, isPhoto = false)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        btnExact = findViewById(R.id.btn_exact)

        setupSchedule(savedInstanceState)
        setupAppearance()

        if (savedInstanceState == null && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        val am = getSystemService(AlarmManager::class.java)
        btnExact.visibility =
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) View.VISIBLE else View.GONE
    }

    // ───────────────────────── Расписание ─────────────────────────

    private fun setupSchedule(savedInstanceState: Bundle?) {
        val json = findViewById<EditText>(R.id.json)
        val errors = findViewById<TextView>(R.id.errors)
        val pTitle = findViewById<TextView>(R.id.pv_title)
        val pDetail = findViewById<TextView>(R.id.pv_detail)
        val pNext = findViewById<TextView>(R.id.pv_next)
        val pBar = findViewById<ProgressBar>(R.id.pv_progress)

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
                WidgetUpdater.updateAll(applicationContext, rescheduleReminders = true)
                Toast.makeText(this@MainActivity, "Сохранено", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<Button>(R.id.btn_test_notify).setOnClickListener {
            val sent = NotificationHelper.showLessonReminder(this, "Математика", "204", 0)
            if (!sent) {
                Toast.makeText(this, "Уведомления запрещены — включите их в настройках приложения", Toast.LENGTH_LONG).show()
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
            WidgetUpdater.updateAll(applicationContext, rescheduleReminders = true)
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

    // ───────────────────────── Внешний вид ─────────────────────────

    /** Копируем картинку из галереи во внутреннее хранилище: лаунчер не видит content:// URI. */
    private fun importImage(uri: Uri, isPhoto: Boolean) {
        lifecycleScope.launch {
            val path = ImageStore.import(applicationContext, uri, isPhoto, maxPx = if (isPhoto) 1280 else 512)
            if (path == null) {
                Toast.makeText(this@MainActivity, "Не удалось открыть изображение", Toast.LENGTH_LONG).show()
                return@launch
            }
            ap = if (isPhoto) ap.copy(photoPath = path) else ap.copy(stickerPath = path)
            renderAppearance()
        }
    }

    private fun setupAppearance() {
        val corner = findViewById<SeekBar>(R.id.ap_corner)
        val cornerLabel = findViewById<TextView>(R.id.ap_corner_label)
        val transparency = findViewById<SeekBar>(R.id.ap_transparency)
        val transparencyLabel = findViewById<TextView>(R.id.ap_transparency_label)
        val photoStatus = findViewById<TextView>(R.id.photo_status)
        val dim = findViewById<SeekBar>(R.id.ap_dim)
        val dimLabel = findViewById<TextView>(R.id.ap_dim_label)
        val stickerStatus = findViewById<TextView>(R.id.sticker_status)
        val stickerSize = findViewById<SeekBar>(R.id.ap_sticker_size)
        val stickerLabel = findViewById<TextView>(R.id.ap_sticker_label)
        val swBg = findViewById<View>(R.id.sw_bg)
        val swText = findViewById<View>(R.id.sw_text)
        val swProgress = findViewById<View>(R.id.sw_progress)
        val system = findViewById<MaterialSwitch>(R.id.ap_system)
        val colorViews = listOf(
            R.id.btn_preset_dark, R.id.btn_preset_light, R.id.btn_preset_clear,
            R.id.btn_bg_custom, R.id.btn_text_color, R.id.btn_progress_color,
        ).map { findViewById<Button>(it) }

        val systemAvailable = Build.VERSION.SDK_INT >= 31
        system.visibility = if (systemAvailable) View.VISIBLE else View.GONE

        renderAppearance = {
            cornerLabel.text = "Скругление углов: ${ap.cornerDp} dp"
            corner.progress = ap.cornerDp
            transparencyLabel.text = "Прозрачность фона: ${ap.bgTransparencyPct}%"
            transparency.progress = ap.bgTransparencyPct

            photoStatus.text = if (ap.photoPath != null) "Фото выбрано" else "Фото не выбрано"
            dim.isEnabled = ap.photoPath != null
            dim.progress = ap.dimPct
            dimLabel.text = "Затемнение фона: ${ap.dimPct}%"

            stickerStatus.text = if (ap.stickerPath != null) "Стикер выбран" else "Стикер не выбран"
            stickerSize.isEnabled = ap.stickerPath != null
            stickerSize.progress = ap.stickerSizeDp
            stickerLabel.text = "Размер стикера: ${ap.stickerSizeDp} dp"

            swBg.setBackgroundColor(ap.bgColor)
            swText.setBackgroundColor(ap.textColor)
            swProgress.setBackgroundColor(ap.progressColor)
            system.isChecked = ap.useSystemColors
            val manual = !(systemAvailable && ap.useSystemColors)
            colorViews.forEach { it.isEnabled = manual }
        }
        val render = { renderAppearance() }

        fun preset(bg: Int, text: Int, progress: Int, transparencyPct: Int) {
            ap = ap.copy(
                custom = true, useSystemColors = false,
                bgColor = bg, textColor = text, progressColor = progress,
                bgTransparencyPct = transparencyPct,
            )
            render()
        }

        lifecycleScope.launch {
            ap = AppearanceRepository.load(applicationContext)
            render()
        }

        corner.onUserChange { ap = ap.copy(cornerDp = it); render() }
        transparency.onUserChange { ap = ap.copy(bgTransparencyPct = it); render() }
        dim.onUserChange { ap = ap.copy(dimPct = it); render() }
        stickerSize.onUserChange { ap = ap.copy(stickerSizeDp = it); render() }
        system.setOnCheckedChangeListener { _, checked ->
            ap = ap.copy(useSystemColors = checked)
            render()
        }

        findViewById<Button>(R.id.btn_photo_pick).setOnClickListener {
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        findViewById<Button>(R.id.btn_photo_clear).setOnClickListener {
            ap = ap.copy(photoPath = null); render()
        }
        findViewById<Button>(R.id.btn_sticker_pick).setOnClickListener {
            pickSticker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        findViewById<Button>(R.id.btn_sticker_clear).setOnClickListener {
            ap = ap.copy(stickerPath = null); render()
        }

        findViewById<Button>(R.id.btn_preset_dark).setOnClickListener {
            preset(0xFF1C1B1F.toInt(), 0xFFE6E1E5.toInt(), 0xFFD0BCFF.toInt(), 0)
        }
        findViewById<Button>(R.id.btn_preset_light).setOnClickListener {
            preset(0xFFFFFBFE.toInt(), 0xFF1C1B1F.toInt(), 0xFF6750A4.toInt(), 0)
        }
        findViewById<Button>(R.id.btn_preset_clear).setOnClickListener {
            preset(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 100)
        }
        findViewById<Button>(R.id.btn_bg_custom).setOnClickListener {
            ColorPickerDialog.show(this, "Цвет фона", ap.bgColor) {
                ap = ap.copy(custom = true, bgColor = it); render()
            }
        }
        findViewById<Button>(R.id.btn_text_color).setOnClickListener {
            ColorPickerDialog.show(this, "Цвет текста", ap.textColor) {
                ap = ap.copy(custom = true, textColor = it); render()
            }
        }
        findViewById<Button>(R.id.btn_progress_color).setOnClickListener {
            ColorPickerDialog.show(this, "Цвет шкалы", ap.progressColor) {
                ap = ap.copy(custom = true, progressColor = it); render()
            }
        }
        findViewById<Button>(R.id.btn_reset).setOnClickListener {
            ap = WidgetAppearance()
            render()
        }
        findViewById<Button>(R.id.btn_apply).setOnClickListener {
            lifecycleScope.launch {
                AppearanceRepository.save(applicationContext, ap)
                // удаляем неиспользуемые копии картинок
                ImageStore.cleanup(applicationContext, setOfNotNull(ap.photoPath, ap.stickerPath))
                val ids = AppWidgetManager.getInstance(this@MainActivity)
                    .getAppWidgetIds(ComponentName(this@MainActivity, ScheduleWidgetProvider::class.java))
                // принудительное обновление всех виджетов на экране
                sendBroadcast(
                    Intent(this@MainActivity, ScheduleWidgetProvider::class.java)
                        .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids),
                )
                Toast.makeText(
                    this@MainActivity,
                    if (ids.isEmpty()) "Сохранено. Добавьте виджет на главный экран" else "Применено",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun SeekBar.onUserChange(block: (Int) -> Unit) {
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) block(progress)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }
}
