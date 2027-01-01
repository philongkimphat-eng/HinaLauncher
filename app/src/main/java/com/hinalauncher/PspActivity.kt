package com.hinalauncher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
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
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.ExifInterface
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class PspActivity : AppCompatActivity(), SurfaceHolder.Callback, RetroBridge.Listener {

    companion object {
        private const val REQ_IMPORT_ASSETS_ZIP = 5102
        private const val REQ_DIALOG_PICK_ROM = 5103
        private const val REQ_DIALOG_PICK_COVER = 5104

        private const val CORE_SO_NAME = "libppsspp_libretro_android.so"
        private const val META_FILE_NAME = "games_meta.json"
        private const val PREFS_NAME = "hina_psp_prefs"
        private const val KEY_BGM_MUTED = "psp_bgm_muted"
        private const val KEY_RESOLUTION = "psp_internal_resolution"
        private const val KEY_AUTO_FRAMESKIP = "psp_auto_frameskip"
        private const val PSP_BGM_STEM = "psp_bgm"

        private val ROM_EXTS = setOf("iso", "cso", "chd", "pbp", "elf")
        private val AUDIO_EXTS = setOf("mp3", "ogg", "wav", "m4a", "aac", "flac")
        private val RESOLUTIONS = listOf(
            "480x272" to "1× Gốc (480×272)",
            "960x544" to "2× Nét (960×544)",
            "1440x816" to "3× Cao (1440×816)"
        )
    }

    private data class GameMeta(
        val title: String? = null,
        val coverFile: String? = null
    )

    private val uiHandler = Handler(Looper.getMainLooper())
    private val d: Float get() = resources.displayMetrics.density
    private fun dpF(v: Float): Float = v * d
    private fun px(v: Int): Int = (v * d + 0.5f).toInt()

    private lateinit var baseDir: File
    private lateinit var internalRomsDir: File
    private var externalRomsDir: File? = null
    private lateinit var sysDir: File
    private lateinit var savesDir: File
    private lateinit var statesDir: File
    private lateinit var coversDir: File
    private lateinit var metaFile: File

    private val gameMetaMap = LinkedHashMap<String, GameMeta>()
    private val coverBitmapCache = HashMap<String, Bitmap>()
    private val fallbackAvatarCache = HashMap<String, Bitmap>()
    private var currentRoms: List<File> = emptyList()
    private var selectedRom: File? = null

    private lateinit var root: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var padView: PspPadView
    private lateinit var menuPill: TextView
    private lateinit var statusBanner: TextView

    // Picker UI
    private lateinit var pickerOverlay: FrameLayout
    private lateinit var backdropView: PspBackdropView
    private lateinit var topBarWrap: FrameLayout
    private lateinit var leftPanelCard: LinearLayout
    private lateinit var rightShowcaseCard: FrameLayout
    private lateinit var romListContainer: LinearLayout
    private lateinit var coreStatusChip: TextView
    private lateinit var bgmToggleBtn: FrameLayout
    private lateinit var bgmToggleIcon: VectorIconView

    // Showcase elements
    private lateinit var showcaseContentWrap: FrameLayout
    private lateinit var showcasePosterFrame: FrameLayout
    private lateinit var showcasePosterImage: ImageView
    private lateinit var showcaseFallbackPoster: PspFallbackPosterView
    private lateinit var showcaseBadgesRow: LinearLayout
    private lateinit var showcaseTitleText: TextView
    private lateinit var showcaseSubText: TextView
    private lateinit var showcasePlayGlow: View
    private lateinit var showcasePlayBtn: LinearLayout
    private lateinit var showcaseEmptyWrap: LinearLayout

    // Add / Edit dialog state
    private var activeEditorDialog: AlertDialog? = null
    private var dialogIsSaving = false
    private var dialogSelectedRomUri: Uri? = null
    private var dialogSelectedCoverUri: Uri? = null
    private var dialogRemoveCover = false
    private var dialogRomStatusText: TextView? = null
    private var dialogNameInput: EditText? = null
    private var dialogCoverPreview: ImageView? = null
    private var dialogCoverPlaceholder: TextView? = null

    // Runtime & Audio
    private var bgmPlayer: PspBgmController? = null
    private var playGlowAnimator: ValueAnimator? = null
    private var surfaceReady = false
    private var pendingRom: File? = null
    private var activeRom: File? = null
    private var emuThread: Thread? = null
    private var padVisible = true
    private var isPaused = false
    private var isGameplayActive = false
    private var isForeground = false
    private var internalRes = "960x544"
    private var autoFrameskip = false
    private var translatorOverlay: ScreenTranslatorOverlay? = null
    private var translatorRomKey: String? = null

    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var audioActive = false
    @Volatile private var currentSampleRate = 0

    private val hideStatusRunnable = Runnable {
        if (::statusBanner.isInitialized) {
            statusBanner.animate().alpha(0f).setDuration(180L).withEndAction {
                statusBanner.visibility = View.GONE
                statusBanner.alpha = 1f
            }.start()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersive()

        baseDir = File(filesDir, "retro/psp").apply { mkdirs() }
        internalRomsDir = File(baseDir, "roms").apply { mkdirs() }
        externalRomsDir = getExternalFilesDir(null)?.let {
            File(it, "retro/psp/roms").apply { mkdirs() }
        }
        sysDir = File(baseDir, "system").apply { mkdirs() }
        savesDir = File(baseDir, "saves").apply { mkdirs() }
        statesDir = File(baseDir, "states").apply { mkdirs() }
        coversDir = File(baseDir, "covers").apply { mkdirs() }
        metaFile = File(baseDir, META_FILE_NAME)

        loadGameMeta()

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        internalRes = prefs.getString(KEY_RESOLUTION, "960x544") ?: "960x544"
        autoFrameskip = prefs.getBoolean(KEY_AUTO_FRAMESKIP, false)
        bgmPlayer = PspBgmController(this, prefs.getBoolean(KEY_BGM_MUTED, false))

        RetroBridge.listener = this

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        // 1. Lop hien thi OpenGL ES (ti le PSP 480:272)
        surfaceView = SurfaceView(this).apply {
            holder.addCallback(this@PspActivity)
        }
        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )

        // 2. Tay cam ao PSP co can Analog trai
        padView = PspPadView(this).apply {
            onMaskChanged = { mask -> RetroBridge.nativeSetPadMask(mask) }
            onAnalogChanged = { ax, ay -> RetroBridge.nativeSetAnalog(0, ax, ay) }
            setPadVisible(false)
            alpha = 0f
        }
        root.addView(padView, matchParent())

        // 3. Nut MENU trong luc choi
        menuPill = TextView(this).apply {
            text = "||  MENU"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = cardBg("#CC16325C", 14f, "#7DD3FC", 1.2f)
            setPadding(px(14), px(6), px(14), px(6))
            visibility = View.GONE
            setOnClickListener { openPauseMenu() }
        }
        root.addView(
            menuPill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = px(10)
            }
        )

        // 4. Banner trang thai
        statusBanner = TextView(this).apply {
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E0F2FE"))
            background = cardBg("#E616325C", 10f, "#7DD3FC", 1.1f)
            setPadding(px(12), px(5), px(12), px(5))
            visibility = View.GONE
        }
        root.addView(
            statusBanner,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = px(48)
            }
        )

        // 5. Giao dien chon game PSP
        pickerOverlay = buildPickerOverlay()
        root.addView(pickerOverlay, matchParent())

        root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width > 0 && v.height > 0) fitSurfacePsp(v.width, v.height)
        }

        setContentView(root)
        ensureBundledAssetsAsync()

        val directPath = intent.getStringExtra("rom_path")?.let { File(it) }?.takeIf { it.exists() }
        if (directPath != null) {
            isGameplayActive = true
            pickerOverlay.visibility = View.GONE
            startRom(directPath, animateTransition = false)
        } else {
            showPickerOverlay(animateEnter = true)
        }
    }

    // ─────────────────── GIAO DIEN CHON GAME PSP ───────────────────
    private fun buildPickerOverlay(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            isClickable = true
            isFocusable = true
            clipChildren = false
        }
        backdropView = PspBackdropView(this)
        overlay.addView(backdropView, matchParent())

        val vertical = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }

        topBarWrap = buildTopBar()
        vertical.addView(
            topBarWrap,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(44))
        )

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            setPadding(px(14), px(10), px(14), px(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }

        leftPanelCard = buildLeftSidebar()
        body.addView(
            leftPanelCard,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.35f).apply {
                marginEnd = px(12)
            }
        )

        rightShowcaseCard = buildRightShowcase()
        body.addView(
            rightShowcaseCard,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.65f)
        )

        vertical.addView(body)
        overlay.addView(vertical, matchParent())
        return overlay
    }

    private fun buildTopBar(): FrameLayout {
        val wrap = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }

        wrap.addView(
            View(this).apply {
                background = TopRibbonDrawable(
                    fillColor = Color.parseColor("#F5F8FBFF"),
                    borderColor = Color.parseColor("#99CBD5E1"),
                    shadowPx = dpF(2.5f)
                )
            },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(40), Gravity.TOP)
        )

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(14), 0, px(12), px(2))
        }

        val backBtn = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1E3A5F"))
                setStroke(px(1), Color.parseColor("#88FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(px(32), px(32)).apply { marginEnd = px(10) }
            addView(
                VectorIconView(this@PspActivity, VectorIcon.BACK_ARROW, Color.WHITE),
                FrameLayout.LayoutParams(px(16), px(16), Gravity.CENTER)
            )
            attachPress(this) { finish() }
        }
        row.addView(backBtn)

        row.addView(TextView(this).apply {
            text = "HINA PSP"
            textSize = 15f
            letterSpacing = 0.03f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
            includeFontPadding = false
        })

        row.addView(TextView(this).apply {
            text = "PPSSPP GLES3"
            textSize = 8.8f
            setTypeface(null, Typeface.BOLD_ITALIC)
            setTextColor(Color.parseColor("#FDE047"))
            background = SkewPillDrawable(
                fillColor = Color.parseColor("#1E293B"),
                strokeColor = Color.parseColor("#38BDF8"),
                strokePx = dpF(1f),
                skewPx = dpF(4f)
            )
            setPadding(px(8), px(2), px(8), px(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = px(8) }
        })

        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        coreStatusChip = TextView(this).apply {
            textSize = 9.6f
            setTypeface(null, Typeface.BOLD)
            setPadding(px(9), px(3), px(9), px(3))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        row.addView(coreStatusChip)

        row.addView(SlashDividerView(this))
        row.addView(makeTopBarActionBtn("Assets") {
            openImportPicker(REQ_IMPORT_ASSETS_ZIP, "application/zip")
        })
        row.addView(SlashDividerView(this))
        row.addView(makeTopBarActionBtn("Quét lại") {
            refreshRomList(animateRows = true)
            Toast.makeText(this, "Đã quét lại thư mục PSP!", Toast.LENGTH_SHORT).show()
        })
        row.addView(SlashDividerView(this))

        bgmToggleIcon = VectorIconView(
            this,
            if (bgmPlayer?.isMuted == true) VectorIcon.MUSIC_OFF else VectorIcon.MUSIC_ON,
            Color.parseColor("#16325C")
        )
        bgmToggleBtn = FrameLayout(this).apply {
            background = cardBg("#E0F2FE", 16f, "#7DD3FC", 1f)
            layoutParams = LinearLayout.LayoutParams(px(30), px(26))
            addView(bgmToggleIcon, FrameLayout.LayoutParams(px(15), px(15), Gravity.CENTER))
            attachPress(this) { toggleBgmMute() }
        }
        row.addView(bgmToggleBtn)
        updateBgmIconVisual()

        wrap.addView(
            row,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(40), Gravity.TOP)
        )
        return wrap
    }

    private fun makeTopBarActionBtn(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
            includeFontPadding = false
            setPadding(px(8), px(5), px(8), px(5))
            attachPress(this, onAction = onClick)
        }
    }

    private fun buildLeftSidebar(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#DCF8FCFF", 14f, "#FFFFFFFF", 1.5f)
            elevation = px(5).toFloat()
            setPadding(px(10), px(10), px(10), px(10))
            clipChildren = false
        }

        val addBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#2563EB"), Color.parseColor("#0EA5E9"))
            ).apply {
                cornerRadius = dpF(10f)
                setStroke(px(1).coerceAtLeast(1), Color.parseColor("#BAE6FD"))
            }
            elevation = px(2).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(36)
            ).apply { bottomMargin = px(8) }

            addView(TextView(this@PspActivity).apply {
                text = "+"
                textSize = 17f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#FDE047"))
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = px(6) }
            })
            addView(TextView(this@PspActivity).apply {
                text = "Thêm game"
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                includeFontPadding = false
            })
            attachPress(this) { showAddOrEditGameDialog(editingRom = null) }
        }
        card.addView(addBtn)

        card.addView(TextView(this).apply {
            text = "THƯ VIỆN PSP"
            textSize = 9f
            letterSpacing = 0.08f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#64748B"))
            setPadding(px(4), 0, px(4), px(4))
        })

        romListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(2), 0, px(4))
        }
        val listScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(romListContainer)
        }
        card.addView(listScroll)

        card.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(1).coerceAtLeast(1)
            ).apply {
                topMargin = px(6)
                bottomMargin = px(6)
            }
        })

        val settingsBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = cardBg("#E0F2FE", 9f, "#7DD3FC", 1.1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(32)
            )
            addView(
                VectorIconView(this@PspActivity, VectorIcon.SLIDERS, Color.parseColor("#0284C7")),
                LinearLayout.LayoutParams(px(14), px(14)).apply { marginEnd = px(6) }
            )
            addView(TextView(this@PspActivity).apply {
                text = "Đồ họa & Thư mục"
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#0369A1"))
                includeFontPadding = false
            })
            attachPress(this) { showPspSettingsDialog() }
        }
        card.addView(settingsBtn)

        return card
    }

    private fun buildRightShowcase(): FrameLayout {
        val card = FrameLayout(this).apply {
            background = cardBg("#FFFFFFFF", 16f, "#7DD3FC", 1.6f)
            elevation = px(6).toFloat()
            clipToOutline = true
        }

        showcaseContentWrap = FrameLayout(this)

        showcasePosterFrame = FrameLayout(this)
        showcaseFallbackPoster = PspFallbackPosterView(this)
        showcasePosterImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        showcasePosterFrame.addView(showcaseFallbackPoster, matchParent())
        showcasePosterFrame.addView(showcasePosterImage, matchParent())
        showcaseContentWrap.addView(showcasePosterFrame, matchParent())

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

        val topActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topActions.addView(makeShowcaseChipBtn("Sửa", "#E6FAFDFF", "#16325C", "#7DD3FC") {
            selectedRom?.let { showAddOrEditGameDialog(editingRom = it) }
        })
        topActions.addView(makeShowcaseChipBtn("Xóa", "#E6FEE2E2", "#B91C1C", "#FCA5A5") {
            selectedRom?.let { confirmDeleteRom(it) }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, px(28)
            ).apply { marginStart = px(6) }
        })
        topRow.addView(topActions)
        showcaseContentWrap.addView(
            topRow,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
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
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, px(3), 0, 0)
        }
        titleCol.addView(showcaseTitleText)
        titleCol.addView(showcaseSubText)
        bottomRow.addView(titleCol)

        val playWrap = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(px(138), px(52))
        }

        showcasePlayGlow = View(this).apply {
            background = SkewPillDrawable(
                fillColor = Color.parseColor("#6638BDF8"),
                strokeColor = Color.parseColor("#99FDE047"),
                strokePx = dpF(1.2f),
                skewPx = dpF(8f)
            )
            alpha = 0.55f
        }
        playWrap.addView(
            showcasePlayGlow,
            FrameLayout.LayoutParams(px(136), px(48), Gravity.CENTER)
        )

        showcasePlayBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = SkewPillDrawable(
                fillColor = Color.parseColor("#38BDF8"),
                strokeColor = Color.parseColor("#FDE047"),
                strokePx = dpF(1.8f),
                skewPx = dpF(8f)
            )
            elevation = px(4).toFloat()
            addView(
                VectorIconView(this@PspActivity, VectorIcon.PLAY, Color.parseColor("#0F2942")),
                LinearLayout.LayoutParams(px(16), px(16)).apply { marginEnd = px(6) }
            )
            addView(TextView(this@PspActivity).apply {
                text = "CHƠI"
                textSize = 14.5f
                letterSpacing = 0.05f
                setTypeface(null, Typeface.BOLD_ITALIC)
                setTextColor(Color.parseColor("#0F2942"))
                includeFontPadding = false
            })
            attachPress(this) {
                selectedRom?.let { startRom(it, animateTransition = true) }
            }
        }
        playWrap.addView(
            showcasePlayBtn,
            FrameLayout.LayoutParams(px(128), px(42), Gravity.CENTER)
        )
        bottomRow.addView(playWrap)

        showcaseContentWrap.addView(
            bottomRow,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )
        card.addView(showcaseContentWrap, matchParent())

        showcaseEmptyWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(px(26), px(18), px(26), px(18))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#EEF2FF"),
                    Color.parseColor("#E0F2FE"),
                    Color.parseColor("#F8FAFC")
                )
            )
            visibility = View.GONE

            addView(
                VectorIconView(this@PspActivity, VectorIcon.DISC, Color.parseColor("#2563EB")),
                LinearLayout.LayoutParams(px(58), px(58)).apply { bottomMargin = px(10) }
            )
            addView(TextView(this@PspActivity).apply {
                text = "Thư viện PSP đang trống"
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#16325C"))
            })
            addView(TextView(this@PspActivity).apply {
                text = "Với game nặng (.iso/.cso/.chd), chép thẳng vào:\nAndroid/data/$packageName/files/retro/psp/roms\nđể không tốn gấp đôi dung lượng — rồi bấm \"Quét lại\"."
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#475569"))
                setPadding(0, px(6), 0, px(14))
            })
            addView(makeLightBtn("+ Hoặc chọn chép ROM", "#2563EB", "#FFFFFF", "#7DD3FC") {
                showAddOrEditGameDialog(editingRom = null)
            })
        }
        card.addView(showcaseEmptyWrap, matchParent())

        return card
    }

    private fun makeShowcaseChipBtn(
        label: String, bgHex: String, fgHex: String, strokeHex: String, onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(fgHex))
            gravity = Gravity.CENTER
            background = cardBg(bgHex, 8f, strokeHex, 1.1f)
            setPadding(px(11), px(4), px(11), px(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(28))
            attachPress(this, onAction = onClick)
        }
    }

    // ─────────────────── QUET ROM & CAP NHAT UI ───────────────────
    private fun showPickerOverlay(animateEnter: Boolean) {
        isGameplayActive = false
        padView.animate().cancel()
        padView.setPadVisible(false)
        padView.alpha = 0f
        menuPill.visibility = View.GONE
        translatorOverlay?.release()
        translatorOverlay = null
        translatorRomKey = null

        pickerOverlay.animate().cancel()
        pickerOverlay.visibility = View.VISIBLE
        pickerOverlay.alpha = 1f
        pickerOverlay.scaleX = 1f
        pickerOverlay.scaleY = 1f

        refreshRomList(animateRows = animateEnter)
        startPickerAmbient()

        if (animateEnter) playPickerEnterAnim()
        if (isForeground) bgmPlayer?.startOrResume()
    }

    private fun playPickerEnterAnim() {
        val ease = DecelerateInterpolator(2f)
        val spring = OvershootInterpolator(1.08f)
        topBarWrap.apply {
            animate().cancel()
            translationY = -dpF(42f)
            alpha = 0f
            animate().translationY(0f).alpha(1f).setDuration(260L).setInterpolator(ease).start()
        }
        leftPanelCard.apply {
            animate().cancel()
            translationX = -dpF(28f)
            alpha = 0f
            animate().translationX(0f).alpha(1f).setStartDelay(45L).setDuration(280L).setInterpolator(spring).start()
        }
        rightShowcaseCard.apply {
            animate().cancel()
            translationX = dpF(28f)
            alpha = 0f
            animate().translationX(0f).alpha(1f).setStartDelay(70L).setDuration(300L).setInterpolator(spring).start()
        }
    }

    private fun startPickerAmbient() {
        backdropView.startAnim()
        if (playGlowAnimator == null) {
            playGlowAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1450L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = DecelerateInterpolator()
                addUpdateListener { va ->
                    val t = va.animatedValue as Float
                    if (::showcasePlayGlow.isInitialized) {
                        showcasePlayGlow.alpha = 0.32f + t * 0.48f
                        val s = 1f + t * 0.06f
                        showcasePlayGlow.scaleX = s
                        showcasePlayGlow.scaleY = s + 0.02f * t
                    }
                }
            }
        }
        if (playGlowAnimator?.isStarted == false) playGlowAnimator?.start()
        else playGlowAnimator?.resume()
    }

    private fun stopPickerAmbient() {
        backdropView.pauseAnim()
        playGlowAnimator?.pause()
    }

    private fun hasPpssppAssets(): Boolean {
        val dir = File(sysDir, "PPSSPP")
        return File(dir, "flash0").isDirectory || File(dir, "font_atlas.zim").isFile
    }

    private fun refreshRomList(animateRows: Boolean = false) {
        val coreFile = File(applicationInfo.nativeLibraryDir, CORE_SO_NAME)
        val coreOk = coreFile.exists()
        val assetsOk = hasPpssppAssets()

        val coreShort = if (coreOk) "Core OK" else "Thiếu Core"
        val assetShort = if (assetsOk) "Assets OK" else "Thiếu PPSSPP/"
        coreStatusChip.text = "$coreShort  •  $assetShort"

        val good = coreOk && assetsOk
        coreStatusChip.setTextColor(
            Color.parseColor(if (!coreOk) "#B91C1C" else if (good) "#0369A1" else "#92400E")
        )
        coreStatusChip.background = SkewPillDrawable(
            fillColor = Color.parseColor(if (!coreOk) "#FEE2E2" else if (good) "#E0F2FE" else "#FEF3C7"),
            strokeColor = Color.parseColor(if (!coreOk) "#FCA5A5" else if (good) "#7DD3FC" else "#FCD34D"),
            strokePx = dpF(1f),
            skewPx = dpF(3.5f)
        )

        currentRoms = scanRoms()
        val stillExists = selectedRom?.let { cur ->
            currentRoms.firstOrNull { it.absolutePath == cur.absolutePath }
        }
        selectedRom = stillExists ?: currentRoms.firstOrNull()

        romListContainer.removeAllViews()
        if (currentRoms.isEmpty()) {
            romListContainer.addView(TextView(this).apply {
                text = "Chưa có game nào"
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(px(8), px(20), px(8), px(20))
            })
            updateShowcase(null, animate = false)
            return
        }

        currentRoms.forEachIndexed { idx, rom ->
            val isSelected = selectedRom?.absolutePath == rom.absolutePath
            val itemView = buildGameListItem(rom, isSelected)
            romListContainer.addView(itemView)
            if (animateRows && idx < 10) {
                itemView.alpha = 0f
                itemView.translationX = -dpF(18f)
                itemView.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setStartDelay(55L + idx * 32L)
                    .setDuration(240L)
                    .setInterpolator(OvershootInterpolator(1.05f))
                    .start()
            }
        }
        updateShowcase(selectedRom, animate = false)
    }

    private fun buildGameListItem(rom: File, isSelected: Boolean): LinearLayout {
        val title = displayTitleOf(rom)
        val sizeMb = rom.length() / (1024.0 * 1024.0)
        val hasState = stateFileOf(rom).exists()

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg(
                if (isSelected) "#1E3A5F" else "#FFFFFF",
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
        val thumbBmp = coverFileOf(rom)?.let { loadBitmapFromFile(it, 240) }
            ?: getFallbackAvatarBitmap(title)
        avatarBox.addView(
            ImageView(this).apply {
                setImageBitmap(thumbBmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
            },
            matchParent()
        )
        row.addView(avatarBox)

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(TextView(this).apply {
            text = title
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(if (isSelected) "#FFFFFF" else "#16325C"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        })
        textCol.addView(TextView(this).apply {
            text = buildString {
                append(rom.extension.uppercase(Locale.US))
                append(" • ")
                append(formatSize(sizeMb))
                if (hasState) append(" • STATE")
            }
            textSize = 9.2f
            setTextColor(Color.parseColor(if (isSelected) "#FDE047" else "#64748B"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, px(2), 0, 0)
        })
        row.addView(textCol)

        attachPress(row) {
            if (selectedRom?.absolutePath != rom.absolutePath) {
                selectedRom = rom
                refreshSelectionStylesOnly()
                updateShowcase(rom, animate = true)
            }
        }
        row.setOnLongClickListener {
            selectedRom = rom
            refreshSelectionStylesOnly()
            updateShowcase(rom, animate = true)
            showAddOrEditGameDialog(editingRom = rom)
            true
        }
        return row
    }

    private fun refreshSelectionStylesOnly() {
        romListContainer.removeAllViews()
        for (rom in currentRoms) {
            romListContainer.addView(buildGameListItem(rom, selectedRom?.absolutePath == rom.absolutePath))
        }
    }

    private fun updateShowcase(rom: File?, animate: Boolean) {
        if (rom == null) {
            showcaseContentWrap.visibility = View.GONE
            showcaseEmptyWrap.visibility = View.VISIBLE
            return
        }
        showcaseContentWrap.visibility = View.VISIBLE
        showcaseEmptyWrap.visibility = View.GONE

        val title = displayTitleOf(rom)
        val ext = rom.extension.uppercase(Locale.US)
        val sizeStr = formatSize(rom.length() / (1024.0 * 1024.0))
        val isExternal = externalRomsDir?.let { rom.absolutePath.startsWith(it.absolutePath) } == true
        val hasState = stateFileOf(rom).exists()

        val cover = coverFileOf(rom)?.let { loadBitmapFromFile(it, 1080) }
        if (cover != null) {
            showcasePosterImage.setImageBitmap(cover)
            showcasePosterImage.visibility = View.VISIBLE
            showcaseFallbackPoster.visibility = View.GONE
        } else {
            showcasePosterImage.setImageBitmap(null)
            showcasePosterImage.visibility = View.GONE
            showcaseFallbackPoster.setGameTitle(ext)
            showcaseFallbackPoster.visibility = View.VISIBLE
        }

        showcaseBadgesRow.removeAllViews()
        showcaseBadgesRow.addView(makeSkewTag(ext, "#1E293B", "#FDE047", "#38BDF8"))
        showcaseBadgesRow.addView(makeSkewTag(sizeStr, "#E6FAFDFF", "#16325C", "#7DD3FC").apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = px(6) }
        })
        showcaseBadgesRow.addView(
            makeSkewTag(
                if (isExternal) "EXT" else "INTERNAL",
                if (isExternal) "#DBEAFE" else "#F1F5F9",
                if (isExternal) "#1D4ED8" else "#475569",
                "#7DD3FC"
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = px(6) }
            }
        )
        if (hasState) {
            showcaseBadgesRow.addView(makeSkewTag("STATE", "#DCFCE7", "#166534", "#4ADE80").apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = px(6) }
            })
        }

        showcaseTitleText.text = title
        showcaseSubText.text = "PPSSPP • ${resolutionLabel(internalRes)}"

        if (animate) {
            showcaseContentWrap.animate().cancel()
            showcaseContentWrap.alpha = 0.45f
            showcaseContentWrap.translationX = dpF(14f)
            showcaseContentWrap.animate()
                .alpha(1f).translationX(0f)
                .setDuration(240L).setInterpolator(DecelerateInterpolator(2f)).start()

            showcasePosterFrame.animate().cancel()
            showcasePosterFrame.scaleX = 1.055f
            showcasePosterFrame.scaleY = 1.055f
            showcasePosterFrame.animate()
                .scaleX(1f).scaleY(1f)
                .setDuration(420L).setInterpolator(DecelerateInterpolator(2.2f)).start()
        }
    }

    private fun formatSize(mb: Double): String {
        return if (mb >= 1024.0) String.format(Locale.US, "%.2f GB", mb / 1024.0)
        else String.format(Locale.US, "%.1f MB", mb)
    }

    private fun resolutionLabel(res: String): String {
        return RESOLUTIONS.firstOrNull { it.first == res }?.second ?: res
    }

    private fun makeSkewTag(text: String, bgHex: String, fgHex: String, strokeHex: String): TextView {
        return TextView(this).apply {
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
    }

    // ─────────────────── HOP THOAI THEM / SUA / CAI DAT ───────────────────
    private fun showPspSettingsDialog() {
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 16f, "#7DD3FC", 1.6f)
            setPadding(px(16), px(14), px(16), px(14))
        }
        shell.addView(TextView(this).apply {
            text = "Cài đặt PSP & Thư mục ROM"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
            setPadding(0, 0, 0, px(8))
        })

        shell.addView(TextView(this).apply {
            text = "Độ phân giải render (OpenGL ES 3)"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#334155"))
            setPadding(0, 0, 0, px(6))
        })

        val resRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(10) }
        }
        val resButtons = mutableListOf<Pair<String, TextView>>()
        fun styleResButtons() {
            resButtons.forEach { (key, tv) ->
                val sel = key == internalRes
                tv.background = cardBg(
                    if (sel) "#2563EB" else "#F1F5F9", 8f,
                    if (sel) "#38BDF8" else "#CBD5E1", 1.1f
                )
                tv.setTextColor(Color.parseColor(if (sel) "#FFFFFF" else "#334155"))
            }
        }
        RESOLUTIONS.forEachIndexed { idx, (key, label) ->
            val shortLabel = label.substringBefore(" ") + " " + key
            val b = makeLightBtn(shortLabel, "#F1F5F9", "#334155", "#CBD5E1") {
                internalRes = key
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putString(KEY_RESOLUTION, key).apply()
                styleResButtons()
                selectedRom?.let { updateShowcase(it, animate = false) }
            }.apply {
                textSize = 10f
                layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply {
                    if (idx < RESOLUTIONS.lastIndex) marginEnd = px(6)
                }
            }
            resButtons.add(key to b)
            resRow.addView(b)
        }
        styleResButtons()
        shell.addView(resRow)

        val fsBtn = makeLightBtn(
            if (autoFrameskip) "Tự động bỏ khung (Auto Frameskip): BẬT" else "Tự động bỏ khung (Auto Frameskip): TẮT",
            if (autoFrameskip) "#DCFCE7" else "#F1F5F9",
            if (autoFrameskip) "#166534" else "#334155",
            if (autoFrameskip) "#4ADE80" else "#CBD5E1"
        ) {}
        fsBtn.setOnClickListener {
            autoFrameskip = !autoFrameskip
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_AUTO_FRAMESKIP, autoFrameskip).apply()
            fsBtn.text = if (autoFrameskip) "Tự động bỏ khung (Auto Frameskip): BẬT" else "Tự động bỏ khung (Auto Frameskip): TẮT"
            fsBtn.background = cardBg(
                if (autoFrameskip) "#DCFCE7" else "#F1F5F9", 9f,
                if (autoFrameskip) "#4ADE80" else "#CBD5E1", 1.1f
            )
            fsBtn.setTextColor(Color.parseColor(if (autoFrameskip) "#166534" else "#334155"))
        }
        fsBtn.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, px(34)
        ).apply { bottomMargin = px(10) }
        shell.addView(fsBtn)

        shell.addView(TextView(this).apply {
            text = "Đường dẫn thả ROM trực tiếp (không tốn x2 dung lượng):\nAndroid/data/$packageName/files/retro/psp/roms\n\nTài nguyên hệ thống PPSSPP (font, flash0):\n${File(sysDir, "PPSSPP").absolutePath}"
            textSize = 10f
            setTextColor(Color.parseColor("#475569"))
            background = cardBg("#F8FAFC", 8f, "#CBD5E1", 1f)
            setPadding(px(10), px(8), px(10), px(8))
        })

        lateinit var dialog: AlertDialog
        val closeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, px(12), 0, 0)
        }
        closeRow.addView(makeLightBtn("Nạp PPSSPP.zip", "#E0F2FE", "#0369A1", "#7DD3FC") {
            dialog.dismiss()
            openImportPicker(REQ_IMPORT_ASSETS_ZIP, "application/zip")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(34)).apply {
                marginEnd = px(8)
            }
        })
        closeRow.addView(makeLightBtn("Đóng", "#1E3A5F", "#FFFFFF", "#38BDF8") {
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(px(88), px(34))
        })
        shell.addView(closeRow)

        val scroll = ScrollView(this).apply {
            background = ColorDrawable(Color.TRANSPARENT)
            addView(shell)
        }
        dialog = AlertDialog.Builder(this).setView(scroll).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { applyImmersive() }
            show()
            val w = minOf((resources.displayMetrics.widthPixels * 0.80f).toInt(), px(520))
            window?.setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun showAddOrEditGameDialog(editingRom: File?) {
        activeEditorDialog?.dismiss()
        dialogIsSaving = false
        dialogSelectedRomUri = null
        dialogSelectedCoverUri = null
        dialogRemoveCover = false

        val isEdit = editingRom != null
        val existingMeta = editingRom?.let { gameMetaMap[it.name] }
        val existingCover = editingRom?.let { coverFileOf(it) }

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 16f, "#7DD3FC", 1.6f)
            setPadding(px(16), px(14), px(16), px(14))
        }

        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, px(10))
        }
        headRow.addView(TextView(this).apply {
            text = if (isEdit) "Chỉnh sửa game PSP" else "Thêm game PSP mới"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        headRow.addView(makeSkewTag(if (isEdit) "EDIT" else "NEW", "#1E293B", "#FDE047", "#38BDF8"))
        shell.addView(headRow)

        val contentRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }

        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(px(150), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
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
            val bmp = existingCover?.let { loadBitmapFromFile(it, 640) }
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

        val coverBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        coverBtnRow.addView(makeLightBtn("Chọn ảnh", "#2563EB", "#FFFFFF", "#7DD3FC") {
            openImportPicker(REQ_DIALOG_PICK_COVER, "image/*")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(30), 1.3f).apply { marginEnd = px(5) }
        })
        coverBtnRow.addView(makeLightBtn("Bỏ", "#F1F5F9", "#475569", "#CBD5E1") {
            dialogSelectedCoverUri = null
            dialogRemoveCover = true
            dialogCoverPreview?.setImageBitmap(null)
            dialogCoverPreview?.visibility = View.GONE
            dialogCoverPlaceholder?.visibility = View.VISIBLE
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(30), 0.7f)
        })
        leftCol.addView(coverBtnRow)
        contentRow.addView(leftCol)

        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        rightCol.addView(TextView(this).apply {
            text = "Tệp game (.iso / .cso / .chd / .pbp)"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#334155"))
            setPadding(0, 0, 0, px(4))
        })

        val romStatusTv = TextView(this).apply {
            text = if (isEdit) editingRom!!.name else "Chưa chọn tệp ROM"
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
        dialogRomStatusText = romStatusTv
        rightCol.addView(romStatusTv)

        if (!isEdit) {
            rightCol.addView(makeLightBtn("Chọn tệp ROM...", "#E0F2FE", "#0369A1", "#7DD3FC") {
                openImportPicker(REQ_DIALOG_PICK_ROM, "*/*")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, px(30)
                ).apply { bottomMargin = px(10) }
            })
        }

        rightCol.addView(TextView(this).apply {
            text = "Tên hiển thị"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#334155"))
            setPadding(0, if (isEdit) px(6) else 0, 0, px(4))
        })

        val nameEt = EditText(this).apply {
            setText(existingMeta?.title?.takeIf { it.isNotBlank() } ?: editingRom?.nameWithoutExtension ?: "")
            hint = "Ví dụ: Persona 3 Portable..."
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
            text = "Mẹo: Tệp >1 GB nên chép thẳng vào Android/data/$packageName/files/retro/psp/roms cho nhanh và đỡ đầy bộ nhớ."
            textSize = 9.5f
            setTextColor(Color.parseColor("#64748B"))
            setPadding(0, px(6), 0, 0)
        })

        contentRow.addView(rightCol)
        shell.addView(contentRow)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, px(12), 0, 0)
        }
        lateinit var dialog: AlertDialog
        val cancelBtn = makeLightBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") {
            if (!dialogIsSaving) dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(px(90), px(34)).apply { marginEnd = px(8) }
        }
        val saveBtn = makeLightBtn(
            if (isEdit) "Lưu thay đổi" else "Chép & Thêm",
            "#2563EB", "#FFFFFF", "#7DD3FC"
        ) {}
        saveBtn.layoutParams = LinearLayout.LayoutParams(px(136), px(34))
        saveBtn.setOnClickListener {
            if (dialogIsSaving) return@setOnClickListener
            val customTitle = nameEt.text.toString().trim()
            if (isEdit) {
                dialogIsSaving = true
                saveBtn.text = "Đang lưu..."
                saveEditedGame(editingRom!!, customTitle, dialog) {
                    dialogIsSaving = false
                    saveBtn.text = "Lưu thay đổi"
                }
            } else {
                val romUri = dialogSelectedRomUri
                if (romUri == null) {
                    Toast.makeText(this, "Hãy chọn tệp ROM trước nhé!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialogIsSaving = true
                saveBtn.text = "Đang chép..."
                saveNewGame(romUri, customTitle, dialog, saveBtn) {
                    dialogIsSaving = false
                    saveBtn.text = "Chép & Thêm"
                }
            }
        }
        actionRow.addView(cancelBtn)
        actionRow.addView(saveBtn)
        shell.addView(actionRow)

        val scroll = ScrollView(this).apply {
            background = ColorDrawable(Color.TRANSPARENT)
            addView(shell)
        }
        dialog = AlertDialog.Builder(this).setView(scroll).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setOnDismissListener {
                activeEditorDialog = null
                dialogRomStatusText = null
                dialogNameInput = null
                dialogCoverPreview = null
                dialogCoverPlaceholder = null
                dialogSelectedRomUri = null
                dialogSelectedCoverUri = null
                dialogRemoveCover = false
                dialogIsSaving = false
                applyImmersive()
            }
            show()
            val maxW = minOf((resources.displayMetrics.widthPixels * 0.88f).toInt(), px(560))
            window?.setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        activeEditorDialog = dialog
    }

    private fun saveNewGame(
        romUri: Uri,
        customTitle: String,
        dialog: AlertDialog,
        saveBtn: TextView,
        onErrorReset: () -> Unit
    ) {
        val coverUri = dialogSelectedCoverUri
        val dstDir = externalRomsDir ?: internalRomsDir
        Thread {
            val rawName = queryDisplayName(romUri) ?: "game_${System.currentTimeMillis()}.iso"
            val safeName = sanitizeFilename(rawName)
            val dst = File(dstDir, safeName)
            var lastUiMs = 0L
            try {
                var total = 0L
                contentResolver.openInputStream(romUri)?.use { inp ->
                    FileOutputStream(dst).use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val r = inp.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                            total += r
                            val now = SystemClock.uptimeMillis()
                            if (now - lastUiMs > 280L) {
                                lastUiMs = now
                                val mb = total / (1024.0 * 1024.0)
                                runOnUiThread {
                                    if (activeEditorDialog === dialog) {
                                        saveBtn.text = formatSize(mb)
                                    }
                                }
                            }
                        }
                    }
                } ?: throw IllegalStateException("Không đọc được tệp nguồn")
            } catch (e: Exception) {
                dst.delete()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    onErrorReset()
                    Toast.makeText(this, "Không chép được ROM: ${e.message}", Toast.LENGTH_LONG).show()
                }
                return@Thread
            }

            val coverFileName = coverUri?.let { saveCoverFromUri(it, dst.name) }
            val titleToSave = customTitle.ifBlank { dst.nameWithoutExtension }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val oldCover = gameMetaMap[dst.name]?.coverFile
                if (coverFileName != null && oldCover != null && oldCover != coverFileName) {
                    File(coversDir, oldCover).delete()
                }
                gameMetaMap[dst.name] = GameMeta(title = titleToSave, coverFile = coverFileName ?: oldCover)
                saveGameMeta()
                selectedRom = dst
                dialog.dismiss()
                refreshRomList(animateRows = false)
                updateShowcase(dst, animate = true)
                Toast.makeText(this, "Đã thêm \"$titleToSave\"!", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun saveEditedGame(
        rom: File,
        customTitle: String,
        dialog: AlertDialog,
        onErrorReset: () -> Unit
    ) {
        val coverUri = dialogSelectedCoverUri
        val removeCover = dialogRemoveCover
        Thread {
            val newCoverName = if (coverUri != null) saveCoverFromUri(coverUri, rom.name) else null
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val prev = gameMetaMap[rom.name]
                val finalCover = when {
                    newCoverName != null -> {
                        if (prev?.coverFile != null && prev.coverFile != newCoverName) {
                            File(coversDir, prev.coverFile).delete()
                        }
                        newCoverName
                    }
                    removeCover -> {
                        prev?.coverFile?.let { File(coversDir, it).delete() }
                        null
                    }
                    else -> prev?.coverFile
                }
                gameMetaMap[rom.name] = GameMeta(
                    title = customTitle.ifBlank { rom.nameWithoutExtension },
                    coverFile = finalCover
                )
                saveGameMeta()
                selectedRom = rom
                dialog.dismiss()
                refreshRomList(animateRows = false)
                updateShowcase(rom, animate = true)
                Toast.makeText(this, "Đã cập nhật!", Toast.LENGTH_SHORT).show()
                onErrorReset()
            }
        }.start()
    }

    private fun confirmDeleteRom(rom: File) {
        val title = displayTitleOf(rom)
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 14f, "#FCA5A5", 1.5f)
            setPadding(px(16), px(14), px(16), px(14))
        }
        shell.addView(TextView(this).apply {
            text = "Xóa game khỏi thư viện?"
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#B91C1C"))
        })
        shell.addView(TextView(this).apply {
            text = "Xóa tệp \"$title\" (${rom.name}) và ảnh bìa?"
            textSize = 11.5f
            setTextColor(Color.parseColor("#334155"))
            setPadding(0, px(6), 0, px(12))
        })

        lateinit var dialog: AlertDialog
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        row.addView(makeLightBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") { dialog.dismiss() }.apply {
            layoutParams = LinearLayout.LayoutParams(px(86), px(34)).apply { marginEnd = px(8) }
        })
        row.addView(makeLightBtn("Xóa", "#EF4444", "#FFFFFF", "#FCA5A5") {
            dialog.dismiss()
            Thread {
                rom.delete()
                gameMetaMap.remove(rom.name)?.coverFile?.let { File(coversDir, it).delete() }
                saveGameMeta()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (selectedRom?.absolutePath == rom.absolutePath) selectedRom = null
                    Toast.makeText(this, "Đã xóa \"$title\"", Toast.LENGTH_SHORT).show()
                    refreshRomList(animateRows = false)
                }
            }.start()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(px(86), px(34))
        })
        shell.addView(row)

        dialog = AlertDialog.Builder(this).setView(shell).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { applyImmersive() }
            show()
        }
    }

    // ─────────────────── ASSETS PPSSPP (AUTO + ZIP IMPORT) ───────────────────
    private fun ensureBundledAssetsAsync() {
        if (hasPpssppAssets()) return
        Thread {
            val rootAssets = try { assets.list("")?.toSet() ?: emptySet() } catch (_: Exception) { emptySet() }
            val assetDirName = when {
                "PPSSPP" in rootAssets -> "PPSSPP"
                "ppsspp" in rootAssets -> "ppsspp"
                else -> null
            } ?: return@Thread

            try {
                copyAssetDirRecursive(assetDirName, File(sysDir, "PPSSPP"))
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && pickerOverlay.visibility == View.VISIBLE) {
                        refreshRomList(animateRows = false)
                    }
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    private fun copyAssetDirRecursive(assetPath: String, dstDir: File) {
        val list = assets.list(assetPath) ?: return
        if (list.isEmpty()) {
            dstDir.parentFile?.mkdirs()
            assets.open(assetPath).use { inp ->
                FileOutputStream(dstDir).use { out -> inp.copyTo(out) }
            }
        } else {
            dstDir.mkdirs()
            for (child in list) {
                copyAssetDirRecursive("$assetPath/$child", File(dstDir, child))
            }
        }
    }

    private fun importAssetsZipUri(uri: Uri) {
        Toast.makeText(this, "Đang giải nén tài nguyên PPSSPP...", Toast.LENGTH_SHORT).show()
        Thread {
            val targetDir = File(sysDir, "PPSSPP").apply { mkdirs() }
            val targetCanon = targetDir.canonicalPath
            var count = 0
            var err: String? = null
            try {
                contentResolver.openInputStream(uri)?.use { raw ->
                    ZipInputStream(BufferedInputStream(raw)).use { zis ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val entry = zis.nextEntry ?: break
                            val norm = entry.name.replace('\\', '/').trimStart('/')
                            if (norm.isBlank() || norm.contains("..")) {
                                zis.closeEntry()
                                continue
                            }
                            val rel = when {
                                norm.startsWith("PPSSPP/", ignoreCase = true) -> norm.substring(7)
                                norm.startsWith("assets/PPSSPP/", ignoreCase = true) -> norm.substring(14)
                                norm.startsWith("assets/", ignoreCase = true) -> norm.substring(7)
                                else -> norm
                            }
                            if (rel.isBlank()) {
                                zis.closeEntry()
                                continue
                            }
                            val outFile = File(targetDir, rel)
                            if (!outFile.canonicalPath.startsWith(targetCanon + File.separator)) {
                                zis.closeEntry()
                                continue
                            }
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    while (true) {
                                        val n = zis.read(buf)
                                        if (n <= 0) break
                                        fos.write(buf, 0, n)
                                    }
                                }
                                count++
                            }
                            zis.closeEntry()
                        }
                    }
                } ?: throw IllegalStateException("Không mở được tệp zip")
            } catch (e: Exception) {
                err = e.message
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(
                    this,
                    if (err == null) "Đã nạp $count tệp vào system/PPSSPP!" else "Lỗi giải nén: $err",
                    Toast.LENGTH_LONG
                ).show()
                refreshRomList(animateRows = false)
            }
        }.start()
    }

    // ─────────────────── METADATA, COVER & ROM SCAN ───────────────────
    private fun scanRoms(): List<File> {
        val seenPaths = HashSet<String>()
        val result = ArrayList<File>()
        val dirs = listOfNotNull(externalRomsDir, internalRomsDir)
        for (dir in dirs) {
            val files = dir.listFiles { f ->
                f.isFile && f.extension.lowercase(Locale.US) in ROM_EXTS
            } ?: continue
            for (f in files) {
                if (seenPaths.add(f.absolutePath)) result.add(f)
            }
        }
        return result.sortedBy { displayTitleOf(it).lowercase(Locale.US) }
    }

    private fun loadGameMeta() {
        gameMetaMap.clear()
        if (!metaFile.exists()) return
        try {
            val obj = JSONObject(metaFile.readText(Charsets.UTF_8))
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val entry = obj.optJSONObject(k) ?: continue
                gameMetaMap[k] = GameMeta(
                    title = entry.optString("title", "").takeIf { it.isNotBlank() },
                    coverFile = entry.optString("cover", "").takeIf { it.isNotBlank() }
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun saveGameMeta() {
        try {
            val rootObj = JSONObject()
            for ((k, v) in gameMetaMap) {
                val entry = JSONObject()
                if (!v.title.isNullOrBlank()) entry.put("title", v.title)
                if (!v.coverFile.isNullOrBlank()) entry.put("cover", v.coverFile)
                rootObj.put(k, entry)
            }
            metaFile.writeText(rootObj.toString(2), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    private fun displayTitleOf(rom: File): String {
        return gameMetaMap[rom.name]?.title?.takeIf { it.isNotBlank() } ?: rom.nameWithoutExtension
    }

    private fun coverFileOf(rom: File): File? {
        val name = gameMetaMap[rom.name]?.coverFile ?: return null
        return File(coversDir, name).takeIf { it.exists() && it.length() > 0L }
    }

    private fun stateFileOf(rom: File): File {
        return File(statesDir, "${rom.nameWithoutExtension}.state")
    }

    private fun saveCoverFromUri(uri: Uri, romFileName: String): String? {
        return try {
            val decoded = decodeSampledBitmapFromUri(uri, 1280) ?: return null
            val rotated = applyExifOrientation(uri, decoded)
            val stem = romFileName.hashCode().toUInt().toString(16)
            val outName = "cover_${stem}_${System.currentTimeMillis()}.jpg"
            val outFile = File(coversDir, outName)
            FileOutputStream(outFile).use { fos ->
                rotated.compress(Bitmap.CompressFormat.JPEG, 88, fos)
            }
            if (rotated !== decoded && !decoded.isRecycled) decoded.recycle()
            if (!rotated.isRecycled) rotated.recycle()
            outName
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeSampledBitmapFromUri(uri: Uri, maxDim: Int): Bitmap? {
        var tmpFile: File? = null
        return try {
            val stream = contentResolver.openInputStream(uri) ?: return null
            val tmp = File.createTempFile("hina_psp_cov_", ".tmp", cacheDir)
            tmpFile = tmp
            stream.use { inp -> FileOutputStream(tmp).use { out -> inp.copyTo(out) } }
            if (tmp.length() <= 0L) return null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
            BitmapFactory.decodeFile(
                tmp.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } catch (_: Exception) {
            null
        } finally {
            tmpFile?.delete()
        }
    }

    private fun applyExifOrientation(uri: Uri, bmp: Bitmap): Bitmap {
        return try {
            val orientation = contentResolver.openInputStream(uri)?.use { inp ->
                ExifInterface(inp).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
            val deg = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (deg == 0f) bmp else {
                val m = Matrix().apply { postRotate(deg) }
                Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            }
        } catch (_: Exception) {
            bmp
        }
    }

    private fun loadBitmapFromFile(file: File, maxDim: Int): Bitmap? {
        val key = "${file.absolutePath}|${file.lastModified()}|$maxDim"
        coverBitmapCache[key]?.let { if (!it.isRecycled) return it }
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
            if (coverBitmapCache.size > 36) coverBitmapCache.clear()
            coverBitmapCache[key] = bmp
            bmp
        } catch (_: Exception) {
            null
        }
    }

    private fun getFallbackAvatarBitmap(title: String): Bitmap {
        val initials = title.split(Regex("[\\s\\-_]+")).filter { it.isNotBlank() }
            .take(2).joinToString("") { it.first().uppercase() }.ifBlank { "PP" }
        fallbackAvatarCache[initials]?.let { if (!it.isRecycled) return it }

        val s = 128
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(
            0f, 0f, s.toFloat(), s.toFloat(),
            Color.parseColor("#1E293B"),
            Color.parseColor("#2563EB"),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, s.toFloat(), s.toFloat(), p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f
        p.color = Color.argb(120, 253, 224, 71)
        c.drawCircle(s * 0.5f, s * 0.5f, s * 0.38f, p)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = 40f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        c.drawText(initials, s * 0.5f, s * 0.5f - (tp.descent() + tp.ascent()) * 0.5f, tp)
        fallbackAvatarCache[initials] = bmp
        return bmp
    }

    @Suppress("DEPRECATION")
    private fun openImportPicker(reqCode: Int, mime: String) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
        }
        try {
            startActivityForResult(intent, reqCode)
        } catch (e: Exception) {
            Toast.makeText(this, "Không mở được trình chọn tệp: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        applyImmersive()
        if (resultCode != RESULT_OK || data == null) return
        val uri = data.data ?: return

        when (requestCode) {
            REQ_IMPORT_ASSETS_ZIP -> importAssetsZipUri(uri)
            REQ_DIALOG_PICK_ROM -> {
                dialogSelectedRomUri = uri
                val name = queryDisplayName(uri) ?: "game.iso"
                dialogRomStatusText?.apply {
                    text = name
                    setTextColor(Color.parseColor("#0369A1"))
                }
                val nameEt = dialogNameInput
                if (nameEt != null && nameEt.text.toString().isBlank()) {
                    nameEt.setText(name.substringBeforeLast('.'))
                }
            }
            REQ_DIALOG_PICK_COVER -> {
                dialogSelectedCoverUri = uri
                dialogRemoveCover = false
                Thread {
                    val bmp = try {
                        decodeSampledBitmapFromUri(uri, 640)?.let { applyExifOrientation(uri, it) }
                    } catch (_: Exception) { null }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (bmp != null) {
                            dialogCoverPreview?.setImageBitmap(bmp)
                            dialogCoverPreview?.visibility = View.VISIBLE
                            dialogCoverPlaceholder?.visibility = View.GONE
                        }
                    }
                }.start()
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun sanitizeFilename(raw: String): String {
        return raw.replace(Regex("[/\\\\:*?\"<>|]"), "_").trim().ifBlank { "psp_${System.currentTimeMillis()}.iso" }
    }

    // ─────────────────── CHAY CORE PPSSPP ───────────────────
    private fun romTranslatorKey(rom: File): String {
        return "psp_" + rom.nameWithoutExtension
            .replace(Regex("\\s*\\((?:Disc|Disk|CD|Rev)\\s*[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun ensureTranslatorForRom(rom: File): ScreenTranslatorOverlay {
        val key = romTranslatorKey(rom)
        val existing = translatorOverlay
        if (existing != null && translatorRomKey == key) {
            return existing
        }
        existing?.release()
        val created = ScreenTranslatorOverlay(
            activity = this,
            root = root,
            gameKey = key,
            onApplyImmersive = { applyImmersive() }
        )
        translatorOverlay = created
        translatorRomKey = key
        return created
    }

    private fun startRom(rom: File, animateTransition: Boolean) {
        val coreFile = File(applicationInfo.nativeLibraryDir, CORE_SO_NAME)
        if (!coreFile.exists()) {
            Toast.makeText(this, "APK thiếu $CORE_SO_NAME!", Toast.LENGTH_LONG).show()
            return
        }

        isGameplayActive = true
        activeRom = rom
        isPaused = false
        stopPickerAmbient()
        bgmPlayer?.fadeOutAndPause()

        val proceedLaunch = {
            pickerOverlay.visibility = View.GONE
            pickerOverlay.alpha = 1f
            pickerOverlay.scaleX = 1f
            pickerOverlay.scaleY = 1f
            ensureTranslatorForRom(rom)

            if (!surfaceReady) {
                pendingRom = rom
                menuPill.visibility = View.VISIBLE
            } else {
                pendingRom = null
                menuPill.visibility = View.VISIBLE
                revealPadForGameplay()

                val prev = emuThread
                if (prev != null && prev.isAlive) {
                    showStatus("Đang đóng game cũ...")
                    Thread {
                        stopCoreAndJoin()
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) launchCoreThread(coreFile, rom)
                        }
                    }.start()
                } else {
                    launchCoreThread(coreFile, rom)
                }
            }
        }

        if (animateTransition && pickerOverlay.visibility == View.VISIBLE) {
            pickerOverlay.animate().cancel()
            pickerOverlay.animate()
                .alpha(0f).scaleX(1.03f).scaleY(1.03f)
                .setDuration(220L).setInterpolator(AccelerateInterpolator(1.3f))
                .withEndAction { proceedLaunch() }.start()
        } else {
            proceedLaunch()
        }
    }

    private fun applyPpssppCoreOptions() {
        RetroBridge.nativeClearCoreOptions()
        RetroBridge.nativeSetCoreOption("ppsspp_backend", "opengl")
        RetroBridge.nativeSetCoreOption("ppsspp_internal_resolution", internalRes)
        RetroBridge.nativeSetCoreOption("ppsspp_cpu_core", "JIT")
        RetroBridge.nativeSetCoreOption("ppsspp_fast_memory", "enabled")
        RetroBridge.nativeSetCoreOption("ppsspp_ignore_bad_memory_access", "enabled")
        RetroBridge.nativeSetCoreOption("ppsspp_rendering_mode", "buffered")
        RetroBridge.nativeSetCoreOption("ppsspp_software_rendering", "disabled")
        RetroBridge.nativeSetCoreOption("ppsspp_auto_frameskip", if (autoFrameskip) "enabled" else "disabled")
        RetroBridge.nativeSetCoreOption("ppsspp_frameskip", if (autoFrameskip) "1" else "0")
        RetroBridge.nativeSetCoreOption("ppsspp_language", "English")
    }

    private fun launchCoreThread(coreFile: File, rom: File) {
        val statePath = stateFileOf(rom).absolutePath
        applyPpssppCoreOptions()
        showStatus("Đang nạp ${displayTitleOf(rom)}...")

        val t = Thread({
            val rc = RetroBridge.nativeRunCore(
                coreFile.absolutePath,
                rom.absolutePath,
                sysDir.absolutePath,
                savesDir.absolutePath,
                statePath
            )
            stopAudio()
            if (rc != 0 && !isFinishing) {
                runOnUiThread {
                    Toast.makeText(this, "Không chạy được ROM PSP (mã lỗi $rc)", Toast.LENGTH_LONG).show()
                    showPickerOverlay(animateEnter = true)
                }
            }
        }, "HinaPspCore")
        emuThread = t
        t.start()
    }

    private fun stopCoreAndJoin() {
        RetroBridge.nativeStop()
        RetroBridge.nativeSetPaused(false)
        // Bo chan WRITE_BLOCKING truoc khi join luong emu
        audioActive = false
        val t = audioTrack
        if (t != null) {
            try { t.pause(); t.flush(); t.stop() } catch (_: IllegalStateException) {}
        }
        try { emuThread?.join(3000) } catch (_: InterruptedException) {}
        emuThread = null
        stopAudio()
    }

    private fun revealPadForGameplay() {
        padView.animate().cancel()
        if (padVisible) {
            padView.setPadVisible(true)
            padView.alpha = 0f
            padView.animate().alpha(1f).setDuration(240L).setInterpolator(DecelerateInterpolator()).start()
        } else {
            padView.setPadVisible(false)
            padView.alpha = 0f
        }
    }

    private fun openPauseMenu() {
        if (!isGameplayActive || pickerOverlay.visibility == View.VISIBLE) return
        if (emuThread?.isAlive != true) {
            showPickerOverlay(animateEnter = true)
            return
        }

        isPaused = true
        padView.clearAll()
        RetroBridge.nativeSetPaused(true)

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 16f, "#7DD3FC", 1.6f)
            setPadding(px(16), px(14), px(16), px(14))
        }
        shell.addView(TextView(this).apply {
            text = activeRom?.let { displayTitleOf(it) } ?: "PSP Menu"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 0, px(10))
        })

        val nextResIdx = (RESOLUTIONS.indexOfFirst { it.first == internalRes } + 1) % RESOLUTIONS.size
        val resBtnLabel = "Độ phân giải: ${resolutionLabel(internalRes)}"

        lateinit var dialog: AlertDialog
        val trOn = translatorOverlay?.isVisible == true
        val actions = listOf(
            "Tiếp tục chơi" to ("#2563EB" to "#FFFFFF"),
            "Lưu nhanh (Save State)" to ("#E0F2FE" to "#0369A1"),
            "Nạp nhanh (Load State)" to ("#E0F2FE" to "#0369A1"),
            "Khởi động lại game (Reset)" to ("#FEF3C7" to "#92400E"),
            resBtnLabel to ("#F8FAFC" to "#16325C"),
            (if (padVisible) "Ẩn tay cầm ảo" else "Hiện tay cầm ảo") to ("#F8FAFC" to "#16325C"),
            (if (trOn) "Tắt ô dịch màn hình" else "Bật ô dịch màn hình (Offline)") to (
                if (trOn) "#059669" to "#FFFFFF" else "#0284C7" to "#FFFFFF"
            ),
            "Đổi game PSP khác" to ("#1E293B" to "#FDE047"),
            "Quay về thư viện PS1" to ("#FEE2E2" to "#B91C1C")
        )

        actions.forEachIndexed { idx, (label, colors) ->
            val btn = makeLightBtn(label, colors.first, colors.second, "#7DD3FC") {
                dialog.dismiss()
                when (idx) {
                    0 -> resumeGame()
                    1 -> {
                        RetroBridge.nativeRequestAction(RetroBridge.ACTION_SAVE_STATE)
                        resumeGame()
                    }
                    2 -> {
                        RetroBridge.nativeRequestAction(RetroBridge.ACTION_LOAD_STATE)
                        resumeGame()
                    }
                    3 -> {
                        RetroBridge.nativeRequestAction(RetroBridge.ACTION_RESET)
                        resumeGame()
                    }
                    4 -> {
                        internalRes = RESOLUTIONS[nextResIdx].first
                        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .edit().putString(KEY_RESOLUTION, internalRes).apply()
                        RetroBridge.nativeSetCoreOption("ppsspp_internal_resolution", internalRes)
                        showStatus("Đã đổi ${resolutionLabel(internalRes)} (áp dụng lần chạy sau)")
                        resumeGame()
                    }
                    5 -> {
                        padVisible = !padVisible
                        padView.setPadVisible(padVisible)
                        padView.alpha = if (padVisible) 1f else 0f
                        resumeGame()
                    }
                    6 -> {
                        resumeGame()
                        val ov = translatorOverlay ?: activeRom?.let { ensureTranslatorForRom(it) }
                        ov?.toggle()
                        if (ov?.isVisible == true) {
                            menuPill.bringToFront()
                            statusBanner.bringToFront()
                        }
                    }
                    7 -> {
                        Thread {
                            stopCoreAndJoin()
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed) showPickerOverlay(animateEnter = true)
                            }
                        }.start()
                    }
                    8 -> {
                        stopCoreAndJoin()
                        finish()
                    }
                }
            }
            btn.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(34)
            ).apply { bottomMargin = if (idx < actions.lastIndex) px(6) else 0 }
            shell.addView(btn)
        }

        val scroll = ScrollView(this).apply {
            background = ColorDrawable(Color.TRANSPARENT)
            addView(shell)
        }
        dialog = AlertDialog.Builder(this).setView(scroll).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnCancelListener { resumeGame() }
            setOnDismissListener { applyImmersive() }
            show()
            val w = minOf((resources.displayMetrics.widthPixels * 0.58f).toInt(), px(340))
            window?.setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun resumeGame() {
        isPaused = false
        RetroBridge.nativeSetPaused(false)
        applyImmersive()
    }

    private fun toggleBgmMute() {
        val player = bgmPlayer ?: return
        val muted = player.toggleMute()
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BGM_MUTED, muted).apply()
        updateBgmIconVisual()
        if (!player.hasTrack()) {
            Toast.makeText(this, "Chưa thấy file assets/music/$PSP_BGM_STEM.mp3", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateBgmIconVisual() {
        if (!::bgmToggleIcon.isInitialized || !::bgmToggleBtn.isInitialized) return
        val muted = bgmPlayer?.isMuted == true
        bgmToggleIcon.setIconType(if (muted) VectorIcon.MUSIC_OFF else VectorIcon.MUSIC_ON)
        bgmToggleBtn.background = cardBg(
            if (muted) "#F1F5F9" else "#E0F2FE", 16f,
            if (muted) "#CBD5E1" else "#7DD3FC", 1f
        )
        bgmToggleIcon.setIconColor(Color.parseColor(if (muted) "#64748B" else "#0284C7"))
    }

    private fun showStatus(message: String) {
        uiHandler.removeCallbacks(hideStatusRunnable)
        statusBanner.animate().cancel()
        statusBanner.alpha = 1f
        statusBanner.text = message
        statusBanner.visibility = View.VISIBLE
        uiHandler.postDelayed(hideStatusRunnable, 2400L)
    }

    // ─────────────────── RETROBRIDGE & AUDIO ───────────────────
    override fun onAvInfo(sampleRate: Double, fps: Double) {
        val sr = sampleRate.toInt().coerceIn(8000, 96000)
        if (audioTrack != null && abs(sr - currentSampleRate) < 50) return
        stopAudio()

        val minBuf = AudioTrack.getMinBufferSize(
            sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufBytes = if (minBuf > 0) maxOf(minBuf * 2, 8192) else 8192
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sr)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(bufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        currentSampleRate = sr
        audioTrack = track
        audioActive = true
        track.play()
    }

    override fun onAudioSamples(samples: ShortArray, count: Int) {
        val track = audioTrack ?: return
        if (!audioActive || isPaused || count <= 0) return
        try {
            track.write(samples, 0, count, AudioTrack.WRITE_BLOCKING)
        } catch (_: IllegalStateException) {
        }
    }

    override fun onStatus(message: String) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) showStatus(message)
        }
    }

    private fun stopAudio() {
        audioActive = false
        val t = audioTrack
        audioTrack = null
        currentSampleRate = 0
        if (t != null) {
            try { t.pause(); t.flush(); t.stop() } catch (_: IllegalStateException) {}
            try { t.release() } catch (_: Exception) {}
        }
    }

    // ─────────────────── SURFACE & LIFECYCLE ───────────────────
    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfaceReady = true
        RetroBridge.nativeSetSurface(holder.surface)
        val queued = pendingRom
        if (queued != null && isGameplayActive) startRom(queued, animateTransition = false)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        RetroBridge.nativeClearSurface()
    }

    override fun onPause() {
        isForeground = false
        padView.clearAll()
        stopPickerAmbient()
        bgmPlayer?.pauseImmediate()
        translatorOverlay?.pause()
        if (emuThread?.isAlive == true) RetroBridge.nativeSetPaused(true)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        isForeground = true
        applyImmersive()
        if (!isGameplayActive && pickerOverlay.visibility == View.VISIBLE) {
            startPickerAmbient()
            bgmPlayer?.startOrResume()
        } else if (!isPaused && isGameplayActive && emuThread?.isAlive == true) {
            RetroBridge.nativeSetPaused(false)
            translatorOverlay?.resume()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (pickerOverlay.visibility == View.VISIBLE) finish()
        else openPauseMenu()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        playGlowAnimator?.cancel()
        playGlowAnimator = null
        backdropView.stopAnim()
        bgmPlayer?.release()
        bgmPlayer = null
        translatorOverlay?.release()
        translatorOverlay = null
        translatorRomKey = null
        activeEditorDialog?.dismiss()
        if (::showcasePosterImage.isInitialized) showcasePosterImage.setImageBitmap(null)
        coverBitmapCache.clear()
        fallbackAvatarCache.clear()
        RetroBridge.listener = null
        stopCoreAndJoin()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    // ─────────────────── HELPERS & CUSTOM VIEWS ───────────────────
    private fun fitSurfacePsp(vw: Int, vh: Int) {
        val targetW: Int
        val targetH: Int
        if (vw * 272 > vh * 480) {
            targetH = vh
            targetW = (vh * 480) / 272
        } else {
            targetW = vw
            targetH = (vw * 272) / 480
        }
        val lp = surfaceView.layoutParams as FrameLayout.LayoutParams
        if (lp.width != targetW || lp.height != targetH) {
            lp.width = targetW
            lp.height = targetH
            lp.gravity = Gravity.CENTER
            surfaceView.layoutParams = lp
        }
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

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
    )

    private fun cardBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float = 1.2f) =
        GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * d
            setStroke((strokeDp * d).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }

    private fun makeLightBtn(
        label: String, bgHex: String, fgHex: String, strokeHex: String, onClick: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        textSize = 11.5f
        gravity = Gravity.CENTER
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor(fgHex))
        background = cardBg(bgHex, 9f, strokeHex, 1.1f)
        setPadding(px(12), px(6), px(12), px(6))
        attachPress(this, onAction = onClick)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPress(view: View, onAction: () -> Unit) {
        val press = DecelerateInterpolator()
        val spring = OvershootInterpolator(2.3f)
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate().scaleX(0.95f).scaleY(0.93f)
                        .setDuration(70L).setInterpolator(press).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(200L).setInterpolator(spring).start()
                }
            }
            false
        }
        view.setOnClickListener { onAction() }
    }

    private class PspBgmController(private val context: Context, initialMuted: Boolean) {
        private var trackAssetFile: String? = null
        private var player: MediaPlayer? = null
        private var fadeAnimator: ValueAnimator? = null
        private var fadeGen = 0
        private var wantPlay = false
        private val targetVolume = 0.42f

        var isMuted: Boolean = initialMuted
            private set

        init {
            val list = try { context.assets.list("music")?.toList() ?: emptyList() } catch (_: Exception) { emptyList() }
            trackAssetFile = list.firstOrNull { name ->
                val stem = name.substringBeforeLast('.').lowercase(Locale.US)
                val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                stem == PSP_BGM_STEM && ext in AUDIO_EXTS
            }
        }

        fun hasTrack(): Boolean = trackAssetFile != null

        fun startOrResume() {
            wantPlay = true
            val assetName = trackAssetFile ?: return
            if (isMuted) return
            val p = player ?: createPlayer(assetName) ?: return
            cancelFade()
            try {
                if (!p.isPlaying) {
                    p.setVolume(0f, 0f)
                    p.start()
                }
                fadeVolume(p, 0f, targetVolume, 450L) {}
            } catch (_: Exception) { release() }
        }

        fun fadeOutAndPause() {
            wantPlay = false
            val p = player ?: return
            cancelFade()
            try {
                if (!p.isPlaying) return
                fadeVolume(p, targetVolume, 0f, 240L) {
                    try { if (!wantPlay && p.isPlaying) p.pause() } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }

        fun pauseImmediate() {
            cancelFade()
            try { if (player?.isPlaying == true) player?.pause() } catch (_: Exception) {}
        }

        fun toggleMute(): Boolean {
            isMuted = !isMuted
            if (isMuted) fadeOutAndPause() else startOrResume()
            return isMuted
        }

        fun release() {
            wantPlay = false
            cancelFade()
            val p = player ?: return
            player = null
            try { p.stop() } catch (_: Exception) {}
            try { p.release() } catch (_: Exception) {}
        }

        private fun cancelFade() {
            fadeGen++
            fadeAnimator?.cancel()
            fadeAnimator = null
        }

        private fun fadeVolume(mp: MediaPlayer, from: Float, to: Float, durationMs: Long, onDone: () -> Unit) {
            val myGen = ++fadeGen
            fadeAnimator = ValueAnimator.ofFloat(from, to).apply {
                duration = durationMs
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    if (myGen != fadeGen || player !== mp) return@addUpdateListener
                    val v = (va.animatedValue as Float).coerceIn(0f, 1f)
                    try { mp.setVolume(v, v) } catch (_: Exception) {}
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        if (myGen == fadeGen) onDone()
                    }
                })
                start()
            }
        }

        private fun createPlayer(fileName: String): MediaPlayer? {
            val mp = MediaPlayer()
            return try {
                val assetPath = "music/$fileName"
                try {
                    context.assets.openFd(assetPath).use { afd ->
                        mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    }
                } catch (_: Exception) {
                    val cacheDir = File(context.cacheDir, "bgm_cache").apply { mkdirs() }
                    val outFile = File(cacheDir, fileName)
                    if (!outFile.exists() || outFile.length() == 0L) {
                        context.assets.open(assetPath).use { inp ->
                            FileOutputStream(outFile).use { out -> inp.copyTo(out) }
                        }
                    }
                    mp.setDataSource(outFile.absolutePath)
                }
                mp.isLooping = true
                mp.setVolume(0f, 0f)
                mp.prepare()
                player = mp
                mp
            } catch (_: Exception) {
                try { mp.release() } catch (_: Exception) {}
                null
            }
        }
    }

    private class PspBackdropView(context: Context) : View(context) {
        private var phase = 0f
        private var animator: ValueAnimator? = null
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val bandPath = Path()
        private var lastW = 0
        private var lastH = 0

        fun startAnim() {
            if (animator == null) {
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 20000L
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        phase = it.animatedValue as Float
                        invalidate()
                    }
                }
            }
            if (animator?.isStarted == false) animator?.start() else animator?.resume()
        }

        fun pauseAnim() { animator?.pause() }
        fun stopAnim() { animator?.cancel(); animator = null }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f) return

            if (width != lastW || height != lastH) {
                lastW = width; lastH = height
                bgPaint.shader = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(
                        Color.parseColor("#DBEAFE"),
                        Color.parseColor("#F1F5FE"),
                        Color.parseColor("#C7D2FE")
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w, h, bgPaint)

            val shift = (sin(phase * Math.PI * 2.0) * 18f).toFloat()
            bandPaint.color = Color.argb(65, 255, 255, 255)
            bandPath.reset()
            bandPath.moveTo(w * 0.22f + shift, 0f)
            bandPath.lineTo(w * 0.36f + shift, 0f)
            bandPath.lineTo(w * 0.16f + shift, h)
            bandPath.lineTo(w * 0.02f + shift, h)
            bandPath.close()
            canvas.drawPath(bandPath, bandPaint)

            val cx = w * 0.82f
            val cy = h * 0.28f
            val r1 = h * 0.48f
            val angle = phase * 360f
            haloPaint.color = Color.argb(72, 37, 99, 235)
            haloPaint.strokeWidth = 3f
            canvas.drawCircle(cx, cy, r1, haloPaint)

            haloPaint.color = Color.argb(95, 255, 255, 255)
            haloPaint.strokeWidth = 10f
            val arcRect = RectF(cx - r1 * 0.78f, cy - r1 * 0.78f, cx + r1 * 0.78f, cy + r1 * 0.78f)
            canvas.drawArc(arcRect, angle, 110f, false, haloPaint)
            canvas.drawArc(arcRect, angle + 180f, 70f, false, haloPaint)

            val dotX = cx + cos(Math.toRadians(angle.toDouble())).toFloat() * r1
            val dotY = cy + sin(Math.toRadians(angle.toDouble())).toFloat() * r1
            bandPaint.color = Color.argb(120, 253, 224, 71)
            canvas.drawCircle(dotX, dotY, 6f, bandPaint)
        }
    }

    private class PspFallbackPosterView(context: Context) : View(context) {
        private var formatLabel = "ISO"
        private val d = context.resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = Color.argb(62, 255, 255, 255)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
        }

        fun setGameTitle(ext: String) {
            formatLabel = ext
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f) return

            p.style = Paint.Style.FILL
            p.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(
                    Color.parseColor("#0F172A"),
                    Color.parseColor("#1D4ED8"),
                    Color.parseColor("#38BDF8")
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, p)
            p.shader = null

            val cx = w * 0.5f
            val cy = h * 0.42f
            val r = minOf(w, h) * 0.27f

            p.color = Color.argb(46, 255, 255, 255)
            canvas.drawCircle(cx, cy, r, p)

            p.style = Paint.Style.STROKE
            p.strokeWidth = 3f * d
            p.color = Color.argb(145, 253, 224, 71)
            canvas.drawCircle(cx, cy, r * 1.12f, p)

            p.strokeWidth = 1.6f * d
            p.color = Color.argb(180, 224, 242, 254)
            canvas.drawCircle(cx, cy, r, p)
            canvas.drawCircle(cx, cy, r * 0.34f, p)

            p.style = Paint.Style.FILL
            p.color = Color.parseColor("#0F172A")
            canvas.drawCircle(cx, cy, r * 0.16f, p)

            titlePaint.textSize = r * 0.42f
            canvas.drawText("PSP • $formatLabel", cx, cy + r * 1.48f, titlePaint)
        }
    }

    private class SkewPillDrawable(
        fillColor: Int, strokeColor: Int, strokePx: Float, private val skewPx: Float
    ) : Drawable() {
        private val corner = CornerPathEffect(strokePx * 3f)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL; color = fillColor; pathEffect = corner
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = strokeColor; strokeWidth = strokePx; pathEffect = corner
        }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val inset = strokePaint.strokeWidth * 0.6f
            val l = b.left + inset; val t = b.top + inset
            val r = b.right - inset; val bt = b.bottom - inset
            val sk = skewPx.coerceAtMost((r - l) * 0.25f)
            path.reset()
            path.moveTo(l + sk, t); path.lineTo(r, t); path.lineTo(r - sk, bt); path.lineTo(l, bt)
            path.close()
            canvas.drawPath(path, fillPaint)
            canvas.drawPath(path, strokePaint)
        }

        override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; strokePaint.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(colorFilter: ColorFilter?) {
            fillPaint.colorFilter = colorFilter; strokePaint.colorFilter = colorFilter; invalidateSelf()
        }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class TopRibbonDrawable(
        fillColor: Int, borderColor: Int, private val shadowPx: Float
    ) : Drawable() {
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#240F172A") }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = borderColor; strokeWidth = 2f }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val bt = b.bottom - shadowPx
            canvas.drawRect(b.left.toFloat(), bt, b.right.toFloat(), b.bottom.toFloat(), shadowPaint)
            canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), bt, fillPaint)
            canvas.drawLine(b.left.toFloat(), bt, b.right.toFloat(), bt, linePaint)
        }

        override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; linePaint.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(colorFilter: ColorFilter?) { fillPaint.colorFilter = colorFilter; invalidateSelf() }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class SlashDividerView(context: Context) : View(context) {
        private val d = context.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6694A3B8")
            strokeWidth = d * 1.1f
            strokeCap = Paint.Cap.ROUND
        }
        init {
            layoutParams = LinearLayout.LayoutParams((d * 10f).toInt(), (d * 18f).toInt()).apply {
                marginStart = (d * 2f).toInt(); marginEnd = (d * 2f).toInt()
            }
        }
        override fun onDraw(canvas: Canvas) {
            canvas.drawLine(width * 0.65f, height * 0.14f, width * 0.35f, height * 0.86f, paint)
        }
    }

    private enum class VectorIcon { BACK_ARROW, PLAY, SLIDERS, MUSIC_ON, MUSIC_OFF, DISC }

    private class VectorIconView(
        context: Context, private var icon: VectorIcon, private var color: Int
    ) : View(context) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = this@VectorIconView.color
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = this@VectorIconView.color
        }
        private val path = Path()

        fun setIconType(newIcon: VectorIcon) { icon = newIcon; invalidate() }
        fun setIconColor(newColor: Int) { color = newColor; stroke.color = newColor; fill.color = newColor; invalidate() }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = minOf(width, height).toFloat()
            if (s <= 2f) return
            val cx = width * 0.5f; val cy = height * 0.5f

            when (icon) {
                VectorIcon.BACK_ARROW -> {
                    stroke.strokeWidth = s * 0.12f
                    canvas.drawLine(cx - s * 0.28f, cy, cx + s * 0.32f, cy, stroke)
                    path.reset()
                    path.moveTo(cx - s * 0.04f, cy - s * 0.25f)
                    path.lineTo(cx - s * 0.30f, cy)
                    path.lineTo(cx - s * 0.04f, cy + s * 0.25f)
                    canvas.drawPath(path, stroke)
                }
                VectorIcon.PLAY -> {
                    path.reset()
                    path.moveTo(cx - s * 0.26f, cy - s * 0.36f)
                    path.lineTo(cx + s * 0.38f, cy)
                    path.lineTo(cx - s * 0.26f, cy + s * 0.36f)
                    path.close()
                    canvas.drawPath(path, fill)
                }
                VectorIcon.SLIDERS -> {
                    stroke.strokeWidth = s * 0.10f
                    canvas.drawLine(cx - s * 0.36f, cy - s * 0.22f, cx + s * 0.36f, cy - s * 0.22f, stroke)
                    canvas.drawLine(cx - s * 0.36f, cy, cx + s * 0.36f, cy, stroke)
                    canvas.drawLine(cx - s * 0.36f, cy + s * 0.22f, cx + s * 0.36f, cy + s * 0.22f, stroke)
                    canvas.drawCircle(cx - s * 0.14f, cy - s * 0.22f, s * 0.10f, fill)
                    canvas.drawCircle(cx + s * 0.16f, cy, s * 0.10f, fill)
                    canvas.drawCircle(cx - s * 0.06f, cy + s * 0.22f, s * 0.10f, fill)
                }
                VectorIcon.MUSIC_ON -> {
                    stroke.strokeWidth = s * 0.11f
                    canvas.drawLine(cx - s * 0.12f, cy - s * 0.32f, cx - s * 0.12f, cy + s * 0.22f, stroke)
                    canvas.drawLine(cx + s * 0.28f, cy - s * 0.38f, cx + s * 0.28f, cy + s * 0.15f, stroke)
                    canvas.drawLine(cx - s * 0.12f, cy - s * 0.32f, cx + s * 0.28f, cy - s * 0.38f, stroke)
                    canvas.drawCircle(cx - s * 0.23f, cy + s * 0.22f, s * 0.13f, fill)
                    canvas.drawCircle(cx + s * 0.17f, cy + s * 0.15f, s * 0.13f, fill)
                }
                VectorIcon.MUSIC_OFF -> {
                    stroke.strokeWidth = s * 0.11f
                    canvas.drawLine(cx - s * 0.12f, cy - s * 0.32f, cx - s * 0.12f, cy + s * 0.22f, stroke)
                    canvas.drawLine(cx - s * 0.12f, cy - s * 0.32f, cx + s * 0.22f, cy - s * 0.22f, stroke)
                    canvas.drawCircle(cx - s * 0.23f, cy + s * 0.22f, s * 0.12f, fill)
                    canvas.drawLine(cx - s * 0.36f, cy - s * 0.32f, cx + s * 0.36f, cy + s * 0.34f, stroke)
                }
                VectorIcon.DISC -> {
                    stroke.strokeWidth = s * 0.08f
                    canvas.drawCircle(cx, cy, s * 0.42f, stroke)
                    canvas.drawCircle(cx, cy, s * 0.16f, stroke)
                    canvas.drawCircle(cx, cy, s * 0.06f, fill)
                }
            }
        }
    }
}
