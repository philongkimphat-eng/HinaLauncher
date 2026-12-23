package com.hinalauncher // <-- Đổi dòng này cho khớp đúng package của CampaignHubUi.kt

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max
import kotlin.math.min

/**
 * Hub chọn trò chơi Cờ Trí Tuệ phong cách Blue Archive.
 * Đọc ảnh icon từ: app/src/main/assets/intellectualIcons/
 *  - Đang mở: chess.png
 *  - Đang khóa: xiangqi.png, caro.png, go.png, checkers.png, othello.png
 */
class IntellectualGamesHubUi(
    private val context: Context,
    private val onLaunchGame: (gameId: String) -> Unit,
    private val onClose: () -> Unit = {}
) {

    data class GameItem(
        val id: String,
        val code: String,
        val name: String,
        val enTitle: String,
        val badgeText: String,
        val description: String,
        val fallbackGlyph: String,
        val unlocked: Boolean,
        val accentHex: String
    )

    companion object {
        private const val ICONS_DIR = "intellectualIcons"
        private const val MAX_ICON_PX = 1024

        // Bảng màu chủ đạo Blue Archive (+ điểm nhấn hồng Hina nhẹ)
        private const val COL_NAVY = 0xFF1F3049.toInt()
        private const val COL_NAVY_SOFT = 0xFF4A607D.toInt()
        private const val COL_CYAN = 0xFF128AFA.toInt()
        private const val COL_CYAN_LIGHT = 0xFF56CCF2.toInt()
        private const val COL_YELLOW_TOP = 0xFFFFE53B.toInt()
        private const val COL_YELLOW_BOT = 0xFFFFC107.toInt()
        private const val COL_YELLOW_SHADOW = 0xFFC79100.toInt()
        private const val COL_HINA_PINK = 0xFFF48DA2.toInt()
        private const val COL_SLATE_LOCK = 0xFF94A3B8.toInt()
        private const val COL_SLATE_LOCK_DARK = 0xFF64748B.toInt()
    }

    private val games = listOf(
        GameItem(
            id = "chess",
            code = "01",
            name = "Cờ Vua",
            enTitle = "CHESS • FIDE PROTOCOL",
            badgeText = "AI 4 CẤP • PVP ONLINE",
            description = "Luật FIDE chuẩn từ chess.js 1.4.0. Hỗ trợ đấu với Máy, 2 người chung máy, chơi Online bằng mã phòng, thế cờ & FEN.",
            fallbackGlyph = "♛",
            unlocked = true,
            accentHex = "#128AFA"
        ),
        GameItem(
            id = "xiangqi",
            code = "02",
            name = "Cờ Tướng",
            enTitle = "XIANGQI • SẮP MỞ",
            badgeText = "ĐANG PHÁT TRIỂN",
            description = "Bàn cờ 9×10 cổ điển với sông Sở Hà Hán Giới. Sẽ được mở khóa sau khi hoàn tất bản Cờ Vua.",
            fallbackGlyph = "將",
            unlocked = false,
            accentHex = "#64748B"
        ),
        GameItem(
            id = "caro",
            code = "03",
            name = "Cờ Caro 15×15",
            enTitle = "GOMOKU • SẮP MỞ",
            badgeText = "ĐANG PHÁT TRIỂN",
            description = "Đánh nhanh 5 quân liên tiếp, chế độ tự do hoặc luật chặn 2 đầu.",
            fallbackGlyph = "◎",
            unlocked = false,
            accentHex = "#64748B"
        ),
        GameItem(
            id = "go",
            code = "04",
            name = "Cờ Vây",
            enTitle = "GO / WEIQI • SẮP MỞ",
            badgeText = "DỰ KIẾN",
            description = "Học và thi đấu trên bàn 9×9, 13×13 và 19×19 chuẩn tính đất.",
            fallbackGlyph = "●",
            unlocked = false,
            accentHex = "#64748B"
        ),
        GameItem(
            id = "checkers",
            code = "05",
            name = "Cờ Đam",
            enTitle = "CHECKERS • SẮP MỞ",
            badgeText = "DỰ KIẾN",
            description = "Luật ăn bắt buộc liên hoàn và phong Vua trên bàn 8×8.",
            fallbackGlyph = "⛂",
            unlocked = false,
            accentHex = "#64748B"
        ),
        GameItem(
            id = "othello",
            code = "06",
            name = "Cờ Lật",
            enTitle = "OTHELLO / REVERSI • SẮP MỞ",
            badgeText = "DỰ KIẾN",
            description = "Đảo chiều toàn bàn chỉ với một nước đặt góc tinh tế.",
            fallbackGlyph = "◐",
            unlocked = false,
            accentHex = "#64748B"
        )
    )

    private var rootView: FrameLayout? = null
    private var hostContainer: ViewGroup? = null
    private var previewPanel: LinearLayout? = null
    private var previewImage: ImageView? = null
    private var placeholderView: BaBlueprintPlaceholderView? = null
    private var artOverlayView: BaArtOverlayView? = null
    private var tvCodePill: TextView? = null
    private var tvStatusPill: TextView? = null
    private var tvPreviewTitle: TextView? = null
    private var tvPreviewEn: TextView? = null
    private var tvPreviewBadge: TextView? = null
    private var tvPreviewDesc: TextView? = null
    private var btnPlay: BaSkewButton? = null

    private val cardViews = LinkedHashMap<String, BaGameCardView>()
    private val bitmapCache = HashMap<String, Bitmap?>()
    private val assetNameMap: Map<String, String> by lazy {
        val list = try {
            context.assets.list(ICONS_DIR)?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        list.associateBy { it.lowercase() }
    }

    private var selectedGame: GameItem = games.first()
    private var showing = false
    private var activeAnimator: AnimatorSet? = null

    // ────────── PUBLIC API ──────────

    fun buildView(): FrameLayout {
        rootView?.let { return it }

        val root = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
            isClickable = true
            isFocusable = true
        }

        // Nền phong cách Blue Archive
        root.addView(
            BaBackgroundView(context),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val mainCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // 1. Header Bar
        mainCol.addView(buildTopBar())

        // 2. Content 2 cột (Trái: ảnh preview + nút PLAY | Phải: danh sách trò chơi)
        val bodyRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(10), dp(14), dp(12))
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val leftPreview = buildPreviewPanel().apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                0.47f
            ).apply { marginEnd = dp(12) }
        }
        previewPanel = leftPreview

        val rightList = buildGameList().apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                0.53f
            )
        }

        bodyRow.addView(leftPreview)
        bodyRow.addView(rightList)
        mainCol.addView(bodyRow)
        root.addView(mainCol)

        rootView = root
        selectGame(selectedGame, animate = false)
        return root
    }

    fun attachTo(host: ViewGroup) {
        val view = buildView()
        if (hostContainer === host && view.parent === host) return
        (view.parent as? ViewGroup)?.removeView(view)
        hostContainer = host
        host.addView(
            view,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
    }

    fun show(host: ViewGroup? = null) {
        if (host != null) attachTo(host)
        val view = buildView()
        if (view.parent == null) {
            hostContainer?.addView(view)
        }
        activeAnimator?.cancel()
        view.visibility = View.VISIBLE
        view.alpha = 0f
        view.bringToFront()
        showing = true

        val pLeft = previewPanel
        pLeft?.translationX = -dp(24).toFloat()
        val fadeIn = ObjectAnimator.ofFloat(view, View.ALPHA, 0f, 1f)
        val slideLeft = if (pLeft != null) {
            ObjectAnimator.ofFloat(pLeft, View.TRANSLATION_X, -dp(24).toFloat(), 0f)
        } else null

        activeAnimator = AnimatorSet().apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            if (slideLeft != null) playTogether(fadeIn, slideLeft) else play(fadeIn)
            start()
        }
    }

    fun dismiss(notifyClose: Boolean = true) {
        val view = rootView ?: return
        if (!showing && view.visibility != View.VISIBLE) return
        showing = false
        activeAnimator?.cancel()
        activeAnimator = AnimatorSet().apply {
            play(ObjectAnimator.ofFloat(view, View.ALPHA, view.alpha, 0f))
            duration = 160L
            start()
        }
        view.postDelayed({
            if (!showing) {
                view.visibility = View.GONE
                if (notifyClose) onClose()
            }
        }, 165L)
    }

    fun isShowing(): Boolean = showing

    fun handleBack(): Boolean {
        if (!showing) return false
        dismiss(notifyClose = true)
        return true
    }

    fun destroy() {
        activeAnimator?.cancel()
        activeAnimator = null
        showing = false
        previewImage?.setImageDrawable(null)
        bitmapCache.values.forEach { bmp ->
            if (bmp != null && !bmp.isRecycled) bmp.recycle()
        }
        bitmapCache.clear()
        (rootView?.parent as? ViewGroup)?.removeView(rootView)
        rootView = null
        hostContainer = null
        cardViews.clear()
    }

    // ────────── UI BUILDERS ──────────

    private fun buildTopBar(): LinearLayout {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = GradientDrawable().apply {
                setColor(0xEBFFFFFF.toInt())
            }
            elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            )
        }

        // Nút BACK chéo kiểu BA
        val backBtn = BaSkewButton(context).apply {
            label = "←  BACK"
            fillTop = 0xFFFFFFFF.toInt()
            fillBottom = 0xFFEAF2FA.toInt()
            shadowColor = 0xFFC0D3E6.toInt()
            strokeColor = 0xFFBED3E8.toInt()
            textColor = COL_NAVY
            textSizeSp = 11.5f
            slantDp = 9f
            layoutParams = LinearLayout.LayoutParams(dp(88), dp(32)).apply {
                marginEnd = dp(12)
            }
            setOnClickListener { dismiss(notifyClose = true) }
        }
        bar.addView(backBtn)

        // Thanh nhấn xanh đứng
        bar.addView(View(context).apply {
            background = GradientDrawable().apply {
                setColor(COL_CYAN)
                cornerRadius = dp(2).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(4), dp(26)).apply {
                marginEnd = dp(9)
            }
        })

        // Tiêu đề + phụ đề
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(context).apply {
            text = "CỜ TRÍ TUỆ"
            setTextColor(COL_NAVY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
            includeFontPadding = false
        })
        titleCol.addView(TextView(context).apply {
            text = "TACTICAL BOARD GAMES  //  SELECT MISSION"
            setTextColor(COL_NAVY_SOFT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.08f
            includeFontPadding = false
        })
        bar.addView(titleCol)

        // Badge đếm trò đã mở khóa
        val openCount = games.count { it.unlocked }
        val countBadge = TextView(context).apply {
            text = "ĐÃ MỞ  $openCount / ${games.size}"
            setTextColor(COL_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                setColor(0x18128AFA)
                setStroke(dp(1), 0x66128AFA)
                cornerRadius = dp(5).toFloat()
            }
        }
        bar.addView(countBadge)

        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        wrapper.addView(bar)
        // Đường kẻ accent cyan dưới top bar
        wrapper.addView(View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(COL_CYAN, COL_CYAN_LIGHT, COL_HINA_PINK)
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(2)
            )
        })
        return wrapper
    }

    private fun buildPreviewPanel(): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                setColor(0xF5FFFFFF.toInt())
                setStroke(dp(1.5f).toInt(), 0xFFCDE0F3.toInt())
                ```[span_0](start_span)[span_0](end_span)
                cornerRadius = dp(10).toFloat()
            }
            elevation = dp(5).toFloat()
        }

        // Khung ảnh trò chơi (tự co giãn theo chiều cao màn hình)
        val artFrame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { bottomMargin = dp(8) }
            background = GradientDrawable().apply {
                setColor(0xFFDFEEFC.toInt())
                cornerRadius = dp(7).toFloat()
            }
            clipToOutline = true
        }

        val placeholder = BaBlueprintPlaceholderView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        placeholderView = placeholder
        artFrame.addView(placeholder)

        val img = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        previewImage = img
        artFrame.addView(img)

        val overlay = BaArtOverlayView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        artOverlayView = overlay
        artFrame.addView(overlay)

        // Pill mã số góc trên trái
        val codePill = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                setColor(COL_NAVY)
                cornerRadius = dp(4).toFloat()
            }
        }
        tvCodePill = codePill
        artFrame.addView(
            codePill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply { setMargins(dp(7), dp(7), 0, 0) }
        )

        // Pill trạng thái góc trên phải
        val statusPill = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }
        tvStatusPill = statusPill
        artFrame.addView(
            statusPill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply { setMargins(0, dp(7), dp(7), 0) }
        )

        card.addView(artFrame)

        // Dòng tên trò + badge
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvTitle = TextView(context).apply {
            setTextColor(COL_NAVY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        tvPreviewTitle = tvTitle
        val tvEn = TextView(context).apply {
            setTextColor(COL_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.06f
            includeFontPadding = false
            maxLines = 1
        }
        tvPreviewEn = tvEn
        titleCol.addView(tvTitle)
        titleCol.addView(tvEn)
        titleRow.addView(titleCol)

        val badge = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
            setPadding(dp(7), dp(3), dp(7), dp(3))
        }
        tvPreviewBadge = badge
        titleRow.addView(badge)
        card.addView(titleRow)

        // Mô tả ngắn
        val tvDesc = TextView(context).apply {
            setTextColor(COL_NAVY_SOFT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(1.5f).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(8)
            }
        }
        tvPreviewDesc = tvDesc
        card.addView(tvDesc)

        // Nút PLAY chéo màu vàng đậm chất Blue Archive
        val playBtn = BaSkewButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
            )
            slantDp = 12f
            textSizeSp = 15.5f
            setOnClickListener {
                val g = selectedGame
                if (g.unlocked) {
                    dismiss(notifyClose = false)
                    onLaunchGame(g.id)
                } else {
                    Toast.makeText(
                        context,
                        "${g.name} đang khóa — hoàn thiện sau Cờ Vua!",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        btnPlay = playBtn
        card.addView(playBtn)

        return card
    }

    private fun buildGameList(): LinearLayout {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Nhãn danh mục kiểu BA
        val secRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(4), dp(6))
        }
        secRow.addView(TextView(context).apply {
            text = "DANH SÁCH TRÒ CHƠI"
            setTextColor(COL_NAVY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
            letterSpacing = 0.05f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        secRow.addView(TextView(context).apply {
            text = "Chọn trò để xem & bắt đầu"
            setTextColor(COL_NAVY_SOFT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
        })
        container.addView(secRow)

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val listCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(2), dp(2), dp(4), dp(8))
        }

        games.forEach { item ->
            val row = BaGameCardView(context, item).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(58)
                ).apply { bottomMargin = dp(7) }
                setOnClickListener {
                    selectGame(item, animate = true)
                }
            }
            cardViews[item.id] = row
            listCol.addView(row)
        }

        scroll.addView(listCol)
        container.addView(scroll)
        return container
    }

    // ────────── STATE UPDATE ──────────

    private fun selectGame(item: GameItem, animate: Boolean) {
        val changed = selectedGame.id != item.id
        selectedGame = item

        cardViews.forEach { (id, card) ->
            card.setCardSelected(id == item.id)
        }

        // Load ảnh icon từ assets/intellectualIcons/
        val bmp = loadIconBitmap(item.id)
        if (bmp != null) {
            previewImage?.setImageBitmap(bmp)
            previewImage?.visibility = View.VISIBLE
            placeholderView?.visibility = View.GONE
        } else {
            previewImage?.setImageDrawable(null)
            previewImage?.visibility = View.GONE
            placeholderView?.apply {
                glyph = item.fallbackGlyph
                code = item.code
                unlocked = item.unlocked
                visibility = View.VISIBLE
                invalidate()
            }
        }

        artOverlayView?.apply {
            locked = !item.unlocked
            accentColor = if (item.unlocked) COL_CYAN else COL_SLATE_LOCK_DARK
            invalidate()
        }

        tvCodePill?.text = "GAME ${item.code}"
        tvStatusPill?.apply {
            if (item.unlocked) {
                text = "●  SẴN SÀNG"
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(COL_CYAN)
                    cornerRadius = dp(4).toFloat()
                }
            } else {
                text = "🔒  ĐANG KHÓA"
                setTextColor(0xFFE2E8F0.toInt())
                background = GradientDrawable().apply {
                    setColor(0xCC334155.toInt())
                    cornerRadius = dp(4).toFloat()
                }
            }
        }

        tvPreviewTitle?.text = item.name
        tvPreviewEn?.text = item.enTitle
        tvPreviewEn?.setTextColor(if (item.unlocked) COL_CYAN else COL_SLATE_LOCK_DARK)
        tvPreviewDesc?.text = item.description

        tvPreviewBadge?.apply {
            text = item.badgeText
            if (item.unlocked) {
                setTextColor(0xFFD63B63.toInt())
                background = GradientDrawable().apply {
                    setColor(0x22F48DA2)
                    setStroke(dp(1), 0x88F48DA2.toInt())
                    ```[span_1](start_span)[span_1](end_span)
                    cornerRadius = dp(4).toFloat()
                }
            } else {
                setTextColor(COL_NAVY_SOFT)
                background = GradientDrawable().apply {
                    setColor(0xFFE8EEF5.toInt())
                    setStroke(dp(1), 0xFFCBD5E1.toInt())
                    cornerRadius = dp(4).toFloat()
                }
            }
        }

        btnPlay?.apply {
            if (item.unlocked) {
                label = "PLAY"
                fillTop = COL_YELLOW_TOP
                fillBottom = COL_YELLOW_BOT
                shadowColor = COL_YELLOW_SHADOW
                strokeColor = 0xFFFFF176.toInt()
                textColor = COL_NAVY
                showStripes = true
                showPlayTriangle = true
                showLockIcon = false
            } else {
                label = "ĐANG KHÓA"
                fillTop = 0xFFCBD5E1.toInt()
                fillBottom = 0xFFB0BEC5.toInt()
                shadowColor = 0xFF7D8FA3.toInt()
                strokeColor = 0xFFE2E8F0.toInt()
                textColor = 0xFF475569.toInt()
                showStripes = false
                showPlayTriangle = false
                showLockIcon = true
            }
            invalidate()
        }

        if (animate && changed) {
            previewPanel?.let { panel ->
                panel.animate().cancel()
                panel.scaleX = 0.975f
                panel.scaleY = 0.975f
                panel.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(170L)
                    .setInterpolator(OvershootInterpolator(1.3f))
                    .start()
            }
            btnPlay?.let { btn ->
                btn.animate().cancel()
                btn.translationY = dp(6).toFloat()
                btn.alpha = 0.8f
                btn.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(160L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
    }

    private fun loadIconBitmap(gameId: String): Bitmap? {
        if (bitmapCache.containsKey(gameId)) return bitmapCache[gameId]
        val candidates = listOf("png", "webp", "jpg", "jpeg")
        var actualName: String? = null
        for (ext in candidates) {
            val found = assetNameMap["${gameId.lowercase()}.$ext"]
            if (found != null) {
                actualName = found
                break
            }
        }
        if (actualName == null) {
            bitmapCache[gameId] = null
            return null
        }

        val fullPath = "$ICONS_DIR/$actualName"
        val bmp = try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.assets.open(fullPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            var sample = 1
            val maxDim = max(boundsOpts.outWidth, boundsOpts.outHeight)
            while (maxDim / sample > MAX_ICON_PX) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.assets.open(fullPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        } catch (_: Exception) {
            null
        }
        bitmapCache[gameId] = bmp
        return bmp
    }

    // ────────── CUSTOM BLUE ARCHIVE VIEWS ──────────

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics
    ).toInt()

    private fun dp(v: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics
    )

    /** Nền lưới chéo + mảng hình học kiểu sảnh Blue Archive */
    private inner class BaBackgroundView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()

            // Gradient trắng xanh băng
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(0xFFF6FAFF.toInt(), 0xFFE3F0FC.toInt(), 0xFFCDE2F7.toInt()),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, p)
            p.shader = null

            // Lưới chấm mờ tinh tế
            p.color = 0x1A128AFA
            val step = dp(26f)
            val r = dp(1.3f)
            var y = step / 2f
            while (y < h) {
                var x = step / 2f
                while (x < w) {
                    canvas.drawCircle(x, y, r, p)
                    x += step
                }
                y += step
            }

            // Mảng chéo xanh nhạt góc dưới phải
            p.color = 0x1A128AFA
            path.reset()
            path.moveTo(w * 0.62f, h)
            path.lineTo(w, h * 0.18f)
            path.lineTo(w, h)
            path.close()
            canvas.drawPath(path, p)

            // Dải trắng chéo cắt ngang
            p.color = 0x55FFFFFF
            path.reset()
            path.moveTo(w * 0.30f, 0f)
            path.lineTo(w * 0.46f, 0f)
            path.lineTo(w * 0.16f, h)
            path.lineTo(0f, h)
            path.close()
            canvas.drawPath(path, p)

            // Điểm nhấn hồng Hina rất nhẹ góc trên trái
            p.color = 0x1BF48DA2
            path.reset()
            path.moveTo(0f, 0f)
            path.lineTo(w * 0.24f, 0f)
            path.lineTo(0f, h * 0.42f)
            path.close()
            canvas.drawPath(path, p)

            // Đường viền chéo sắc kiểu UI chiến thuật
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(1.2f)
            p.color = 0x26128AFA
            canvas.drawLine(w * 0.62f, h, w, h * 0.18f, p)
            canvas.drawLine(w * 0.66f, h, w, h * 0.27f, p)
        }
    }

    /** Nút hình bình hành nghiêng đặc trưng của Blue Archive */
    private inner class BaSkewButton(ctx: Context) : View(ctx) {
        var label: String = "PLAY"
        var fillTop: Int = COL_YELLOW_TOP
        var fillBottom: Int = COL_YELLOW_BOT
        var shadowColor: Int = COL_YELLOW_SHADOW
        var strokeColor: Int = 0xFFFFF176.toInt()
        var textColor: Int = COL_NAVY
        var textSizeSp: Float = 14f
        var slantDp: Float = 11f
        var showStripes: Boolean = false
        var showPlayTriangle: Boolean = false
        var showLockIcon: Boolean = false

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val rectF = RectF()
        private var pressedDown = false

        init {
            isClickable = true
            isFocusable = true
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        pressedDown = true
                        v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(70L).start()
                        invalidate()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        pressedDown = false
                        v.animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
                        invalidate()
                    }
                }
                false
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val s = min(dp(slantDp), w * 0.25f)
            val sh = dp(3f)
            val top = if (pressedDown) dp(1.5f) else 0f
            val bot = h - sh + (if (pressedDown) dp(1f) else 0f)

            // Đổ bóng khối đáy
            path.reset()
            path.moveTo(s, sh)
            path.lineTo(w, sh)
            path.lineTo(w - s, h)
            path.lineTo(0f, h)
            path.close()
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = shadowColor
            canvas.drawPath(path, paint)

            // Thân hình bình hành chính
            path.reset()
            path.moveTo(s, top)
            path.lineTo(w, top)
            path.lineTo(w - s, bot)
            path.lineTo(0f, bot)
            path.close()
            paint.shader = LinearGradient(
                0f, top, 0f, bot,
                fillTop, fillBottom, Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, paint)
            paint.shader = null

            // Sọc chéo mảnh kiểu BA trên nút PLAY vàng
            if (showStripes) {
                canvas.save()
                canvas.clipPath(path)
                paint.color = 0x33FFFFFF
                val stripeW = dp(8f)
                val gap = dp(18f)
                var sx = -h
                while (sx < w + h) {
                    canvas.drawLine(sx, bot, sx + h * 0.55f, top, paint.apply { strokeWidth = stripeW })
                    sx += gap
                }
                canvas.restore()
            }

            // Viền mảnh sắc nét
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1.2f)
            paint.color = strokeColor
            canvas.drawPath(path, paint)

            // Vẽ chữ (+ tam giác PLAY hoặc ổ khóa)
            paint.style = Paint.Style.FILL
            paint.color = textColor
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
            paint.textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, textSizeSp, resources.displayMetrics
            )
            paint.textAlign = Paint.Align.LEFT

            val txtW = paint.measureText(label)
            val iconW = when {
                showPlayTriangle -> dp(12f)
                showLockIcon -> dp(13f)
                else -> 0f
            }
            val spacing = if (iconW > 0f) dp(7f) else 0f
            val totalW = iconW + spacing + txtW
            var curX = (w - totalW) / 2f
            val cy = (top + bot) / 2f

            if (showPlayTriangle) {
                val pTri = Path().apply {
                    moveTo(curX, cy - dp(6f))
                    lineTo(curX + dp(11f), cy)
                    lineTo(curX, cy + dp(6f))
                    close()
                }
                canvas.drawPath(pTri, paint)
                curX += iconW + spacing
            } else if (showLockIcon) {
                // Vẽ ổ khóa vector gọn sắc nét
                val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = textColor }
                lp.style = Paint.Style.STROKE
                lp.strokeWidth = dp(1.8f)
                rectF.set(curX + dp(2f), cy - dp(6.5f), curX + dp(10f), cy + dp(1f))
                canvas.drawArc(rectF, 180f, 180f, false, lp)
                lp.style = Paint.Style.FILL
                rectF.set(curX + dp(0.5f), cy - dp(1.5f), curX + dp(11.5f), cy + dp(6.5f))
                canvas.drawRoundRect(rectF, dp(2f), dp(2f), lp)
                curX += iconW + spacing
            }

            val fm = paint.fontMetrics
            val textY = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText(label, curX, textY, paint)
        }
    }

    /** Thẻ trò chơi nghiêng bên phải */
    private inner class BaGameCardView(
        ctx: Context,
        val item: GameItem
    ) : LinearLayout(ctx) {
        private var selectedCard = false
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val barPath = Path()

        private val tvCode: TextView
        private val tvName: TextView
        private val tvSub: TextView
        private val tvTag: TextView

        init {
            setWillNotDraw(false)
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            val slant = dp(9)
            setPadding(slant + dp(16), dp(6), slant + dp(10), dp(6))

            // Khối mã số nhỏ 01 / 02...
            tvCode = TextView(ctx).apply {
                text = item.code
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
                gravity = Gravity.CENTER
                layoutParams = LayoutParams(dp(34), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
            }
            addView(tvCode)

            // Tên trò + mô tả ngắn
            val mid = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            tvName = TextView(ctx).apply {
                text = item.name
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            tvSub = TextView(ctx).apply {
                text = item.enTitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                letterSpacing = 0.05f
                includeFontPadding = false
                maxLines = 1
            }
            mid.addView(tvName)
            mid.addView(tvSub)
            addView(mid)

            // Pill trạng thái OPEN / LOCKED
            tvTag = TextView(ctx).apply {
                text = if (item.unlocked) "OPEN" else "LOCKED"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
                setPadding(dp(8), dp(3), dp(8), dp(3))
            }
            addView(tvTag)

            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.985f).scaleY(0.97f).setDuration(60L).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        v.animate().scaleX(1f).scaleY(1f).setDuration(100L).start()
                }
                false
            }
            refreshColors()
        }

        fun setCardSelected(sel: Boolean) {
            if (selectedCard == sel) return
            selectedCard = sel
            translationX = if (sel) -dp(4).toFloat() else 0f
            refreshColors()
            invalidate()
        }

        private fun refreshColors() {
            if (item.unlocked) {
                tvCode.setTextColor(if (selectedCard) COL_CYAN else 0xFF3E7CB1.toInt())
                tvName.setTextColor(COL_NAVY)
                tvSub.setTextColor(if (selectedCard) COL_CYAN else COL_NAVY_SOFT)
                tvTag.setTextColor(Color.WHITE)
                tvTag.background = GradientDrawable().apply {
                    setColor(if (selectedCard) COL_HINA_PINK else COL_CYAN)
                    cornerRadius = dp(4).toFloat()
                }
            } else {
                tvCode.setTextColor(if (selectedCard) COL_SLATE_LOCK_DARK else 0xFF94A3B8.toInt())
                tvName.setTextColor(if (selectedCard) 0xFF334155.toInt() else 0xFF64748B.toInt())
                tvSub.setTextColor(0xFF94A3B8.toInt())
                tvTag.setTextColor(0xFF475569.toInt())
                tvTag.background = GradientDrawable().apply {
                    setColor(0xFFDDE5EE.toInt())
                    cornerRadius = dp(4).toFloat()
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val s = dp(9f)
            val sh = dp(2.5f)
            val bot = h - sh

            // Bóng nhẹ dưới card
            path.reset()
            path.moveTo(s, sh)
            path.lineTo(w, sh)
            path.lineTo(w - s, h)
            path.lineTo(0f, h)
            path.close()
            paint.style = Paint.Style.FILL
            paint.color = if (selectedCard && item.unlocked) 0x33128AFA else 0x1A1F3049
            canvas.drawPath(path, paint)

            // Nền card
            path.reset()
            path.moveTo(s, 0f)
            path.lineTo(w, 0f)
            path.lineTo(w - s, bot)
            path.lineTo(0f, bot)
            path.close()
            paint.color = when {
                selectedCard && item.unlocked -> 0xFFEEF7FF.toInt()
                selectedCard && !item.unlocked -> 0xFFF1F5F9.toInt()
                item.unlocked -> 0xFFFFFFFF.toInt()
                else -> 0xFFE8EEF5.toInt()
            }
            canvas.drawPath(path, paint)

            // Dải màu dọc nghiêng bên trái
            val barW = dp(if (selectedCard) 7f else 4.5f)
            barPath.reset()
            barPath.moveTo(s, 0f)
            barPath.lineTo(s + barW, 0f)
            barPath.lineTo(barW, bot)
            barPath.lineTo(0f, bot)
            barPath.close()
            paint.color = when {
                item.unlocked && selectedCard -> COL_CYAN
                item.unlocked -> COL_CYAN_LIGHT
                selectedCard -> COL_SLATE_LOCK_DARK
                else -> COL_SLATE_LOCK
            }
            canvas.drawPath(barPath, paint)

            // Viền card
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(if (selectedCard) 1.8f else 1f)
            paint.color = when {
                selectedCard && item.unlocked -> COL_CYAN
                selectedCard && !item.unlocked -> COL_SLATE_LOCK_DARK
                item.unlocked -> 0xFFBBD7F2.toInt()
                else -> 0xFFCFD8E3.toInt()
            }
            canvas.drawPath(path, paint)

            super.onDraw(canvas)
        }
    }

    /** Khung vẽ blueprint thay thế khi chưa chép file ảnh vào assets/intellectualIcons/ */
    private inner class BaBlueprintPlaceholderView(ctx: Context) : View(ctx) {
        var glyph: String = "♛"
        var code: String = "01"
        var unlocked: Boolean = true

        private val p = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(
                0f, 0f, w, h,
                if (unlocked) 0xFF1D4E89.toInt() else 0xFF334155.toInt(),
                if (unlocked) 0xFF128AFA.toInt() else 0xFF64748B.toInt(),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, p)
            p.shader = null

            // Vòng tâm halo Blue Archive
            val cx = w / 2f
            val cy = h / 2f
            val baseR = min(w, h) * 0.34f
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(1.5f)
            p.color = 0x44FFFFFF
            canvas.drawCircle(cx, cy, baseR, p)
            p.strokeWidth = dp(1f)
            p.color = 0x28FFFFFF
            canvas.drawCircle(cx, cy, baseR * 1.28f, p)
            canvas.drawLine(0f, cy, w, cy, p)
            canvas.drawLine(cx, 0f, cx, h, p)

            // Biểu tượng quân cờ lớn
            p.style = Paint.Style.FILL
            p.color = if (unlocked) Color.WHITE else 0xCCCBD5E1.toInt()
            p.textAlign = Paint.Align.CENTER
            p.textSize = min(w, h) * 0.44f
            val fm = p.fontMetrics
            canvas.drawText(glyph, cx, cy - (fm.ascent + fm.descent) / 2f, p)
        }
    }

    /** Overlay vẽ khung góc tech [ ] và biểu tượng ổ khóa khi game chưa mở */
    private inner class BaArtOverlayView(ctx: Context) : View(ctx) {
        var locked: Boolean = false
        var accentColor: Int = COL_CYAN

        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rectF = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()

            if (locked) {
                p.style = Paint.Style.FILL
                p.color = 0x801B2A41.toInt()
                canvas.drawRect(0f, 0f, w, h, p)

                // Vòng tròn + ổ khóa vector chính giữa
                val cx = w / 2f
                val cy = h / 2f
                p.color = 0xCC0F172A.toInt()
                canvas.drawCircle(cx, cy, dp(24f), p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(1.6f)
                p.color = 0x88E2E8F0.toInt()
                canvas.drawCircle(cx, cy, dp(24f), p)

                p.color = Color.WHITE
                p.strokeWidth = dp(2.4f)
                rectF.set(cx - dp(6.5f), cy - dp(11f), cx + dp(6.5f), cy + dp(1f))
                canvas.drawArc(rectF, 180f, 180f, false, p)

                p.style = Paint.Style.FILL
                rectF.set(cx - dp(9.5f), cy - dp(2.5f), cx + dp(9.5f), cy + dp(11.5f))
                canvas.drawRoundRect(rectF, dp(2.5f), dp(2.5f), p)

                p.color = 0xFF0F172A.toInt()
                canvas.drawCircle(cx, cy + dp(3.5f), dp(2f), p)
                canvas.drawRect(cx - dp(1f), cy + dp(4f), cx + dp(1f), cy + dp(8f), p)
            }

            // Viền góc L-bracket kiểu màn hình tactical BA
            val pad = dp(5f)
            val len = dp(14f)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(2.2f)
            p.color = accentColor

            // Góc trên trái
            canvas.drawLine(pad, pad, pad + len, pad, p)
            canvas.drawLine(pad, pad, pad, pad + len, p)
            // Góc trên phải
            canvas.drawLine(w - pad - len, pad, w - pad, pad, p)
            canvas.drawLine(w - pad, pad, w - pad, pad + len, p)
            // Góc dưới trái
            canvas.drawLine(pad, h - pad - len, pad, h - pad, p)
            canvas.drawLine(pad, h - pad, pad + len, h - pad, p)
            // Góc dưới phải
            canvas.drawLine(w - pad - len, h - pad, w - pad, h - pad, p)
            canvas.drawLine(w - pad, h - pad - len, w - pad, h - pad, p)
        }
    }
}
