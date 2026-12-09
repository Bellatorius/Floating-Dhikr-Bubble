package com.dhikr.bubble

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.dhikr.bubble.data.Db
import com.dhikr.bubble.data.Dhikr
import com.dhikr.bubble.data.Routine
import com.dhikr.bubble.data.Step
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

val PALETTE = intArrayOf(
    0xFF2E7D6B.toInt(), // teal
    0xFF1E6FD9.toInt(), // blue
    0xFF7B4BC8.toInt(), // purple
    0xFFD0457A.toInt(), // pink
    0xFFE0662E.toInt(), // orange
    0xFFB8860B.toInt(), // gold
    0xFF3F8F3A.toInt(), // green
    0xFF4A5560.toInt(), // slate
)

/** Symbols the bubble can show instead of the name. */
val SYMBOLS = listOf(
    "۞", // Rub el Hizb
    "☪", // star and crescent
    "📿", // prayer beads emoji
    "🕌", // mosque emoji
    "✦", // four-pointed star
)

val PRESETS: List<String> = com.dhikr.bubble.data.Adhkar.ALL.map { it.text }

fun startOfToday(): Long = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

fun circle(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

/** Shared behaviour: starting a bubble (with permission checks), dialogs and settings. */
abstract class BaseActivity : AppCompatActivity() {

    protected val db by lazy { Db.get(this) }
    /** A start waiting for the overlay permission to be granted in Settings. */
    private var pendingRun: Pair<List<Step>, String>? = null

    /** The language the screens are currently shown in. */
    protected val appLocale: Locale get() = resources.configuration.locales[0]

    override fun onResume() {
        super.onResume()
        val run = pendingRun
        pendingRun = null
        if (run != null && Settings.canDrawOverlays(this)) {
            BubbleService.startRun(this, run.first, run.second)
            moveTaskToBack(true)
        }
    }

    /** Asks whether to count up or down, then starts the bubble for [d]. */
    protected fun askAndStart(d: Dhikr) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_count, null)
        val input = view.findViewById<TextInputEditText>(R.id.countInput)
        val reveal = Prefs.reveal(this)
        view.findViewById<TextView>(R.id.countHint).text =
            if (reveal > 0) getString(R.string.count_down_hint, reveal) else getString(R.string.count_down_hint_always)
        val start = if (d.target > 0) d.target else 33
        input.setText(start.toString())
        input.setSelection(input.text?.length ?: 0)
        MaterialAlertDialogBuilder(this)
            .setTitle(d.name)
            .setView(view)
            .setPositiveButton(R.string.count_down) { _, _ ->
                val n = input.text?.toString()?.toIntOrNull()?.coerceIn(1, 999_999) ?: start
                startRun(listOf(Step(d.id, n)), d.name)
            }
            .setNeutralButton(R.string.count_up) { _, _ -> startRun(listOf(Step(d.id, 0)), d.name) }
            .show()
    }

    protected fun startRun(steps: List<Step>, name: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        if (!Settings.canDrawOverlays(this)) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.overlay_title)
                .setMessage(R.string.overlay_message)
                .setPositiveButton(R.string.open_settings) { _, _ ->
                    pendingRun = steps to name
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                    )
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        BubbleService.startRun(this, steps, name)
        // Get out of the way so the bubble can be used over other apps.
        moveTaskToBack(true)
    }

    /** A session is open but its bubble is gone (app updated or killed): bring it back. */
    protected fun resumeBubbleIfNeeded() {
        if (!BubbleState.running && db.activeSession() != null && Settings.canDrawOverlays(this)) {
            try { BubbleService.resume(this) } catch (_: Exception) {}
        }
    }

    protected fun stopBubble() {
        if (BubbleState.running) BubbleService.stop(this)
        else db.activeSession()?.let { db.endSession(it.id) }
    }

    protected fun showDhikrDialog(existing: Dhikr?, onSaved: (Long) -> Unit) {
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.dialog_dhikr, null)
        val name = view.findViewById<TextInputEditText>(R.id.nameInput)
        val target = view.findViewById<TextInputEditText>(R.id.targetInput)
        val presets = view.findViewById<ChipGroup>(R.id.presets)
        val colors = view.findViewById<LinearLayout>(R.id.colors)

        var chosen = existing?.color ?: PALETTE[0]
        name.setText(existing?.name ?: "")
        if ((existing?.target ?: 0) > 0) target.setText(existing!!.target.toString())

        if (existing == null) {
            PRESETS.forEach { p ->
                presets.addView(Chip(this).apply {
                    text = p
                    setOnClickListener {
                        name.setText(p); name.setSelection(p.length)
                        com.dhikr.bubble.data.Adhkar.ALL.firstOrNull { it.text == p }?.let { target.setText(it.count.toString()) }
                    }
                })
            }
        } else {
            presets.visibility = View.GONE
            view.findViewById<View>(R.id.presetsLabel).visibility = View.GONE
        }

        // Colour swatches
        val swatchSize = (34 * resources.displayMetrics.density).toInt()
        val margin = (5 * resources.displayMetrics.density).toInt()
        val swatches = ArrayList<FrameLayout>()
        fun refreshSwatches() {
            swatches.forEachIndexed { i, f ->
                (f.getChildAt(0) as TextView).text = if (PALETTE[i] == chosen) "✓" else ""
            }
        }
        PALETTE.forEach { c ->
            val f = FrameLayout(this).apply {
                background = circle(c)
                layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply { setMargins(margin, margin, margin, margin) }
                addView(TextView(context).apply {
                    setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER
                    layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                })
                setOnClickListener { chosen = c; refreshSwatches() }
            }
            swatches += f
            colors.addView(f)
        }
        refreshSwatches()

        // What the floating bubble shows
        val showGroup = view.findViewById<ChipGroup>(R.id.showGroup)
        val symbolGroup = view.findViewById<ChipGroup>(R.id.symbolGroup)
        val symbolLabel = view.findViewById<View>(R.id.symbolLabel)
        var show = existing?.show ?: Dhikr.SHOW_NAME
        var symbol = existing?.symbol ?: Dhikr.DEFAULT_SYMBOL

        fun choiceChip(group: ChipGroup, text: String, checked: Boolean, big: Boolean, onPick: () -> Unit) {
            val chip = inflater.inflate(R.layout.item_choice_chip, group, false) as Chip
            chip.id = View.generateViewId()
            chip.text = text
            if (big) chip.textSize = 20f
            group.addView(chip)
            chip.isChecked = checked
            chip.setOnCheckedChangeListener { _, isChecked -> if (isChecked) onPick() }
        }
        fun updateSymbolsVisible() {
            val v = if (show == Dhikr.SHOW_SYMBOL) View.VISIBLE else View.GONE
            symbolGroup.visibility = v
            symbolLabel.visibility = v
        }
        listOf(
            Dhikr.SHOW_NAME to R.string.show_name,
            Dhikr.SHOW_COUNT to R.string.show_count,
            Dhikr.SHOW_EMPTY to R.string.show_empty,
            Dhikr.SHOW_SYMBOL to R.string.show_symbol,
        ).forEach { (mode, label) ->
            choiceChip(showGroup, getString(label), show == mode, big = false) { show = mode; updateSymbolsVisible() }
        }
        SYMBOLS.forEach { sym -> choiceChip(symbolGroup, sym, sym == symbol, big = true) { symbol = sym } }
        updateSymbolsVisible()

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) R.string.new_bubble else R.string.edit_bubble)
            .setView(view)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val n = name.text?.toString()?.trim().orEmpty()
                if (n.isEmpty()) { name.error = getString(R.string.name_required); return@setOnClickListener }
                val t = target.text?.toString()?.toIntOrNull()?.coerceIn(0, 1_000_000) ?: 0
                val d = Dhikr(existing?.id ?: 0, n, chosen, t, existing?.createdAt ?: 0, show, symbol)
                val id = if (existing == null) {
                    db.addDhikr(d)
                } else {
                    db.updateDhikr(d)
                    BubbleService.refresh(this)
                    existing.id
                }
                dialog.dismiss()
                onSaved(id)
            }
        }
        dialog.show()
    }

    protected fun showSizeDialog() {
        val sizes = intArrayOf(52, 64, 80, 100)
        val labels = arrayOf(
            getString(R.string.size_small), getString(R.string.size_medium),
            getString(R.string.size_large), getString(R.string.size_xlarge),
        )
        val current = sizes.indexOf(Prefs.bubbleSize(this)).let { if (it < 0) 1 else it }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.bubble_size)
            .setSingleChoiceItems(labels, current) { d, which ->
                Prefs.setBubbleSize(this, sizes[which])
                BubbleService.refresh(this)
                d.dismiss()
            }
            .show()
    }

    protected fun showVibrationDialog() {
        val labels = arrayOf(getString(R.string.vibe_light), getString(R.string.vibe_medium), getString(R.string.vibe_strong))
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.vibration_strength)
            .setSingleChoiceItems(labels, Prefs.vibrationStrength(this)) { d, which ->
                Prefs.setVibrationStrength(this, which)
                d.dismiss()
            }
            .show()
    }

    protected fun showLanguageDialog() {
        val tags = arrayOf("", "en", "ar")
        val labels = arrayOf(getString(R.string.lang_system), "English", "العربية")
        val current = tags.indexOf(Prefs.language(this)).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.language)
            .setSingleChoiceItems(labels, current) { d, which ->
                d.dismiss()
                if (which != current) {
                    applyLanguage(this, tags[which])
                    BubbleService.refresh(this)
                }
            }
            .show()
    }

    /** If the app crashed last time, show what happened so it can be copied and reported. */
    protected fun showLastCrashIfAny() {
        val crash = Prefs.lastCrash(this) ?: return
        Prefs.setLastCrash(this, null)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.crash_title)
            .setMessage(getString(R.string.crash_message) + "\n\n" + crash.take(1500))
            .setPositiveButton(R.string.copy) { _, _ ->
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("crash", crash))
            }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    // ---------------- routines ----------------

    /** "سبحان الله 33 · الحمد لله 33 · الله أكبر 34" */
    protected fun routineSummary(r: Routine, nf: java.text.NumberFormat): String =
        r.steps.mapNotNull { st -> db.dhikr(st.dhikrId)?.let { "${it.name} ${nf.format(st.count)}" } }
            .joinToString("  ·  ")

    protected fun startRoutine(r: Routine) {
        val steps = r.steps.filter { it.count > 0 && db.dhikr(it.dhikrId) != null }
        if (steps.isEmpty()) {
            android.widget.Toast.makeText(this, R.string.steps_required, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        startRun(steps, r.name)
    }

    /** Create or edit a routine: a name and a list of (dhikr, count) steps. */
    protected fun showRoutineDialog(existing: Routine?, onSaved: () -> Unit) {
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.dialog_routine, null)
        val nameInput = view.findViewById<TextInputEditText>(R.id.routineName)
        val list = view.findViewById<LinearLayout>(R.id.stepsList)
        nameInput.setText(existing?.name ?: "")

        var dhikrs = db.summaries(0).map { it.dhikr }

        fun renumber() {
            for (i in 0 until list.childCount) {
                list.getChildAt(i).findViewById<TextView>(R.id.stepNo).text = "${i + 1}"
            }
        }

        fun addRow(step: Step?) {
            val row = inflater.inflate(R.layout.item_step, list, false)
            val spinner = row.findViewById<android.widget.Spinner>(R.id.stepDhikr)
            val count = row.findViewById<android.widget.EditText>(R.id.stepCount)
            val adapter = android.widget.ArrayAdapter(
                this, android.R.layout.simple_spinner_item, dhikrs.map { it.name }
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            spinner.adapter = adapter
            row.tag = dhikrs
            val idx = step?.let { st -> dhikrs.indexOfFirst { it.id == st.dhikrId } } ?: -1
            if (idx >= 0) spinner.setSelection(idx)
            count.setText((step?.count ?: 33).toString())
            row.findViewById<View>(R.id.stepRemove).setOnClickListener { list.removeView(row); renumber() }
            list.addView(row)
            renumber()
        }

        fun readSteps(): List<Step> = (0 until list.childCount).mapNotNull { i ->
            val row = list.getChildAt(i)
            @Suppress("UNCHECKED_CAST")
            val options = row.tag as List<Dhikr>
            val pos = row.findViewById<android.widget.Spinner>(R.id.stepDhikr).selectedItemPosition
            val n = row.findViewById<android.widget.EditText>(R.id.stepCount).text.toString().toIntOrNull() ?: 0
            val d = options.getOrNull(pos)
            if (d != null && n > 0) Step(d.id, n.coerceAtMost(999_999)) else null
        }

        existing?.steps?.forEach { addRow(it) }
        if (existing == null && dhikrs.isNotEmpty()) addRow(null)

        view.findViewById<View>(R.id.addStep).setOnClickListener {
            if (dhikrs.isEmpty()) {
                android.widget.Toast.makeText(this, R.string.need_bubble_first, android.widget.Toast.LENGTH_SHORT).show()
            } else addRow(null)
        }
        view.findViewById<View>(R.id.template).setOnClickListener {
            // سبحان الله 33 · الحمد لله 33 · الله أكبر 34, creating the bubbles if needed.
            val tasbih = listOf(
                Triple("سبحان الله", 33, PALETTE[0]),
                Triple("الحمد لله", 33, PALETTE[1]),
                Triple("الله أكبر", 34, PALETTE[2]),
            ).map { (n, c, col) -> Step(db.findOrCreateDhikr(n, col), c) }
            dhikrs = db.summaries(0).map { it.dhikr }
            list.removeAllViews()
            tasbih.forEach { addRow(it) }
            if (nameInput.text.isNullOrBlank()) nameInput.setText(R.string.default_routine_name)
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) R.string.new_routine else R.string.edit_routine)
            .setView(view)
            .setPositiveButton(R.string.save, null)
            .setNeutralButton(R.string.save_and_start, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            fun save(start: Boolean) {
                val steps = readSteps()
                if (steps.isEmpty()) {
                    android.widget.Toast.makeText(this, R.string.steps_required, android.widget.Toast.LENGTH_SHORT).show()
                    return
                }
                val name = nameInput.text?.toString()?.trim().orEmpty()
                    .ifEmpty { getString(R.string.default_routine_name) }
                val r = Routine(existing?.id ?: 0, name, steps)
                db.saveRoutine(r)
                dialog.dismiss()
                onSaved()
                if (start) startRoutine(r)
            }
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener { save(false) }
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener { save(true) }
        }
        dialog.show()
    }

    protected fun showRevealDialog() {
        val values = intArrayOf(3, 5, 6, 7, 10, 0)
        val labels = values.map { if (it == 0) getString(R.string.reveal_always) else getString(R.string.reveal_n, it) }
            .toTypedArray()
        val current = values.indexOf(Prefs.reveal(this)).let { if (it < 0) 2 else it }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.reveal_setting)
            .setSingleChoiceItems(labels, current) { d, which ->
                Prefs.setReveal(this, values[which])
                BubbleService.refresh(this)
                d.dismiss()
            }
            .show()
    }

    // ---------------- random reminders ----------------

    protected fun showRemindersDialog() {
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.dialog_reminders, null)
        val on = view.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.remindOn)
        val timesGroup = view.findViewById<ChipGroup>(R.id.timesGroup)
        val everyGroup = view.findViewById<ChipGroup>(R.id.everyGroup)
        val fromBtn = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.fromBtn)
        val toBtn = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.toBtn)
        val whichBtn = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.whichBtn)
        val nextText = view.findViewById<TextView>(R.id.nextText)
        val nf = java.text.NumberFormat.getIntegerInstance(appLocale)

        var times = Prefs.remindTimes(this)
        var every = Prefs.remindEvery(this)
        var from = Prefs.remindFrom(this)
        var to = Prefs.remindTo(this)
        var chosen = Prefs.remindDhikrs(this)
        on.isChecked = Prefs.remindOn(this)

        fun chip(group: ChipGroup, text: String, checked: Boolean, onPick: () -> Unit) {
            val c = inflater.inflate(R.layout.item_choice_chip, group, false) as Chip
            c.id = View.generateViewId(); c.text = text
            group.addView(c); c.isChecked = checked
            c.setOnCheckedChangeListener { _, isChecked -> if (isChecked) onPick() }
        }
        listOf(1, 3).forEach { n ->
            chip(timesGroup, resources.getQuantityString(R.plurals.times, n, nf.format(n)), n == times) { times = n }
        }
        val everyOptions = intArrayOf(15, 30, 60, 120, 180)
        if (every !in everyOptions) every = 60
        everyOptions.forEach { m ->
            val label = if (m < 60) getString(R.string.every_min, nf.format(m))
            else resources.getQuantityString(R.plurals.every_hours, m / 60, nf.format(m / 60))
            chip(everyGroup, label, m == every) { every = m }
        }

        val timeFmt = java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT).withLocale(appLocale)
        fun hourLabel(h: Int) = java.time.LocalTime.of(h, 0).format(timeFmt)
        fun refreshHours() { fromBtn.text = hourLabel(from); toBtn.text = hourLabel(to) }
        fun pickHour(current: Int, onPick: (Int) -> Unit) {
            android.app.TimePickerDialog(this, { _, h, _ -> onPick(h); refreshHours() }, current, 0,
                android.text.format.DateFormat.is24HourFormat(this)).show()
        }
        fromBtn.setOnClickListener { pickHour(from) { from = it } }
        toBtn.setOnClickListener { pickHour(to) { to = it } }
        refreshHours()

        val all = db.summaries(0).map { it.dhikr }
        fun refreshWhich() {
            val n = chosen.count { id -> all.any { it.id == id } }
            whichBtn.text = if (n == 0) getString(R.string.remind_all) else getString(R.string.remind_some, nf.format(n))
        }
        whichBtn.setOnClickListener {
            val checked = BooleanArray(all.size) { it < all.size && all[it].id in chosen }
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.remind_which)
                .setMultiChoiceItems(all.map { it.name }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    chosen = all.filterIndexed { i, _ -> checked[i] }.map { it.id }.toSet()
                    refreshWhich()
                }
                .setNeutralButton(R.string.remind_all) { _, _ -> chosen = emptySet(); refreshWhich() }
                .show()
        }
        refreshWhich()

        fun refreshNext() {
            val next = Reminders.describeNext(this)
            nextText.text = if (next == null) "" else getString(
                R.string.remind_next,
                next.atZone(Reminders.zone).format(
                    java.time.format.DateTimeFormatter.ofPattern("EEE HH:mm", appLocale)
                )
            )
        }
        refreshNext()

        fun saveAll() {
            Prefs.setRemindOn(this, on.isChecked)
            Prefs.setRemindTimes(this, times)
            Prefs.setRemindEvery(this, every)
            Prefs.setRemindHours(this, from, to)
            Prefs.setRemindDhikrs(this, chosen)
            Reminders.schedule(this)
        }

        view.findViewById<View>(R.id.tryBtn).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                android.widget.Toast.makeText(this, R.string.overlay_needed, android.widget.Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            saveAll()
            if (Reminders.fire(this)) moveTaskToBack(true)
            else android.widget.Toast.makeText(this, R.string.remind_busy, android.widget.Toast.LENGTH_SHORT).show()
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.reminders)
            .setView(view)
            .setPositiveButton(R.string.save) { _, _ ->
                saveAll()
                if (on.isChecked) {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                    if (!Settings.canDrawOverlays(this)) {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---------------- layout on any screen ----------------

    /**
     * Keeps content clear of the status bar, navigation bar and camera cut-out (Android 15
     * draws apps edge to edge), and centres it with a readable maximum width on tablets
     * and in landscape.
     */
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        // Draw under the status and navigation bars; fitScreen() keeps content clear of them.
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
    }

    /**
     * Keeps [root] clear of the system bars and centres [content] at most 720dp wide.
     * With a [header], the header reaches under the status bar (its top padding grows by the
     * bar's height) and the status bar icons are drawn light on it.
     */
    protected fun fitScreen(root: View, content: View, header: View? = null) {
        val headerTop = header?.paddingTop ?: 0
        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = header == null && !night
            isAppearanceLightNavigationBars = !night
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            if (header != null) {
                v.setPadding(bars.left, 0, bars.right, bars.bottom)
                header.setPadding(header.paddingLeft, headerTop + bars.top, header.paddingRight, header.paddingBottom)
            } else {
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            }
            insets
        }
        val maxWidth = (720 * resources.displayMetrics.density).toInt()
        val minSide = (16 * resources.displayMetrics.density).toInt()
        root.addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
            val side = maxOf(minSide, ((r - l) - root.paddingLeft - root.paddingRight - maxWidth) / 2)
            if (content.paddingStart != side || content.paddingEnd != side) {
                content.setPaddingRelative(side, content.paddingTop, side, content.paddingBottom)
            }
        }
    }
}
