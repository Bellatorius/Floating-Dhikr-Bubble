package com.dhikr.bubble

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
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

val PRESETS = listOf(
    "سبحان الله", "الحمد لله", "الله أكبر", "لا إله إلا الله",
    "أستغفر الله", "لا حول ولا قوة إلا بالله", "اللهم صل على محمد",
)

fun startOfToday(): Long = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

fun circle(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

/** Shared behaviour: starting a bubble (with permission checks) and the create/edit dialog. */
abstract class BaseActivity : AppCompatActivity() {

    protected val db by lazy { Db.get(this) }
    private var pendingStart: Long = -1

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
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_dhikr, null)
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
                    setTextColor(Color.WHITE); textSize = 16f; gravity = android.view.Gravity.CENTER
                    layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                })
                setOnClickListener { chosen = c; refreshSwatches() }
            }
            swatches += f
            colors.addView(f)
        }
        refreshSwatches()

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) R.string.new_bubble else R.string.edit_bubble)
            .setView(view)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val n = name.text?.toString()?.trim().orEmpty()
                if (n.isEmpty()) { name.error = getString(R.string.name_required); return@setOnClickListener }
                val t = target.text?.toString()?.toIntOrNull()?.coerceIn(0, 1_000_000) ?: 0
                val id = if (existing == null) db.addDhikr(n, chosen, t)
                else { db.updateDhikr(existing.id, n, chosen, t); BubbleService.refresh(this); existing.id }
                dialog.dismiss()
                onSaved(id)
            }
        }
        dialog.show()
    }

    protected fun showSettingsDialog() {
        val sizes = intArrayOf(52, 64, 80)
        val labels = arrayOf(getString(R.string.size_small), getString(R.string.size_medium), getString(R.string.size_large))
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
}
