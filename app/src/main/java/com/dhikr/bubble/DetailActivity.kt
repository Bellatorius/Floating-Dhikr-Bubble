package com.dhikr.bubble

import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.dhikr.bubble.data.Dhikr
import com.dhikr.bubble.data.Stats
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

class DetailActivity : BaseActivity() {

    companion object { const val EXTRA_ID = "id" }

    private var dhikrId: Long = -1
    private var dhikr: Dhikr? = null
    private var stats: Stats? = null

    private lateinit var toolbar: MaterialToolbar
    private lateinit var totalText: TextView
    private lateinit var sessionBtn: MaterialButton
    private lateinit var grid: GridLayout
    private lateinit var chart: BarChartView
    private lateinit var hourChart: BarChartView
    private lateinit var toggle: MaterialButtonToggleGroup
    private lateinit var sessionsList: LinearLayout
    private lateinit var noSessions: TextView

    private val nf by lazy { NumberFormat.getIntegerInstance(appLocale) }
    private val listener: () -> Unit = { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)
        toolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        fitScreen(findViewById(R.id.root), findViewById(R.id.content))

        dhikrId = intent.getLongExtra(EXTRA_ID, -1)
        totalText = findViewById(R.id.totalText)
        sessionBtn = findViewById(R.id.sessionBtn)
        grid = findViewById(R.id.statsGrid)
        chart = findViewById(R.id.chart)
        hourChart = findViewById(R.id.hourChart)
        toggle = findViewById(R.id.rangeToggle)
        sessionsList = findViewById(R.id.sessionsList)
        noSessions = findViewById(R.id.noSessions)

        toggle.check(R.id.rangeDays)
        toggle.addOnButtonCheckedListener { _, _, isChecked -> if (isChecked) drawChart() }
        sessionBtn.setOnClickListener {
            if (db.activeSession()?.dhikrId == dhikrId) { stopBubble(); refresh() } else dhikr?.let { askAndStart(it) }
        }
    }

    override fun onResume() {
        super.onResume()
        BubbleState.addListener(listener)
        refresh()
    }

    override fun onPause() {
        BubbleState.removeListener(listener)
        super.onPause()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.detail, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> { finish(); true }
        R.id.edit -> { dhikr?.let { d -> showDhikrDialog(d) { refresh() } }; true }
        R.id.delete -> { confirmDelete(); true }
        else -> super.onOptionsItemSelected(item)
    }

    private fun confirmDelete() {
        val d = dhikr ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.delete_title, d.name))
            .setMessage(R.string.delete_message)
            .setPositiveButton(R.string.delete) { _, _ ->
                if (db.activeSession()?.dhikrId == d.id) stopBubble()
                db.deleteDhikr(d.id)
                finish()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun refresh() {
        val d = db.dhikr(dhikrId) ?: run { finish(); return }
        dhikr = d
        toolbar.title = d.name
        val (sessionCount, best) = db.sessionStats(d.id)
        val s = Stats(db.dailyCounts(d.id), sessionCount, best, locale = appLocale)
        stats = s

        totalText.text = nf.format(s.total)
        chart.barColor = d.color
        hourChart.barColor = d.color

        val running = db.activeSession()?.dhikrId == d.id
        sessionBtn.setText(if (running) R.string.end_session else R.string.start_session)
        sessionBtn.setIconResource(if (running) R.drawable.ic_stop else R.drawable.ic_play)

        val df = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(appLocale)
        val bestDay = s.bestDay
        val tiles = listOf(
            getString(R.string.stat_today) to nf.format(s.todayCount),
            getString(R.string.stat_yesterday) to nf.format(s.yesterdayCount),
            getString(R.string.stat_week) to nf.format(s.thisWeek),
            getString(R.string.stat_last_week) to nf.format(s.lastWeek),
            getString(R.string.stat_month) to nf.format(s.thisMonth),
            getString(R.string.stat_year) to nf.format(s.thisYear),
            getString(R.string.stat_sessions) to nf.format(s.sessionCount),
            getString(R.string.stat_avg_session) to nf.format(s.avgPerSession),
            getString(R.string.stat_best_session) to nf.format(s.bestSession),
            getString(R.string.stat_avg_day) to nf.format(s.avgPerActiveDay),
            getString(R.string.stat_streak) to resources.getQuantityString(R.plurals.days, s.currentStreak, nf.format(s.currentStreak)),
            getString(R.string.stat_longest_streak) to resources.getQuantityString(R.plurals.days, s.longestStreak, nf.format(s.longestStreak)),
            getString(R.string.stat_active_days) to nf.format(s.activeDays),
            getString(R.string.stat_best_day) to (bestDay?.let { "${nf.format(it.second)}\n${it.first.format(df)}" } ?: "—"),
        )
        grid.removeAllViews()
        // 2 columns on phones, more on wide screens (content is capped at 720dp).
        val widthDp = minOf(resources.configuration.screenWidthDp, 720)
        grid.columnCount = (widthDp / 170).coerceIn(2, 4)
        val inflater = LayoutInflater.from(this)
        tiles.forEach { (label, value) ->
            val tile = inflater.inflate(R.layout.item_stat, grid, false)
            tile.findViewById<TextView>(R.id.value).text = value
            tile.findViewById<TextView>(R.id.label).text = label
            tile.layoutParams = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply {
                width = 0
                val m = (4 * resources.displayMetrics.density).toInt()
                setMargins(m, m, m, m)
            }
            grid.addView(tile)
        }

        drawChart()
        val hours = db.hourlyCounts(d.id)
        hourChart.setBars(hours.mapIndexed { h, v -> com.dhikr.bubble.data.Bar(nf.format(h), v) }, every = 3)
        drawSessions(d)
    }

    private fun drawChart() {
        val s = stats ?: return
        when (toggle.checkedButtonId) {
            R.id.rangeWeeks -> chart.setBars(s.lastWeeks(12), every = 2)
            R.id.rangeMonths -> chart.setBars(s.lastMonths(12), every = 1)
            R.id.rangeMonth -> chart.setBars(s.lastDays(30), every = 5)
            else -> chart.setBars(s.lastDays(7))
        }
    }

    private val sessionFmt by lazy {
        DateTimeFormatter.ofPattern("EEE d MMM yyyy  ·  HH:mm", appLocale)
    }

    private fun duration(totalSeconds: Long): String {
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val sec = totalSeconds % 60
        return when {
            h > 0 -> getString(R.string.duration_hm, nf.format(h), nf.format(m))
            m > 0 -> getString(R.string.duration_ms, nf.format(m), nf.format(sec))
            else -> getString(R.string.duration_s, nf.format(sec))
        }
    }

    private fun drawSessions(d: Dhikr) {
        val sessions = db.sessions(d.id)
        sessionsList.removeAllViews()
        noSessions.visibility = if (sessions.isEmpty()) View.VISIBLE else View.GONE
        val inflater = LayoutInflater.from(this)
        sessions.forEach { s ->
            val row = inflater.inflate(R.layout.item_session, sessionsList, false)
            val isLive = s.endedAt == null
            val count = if (isLive && BubbleState.sessionId == s.id) BubbleState.count else s.count
            row.findViewById<TextView>(R.id.when_).text =
                Instant.ofEpochMilli(s.startedAt).atZone(ZoneId.systemDefault()).format(sessionFmt)
            row.findViewById<TextView>(R.id.duration).text = if (isLive) getString(R.string.running_now)
            else duration(((s.endedAt!! - s.startedAt) / 1000).coerceAtLeast(0))
            row.findViewById<TextView>(R.id.count).text = nf.format(count)
            row.setOnLongClickListener {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.delete_session_title)
                    .setMessage(getString(R.string.delete_session_message, count))
                    .setPositiveButton(R.string.delete) { _, _ ->
                        if (isLive) stopBubble()
                        db.deleteSession(s.id)
                        refresh()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                true
            }
            sessionsList.addView(row)
        }
    }
}
