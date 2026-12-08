package com.dhikr.bubble

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton

class MainActivity : BaseActivity() {

    private lateinit var list: LinearLayout
    private lateinit var empty: TextView
    private lateinit var activeCard: MaterialCardView
    private lateinit var activeTitle: TextView
    private lateinit var activeText: TextView
    private lateinit var activeDot: TextView

    private val listener: () -> Unit = { refresh() }
    private val nf by lazy { java.text.NumberFormat.getIntegerInstance(appLocale) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        setSupportActionBar(findViewById<MaterialToolbar>(R.id.toolbar))
        fitScreen(findViewById(R.id.root), findViewById(R.id.content))
        Reminders.ensureScheduled(this)

        list = findViewById(R.id.list)
        empty = findViewById(R.id.emptyText)
        activeCard = findViewById(R.id.activeCard)
        activeTitle = findViewById(R.id.activeTitle)
        activeText = findViewById(R.id.activeText)
        activeDot = findViewById(R.id.activeDot)

        findViewById<MaterialButton>(R.id.stopBtn).setOnClickListener { stopBubble(); refresh() }
        findViewById<ExtendedFloatingActionButton>(R.id.addFab).setOnClickListener {
            showDhikrDialog(null) { refresh() }
        }
        findViewById<MaterialButton>(R.id.addRoutine).setOnClickListener {
            showRoutineDialog(null) { refresh() }
        }
    }

    override fun onResume() {
        super.onResume()
        BubbleState.addListener(listener)
        resumeBubbleIfNeeded()
        refresh()
        showLastCrashIfAny()
        com.dhikr.bubble.poke.Pokes.sync(this)
        com.dhikr.bubble.poke.Push.register(this)
    }

    override fun onPause() {
        BubbleState.removeListener(listener)
        super.onPause()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)
        menu.findItem(R.id.vibrate).isChecked = Prefs.vibrate(this)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.vibrate -> {
            val v = !item.isChecked
            item.isChecked = v
            Prefs.setVibrate(this, v)
            true
        }
        R.id.vibration_strength -> { showVibrationDialog(); true }
        R.id.reveal -> { showRevealDialog(); true }
        R.id.pokes -> { startActivity(Intent(this, com.dhikr.bubble.poke.PokeActivity::class.java)); true }
        R.id.reminders -> { showRemindersDialog(); true }
        R.id.size -> { showSizeDialog(); true }
        R.id.language -> { showLanguageDialog(); true }
        else -> super.onOptionsItemSelected(item)
    }

    private fun refresh() {
        val items = db.summaries(startOfToday())
        val active = db.activeSession()
        val activeId = active?.dhikrId ?: -1

        val activeDhikr = items.firstOrNull { it.dhikr.id == activeId }?.dhikr
        if (active != null && activeDhikr != null) {
            activeCard.visibility = View.VISIBLE
            val count = if (BubbleState.sessionId == active.id) BubbleState.count else active.count
            activeTitle.text = activeDhikr.name
            activeText.text = if (BubbleState.sessionId == active.id && BubbleState.countdown) {
                getString(
                    R.string.active_countdown, nf.format(BubbleState.remaining),
                    nf.format(BubbleState.step + 1), nf.format(BubbleState.steps)
                )
            } else {
                getString(R.string.active_session_count, nf.format(count))
            }
            activeDot.background = circle(activeDhikr.color)
            activeDot.text = activeDhikr.name.take(1)
            activeCard.setOnClickListener { showDhikrDialog(activeDhikr) { refresh() } }
        } else {
            activeCard.visibility = View.GONE
        }

        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        findViewById<View>(R.id.bubblesTitle).visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)
        items.forEach { s ->
            val row = inflater.inflate(R.layout.item_dhikr, list, false)
            val dot = row.findViewById<TextView>(R.id.dot)
            dot.background = circle(s.dhikr.color)
            dot.text = s.dhikr.name.take(1)
            row.findViewById<TextView>(R.id.name).text = s.dhikr.name
            row.findViewById<TextView>(R.id.sub).apply {
                visibility = if (s.dhikr.target > 0) View.VISIBLE else View.GONE
                text = getString(R.string.target_n, nf.format(s.dhikr.target))
            }
            val btn = row.findViewById<MaterialButton>(R.id.startBtn)
            val running = s.dhikr.id == activeId
            btn.setText(if (running) R.string.stop else R.string.start)
            btn.setIconResource(if (running) R.drawable.ic_stop else R.drawable.ic_play)
            btn.setOnClickListener {
                if (running) { stopBubble(); refresh() } else askAndStart(s.dhikr)
            }
            // Tap = edit, hold = delete.
            row.setOnClickListener { showDhikrDialog(s.dhikr) { refresh() } }
            row.setOnLongClickListener { confirmDelete(s.dhikr); true }
            list.addView(row)
        }

        // Routines
        val routines = db.routines()
        val routinesList = findViewById<LinearLayout>(R.id.routinesList)
        findViewById<View>(R.id.routinesEmpty).visibility = if (routines.isEmpty()) View.VISIBLE else View.GONE
        routinesList.removeAllViews()
        routines.forEach { r ->
            val row = inflater.inflate(R.layout.item_routine, routinesList, false)
            row.findViewById<TextView>(R.id.name).text = r.name
            row.findViewById<TextView>(R.id.sub).text = routineSummary(r, nf)
            row.findViewById<MaterialButton>(R.id.startBtn).setOnClickListener { startRoutine(r) }
            row.setOnClickListener { showRoutineDialog(r) { refresh() } }
            row.setOnLongClickListener {
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.delete_title, r.name))
                    .setMessage(R.string.delete_routine_message)
                    .setPositiveButton(R.string.delete) { _, _ -> db.deleteRoutine(r.id); refresh() }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                true
            }
            routinesList.addView(row)
        }
    }

    private fun confirmDelete(d: com.dhikr.bubble.data.Dhikr) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.delete_title, d.name))
            .setMessage(R.string.delete_message)
            .setPositiveButton(R.string.delete) { _, _ ->
                if (db.activeSession()?.dhikrId == d.id) stopBubble()
                db.deleteDhikr(d.id)
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
