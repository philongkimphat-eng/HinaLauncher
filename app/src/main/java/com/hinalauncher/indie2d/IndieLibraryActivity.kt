package com.hinalauncher.indie2d

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class IndieLibraryActivity : AppCompatActivity() {

    private enum class PickSourceMode { NONE, ZIP, FOLDER }

    private val d: Float get() = resources.displayMetrics.density
    private fun dpF(v: Float): Float = v * d
    private fun px(v: Int): Int = (v * d + 0.5f).toInt()

    private lateinit var repo: IndieRepository
    private var entries: List<IndieEntry> = emptyList()
    private var selectedEntry: IndieEntry? = null
    private val coverCache = HashMap<String, Bitmap>()
    private val avatarCache = HashMap<String, Bitmap>()

    // UI chính
    private lateinit var coreStatusChip: TextView
    private lateinit var listContainer: LinearLayout
    private lateinit var showcaseContentWrap: FrameLayout
    private lateinit var showcaseEmptyWrap: LinearLayout
    private lateinit var showcasePosterImage: ImageView
    private lateinit var showcaseFallbackBg: View
    private lateinit var showcaseFallbackLabel: TextView
    private lateinit var showcaseBadgesRow: LinearLayout
    private lateinit var showcaseTitleText: TextView
    private lateinit var showcaseSubText: TextView

    // State hộp thoại Thêm / Sửa
    private var activeDialog: AlertDialog? = null
    private var dialogIsSaving = false
    private var dialogSourceMode = PickSourceMode.NONE
    private var dialogSourceUri: Uri? = null
    private var dialogCoverUri: Uri? = null
    private var dialogRemoveCover = false
    private var dialogSourceStatusTv: TextView? = null
    private var dialogNameInput: EditText? = null
    private var dialogCoverPreview: ImageView? = null
    private var dialogCoverPlaceholder: TextView? = null
    private var pendingRtpFolderName: String = "RPGVXAce"

    private val pickZipLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            applyImmersive()
            if (uri == null) return@registerForActivityResult
            val name = queryDisplayName(uri) ?: "game.zip"
            dialogSourceMode = PickSourceMode.ZIP
            dialogSourceUri = uri
            dialogSourceStatusTv?.apply {
                text = "ZIP: $name"
                setTextColor(Color.parseColor("#0369A1"))
            }
            val et = dialogNameInput
            if (et != null && et.text.toString().isBlank()) {
                et.setText(name.substringBeforeLast('.'))
            }
        }

    private val pickFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            applyImmersive()
            if (uri == null) return@registerForActivityResult
            val folderName = queryTreeDisplayName(uri) ?: "Indie Folder"
            dialogSourceMode = PickSourceMode.FOLDER
            dialogSourceUri = uri
            dialogSourceStatusTv?.apply {
                text = "Thư mục: $folderName"
                setTextColor(Color.parseColor("#0369A1"))
            }
            val et = dialogNameInput
            if (et != null && et.text.toString().isBlank()) {
                et.setText(folderName)
            }
        }

    private val pickCoverLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            applyImmersive()
            if (uri == null) return@registerForActivityResult
            dialogCoverUri = uri
            dialogRemoveCover = false
            Thread {
                val bmp = decodeImageWithExif(uri, 640)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (bmp != null) {
                        dialogCoverPreview?.setImageBitmap(bmp)
                        dialogCoverPreview?.visibility = View.VISIBLE
                        dialogCoverPlaceholder?.visibility = View.GONE
                    } else {
                        Toast.makeText(this, "Không đọc được ảnh bìa đã chọn.", Toast.LENGTH_SHORT).show()
                    }
                }
            }.start()
        }

    private val pickRtpZipLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            applyImmersive()
            if (uri == null) return@registerForActivityResult
            importRtpZip(uri, pendingRtpFolderName)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersive()
        repo = IndieRepository(this)
        setContentView(buildRootUi())
        refreshLibrary()
    }

    // ─────────────────── XÂY DỰNG GIAO DIỆN ĐỒNG BỘ HINA VN ───────────────────
    private fun buildRootUi(): FrameLayout {
        val root = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#DCECFB"),
                    Color.parseColor("#F2F8FE"),
                    Color.parseColor("#CFE4F9")
                )
            )
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        col.addView(
            buildTopBar(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(44))
        )

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(px(14), px(10), px(14), px(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        body.addView(
            buildLeftSidebar(),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.35f).apply {
                marginEnd = px(12)
            }
        )
        body.addView(
            buildRightShowcase(),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.65f)
        )
        col.addView(body)
        root.addView(col, matchParent())
        return root
    }

    private fun buildTopBar(): FrameLayout {
        val wrap = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5FAFDFF"))
                setStroke(px(1), Color.parseColor("#99CBD5E1"))
            }
            elevation = px(3).toFloat()
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(14), 0, px(14), 0)
        }

        val backBtn = TextView(this).apply {
            text = "←"
            textSize = 15f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#35527C"))
                setStroke(px(1), Color.parseColor("#88FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(px(30), px(30)).apply { marginEnd = px(10) }
            attachPress(this) { finish() }
        }
        row.addView(backBtn)

        row.addView(TextView(this).apply {
            text = "HINA INDIE"
            textSize = 15f
            letterSpacing = 0.03f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
            includeFontPadding = false
        })

        row.addView(makeSkewTag("RGSS • MKXP-Z", "#2B3E5C", "#FDE047", "#38BDF8").apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = px(8) }
        })

        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        coreStatusChip = TextView(this).apply {
            textSize = 9.8f
            setTypeface(null, Typeface.BOLD)
            setPadding(px(10), px(4), px(10), px(4))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            attachPress(this) { showCoreDiagnosticsDialog() }
        }
        row.addView(coreStatusChip)

        row.addView(makeLightBtn("+ RTP", "#E0F2FE", "#0369A1", "#7DD3FC") {
            showImportRtpPicker()
        }.apply {
            textSize = 10.5f
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, px(26)
            ).apply { marginStart = px(8) }
        })

        wrap.addView(row, matchParent())
        return wrap
    }

    private fun buildLeftSidebar(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#DCF8FCFF", 14f, "#FFFFFF", 1.5f)
            elevation = px(5).toFloat()
            setPadding(px(10), px(10), px(10), px(10))
        }

        val addBtn = TextView(this).apply {
            text = "+  Thêm game Indie 2D"
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#0EA5E9"), Color.parseColor("#38BDF8"))
            ).apply {
                cornerRadius = dpF(10f)
                setStroke(px(1), Color.parseColor("#BAE6FD"))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(36)
            ).apply { bottomMargin = px(8) }
            attachPress(this) { showAddOrEditDialog(editing = null) }
        }
        card.addView(addBtn)

        card.addView(TextView(this).apply {
            text = "THƯ VIỆN INDIE 2D"
            textSize = 9f
            letterSpacing = 0.08f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#64748B"))
            setPadding(px(4), 0, px(4), px(4))
        })

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(2), 0, px(4))
        }
        card.addView(
            ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                )
                addView(listContainer)
            }
        )
        return card
    }

    private fun buildRightShowcase(): FrameLayout {
        val card = FrameLayout(this).apply {
            background = cardBg("#FFFFFF", 16f, "#7DD3FC", 1.6f)
            elevation = px(6).toFloat()
            clipToOutline = true
        }

        showcaseContentWrap = FrameLayout(this)

        showcaseFallbackBg = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#16325C"),
                    Color.parseColor("#0369A1"),
                    Color.parseColor("#38BDF8")
                )
            )
        }
        showcaseFallbackLabel = TextView(this).apply {
            textSize = 22f
            setTypeface(null, Typeface.BOLD_ITALIC)
            setTextColor(Color.argb(90, 255, 255, 255))
            gravity = Gravity.CENTER
        }
        showcasePosterImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        showcaseContentWrap.addView(showcaseFallbackBg, matchParent())
        showcaseContentWrap.addView(showcaseFallbackLabel, matchParent())
        showcaseContentWrap.addView(showcasePosterImage, matchParent())

        showcaseContentWrap.addView(
            View(this).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.parseColor("#330F2942"),
                        Color.parseColor("#000F2942"),
                        Color.parseColor("#660F2942"),
                        Color.parseColor("#EE0F2942")
                    )
                )
            },
            matchParent()
        )

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(14), px(12), px(12), 0)
        }
        showcaseBadgesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topRow.addView(showcaseBadgesRow)
        topRow.addView(makeLightBtn("Sửa", "#E6FAFDFF", "#16325C", "#7DD3FC") {
            selectedEntry?.let { showAddOrEditDialog(editing = it) }
        }.apply {
            textSize = 10.5f
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(28))
        })
        topRow.addView(makeLightBtn("Xóa", "#E6FEE2E2", "#B91C1C", "#FCA5A5") {
            selectedEntry?.let { confirmDelete(it) }
        }.apply {
            textSize = 10.5f
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(28)).apply {
                marginStart = px(6)
            }
        })
        showcaseContentWrap.addView(
            topRow,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        )

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(px(16), px(10), px(16), px(14))
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = px(14)
            }
        }
        showcaseTitleText = TextView(this).apply {
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(6f, 0f, 2f, Color.parseColor("#B30F172A"))
        }
        showcaseSubText = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#BAE6FD"))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, px(3), 0, 0)
        }
        titleCol.addView(showcaseTitleText)
        titleCol.addView(showcaseSubText)
        bottomRow.addView(titleCol)

        val playBtn = TextView(this).apply {
            text = "▶  CHƠI"
            textSize = 14f
            gravity = Gravity.CENTER
            letterSpacing = 0.04f
            setTypeface(null, Typeface.BOLD_ITALIC)
            setTextColor(Color.parseColor("#0F2942"))
            background = SkewPillDrawable(
                fillColor = Color.parseColor("#38BDF8"),
                strokeColor = Color.parseColor("#FDE047"),
                strokePx = dpF(1.8f),
                skewPx = dpF(8f)
            )
            elevation = px(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(px(126), px(42))
            attachPress(this) {
                selectedEntry?.let { launchSelected(it) }
            }
        }
        bottomRow.addView(playBtn)
        showcaseContentWrap.addView(
            bottomRow,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        )
        card.addView(showcaseContentWrap, matchParent())

        showcaseEmptyWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(px(28), px(20), px(28), px(20))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#F0F9FF"),
                    Color.parseColor("#E0F2FE"),
                    Color.parseColor("#F8FAFC")
                )
            )
            addView(TextView(this@IndieLibraryActivity).apply {
                text = "Thư viện Indie 2D đang trống"
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#16325C"))
            })
            addView(TextView(this@IndieLibraryActivity).apply {
                text = "Nhập tệp .zip hoặc thư mục game RPG Maker XP / VX / VX Ace\n(tự đọc cả thư mục chép sẵn trong Ngoài (ext)/indie2d)"
                textSize = 11.5f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#475569"))
                setPadding(0, px(6), 0, px(14))
            })
            addView(makeLightBtn("+ Thêm game ngay", "#0EA5E9", "#FFFFFF", "#7DD3FC") {
                showAddOrEditDialog(editing = null)
            })
        }
        card.addView(showcaseEmptyWrap, matchParent())
        return card
    }

    // ─────────────────── CẬP NHẬT DANH SÁCH & CHI TIẾT ───────────────────
    private fun refreshLibrary() {
        val diag = IndieCore.diagnose(this)
        val rtpLabel = if (diag.rtpInstalled.isEmpty()) "Chưa có RTP" else "RTP: ${diag.rtpInstalled.joinToString("/")}"
        val chipOk = diag.readyToLaunch && diag.rtpInstalled.isNotEmpty()
        coreStatusChip.text = if (diag.readyToLaunch) "mkxp-z OK  •  $rtpLabel" else "Thiếu lõi .so"
        coreStatusChip.setTextColor(Color.parseColor(if (chipOk) "#0369A1" else "#92400E"))
        coreStatusChip.background = SkewPillDrawable(
            fillColor = Color.parseColor(if (chipOk) "#E0F2FE" else "#FEF3C7"),
            strokeColor = Color.parseColor(if (chipOk) "#7DD3FC" else "#FCD34D"),
            strokePx = dpF(1f),
            skewPx = dpF(3.5f)
        )

        entries = repo.loadAllAndSync().sortedWith(
            compareByDescending<IndieEntry> { it.lastPlayedAt }
                .thenBy { it.title.lowercase(Locale.US) }
        )

        val still = selectedEntry?.let { cur -> entries.firstOrNull { it.id == cur.id } }
        selectedEntry = still ?: entries.firstOrNull()

        listContainer.removeAllViews()
        if (entries.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "Chưa có game nào"
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(px(8), px(20), px(8), px(20))
            })
            updateShowcase(null)
            return
        }

        for (entry in entries) {
            listContainer.addView(buildGameRow(entry, selectedEntry?.id == entry.id))
        }
        updateShowcase(selectedEntry)
    }

    private fun buildGameRow(entry: IndieEntry, isSelected: Boolean): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg(
                if (isSelected) "#2B3E5C" else "#FFFFFF",
                10f,
                if (isSelected) "#38BDF8" else "#CBD5E1",
                if (isSelected) 1.5f else 1f
            )
            elevation = if (isSelected) px(3).toFloat() else 0f
            setPadding(px(7), px(6), px(8), px(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(7) }
        }

        if (isSelected) {
            row.addView(View(this).apply {
                background = cardBg("#FDE047", 2f, "#FDE047", 0.5f)
                layoutParams = LinearLayout.LayoutParams(px(3), px(30)).apply { marginEnd = px(6) }
            })
        }

        val avatarBox = FrameLayout(this).apply {
            background = cardBg("#E0F2FE", 8f, if (isSelected) "#7DD3FC" else "#CBD5E1", 1f)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(px(40), px(40)).apply { marginEnd = px(8) }
        }
        val bmp = repo.coverFileOf(entry)?.let { loadCachedBitmap(it, 240) }
            ?: getFallbackAvatar(entry.title)
        avatarBox.addView(ImageView(this).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }, matchParent())
        row.addView(avatarBox)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = entry.title
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(if (isSelected) "#FFFFFF" else "#16325C"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        })
        col.addView(TextView(this).apply {
            text = "${entry.engine.badge} • NATIVE"
            textSize = 9.2f
            setTextColor(Color.parseColor(if (isSelected) "#FDE047" else "#64748B"))
            maxLines = 1
            setPadding(0, px(2), 0, 0)
        })
        row.addView(col)

        attachPress(row) {
            if (selectedEntry?.id != entry.id) {
                selectedEntry = entry
                listContainer.removeAllViews()
                for (e in entries) listContainer.addView(buildGameRow(e, e.id == entry.id))
                updateShowcase(entry)
            }
        }
        return row
    }

    private fun updateShowcase(entry: IndieEntry?) {
        if (entry == null) {
            showcaseContentWrap.visibility = View.GONE
            showcaseEmptyWrap.visibility = View.VISIBLE
            return
        }
        showcaseContentWrap.visibility = View.VISIBLE
        showcaseEmptyWrap.visibility = View.GONE

        val cover = repo.coverFileOf(entry)?.let { loadCachedBitmap(it, 1080) }
        if (cover != null) {
            showcasePosterImage.setImageBitmap(cover)
            showcasePosterImage.visibility = View.VISIBLE
            showcaseFallbackLabel.visibility = View.GONE
        } else {
            showcasePosterImage.setImageBitmap(null)
            showcasePosterImage.visibility = View.GONE
            showcaseFallbackLabel.text = "${entry.engine.badge} • INDIE 2D"
            showcaseFallbackLabel.visibility = View.VISIBLE
        }

        showcaseBadgesRow.removeAllViews()
        showcaseBadgesRow.addView(makeSkewTag(entry.engine.badge, "#2B3E5C", "#FDE047", "#38BDF8"))
        val rtpOk = IndieCore.hasRtpFor(this, entry.engine)
        showcaseBadgesRow.addView(
            makeSkewTag(
                if (rtpOk) "NATIVE :rgss" else "THIẾU RTP",
                if (rtpOk) "#E0F2FE" else "#FEF3C7",
                if (rtpOk) "#0369A1" else "#92400E",
                if (rtpOk) "#7DD3FC" else "#FCD34D"
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = px(6) }
            }
        )

        val folderLabel = File(entry.gameDirPath).name
        showcaseTitleText.text = entry.title
        showcaseSubText.text = if (rtpOk) {
            "${entry.engine.label} • Thư mục: $folderLabel"
        } else {
            "${entry.engine.label} • Lưu ý: chưa có RTP ${entry.engine.rtpFolder ?: ""}"
        }
    }

    // ─────────────────── CHẠY GAME, CHẨN ĐOÁN & NHẬP RTP ───────────────────
    private fun launchSelected(entry: IndieEntry) {
        val result = IndieCore.launch(this, entry)
        if (result.isFailure) {
            AlertDialog.Builder(this)
                .setTitle("Chưa thể chạy \"${entry.title}\"")
                .setMessage(result.exceptionOrNull()?.message ?: "Không khởi chạy được game.")
                .setPositiveButton("Đóng") { _, _ -> applyImmersive() }
                .setOnDismissListener { applyImmersive() }
                .show()
        }
    }

    private fun showCoreDiagnosticsDialog() {
        val diag = IndieCore.diagnose(this)
        val rtpVXAce = if (IndieCore.hasRtpFor(this, IndieEngine.RGSS3)) "Đã cài" else "Chưa có"
        val rtpVX = if (IndieCore.hasRtpFor(this, IndieEngine.RGSS2)) "Đã cài" else "Chưa có"
        val rtpXP = if (IndieCore.hasRtpFor(this, IndieEngine.RGSS1)) "Đã cài" else "Chưa có"
        val msg = buildString {
            appendLine("• Thư viện sẵn có (${diag.presentLibs.size}): ${diag.presentLibs.joinToString(", ")}")
            if (diag.missingLibs.isNotEmpty()) {
                appendLine("• Thư viện thiếu: ${diag.missingLibs.joinToString(", ")}")
            }
            appendLine("• Host Activity: ${if (diag.hasHostClass) "Có (${IndieCore.MAIN_ACTIVITY_CLASS})" else "Thiếu"}")
            appendLine()
            appendLine("Gói RTP (rpgmaker/RTP/):")
            appendLine("  – RPG Maker VX Ace (RPGVXAce): $rtpVXAce")
            appendLine("  – RPG Maker VX (RPGVX): $rtpVX")
            appendLine("  – RPG Maker XP (Standard): $rtpXP")
            appendLine()
            append("Thư mục game: ${repo.gamesRootDir.absolutePath}")
        }
        AlertDialog.Builder(this)
            .setTitle("Trạng thái lõi Indie 2D")
            .setMessage(msg)
            .setPositiveButton("Đóng") { _, _ -> applyImmersive() }
            .setNeutralButton("Nhập RTP (.zip)") { _, _ -> showImportRtpPicker() }
            .setOnDismissListener { applyImmersive() }
            .show()
    }

    private fun showImportRtpPicker() {
        val labels = arrayOf(
            "RPG Maker VX Ace (RPGVXAce)",
            "RPG Maker VX (RPGVX)",
            "RPG Maker XP (Standard)"
        )
        val folders = arrayOf("RPGVXAce", "RPGVX", "Standard")
        AlertDialog.Builder(this)
            .setTitle("Chọn gói RTP muốn nhập (.zip)")
            .setItems(labels) { _, which ->
                pendingRtpFolderName = folders[which]
                pickRtpZipLauncher.launch(arrayOf("*/*"))
            }
            .setNegativeButton("Hủy") { _, _ -> applyImmersive() }
            .setOnDismissListener { applyImmersive() }
            .show()
    }

    private fun importRtpZip(uri: Uri, rtpFolderName: String) {
        val statusTv = TextView(this).apply {
            text = "Đang giải nén gói RTP $rtpFolderName..."
            textSize = 12.5f
            setTextColor(Color.parseColor("#16325C"))
            setPadding(px(20), px(16), px(20), px(16))
        }
        val progressDialog = AlertDialog.Builder(this)
            .setTitle("Nhập RTP $rtpFolderName")
            .setView(statusTv)
            .setCancelable(false)
            .create()
        progressDialog.show()

        Thread {
            val tmpDir = File(cacheDir, "rtp_tmp_${System.currentTimeMillis()}")
            val extractRes = repo.extractZipToDir(uri, tmpDir) { count ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        statusTv.text = "Đang giải nén $rtpFolderName... ($count tệp)"
                    }
                }
            }
            val resultMsg: Pair<Boolean, String> = if (extractRes.isFailure) {
                tmpDir.deleteRecursively()
                false to "Lỗi giải nén: ${extractRes.exceptionOrNull()?.message}"
            } else {
                val foundRoot = repo.findRtpContentRoot(tmpDir)
                if (foundRoot == null) {
                    tmpDir.deleteRecursively()
                    false to "Không tìm thấy thư mục Graphics/ bên trong tệp .zip này."
                } else {
                    val dest = File(repo.rtpRootDir, rtpFolderName)
                    dest.deleteRecursively()
                    dest.mkdirs()
                    val copiedOk = runCatching {
                        foundRoot.copyRecursively(dest, overwrite = true)
                    }.isSuccess
                    tmpDir.deleteRecursively()
                    if (copiedOk && File(dest, "Graphics").isDirectory) {
                        true to "Đã cài xong RTP $rtpFolderName!"
                    } else {
                        false to "Không chép được RTP vào ${dest.absolutePath}."
                    }
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                progressDialog.dismiss()
                Toast.makeText(this, resultMsg.second, Toast.LENGTH_LONG).show()
                refreshLibrary()
                applyImmersive()
            }
        }.start()
    }

    // ─────────────────── HỘP THOẠI THÊM / SỬA GAME ───────────────────
    private fun showAddOrEditDialog(editing: IndieEntry?) {
        activeDialog?.dismiss()
        dialogIsSaving = false
        dialogSourceMode = PickSourceMode.NONE
        dialogSourceUri = null
        dialogCoverUri = null
        dialogRemoveCover = false

        val isEdit = editing != null
        val existingCover = editing?.let { repo.coverFileOf(it) }

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 16f, "#7DD3FC", 1.6f)
            setPadding(px(16), px(14), px(16), px(14))
        }

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, px(10))
        }
        head.addView(TextView(this).apply {
            text = if (isEdit) "Chỉnh sửa Indie 2D" else "Thêm game Indie 2D mới"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(makeSkewTag(if (isEdit) "EDIT" else "NEW", "#2B3E5C", "#FDE047", "#38BDF8"))
        shell.addView(head)

        val contentRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }

        // Cột trái: ảnh bìa
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(px(148), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = px(14)
            }
        }
        val previewBox = FrameLayout(this).apply {
            background = cardBg("#E0F2FE", 10f, "#7DD3FC", 1.2f)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(104)
            ).apply { bottomMargin = px(7) }
        }
        val coverIv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            val bmp = existingCover?.let { loadCachedBitmap(it, 640) }
            if (bmp != null) {
                setImageBitmap(bmp)
                visibility = View.VISIBLE
            } else visibility = View.GONE
        }
        val coverPh = TextView(this).apply {
            text = "Chưa có ảnh\nPoster / Avatar"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#0284C7"))
            visibility = if (existingCover != null) View.GONE else View.VISIBLE
        }
        previewBox.addView(coverPh, matchParent())
        previewBox.addView(coverIv, matchParent())
        leftCol.addView(previewBox)
        dialogCoverPreview = coverIv
        dialogCoverPlaceholder = coverPh

        val coverBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        coverBtns.addView(makeLightBtn("Chọn ảnh", "#0EA5E9", "#FFFFFF", "#7DD3FC") {
            pickCoverLauncher.launch(arrayOf("image/*"))
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(30), 1.3f).apply { marginEnd = px(5) }
        })
        coverBtns.addView(makeLightBtn("Bỏ", "#F1F5F9", "#475569", "#CBD5E1") {
            dialogCoverUri = null
            dialogRemoveCover = true
            dialogCoverPreview?.setImageBitmap(null)
            dialogCoverPreview?.visibility = View.GONE
            dialogCoverPlaceholder?.visibility = View.VISIBLE
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(30), 0.7f)
        })
        leftCol.addView(coverBtns)
        contentRow.addView(leftCol)

        // Cột phải: nguồn game + tên
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sourceTv = TextView(this).apply {
            text = if (isEdit) {
                "Nguồn: ${editing!!.engine.label} (${File(editing.gameDirPath).name})"
            } else {
                "Chưa chọn tệp .zip hoặc thư mục game"
            }
            textSize = 10.5f
            setTextColor(Color.parseColor(if (isEdit) "#0369A1" else "#64748B"))
            background = cardBg("#F8FAFC", 8f, "#CBD5E1", 1f)
            setPadding(px(10), px(7), px(10), px(7))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.MIDDLE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(6) }
        }
        dialogSourceStatusTv = sourceTv
        rightCol.addView(sourceTv)

        if (!isEdit) {
            val pickRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(9) }
            }
            pickRow.addView(makeLightBtn("Chọn .zip", "#E0F2FE", "#0369A1", "#7DD3FC") {
                if (!dialogIsSaving) pickZipLauncher.launch(arrayOf("*/*"))
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, px(30), 1f).apply { marginEnd = px(6) }
            })
            pickRow.addView(makeLightBtn("Chọn thư mục", "#E0F2FE", "#0369A1", "#7DD3FC") {
                if (!dialogIsSaving) pickFolderLauncher.launch(null)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, px(30), 1f)
            })
            rightCol.addView(pickRow)
        }

        rightCol.addView(TextView(this).apply {
            text = "Tên hiển thị"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#334155"))
            setPadding(0, 0, 0, px(4))
        })
        val nameEt = EditText(this).apply {
            setText(editing?.title ?: "")
            hint = "Ví dụ: Black Souls, LISA, To the Moon..."
            textSize = 12.5f
            setTextColor(Color.parseColor("#0F172A"))
            setHintTextColor(Color.parseColor("#94A3B8"))
            background = cardBg("#F8FAFC", 8f, "#93C5FD", 1.2f)
            setPadding(px(10), px(8), px(10), px(8))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        dialogNameInput = nameEt
        rightCol.addView(nameEt)

        rightCol.addView(TextView(this).apply {
            text = "Hỗ trợ RPG Maker XP / VX / VX Ace (.zip tự nhận bảng mã tiếng Nhật Shift-JIS, tự bỏ thư mục lồng thừa). Chưa hỗ trợ MV/MZ, 2000/2003, Wolf RPG hoặc Ren'Py."
            textSize = 9.5f
            setTextColor(Color.parseColor("#64748B"))
            setPadding(0, px(6), 0, 0)
        })

        contentRow.addView(rightCol)
        shell.addView(contentRow)

        lateinit var dialog: AlertDialog
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, px(12), 0, 0)
        }
        val cancelBtn = makeLightBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") {
            if (!dialogIsSaving) dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(px(86), px(34)).apply { marginEnd = px(8) }
        }
        val saveBtn = makeLightBtn(
            if (isEdit) "Lưu thay đổi" else "Nhập & Thêm",
            "#0EA5E9", "#FFFFFF", "#7DD3FC"
        ) {}
        saveBtn.layoutParams = LinearLayout.LayoutParams(px(130), px(34))
        saveBtn.setOnClickListener {
            if (dialogIsSaving) return@setOnClickListener
            val title = nameEt.text.toString().trim()
            if (isEdit) {
                dialogIsSaving = true
                dialog.setCancelable(false)
                saveBtn.text = "Đang lưu..."
                saveEditedEntry(editing!!, title, dialog) {
                    dialogIsSaving = false
                    dialog.setCancelable(true)
                    saveBtn.text = "Lưu thay đổi"
                }
            } else {
                val uri = dialogSourceUri
                val mode = dialogSourceMode
                if (uri == null || mode == PickSourceMode.NONE) {
                    Toast.makeText(this, "Hãy chọn file .zip hoặc thư mục game trước!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialogIsSaving = true
                dialog.setCancelable(false)
                saveBtn.text = "Đang nhập..."
                importNewEntry(mode, uri, title, dialog) {
                    dialogIsSaving = false
                    dialog.setCancelable(true)
                    saveBtn.text = "Nhập & Thêm"
                }
            }
        }
        actionRow.addView(cancelBtn)
        actionRow.addView(saveBtn)
        shell.addView(actionRow)

        dialog = AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(shell) }).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setOnDismissListener {
                activeDialog = null
                dialogSourceStatusTv = null
                dialogNameInput = null
                dialogCoverPreview = null
                dialogCoverPlaceholder = null
                dialogSourceUri = null
                dialogCoverUri = null
                dialogSourceMode = PickSourceMode.NONE
                dialogIsSaving = false
                applyImmersive()
            }
            show()
            val maxW = minOf((resources.displayMetrics.widthPixels * 0.88f).toInt(), px(560))
            window?.setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        activeDialog = dialog
    }

    private fun importNewEntry(
        mode: PickSourceMode,
        sourceUri: Uri,
        customTitle: String,
        dialog: AlertDialog,
        onErrorReset: () -> Unit
    ) {
        val coverUri = dialogCoverUri
        Thread {
            val id = repo.newGameId()
            val rawName = when (mode) {
                PickSourceMode.ZIP -> queryDisplayName(sourceUri)?.substringBeforeLast('.')
                else -> queryTreeDisplayName(sourceUri)
            } ?: "indie_game"
            val targetDir = repo.gameStorageRoot(id, customTitle.ifBlank { rawName })

            val importRes: Result<Int> = when (mode) {
                PickSourceMode.ZIP -> repo.extractZipToDir(sourceUri, targetDir) { count ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) dialogSourceStatusTv?.text = "Đang giải nén... ($count tệp)"
                    }
                }
                PickSourceMode.FOLDER -> copyTreeToDir(sourceUri, targetDir) { count ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) dialogSourceStatusTv?.text = "Đang chép... ($count tệp)"
                    }
                }
                PickSourceMode.NONE -> Result.failure(IllegalStateException("Chưa chọn nguồn game."))
            }

            if (importRes.isFailure) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    onErrorReset()
                    Toast.makeText(this, "Lỗi nhập game: ${importRes.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                }
                return@Thread
            }

            val gameRoot = IndieEngineDetector.findBestRootDir(targetDir)
            val detected = IndieEngineDetector.detect(gameRoot)

            if (!detected.supported) {
                targetDir.deleteRecursively()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    onErrorReset()
                    AlertDialog.Builder(this)
                        .setTitle("Định dạng chưa hỗ trợ")
                        .setMessage("${detected.detail}\n\nĐã tự dọn các tệp vừa chép để khỏi tốn bộ nhớ.")
                        .setPositiveButton("Đã hiểu") { _, _ -> applyImmersive() }
                        .show()
                }
                return@Thread
            }

            val coverName = coverUri?.let { saveCoverFromUri(it, id) }
            val finalTitle = customTitle.ifBlank { detected.detectedTitle ?: rawName }
            val entry = IndieEntry(
                id = id,
                title = finalTitle,
                engine = detected.engine,
                gameDirPath = gameRoot.absolutePath,
                scriptsPath = detected.scriptsPath,
                coverFile = coverName
            )
            repo.upsert(entry)

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                selectedEntry = entry
                dialog.dismiss()
                refreshLibrary()
                Toast.makeText(this, "Đã thêm \"$finalTitle\" — ${detected.detail}", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun saveEditedEntry(
        entry: IndieEntry,
        customTitle: String,
        dialog: AlertDialog,
        onErrorReset: () -> Unit
    ) {
        val coverUri = dialogCoverUri
        val removeCover = dialogRemoveCover
        Thread {
            val newCover = coverUri?.let { saveCoverFromUri(it, entry.id) }
            val finalCover = when {
                newCover != null -> {
                    if (entry.coverFile != null && entry.coverFile != newCover) {
                        File(repo.coversDir, entry.coverFile).delete()
                    }
                    newCover
                }
                removeCover -> {
                    entry.coverFile?.let { File(repo.coversDir, it).delete() }
                    null
                }
                else -> entry.coverFile
            }
            val updated = entry.copy(
                title = customTitle.ifBlank { entry.title },
                coverFile = finalCover
            )
            repo.upsert(updated)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                selectedEntry = updated
                dialog.dismiss()
                refreshLibrary()
                Toast.makeText(this, "Đã cập nhật!", Toast.LENGTH_SHORT).show()
                onErrorReset()
            }
        }.start()
    }

    private fun confirmDelete(entry: IndieEntry) {
        AlertDialog.Builder(this)
            .setTitle("Xóa \"${entry.title}\"?")
            .setMessage("Xóa mục game, toàn bộ dữ liệu trong Ngoài (ext)/indie2d/ và ảnh bìa.")
            .setNegativeButton("Hủy") { _, _ -> applyImmersive() }
            .setPositiveButton("Xóa") { _, _ ->
                Thread {
                    repo.remove(entry.id, deleteFiles = true)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (selectedEntry?.id == entry.id) selectedEntry = null
                        refreshLibrary()
                        Toast.makeText(this, "Đã xóa \"${entry.title}\"", Toast.LENGTH_SHORT).show()
                    }
                }.start()
            }
            .setOnDismissListener { applyImmersive() }
            .show()
    }

    // ─────────────────── SAO CHÉP THƯ MỤC (DocumentsContract) ───────────────────
    private fun copyTreeToDir(
        treeUri: Uri,
        destDir: File,
        onProgress: (Int) -> Unit
    ): Result<Int> {
        return try {
            if (destDir.exists()) destDir.deleteRecursively()
            destDir.mkdirs()
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val counter = IntArray(1)
            copyTreeRecursive(treeUri, rootDocId, destDir, 0, counter, onProgress)
            if (counter[0] == 0) {
                destDir.deleteRecursively()
                return Result.failure(IllegalStateException("Thư mục trống hoặc không đọc được."))
            }
            Result.success(counter[0])
        } catch (e: Exception) {
            destDir.deleteRecursively()
            Result.failure(e)
        }
    }

    private fun copyTreeRecursive(
        treeUri: Uri,
        parentDocId: String,
        destDir: File,
        depth: Int,
        counter: IntArray,
        onProgress: (Int) -> Unit
    ) {
        if (depth > 8 || counter[0] > 30_000) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val buf = ByteArray(64 * 1024)
        contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
            val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (c.moveToNext()) {
                val docId = if (idCol >= 0) c.getString(idCol) else continue
                val rawName = if (nameCol >= 0) c.getString(nameCol) else continue
                val mime = if (mimeCol >= 0) c.getString(mimeCol) else ""
                if (rawName.equals("__MACOSX", ignoreCase = true) || rawName.isBlank()) continue
                val safeName = sanitizeFilename(rawName)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    val sub = File(destDir, safeName).apply { mkdirs() }
                    copyTreeRecursive(treeUri, docId, sub, depth + 1, counter, onProgress)
                } else {
                    val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    val dst = File(destDir, safeName)
                    contentResolver.openInputStream(fileUri)?.use { inp ->
                        FileOutputStream(dst).use { out ->
                            while (true) {
                                val r = inp.read(buf)
                                if (r <= 0) break
                                out.write(buf, 0, r)
                            }
                        }
                    }
                    counter[0]++
                    if (counter[0] % 20 == 0) onProgress(counter[0])
                }
            }
        }
    }

    // ─────────────────── ẢNH BÌA & CACHE ───────────────────
    private fun saveCoverFromUri(uri: Uri, gameId: String): String? {
        return try {
            val bmp = decodeImageWithExif(uri, 1280) ?: return null
            val outName = "indie_${gameId}_${System.currentTimeMillis()}.jpg"
            val outFile = File(repo.coversDir, outName)
            FileOutputStream(outFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos)
            }
            if (!bmp.isRecycled) bmp.recycle()
            outName
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeImageWithExif(uri: Uri, maxDim: Int): Bitmap? {
        var tmpFile: File? = null
        return try {
            val inp = contentResolver.openInputStream(uri) ?: return null
            val tmp = File.createTempFile("hina_indie_cov_", ".tmp", cacheDir)
            tmpFile = tmp
            inp.use { src -> FileOutputStream(tmp).use { dst -> src.copyTo(dst) } }
            if (tmp.length() <= 0L) return null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
            val decoded = BitmapFactory.decodeFile(
                tmp.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return null

            val orient = runCatching {
                ExifInterface(tmp.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            val deg = when (orient) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (deg == 0f) decoded else {
                val m = Matrix().apply { postRotate(deg) }
                val rot = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
                if (rot !== decoded && !decoded.isRecycled) decoded.recycle()
                rot
            }
        } catch (_: Exception) {
            null
        } finally {
            tmpFile?.delete()
        }
    }

    private fun loadCachedBitmap(file: File, maxDim: Int): Bitmap? {
        val key = "${file.absolutePath}|${file.lastModified()}|$maxDim"
        coverCache[key]?.let { if (!it.isRecycled) return it }
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
            val bmp = BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return null
            if (coverCache.size > 32) coverCache.clear()
            coverCache[key] = bmp
            bmp
        } catch (_: Exception) {
            null
        }
    }

    private fun getFallbackAvatar(title: String): Bitmap {
        val initials = title.split(Regex("[\\s\\-_]+"))
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifBlank { "2D" }
        avatarCache[initials]?.let { if (!it.isRecycled) return it }

        val s = 128
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, s.toFloat(), s.toFloat(),
                Color.parseColor("#1E3A5F"),
                Color.parseColor("#0EA5E9"),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, s.toFloat(), s.toFloat(), p)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = 40f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        c.drawText(initials, s * 0.5f, s * 0.5f - (tp.descent() + tp.ascent()) * 0.5f, tp)
        avatarCache[initials] = bmp
        return bmp
    }

    // ─────────────────── HELPERS & LIFECYCLE ───────────────────
    private fun queryDisplayName(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    private fun queryTreeDisplayName(treeUri: Uri): String? = try {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        contentResolver.query(
            docUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: docId.substringAfterLast(':')
    } catch (_: Exception) {
        null
    }

    private fun sanitizeFilename(raw: String): String =
        raw.replace(Regex("[/\\\\:*?\"<>|]"), "_")
            .replace("..", "_")
            .trim()
            .ifBlank { "file_${System.currentTimeMillis()}" }

    override fun onResume() {
        super.onResume()
        applyImmersive()
        if (::listContainer.isInitialized) refreshLibrary()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    override fun onDestroy() {
        activeDialog?.dismiss()
        if (::showcasePosterImage.isInitialized) showcasePosterImage.setImageBitmap(null)
        coverCache.clear()
        avatarCache.clear()
        super.onDestroy()
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
    )

    private fun cardBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float) =
        GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * d
            setStroke((strokeDp * d).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }

    private fun makeSkewTag(text: String, bgHex: String, fgHex: String, strokeHex: String) =
        TextView(this).apply {
            this.text = text
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD_ITALIC)
            setTextColor(Color.parseColor(fgHex))
            background = SkewPillDrawable(
                fillColor = Color.parseColor(bgHex),
                strokeColor = Color.parseColor(strokeHex),
                strokePx = dpF(1f),
                skewPx = dpF(4f)
            )
            setPadding(px(9), px(3), px(9), px(3))
            includeFontPadding = false
        }

    private fun makeLightBtn(
        label: String,
        bgHex: String,
        fgHex: String,
        strokeHex: String,
        onClick: () -> Unit
    ) = TextView(this).apply {
        text = label
        textSize = 11.5f
        gravity = Gravity.CENTER
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor(fgHex))
        background = cardBg(bgHex, 9f, strokeHex, 1.1f)
        setPadding(px(12), px(5), px(12), px(5))
        attachPress(this, onClick)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPress(view: View, onAction: () -> Unit) {
        val press = DecelerateInterpolator()
        val spring = OvershootInterpolator(2.2f)
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.95f).scaleY(0.94f).setDuration(70L).setInterpolator(press).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(180L).setInterpolator(spring).start()
            }
            false
        }
        view.setOnClickListener { onAction() }
    }

    @Suppress("DEPRECATION")
    private fun applyImmersive() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
    }

    private class SkewPillDrawable(
        fillColor: Int,
        strokeColor: Int,
        strokePx: Float,
        private val skewPx: Float
    ) : Drawable() {
        private val corner = CornerPathEffect(strokePx * 3f)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
            pathEffect = corner
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = strokeColor
            strokeWidth = strokePx
            pathEffect = corner
        }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val inset = strokePaint.strokeWidth * 0.6f
            val l = b.left + inset
            val t = b.top + inset
            val r = b.right - inset
            val bt = b.bottom - inset
            val sk = skewPx.coerceAtMost((r - l) * 0.25f)
            path.reset()
            path.moveTo(l + sk, t)
            path.lineTo(r, t)
            path.lineTo(r - sk, bt)
            path.lineTo(l, bt)
            path.close()
            canvas.drawPath(path, fillPaint)
            canvas.drawPath(path, strokePaint)
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            strokePaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fillPaint.colorFilter = colorFilter
            strokePaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
