package com.dhikr.bubble.poke

import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import com.dhikr.bubble.BaseActivity
import com.dhikr.bubble.R
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.io.IOException
import kotlin.concurrent.thread

/** Sign in, or create an account, with a phone number and a password. */
class AccountActivity : BaseActivity() {

    private var signup = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_account)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }
        fitScreen(findViewById(R.id.root), findViewById(R.id.content))

        val mode = findViewById<MaterialButtonToggleGroup>(R.id.mode)
        val nameLayout = findViewById<TextInputLayout>(R.id.nameLayout)
        val name = findViewById<TextInputEditText>(R.id.name)
        val phone = findViewById<TextInputEditText>(R.id.phone)
        val password = findViewById<TextInputEditText>(R.id.password)
        val error = findViewById<TextView>(R.id.error)
        val go = findViewById<MaterialButton>(R.id.go)
        val progress = findViewById<View>(R.id.progress)

        mode.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            signup = id == R.id.modeSignup
            nameLayout.visibility = if (signup) View.VISIBLE else View.GONE
            go.setText(if (signup) R.string.create_account else R.string.sign_in)
            error.visibility = View.GONE
        }

        fun submit() {
            val ph = phone.text?.toString()?.trim().orEmpty()
            val pw = password.text?.toString().orEmpty()
            val nm = name.text?.toString()?.trim().orEmpty()
            val problem = when {
                signup && nm.isEmpty() -> getString(R.string.err_bad_name)
                ph.isEmpty() -> getString(R.string.err_bad_phone)
                pw.length < 6 -> getString(R.string.err_bad_password)
                else -> null
            }
            if (problem != null) { error.text = problem; error.visibility = View.VISIBLE; return }
            error.visibility = View.GONE
            progress.visibility = View.VISIBLE
            go.isEnabled = false
            val wasSignup = signup
            thread {
                val msg = try {
                    if (wasSignup) Api.signup(this, ph, pw, nm) else Api.login(this, ph, pw)
                    null
                } catch (e: Exception) {
                    errorText(e)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    progress.visibility = View.GONE
                    go.isEnabled = true
                    if (msg == null) {
                        Push.register(this)
                        Pokes.sync(this)
                        setResult(RESULT_OK)
                        finish()
                    } else {
                        error.text = msg
                        error.visibility = View.VISIBLE
                    }
                }
            }
        }

        go.setOnClickListener { submit() }
        password.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { submit(); true } else false
        }
    }
}

/** A message for the user about a failed server call. */
fun BaseActivity.errorText(e: Exception): String = when {
    e is ApiError -> when (e.code) {
        "bad_phone" -> getString(R.string.err_bad_phone)
        "bad_password" -> getString(R.string.err_bad_password)
        "bad_name" -> getString(R.string.err_bad_name)
        "phone_taken" -> getString(R.string.err_phone_taken)
        "wrong_login" -> getString(R.string.err_wrong_login)
        "too_many", "too_fast" -> getString(R.string.err_too_many)
        "not_on_app" -> getString(R.string.err_not_on_app)
        "is_you" -> getString(R.string.err_is_you)
        "signed_out" -> getString(R.string.err_signed_out)
        "not_configured" -> getString(R.string.err_not_configured)
        else -> getString(R.string.err_server, e.code)
    }
    e is IOException -> getString(R.string.err_network)
    else -> getString(R.string.err_server, e.javaClass.simpleName)
}
