package me.bipul.ondevicebgremover

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.chip.Chip
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await

class MainActivity : AppCompatActivity() {

    // Card views
    private lateinit var cardOriginal: View
    private lateinit var cardResult: View

    // Image views
    private lateinit var ivOriginal: ImageView
    private lateinit var ivResult: ImageView
    private lateinit var ivDownloadIcon: ImageView

    // Empty states
    private lateinit var emptyOriginal: LinearLayout
    private lateinit var emptyResult: LinearLayout

    // Status chips
    private lateinit var chipOriginalStatus: Chip
    private lateinit var chipResultStatus: Chip
    private lateinit var tvPickHint: TextView

    // Progress / arrow
    private lateinit var progressBar: LinearProgressIndicator
    private lateinit var layoutArrow: LinearLayout
    private lateinit var tvProcessingLabel: TextView

    // Tap-to-view hint inside result card
    private lateinit var tapToViewHint: LinearLayout

    // Fullscreen overlay
    private lateinit var fullscreenOverlay: FrameLayout
    private lateinit var ivFullscreen: ImageView
    private lateinit var fabDownload: FloatingActionButton

    // Data
    private var resultBitmap: Bitmap? = null
    private lateinit var segmenter: SubjectSegmenter

    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            uri?.let { loadAndProcessImage(it) }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()

        val options = SubjectSegmenterOptions.Builder()
            .enableForegroundConfidenceMask()
            .build()
        segmenter = SubjectSegmentation.getClient(options)

        // Tap original card → pick image
        cardOriginal.setOnClickListener {
            pickImageLauncher.launch("image/*")
        }

        // Tap result card → open fullscreen (only if result is ready)
        cardResult.setOnClickListener {
            if (resultBitmap != null) openFullscreen()
        }

        // Fullscreen overlay tap → close
        fullscreenOverlay.setOnClickListener {
            closeFullscreen()
        }

        // FAB inside fullscreen → save
        fabDownload.setOnClickListener {
            saveResultImage()
        }
    }

    private fun bindViews() {
        cardOriginal       = findViewById(R.id.cardOriginal)
        cardResult         = findViewById(R.id.cardResult)
        ivOriginal         = findViewById(R.id.ivOriginal)
        ivResult           = findViewById(R.id.ivResult)
        ivDownloadIcon     = findViewById(R.id.ivDownloadIcon)
        emptyOriginal      = findViewById(R.id.emptyOriginal)
        emptyResult        = findViewById(R.id.emptyResult)
        chipOriginalStatus = findViewById(R.id.chipOriginalStatus)
        chipResultStatus   = findViewById(R.id.chipResultStatus)
        tvPickHint         = findViewById(R.id.tvPickHint)
        progressBar        = findViewById(R.id.progressBar)
        layoutArrow        = findViewById(R.id.layoutArrow)
        tvProcessingLabel  = findViewById(R.id.tvProcessingLabel)
        tapToViewHint      = findViewById(R.id.tapToViewHint)
        fullscreenOverlay  = findViewById(R.id.fullscreenOverlay)
        ivFullscreen       = findViewById(R.id.ivFullscreen)
        fabDownload        = findViewById(R.id.fabDownload)
    }

    // ── Fullscreen ────────────────────────────────────────────────────────────

    private fun openFullscreen() {
        ivFullscreen.setImageBitmap(resultBitmap)
        fullscreenOverlay.visibility = View.VISIBLE
        fullscreenOverlay.alpha = 0f
        fullscreenOverlay.animate().alpha(1f).setDuration(200).start()
    }

    private fun closeFullscreen() {
        fullscreenOverlay.animate()
            .alpha(0f)
            .setDuration(180)
            .withEndAction { fullscreenOverlay.visibility = View.GONE }
            .start()
    }

    override fun onBackPressed() {
        if (fullscreenOverlay.visibility == View.VISIBLE) {
            closeFullscreen()
        } else {
            super.onBackPressed()
        }
    }

    // ── UI State ──────────────────────────────────────────────────────────────

    private fun setProcessingState(isProcessing: Boolean) {
        if (isProcessing) {
            progressBar.visibility      = View.VISIBLE
            layoutArrow.visibility      = View.GONE
            tvProcessingLabel.visibility = View.VISIBLE
            cardOriginal.isClickable    = false
            chipResultStatus.text       = "Processing…"
            chipResultStatus.setTextColor(0xFFAAAAAA.toInt())
        } else {
            progressBar.visibility      = View.GONE
            layoutArrow.visibility      = View.VISIBLE
            tvProcessingLabel.visibility = View.GONE
            cardOriginal.isClickable    = true
        }
    }

    private fun showOriginalImage(bitmap: Bitmap) {
        ivOriginal.setImageBitmap(bitmap)
        emptyOriginal.visibility  = View.GONE
        tvPickHint.visibility     = View.GONE
        chipOriginalStatus.visibility = View.VISIBLE
        chipOriginalStatus.text   = "${bitmap.width}×${bitmap.height}"
    }

    private fun showResultImage(bitmap: Bitmap) {
        ivResult.setImageBitmap(bitmap)
        emptyResult.visibility    = View.GONE
        tapToViewHint.visibility  = View.VISIBLE
        ivDownloadIcon.visibility = View.VISIBLE
        chipResultStatus.text     = "Done ✓"
        chipResultStatus.setTextColor(0xFF6CFFB4.toInt())

        // Subtle pulse animation on the download icon to draw attention
        val scaleX = ObjectAnimator.ofFloat(ivDownloadIcon, "scaleX", 1f, 1.2f, 1f)
        val scaleY = ObjectAnimator.ofFloat(ivDownloadIcon, "scaleY", 1f, 1.2f, 1f)
        AnimatorSet().apply {
            playTogether(scaleX, scaleY)
            duration = 600
            startDelay = 300
            start()
        }
    }

    // ── Image processing ──────────────────────────────────────────────────────

    private fun loadAndProcessImage(uri: Uri) {
        val bitmap = loadScaledBitmap(uri, maxSize = 1024)
        if (bitmap == null) {
            Toast.makeText(this, "Failed to load image", Toast.LENGTH_SHORT).show()
            return
        }

        showOriginalImage(bitmap)

        // Reset result side
        ivResult.setImageDrawable(null)
        resultBitmap = null
        emptyResult.visibility    = View.VISIBLE
        tapToViewHint.visibility  = View.GONE
        ivDownloadIcon.visibility = View.GONE
        chipResultStatus.text     = "Awaiting"
        chipResultStatus.setTextColor(0xFF8A8A9A.toInt())

        setProcessingState(true)

        CoroutineScope(Dispatchers.IO).launch {
            val result = removeBackground(bitmap)
            withContext(Dispatchers.Main) {
                setProcessingState(false)
                if (result != null) {
                    resultBitmap = result
                    showResultImage(result)
                } else {
                    chipResultStatus.text = "Failed"
                    chipResultStatus.setTextColor(0xFFFF6C6C.toInt())
                    Toast.makeText(
                        this@MainActivity,
                        "Segmentation failed — try another image",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private suspend fun removeBackground(bitmap: Bitmap): Bitmap? =
        withContext(Dispatchers.IO) {
            try {
                val inputImage = InputImage.fromBitmap(bitmap, 0)
                val result = segmenter.process(inputImage).await()
                val foregroundMask = result.getForegroundConfidenceMask()
                    ?: return@withContext null

                val width  = bitmap.width
                val height = bitmap.height
                val outPixels      = IntArray(width * height)
                val originalPixels = IntArray(width * height)
                bitmap.getPixels(originalPixels, 0, width, 0, 0, width, height)

                for (i in 0 until width * height) {
                    outPixels[i] = if (foregroundMask.get(i) >= 0.5f)
                        originalPixels[i]
                    else
                        Color.TRANSPARENT
                }

                val outputBitmap =
                    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                outputBitmap.setPixels(outPixels, 0, width, 0, 0, width, height)
                outputBitmap
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }

    // ── Bitmap loading ────────────────────────────────────────────────────────

    private fun loadScaledBitmap(uri: Uri, maxSize: Int): Bitmap? {
        return try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { s ->
                BitmapFactory.decodeStream(s, null, options)
            }
            options.inSampleSize = calculateInSampleSize(options, maxSize, maxSize)
            options.inJustDecodeBounds = false
            contentResolver.openInputStream(uri)?.use { s ->
                BitmapFactory.decodeStream(s, null, options)
            }
        } catch (e: Exception) { null }
    }

    private fun calculateInSampleSize(
        options: BitmapFactory.Options,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        val (height, width) = options.outHeight to options.outWidth
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfH = height / 2
            val halfW = width / 2
            while (halfH / inSampleSize >= reqHeight && halfW / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    // ── Save ──────────────────────────────────────────────────────────────────

    private fun saveResultImage() {
        val bitmap   = resultBitmap ?: return
        val filename = "bg_removed_${System.currentTimeMillis()}.png"

        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/BgRemover")
            }
        }

        val uri = contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues
        )
        uri?.let {
            contentResolver.openOutputStream(it)?.use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                Toast.makeText(this, "Saved to Pictures/BgRemover ✓", Toast.LENGTH_SHORT).show()
                closeFullscreen()
            } ?: Toast.makeText(this, "Failed to open stream", Toast.LENGTH_SHORT).show()
        } ?: Toast.makeText(this, "Failed to create file", Toast.LENGTH_SHORT).show()
    }
}