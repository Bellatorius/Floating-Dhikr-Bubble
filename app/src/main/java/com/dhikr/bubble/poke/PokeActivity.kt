package com.dhikr.bubble.poke

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.dhikr.bubble.BaseActivity
import com.dhikr.bubble.PALETTE
import com.dhikr.bubble.PRESETS
import com.dhikr.bubble.R
import com.dhikr.bubble.circle
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.IOException
import kotlin.concurrent.thread

/**
 * Poke friends. No sign-in: the first time, you type your name and get a friend code (and its
 * QR). Friends add each other by typing or scanning that code, then poke each other with a dhikr.
 */
class PokeActivity : BaseActivity() {

    private lateinit var peopleList: LinearLayout
    private lateinit var receivedList: LinearLayout
    private lateinit var notice: TextView
    private lateinit var progress: View
    private var contacts: List<Person> = emptyList()
    private var askingName = false
    /** A friend code from a scanned QR / opened link, offered once the user has a code. */
    private var linkCode: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_poke)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }
        fitScreen(findViewById(R.id.root), findViewById(R.id.content), findViewById(R.id.header))

        peopleList = findViewById(R.id.people)
        receivedList = findViewById(R.id.received)
        notice = findViewById(R.id.notice)
        progress = findViewById(R.id.progress)
        findViewById<ExtendedFloatingActionButton>(R.id.addFab).setOnClickListener { addFriendDialog() }
        findViewById<ExtendedFloatingActionButton>(R.id.scanFab).setOnClickListener {
            if (!Api.configured) return@setOnClickListener
            if (!Account.registered(this)) nameDialog(rename = false) else scanFriend()
        }
        findViewById<MaterialButton>(R.id.shareCode).setOnClickListener { shareCode() }
        findViewById<MaterialButton>(R.id.copyCode).setOnClickListener { copyCode() }
        findViewById<TextView>(R.id.myName).setOnClickListener { nameDialog(rename = true) }
        if (savedInstanceState == null) takeLink(intent)
        else linkCode = savedInstanceState.getString("linkCode")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeLink(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("linkCode", linkCode)
    }

    /** A friend's QR scanned with the phone camera, or their shared link, opens this screen. */
    private fun takeLink(intent: Intent?) {
        val data = intent?.data ?: return
        linkCode = Api.parseCode(data.toString()).ifEmpty { null }
    }

    private fun offerLinkedFriend() {
        val code = linkCode ?: return
        linkCode = null
        val me = Account.me(this)
        if (me != null && me.code == code) return
        if (contacts.any { it.code == code }) return
        val pretty = Person.pretty(code)
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.add_from_link, pretty))
            .setMessage(getString(R.string.add_from_link_text, pretty))
            .setPositiveButton(R.string.add) { _, _ -> addFriend(code) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (!Api.configured) {
            showNotice(getString(R.string.err_not_configured))
            renderReceived()
            return
        }
        if (!Account.registered(this)) {
            showMe(null)
            if (!askingName) nameDialog(rename = false)
            renderReceived()
            return
        }
        val me = Account.me(this)!!
        showMe(me)
        // Accounts from the phone + password version have no code saved yet.
        if (me.code.isEmpty()) background({ Api.me(this) }) { showMe(it) }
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

    // ---------------- my code ----------------

    private fun showMe(me: Person?) {
        val card = findViewById<MaterialCardView>(R.id.myCard)
        if (me == null || me.code.isEmpty()) { card.visibility = View.GONE; return }
        card.visibility = View.VISIBLE
        findViewById<TextView>(R.id.myCode).text = me.prettyCode
        findViewById<TextView>(R.id.myName).text = getString(R.string.your_name_is, me.name)
        val qr = findViewById<ImageView>(R.id.myQr)
        if (qr.tag != me.code) {
            qr.setImageBitmap(qrBitmap(Api.friendLink(me.code), 512))
            qr.tag = me.code
        }
        invalidateOptionsMenu()
    }

    private fun qrBitmap(text: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
        val px = IntArray(size * size) { i -> if (m[i % size, i / size]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    private fun shareCode() {
        val me = Account.me(this) ?: return
        val text = getString(R.string.share_code_text, me.prettyCode, Api.friendLink(me.code))
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
    }

    private fun copyCode() {
        val me = Account.me(this) ?: return
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("code", me.prettyCode))
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    /** First time: ask for a name and get a code. Later: change the name. */
    private fun nameDialog(rename: Boolean) {
        val (view, layout, input) = inputDialogView()
        layout.hint = getString(R.string.your_name)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_VARIATION_PERSON_NAME
        if (rename) input.setText(Account.me(this)?.name.orEmpty())
        askingName = true
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (rename) R.string.change_name else R.string.welcome_pokes)
            .setMessage(if (rename) null else getString(R.string.welcome_pokes_text))
            .setView(view)
            .setPositiveButton(if (rename) R.string.save else R.string.get_my_code, null)
            .setNegativeButton(android.R.string.cancel) { _, _ -> if (!rename) finish() }
            .setOnDismissListener { askingName = false }
            .setCancelable(rename)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = input.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) { layout.error = getString(R.string.err_bad_name); return@setOnClickListener }
            dialog.dismiss()
            background({ if (rename) Api.rename(this, name) else Api.register(this, name) }) { me ->
                showMe(me)
                if (!rename) onResume()
            }
        }
        input.requestFocus()
    }

    private fun inputDialogView(): Triple<View, TextInputLayout, TextInputEditText> {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_code, null)
        return Triple(view, view.findViewById(R.id.inputLayout), view.findViewById(R.id.input))
    }

    // ---------------- notices and menu ----------------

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
        val inside = Account.registered(this)
        menu.findItem(R.id.change_name).isVisible = inside
        menu.findItem(R.id.delete_account).isVisible = inside
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.refresh -> { Pokes.sync(this); load(); true }
        R.id.change_name -> { nameDialog(rename = true); true }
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
    private fun <T> background(work: () -> T, then: (T) -> Unit) {
        progress.visibility = View.VISIBLE
        thread {
            val result = runCatching(work)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                progress.visibility = View.GONE
                result.onSuccess(then).onFailure { e ->
                    Toast.makeText(this, errorText(e), Toast.LENGTH_LONG).show()
                    if (!Account.registered(this)) recreate()
                }
            }
        }
    }

    // ---------------- friends ----------------

    private fun load() {
        background({ Api.contacts(this) }) { contacts = it; renderPeople(); offerLinkedFriend() }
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
                if (c.blocked) getString(R.string.blocked) else "⁦${c.prettyCode}⁩"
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

    private fun addFriendDialog() {
        if (!Api.configured) return
        if (!Account.registered(this)) { nameDialog(rename = false); return }
        val (view, layout, input) = inputDialogView()
        layout.hint = getString(R.string.friend_code)
        layout.helperText = getString(R.string.friend_code_helper)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        input.textDirection = View.TEXT_DIRECTION_LTR
        input.addTextChangedListener(CodeFormatter(input))
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.add_friend)
            .setView(view)
            .setPositiveButton(R.string.add) { _, _ -> addFriend(input.text?.toString().orEmpty()) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        view.findViewById<MaterialButton>(R.id.scan).apply {
            visibility = View.VISIBLE
            setOnClickListener { dialog.dismiss(); scanFriend() }
        }
        input.requestFocus()
    }

    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val text = r.data?.getStringExtra(ScanActivity.EXTRA_TEXT) ?: return@registerForActivityResult
        val code = Api.parseCode(text)
        if (code.length != 6) Toast.makeText(this, R.string.err_bad_code, Toast.LENGTH_LONG).show()
        else addFriend(code)
    }

    /** The app's own camera scanner; works offline, nothing to download. */
    private fun scanFriend() {
        scanLauncher.launch(Intent(this, ScanActivity::class.java))
    }

    private fun addFriend(raw: String) {
        val code = Api.parseCode(raw)
        if (code.isEmpty()) return
        progress.visibility = View.VISIBLE
        thread {
            val r = runCatching { Api.addContact(this, code) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                progress.visibility = View.GONE
                r.onSuccess {
                    Toast.makeText(this, getString(R.string.person_added, it.name), Toast.LENGTH_SHORT).show()
                    load()
                }.onFailure { e -> Toast.makeText(this, errorText(e), Toast.LENGTH_LONG).show() }
            }
        }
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

    /** A message for the user about a failed server call. */
    private fun errorText(e: Throwable): String = when (e) {
        is ApiError -> when (e.code) {
            "bad_name" -> getString(R.string.err_bad_name)
            "bad_code" -> getString(R.string.err_bad_code)
            "no_such_code" -> getString(R.string.err_no_such_code)
            "is_you" -> getString(R.string.err_is_you)
            "too_many", "too_fast" -> getString(R.string.err_too_many)
            "signed_out" -> getString(R.string.err_signed_out)
            "not_configured" -> getString(R.string.err_not_configured)
            else -> getString(R.string.err_server, e.code)
        }
        is IOException -> getString(R.string.err_network)
        else -> getString(R.string.err_server, e.javaClass.simpleName)
    }
}

/**
 * Types friend codes as "ABC-DEF": capitals, and the dash appears by itself after the third
 * character. Backspace over the dash works. Pasted links are left alone (Api reads them).
 */
private class CodeFormatter(private val input: android.widget.EditText) : android.text.TextWatcher {
    private var busy = false
    private var deleting = false

    override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
        deleting = after < count
    }

    override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}

    override fun afterTextChanged(s: android.text.Editable) {
        if (busy || s.contains('/') || s.contains(':')) return
        val clean = s.filter { it.isLetterOrDigit() }.toString().uppercase().take(6)
        val shown = when {
            clean.length > 3 -> clean.substring(0, 3) + "-" + clean.substring(3)
            clean.length == 3 && !deleting -> "$clean-"
            else -> clean
        }
        if (shown == s.toString()) return
        busy = true
        s.replace(0, s.length, shown)
        input.setSelection(shown.length)
        busy = false
    }
}
