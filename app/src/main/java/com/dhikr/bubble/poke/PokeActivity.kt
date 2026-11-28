package com.dhikr.bubble.poke

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.dhikr.bubble.BaseActivity
import com.dhikr.bubble.PALETTE
import com.dhikr.bubble.PRESETS
import com.dhikr.bubble.R
import com.dhikr.bubble.circle
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import kotlin.concurrent.thread

/** People you can poke with a dhikr, and the pokes you got. */
class PokeActivity : BaseActivity() {

    private lateinit var peopleList: LinearLayout
    private lateinit var receivedList: LinearLayout
    private lateinit var notice: TextView
    private lateinit var progress: View
    private var contacts: List<Person> = emptyList()
    private var askedLogin = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_poke)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }
        fitScreen(findViewById(R.id.root), findViewById(R.id.content))

        peopleList = findViewById(R.id.people)
        receivedList = findViewById(R.id.received)
        notice = findViewById(R.id.notice)
        progress = findViewById(R.id.progress)
        findViewById<ExtendedFloatingActionButton>(R.id.addFab).setOnClickListener { addPersonDialog() }
    }

    override fun onResume() {
        super.onResume()
        if (!Api.configured) {
            showNotice(getString(R.string.err_not_configured))
            renderReceived()
            return
        }
        if (!Account.signedIn(this)) {
            if (askedLogin) { finish(); return }
            askedLogin = true
            startActivity(Intent(this, AccountActivity::class.java))
            return
        }
        val me = Account.me(this)!!
        findViewById<TextView>(R.id.me).text = getString(R.string.signed_in_as, me.name, me.phone)
        askNotificationPermission()
        if (!Settings.canDrawOverlays(this)) {
            showNotice(getString(R.string.poke_overlay_hint)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        } else {
            notice.visibility = View.GONE
        }
        Push.register(this)
        Pokes.sync(this)
        load()
        renderReceived()
    }

    private fun showNotice(text: String, onClick: (() -> Unit)? = null) {
        notice.text = text
        notice.visibility = View.VISIBLE
        notice.setOnClickListener(onClick?.let { f -> View.OnClickListener { f() } })
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.poke, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val inside = Account.signedIn(this)
        menu.findItem(R.id.sign_out).isVisible = inside
        menu.findItem(R.id.delete_account).isVisible = inside
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.refresh -> { Pokes.sync(this); load(); true }
        R.id.sign_out -> {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.sign_out)
                .setMessage(R.string.sign_out_message)
                .setPositiveButton(R.string.sign_out) { _, _ ->
                    background({
                        // Stop pushes to this phone, then end the session on the server.
                        runCatching { Api.setFcmToken(this, null) }
                        Push.unregister(this)
                        Api.logout(this)
                    }) { finish() }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            true
        }
        R.id.delete_account -> {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.delete_account)
                .setMessage(R.string.delete_account_message)
                .setPositiveButton(R.string.delete) { _, _ ->
                    background({ Push.unregister(this); Api.deleteAccount(this) }) {
                        Toast.makeText(this, R.string.account_deleted, Toast.LENGTH_LONG).show()
                        finish()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    /** Runs [work] off the main thread, then [then] on it; failures are shown as a message. */
    private fun <T> background(work: () -> T, quiet: Boolean = false, then: (T) -> Unit) {
        progress.visibility = View.VISIBLE
        thread {
            val result = runCatching(work)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                progress.visibility = View.GONE
                result.onSuccess(then).onFailure { e ->
                    if (!quiet) Toast.makeText(this, errorText(e as? Exception ?: Exception(e)), Toast.LENGTH_LONG).show()
                    if (!Account.signedIn(this)) finish()
                }
            }
        }
    }

    private fun load() {
        background({ Api.contacts(this) }) { contacts = it; renderPeople() }
    }

    private fun colorFor(id: Long) = PALETTE[(id % PALETTE.size).toInt()]

    private fun renderPeople() {
        findViewById<View>(R.id.peopleEmpty).visibility = if (contacts.isEmpty()) View.VISIBLE else View.GONE
        peopleList.removeAllViews()
        val inflater = LayoutInflater.from(this)
        contacts.forEach { c ->
            val row = inflater.inflate(R.layout.item_person, peopleList, false)
            row.findViewById<TextView>(R.id.dot).apply {
                background = circle(colorFor(c.id)); text = c.name.take(1)
            }
            row.findViewById<TextView>(R.id.name).text = c.name
            row.findViewById<TextView>(R.id.sub).text =
                if (c.blocked) getString(R.string.blocked) else "⁦${c.phone}⁩"
            row.findViewById<MaterialButton>(R.id.startBtn).apply {
                visibility = if (c.blocked) View.GONE else View.VISIBLE
                setOnClickListener { pokeDialog(c) }
            }
            row.setOnClickListener { if (!c.blocked) pokeDialog(c) else personMenu(c) }
            row.setOnLongClickListener { personMenu(c); true }
            peopleList.addView(row)
        }
    }

    private fun personMenu(c: Person) {
        val items = arrayOf(
            getString(if (c.blocked) R.string.unblock else R.string.block),
            getString(R.string.remove_person),
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(c.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> background({ Api.setBlocked(this, c.id, !c.blocked) }) { load() }
                    1 -> background({
                        if (c.blocked) Api.setBlocked(this, c.id, false)
                        Api.removeContact(this, c.id)
                    }) { load() }
                }
            }
            .show()
    }

    private fun renderReceived() {
        val hist = Pokes.history(this)
        findViewById<View>(R.id.receivedTitle).visibility = if (hist.isEmpty()) View.GONE else View.VISIBLE
        receivedList.removeAllViews()
        val inflater = LayoutInflater.from(this)
        hist.forEach { p ->
            val row = inflater.inflate(R.layout.item_person, receivedList, false)
            row.findViewById<TextView>(R.id.dot).apply {
                background = circle(colorFor(p.from.id)); text = p.from.name.take(1)
            }
            row.findViewById<TextView>(R.id.name).text = getString(R.string.poke_line, p.text, p.count)
            row.findViewById<TextView>(R.id.sub).text = getString(R.string.poke_from_when, p.from.name,
                DateUtils.getRelativeTimeSpanString(p.at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS))
            row.findViewById<MaterialButton>(R.id.startBtn).apply {
                setText(R.string.poke_back)
                setOnClickListener { pokeDialog(p.from, p.text) }
            }
            row.setOnLongClickListener {
                MaterialAlertDialogBuilder(this)
                    .setTitle(p.from.name)
                    .setItems(arrayOf(getString(R.string.block))) { _, _ ->
                        background({ Api.setBlocked(this, p.from.id, true) }) {
                            Toast.makeText(this, getString(R.string.blocked_person, p.from.name), Toast.LENGTH_SHORT).show()
                            load()
                        }
                    }
                    .show()
                true
            }
            receivedList.addView(row)
        }
    }

    private fun addPersonDialog() {
        if (!Api.configured || !Account.signedIn(this)) return
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_phone, null)
        val input = view.findViewById<TextInputEditText>(R.id.phone)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.add_person)
            .setView(view)
            .setPositiveButton(R.string.add) { _, _ ->
                val phone = input.text?.toString()?.trim().orEmpty()
                if (phone.isEmpty()) return@setPositiveButton
                progress.visibility = View.VISIBLE
                thread {
                    val r = runCatching { Api.addContact(this, phone) }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        progress.visibility = View.GONE
                        r.onSuccess {
                            Toast.makeText(this, getString(R.string.person_added, it.name), Toast.LENGTH_SHORT).show()
                            load()
                        }.onFailure { e ->
                            if (e is ApiError && e.code == "not_on_app") inviteDialog()
                            else Toast.makeText(this, errorText(e as? Exception ?: Exception(e)), Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        input.requestFocus()
    }

    private fun inviteDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.err_not_on_app)
            .setMessage(R.string.invite_message)
            .setPositiveButton(R.string.invite) { _, _ ->
                val text = getString(R.string.invite_text, "https://github.com/Bellatorius/Floating-Dhikr-Bubble/releases/latest")
                startActivity(Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pokeDialog(to: Person, preset: String? = null) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_poke, null)
        val dhikr = view.findViewById<MaterialAutoCompleteTextView>(R.id.dhikr)
        val counts = view.findViewById<ChipGroup>(R.id.counts)
        val custom = view.findViewById<TextInputEditText>(R.id.custom)

        val suggestions = (db.summaries(0).map { it.dhikr.name } + PRESETS).distinct()
        dhikr.setSimpleItems(suggestions.toTypedArray())
        dhikr.setText(preset ?: suggestions.firstOrNull().orEmpty(), false)
        dhikr.setAdapter(ArrayAdapter(this, android.R.layout.simple_list_item_1, suggestions))

        var chosen = 3
        listOf(1, 3, 7, 10, 33, 100).forEach { n ->
            counts.addView(Chip(this).apply {
                text = n.toString()
                isCheckable = true
                isChecked = n == chosen
                setOnClickListener { chosen = n; custom.setText("") }
            })
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.poke_title, to.name))
            .setView(view)
            .setPositiveButton(R.string.poke) { _, _ ->
                val text = dhikr.text?.toString()?.trim().orEmpty()
                val n = custom.text?.toString()?.toIntOrNull()?.coerceIn(1, 1000) ?: chosen
                if (text.isEmpty()) return@setPositiveButton
                background({ Api.poke(this, to.id, text, n) }) {
                    Toast.makeText(this, getString(R.string.poke_sent, to.name), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
