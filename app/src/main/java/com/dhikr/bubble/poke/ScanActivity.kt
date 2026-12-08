package com.dhikr.bubble.poke

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.dhikr.bubble.R
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The app's own QR scanner: camera preview + zxing, so it works offline and needs nothing
 * downloaded. Returns the scanned text as [EXTRA_TEXT] (a friend link or code).
 */
class ScanActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TEXT = "text"
    }

    private lateinit var preview: PreviewView
    private lateinit var executor: ExecutorService
    private val found = AtomicBoolean(false)

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startCamera() else {
            Toast.makeText(this, R.string.camera_needed, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        executor = Executors.newSingleThreadExecutor()
        val dp = { v: Float -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt() }

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))

        // A square frame to aim with.
        val frame = View(this).apply {
            background = GradientDrawable().apply {
                setStroke(dp(3f), Color.WHITE)
                cornerRadius = dp(20f).toFloat()
            }
        }
        root.addView(frame, FrameLayout.LayoutParams(dp(250f), dp(250f), Gravity.CENTER))

        val hint = TextView(this).apply {
            setText(R.string.scan_hint)
            setTextColor(Color.WHITE)
            textSize = 17f
            gravity = Gravity.CENTER
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
            setPadding(dp(24f), 0, dp(24f), 0)
        }
        root.addView(hint, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = dp(72f) })

        val close = ImageButton(this).apply {
            setImageResource(R.drawable.ic_close)
            setColorFilter(Color.WHITE)
            background = null
            contentDescription = getString(android.R.string.cancel)
            setOnClickListener { finish() }
        }
        root.addView(close, FrameLayout.LayoutParams(dp(56f), dp(56f), Gravity.TOP or Gravity.START).apply {
            topMargin = dp(8f); marginStart = dp(8f)
        })
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }
        setContentView(root)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            askCamera.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = runCatching { future.get() }.getOrNull() ?: return@addListener fail()
            val shown = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            val reader = MultiFormatReader().apply {
                setHints(mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.TRY_HARDER to true,
                ))
            }
            analysis.setAnalyzer(executor) { image -> decode(reader, image) }
            val camera = if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA
            else CameraSelector.DEFAULT_FRONT_CAMERA
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, camera, shown, analysis)
            } catch (e: Exception) {
                fail()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun decode(reader: MultiFormatReader, image: ImageProxy) {
        try {
            if (found.get()) return
            // The Y (brightness) plane is all zxing needs.
            val plane = image.planes[0]
            val w = image.width
            val h = image.height
            val buf = plane.buffer
            val stride = plane.rowStride
            val data = ByteArray(w * h)
            if (stride == w) {
                buf.rewind(); buf.get(data, 0, minOf(data.size, buf.remaining()))
            } else {
                for (row in 0 until h) {
                    buf.position(row * stride)
                    buf.get(data, row * w, w)
                }
            }
            val source = PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false)
            val text = try {
                reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
            } catch (e: NotFoundException) {
                // Light-on-dark codes (e.g. a phone in dark mode).
                try { reader.decodeWithState(BinaryBitmap(HybridBinarizer(source.invert()))).text }
                catch (e2: NotFoundException) { null }
            } finally {
                reader.reset()
            }
            if (text != null && found.compareAndSet(false, true)) {
                runOnUiThread {
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_TEXT, text))
                    finish()
                }
            }
        } catch (e: Exception) {
            // A bad frame: try the next one.
        } finally {
            image.close()
        }
    }

    private fun fail() {
        Toast.makeText(this, R.string.scan_failed, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
    }
}
