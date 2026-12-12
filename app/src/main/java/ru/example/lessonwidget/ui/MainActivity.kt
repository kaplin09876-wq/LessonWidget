package ru.example.lessonwidget.ui

import android.Manifest
import android.app.AlarmManager
import android.app.DatePickerDialog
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
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException
import ru.example.lessonwidget.R
import ru.example.lessonwidget.data.AppearanceRepository
import ru.example.lessonwidget.data.GeminiClient
import ru.example.lessonwidget.data.ImageStore
import ru.example.lessonwidget.data.ScheduleRepository
import ru.example.lessonwidget.data.SettingsRepository
import ru.example.lessonwidget.domain.DefaultSchedule
import ru.example.lessonwidget.domain.Presenter
import ru.example.lessonwidget.domain.Schedule
import ru.example.lessonwidget.domain.ScheduleEditor
import ru.example.lessonwidget.domain.ScheduleEngine
import ru.example.lessonwidget.domain.ScheduleParser
import ru.example.lessonwidget.domain.WidgetAppearance
import ru.example.lessonwidget.notify.NotificationHelper
import ru.example.lessonwidget.widget.WidgetUpdater
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

class MainActivity : AppCompatActivity() {

    private var saved: Schedule? = null
    private var ap = WidgetAppearance()
    private var renderAppearance: () -> Unit = {}

    private lateinit var jsonEdit: EditText
    private lateinit var errorsView: TextView
    private lateinit var overridesInfo: TextView
    private lateinit var btnExact: Button
    private lateinit var apiKeyEdit: EditText
    private lateinit var modelEdit: EditText
    private lateinit var btnRecognize: Button
    private lateinit var aiProgress: ProgressBar
    private var aiSettingsLoaded = false

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                toast("Без разрешения уведомления об уроках показываться не будут", long = true)
            }
        }

    // Системный Photo Picker: разрешения на доступ к галерее не нужны.
    private val pickBackground =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) importBackground(uri)
        }
    private val pickScheduleImage =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) recognizeSchedule(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        jsonEdit = findViewById(R.id.json)
        errorsView = findViewById(R.id.errors)
        overridesInfo = findViewById(R.id.overrides_info)
        btnExact = findViewById(R.id.btn_exact)

        setupSchedule(savedInstanceState)
        setupAiImport()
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

    override fun onStop() {
        super.onStop()
        saveAiSettings()
    }

    private fun toast(text: String, long: Boolean = false) =
        Toast.makeText(this, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

    // ───────────────────────── Расписание ─────────────────────────

    private fun validate(): Schedule? {
        val r = ScheduleParser.parse(jsonEdit.text.toString())
        errorsView.text = if (r.errors.isEmpty()) "✓ Расписание корректно"
        else r.errors.joinToString("\n") { "• $it" }
        updateOverridesInfo()
        return r.schedule
    }

    /** Строка «Замены на даты: …» под редактором. */
    private fun updateOverridesInfo() {
        overridesInfo.text = try {
            val dates = ScheduleEditor.overrideDates(jsonEdit.text.toString())
            if (dates.isEmpty()) "Замен нет — действует базовое расписание"
            else "Замены на даты (${dates.size}): ${dates.joinToString(", ")}"
        } catch (e: JSONException) {
            ""
        }
    }

    private fun saveSchedule(schedule: Schedule) {
        lifecycleScope.launch {
            ScheduleRepository.save(applicationContext, jsonEdit.text.toString())
            saved = schedule
            WidgetUpdater.updateAll(applicationContext, rescheduleReminders = true)
            toast("Сохранено")
        }
    }

    // ───────────── Замены (overrides) ─────────────

    /** Добавляет/обновляет замену на [date], не трогая базовое расписание и остальные замены. */
    private fun mergeOverride(date: LocalDate, lessons: JSONArray) {
        val updated = try {
            ScheduleEditor.upsertOverride(jsonEdit.text.toString(), date, lessons)
        } catch (e: JSONException) {
            toast("Поле расписания содержит некорректный JSON. Исправьте его и повторите распознавание", long = true)
            return
        }
        jsonEdit.setText(updated)
        validate()
        val shown = date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
        toast("Замена на $shown добавлена (уроков: ${lessons.length()}). Проверьте и нажмите «Сохранить»", long = true)
    }

    /** Дату с фото не удалось прочитать — спрашиваем пользователя. */
    private fun askOverrideDate(lessons: JSONArray) {
        val now = LocalDate.now()
        DatePickerDialog(
            this,
            { _, year, month, day -> mergeOverride(LocalDate.of(year, month + 1, day), lessons) },
            now.year, now.monthValue - 1, now.dayOfMonth,
        ).apply { setTitle("Дата на фото не распознана — выберите дату замены") }.show()
    }

    private fun confirmClearOverrides() {
        val text = jsonEdit.text.toString()
        val count = try {
            ScheduleEditor.overrideDates(text).size
        } catch (e: JSONException) {
            toast("Поле расписания содержит некорректный JSON", long = true)
            return
        }
        if (count == 0) {
            toast("Замен нет")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Очистить замены?")
            .setMessage("Будет удалено замен: $count. Останется базовое расписание по дням недели; расписание сохранится сразу.")
            .setPositiveButton("Очистить") { _, _ ->
                try {
                    jsonEdit.setText(ScheduleEditor.clearOverrides(jsonEdit.text.toString()))
                    validate()?.let { saveSchedule(it) }
                } catch (e: JSONException) {
                    toast("Поле расписания содержит некорректный JSON", long = true)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun setupSchedule(savedInstanceState: Bundle?) {
        val pTitle = findViewById<TextView>(R.id.pv_title)
        val pDetail = findViewById<TextView>(R.id.pv_detail)
        val pNext = findViewById<TextView>(R.id.pv_next)
        val pBar = findViewById<ProgressBar>(R.id.pv_progress)

        findViewById<Button>(R.id.btn_check).setOnClickListener { validate() }
        findViewById<Button>(R.id.btn_sample).setOnClickListener { jsonEdit.setText(DefaultSchedule.JSON) }
        findViewById<Button>(R.id.btn_save).setOnClickListener {
            validate()?.let { saveSchedule(it) }
        }
        findViewById<Button>(R.id.btn_clear_overrides).setOnClickListener { confirmClearOverrides() }
        findViewById<Button>(R.id.btn_test_notify).setOnClickListener {
            val sent = NotificationHelper.showLessonReminder(this, "Математика", "204", 0)
            if (!sent) toast("Уведомления запрещены — включите их в настройках приложения", long = true)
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
            if (savedInstanceState == null) jsonEdit.setText(text)
            updateOverridesInfo()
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

    // ───────────────────── Импорт расписания с фото (Gemini) ─────────────────────

    private fun setupAiImport() {
        apiKeyEdit = findViewById(R.id.api_key)
        modelEdit = findViewById(R.id.model_name)
        btnRecognize = findViewById(R.id.btn_recognize)
        aiProgress = findViewById(R.id.ai_progress)

        lifecycleScope.launch {
            val s = SettingsRepository.load(applicationContext)
            apiKeyEdit.setText(s.apiKey)
            modelEdit.setText(s.model)
            aiSettingsLoaded = true
        }

        btnRecognize.setOnClickListener {
            if (apiKeyEdit.text.toString().isBlank()) {
                toast("Сначала введите API-ключ Gemini", long = true)
                return@setOnClickListener
            }
            saveAiSettings()
            pickScheduleImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }

    /** Ключ и модель — в DataStore (приватное хранилище, исключено из бэкапа). */
    private fun saveAiSettings() {
        if (!aiSettingsLoaded) return
        val key = apiKeyEdit.text.toString()
        val model = modelEdit.text.toString()
        lifecycleScope.launch { SettingsRepository.save(applicationContext, key, model) }
    }

    private fun setBusy(busy: Boolean) {
        aiProgress.visibility = if (busy) View.VISIBLE else View.GONE
        btnRecognize.isEnabled = !busy
    }

    private fun recognizeSchedule(uri: Uri) {
        val key = apiKeyEdit.text.toString().trim()
        val model = modelEdit.text.toString().trim().ifEmpty { GeminiClient.DEFAULT_MODEL }
        lifecycleScope.launch {
            setBusy(true) // крутилка, пока идёт запрос
            try {
                val base64 = ImageStore.toJpegBase64(applicationContext, uri, maxPx = 2048, quality = 85)
                if (base64 == null) {
                    toast("Не удалось прочитать изображение", long = true)
                    return@launch
                }
                when (val result = GeminiClient.parseDay(key, model, base64)) {
                    is GeminiClient.Result.Ok -> {
                        // Не перезаписываем расписание: добавляем/обновляем запись в overrides на дату с фото
                        val date = result.date?.let { ScheduleEditor.parseDate(it) }
                        if (date != null) mergeOverride(date, result.lessons) else askOverrideDate(result.lessons)
                    }
                    is GeminiClient.Result.Error -> toast(result.message, long = true)
                }
            } finally {
                setBusy(false)
            }
        }
    }

    // ───────────────────────── Внешний вид ─────────────────────────

    /** Копируем фото из галереи во внутреннее хранилище: лаунчер не видит content:// URI. */
    private fun importBackground(uri: Uri) {
        lifecycleScope.launch {
            val path = ImageStore.importPhoto(applicationContext, uri, maxPx = 1280)
            if (path == null) {
                toast("Не удалось открыть изображение", long = true)
                return@launch
            }
            ap = ap.copy(photoPath = path)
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
        system.setOnCheckedChangeListener { _, checked ->
            ap = ap.copy(useSystemColors = checked)
            render()
        }

        findViewById<Button>(R.id.btn_photo_pick).setOnClickListener {
            pickBackground.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        findViewById<Button>(R.id.btn_photo_clear).setOnClickListener {
            ap = ap.copy(photoPath = null); render()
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
                ImageStore.cleanup(applicationContext, setOfNotNull(ap.photoPath)) // убрать неиспользуемые копии
                // принудительное обновление всех виджетов на экране (оба типа)
                val manager = AppWidgetManager.getInstance(this@MainActivity)
                var total = 0
                for (provider in WidgetUpdater.providers) {
                    val ids = manager.getAppWidgetIds(ComponentName(this@MainActivity, provider))
                    if (ids.isEmpty()) continue
                    total += ids.size
                    sendBroadcast(
                        Intent(this@MainActivity, provider)
                            .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids),
                    )
                }
                toast(if (total == 0) "Сохранено. Добавьте виджет на главный экран" else "Применено")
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
