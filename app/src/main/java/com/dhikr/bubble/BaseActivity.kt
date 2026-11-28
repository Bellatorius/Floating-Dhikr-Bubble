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
    "ﷲ",                   // Allah ligature
    "۞",                   // Rub el Hizb
    "الله", // the word Allah
    "☪",                   // star and crescent
    "📿",             // prayer beads emoji
    "🕌",             // mosque emoji
    "✦",                   // four-pointed star
)

val PRESETS = listOf(
    "سبحان الله", "الحمد لله", "الله أكبر", "لا إله إلا الله",
    "أستغفر الله", "لا حول ولا قوة إلا بالله", "اللهم صل على محمد",
)

fun startOfToday(): Long = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

fun circle(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

/** Shared behaviour: starting a bubble (with permission checks), dialogs and settings. */
abstract class BaseActivity : AppCompatActivity() {

    protected val db by lazy { Db.get(this) }
    private var pendingStart: Long = -1

    /** The language the screens are currently shown in. */
    protected val appLocale: Locale get() = resources.configuration.locales[0]

    override fun onResume() {
        super.onResume()
        if (pendingStart >= 0 && Settings.canDrawOverlays(this)) {
            val id = pendingStart
            pendingStart = -1
            BubbleService.start(this, id)
            moveTaskToBack(true)
        } else {
            pendingStart = -1
        }
    }

    protected fun startBubble(dhikrId: Long) {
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
                    pendingStart = dhikrId
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                    )
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        BubbleService.start(this, dhikrId)
        // Get out of the way so the bubble can be used over other apps.
        moveTaskToBack(true)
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
                    setOnClickListener { name.setText(p); name.setSelection(p.length) }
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
}
