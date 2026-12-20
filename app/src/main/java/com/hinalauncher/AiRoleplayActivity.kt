package com.hinalauncher

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.KeyStore
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class MomoTalkUi(
    private val activity: Activity,
    private val parentFrame: FrameLayout,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onRequestPickAvatar()
        fun onWillShow()
        fun onDismissed()
    }

    companion object {
        private const val PREF_NAME = "hina_momotalk_prefs"
        private const val KEYSTORE_ALIAS = "hina_momotalk_aes_v1"
        private const val KEY_DEFAULT_PROVIDER = "default_provider_id"
        private const val KEY_DEFAULT_MODEL = "default_model_id"
        private const val KEY_MAX_CONTEXT = "max_context_msgs"
        private const val KEY_LAST_CHAT = "last_chat_id"

        // Colors bám sát bố cục MomoTalk
        private const val COL_HEADER_PINK = "#F98AA0"
        private const val COL_RAIL_SLATE = "#4C6078"
        private const val COL_RAIL_ACTIVE = "#637992"
        private const val COL_LIST_BG = "#F6F8FB"
        private const val COL_LIST_TOP = "#F1F4F8"
        private const val COL_LIST_SELECTED = "#E5EDF6"
        private const val COL_AI_BUBBLE = "#4E6075"
        private const val COL_USER_BUBBLE = "#4B9FE8"
        private const val COL_BORDER = "#DFE5EE"
        private const val COL_TEXT_DARK = "#2B3A4E"
        private const val COL_TEXT_MUTED = "#7B8A9C"

        private val QUOTE_REGEX = Regex("\"([^\"\\n]+)\"")
        private val THOUGHT_REGEX = Regex("\\*([^*\\n]+)\\*")
        private val OOC_REGEX = Regex("\\[([^\\]\\n]+)\\]")
        private val SAFE_ID_REGEX = Regex("[^a-zA-Z0-9_-]")
        private val AVATAR_PALETTE = listOf("#F472B6", "#38BDF8", "#A78BFA", "#34D399", "#FBBF24", "#FB7185")
    }

    private enum class ChatMode(val id: String, val label: String, val shortTag: String, val badgeHex: String) {
        SIRIUS("sirius", "Sirius System", "SR", "#EC4899"),
        FREE_RP("free_rp", "Roleplay tự do", "TD", "#8B5CF6"),
        CHAT("chat", "Trò chuyện", "CH", "#0EA5E9");

        companion object {
            fun fromId(raw: String?): ChatMode = values().firstOrNull { it.id == raw } ?: CHAT
        }
    }

    private enum class ProviderType(val id: String, val label: String) {
        GEMINI("gemini", "Gemini API"),
        OPENAI_COMPAT("openai_compat", "OpenAI-Compatible");

        companion object {
            fun fromId(raw: String?): ProviderType =
                values().firstOrNull { it.id == raw } ?: GEMINI
        }
    }

    private enum class SortOrder { NEWEST, NAME }

    private data class ProviderConfig(
        val id: String,
        var name: String,
        var type: ProviderType,
        var baseUrl: String,
        var apiKeyEnc: String,
        val models: MutableList<String> = mutableListOf()
    )

    private data class MomoChat(
        val id: String,
        var title: String,
        var mode: ChatMode,
        var avatarPath: String = "",
        var accentHex: String = "#F472B6",
        var providerId: String = "",
        var modelId: String = "",
        // Fields for Sirius & Free RP
        var workTitle: String = "",
        var masterName: String = "",
        var timeline: String = "",
        var repeatMeta: Boolean = true,
        // Fields specific to Free RP
        var ocDesc: String = "",
        var extraNote: String = "",
        // Preview & sorting
        var lastPreview: String = "",
        var updatedAt: Long = System.currentTimeMillis()
    )

    private data class ChatMsg(
        val role: String, // "user" | "assistant" | "system_hint"
        var text: String,
        val ts: Long
    )

    private val prefs: SharedPreferences = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val rootDir = File(activity.filesDir, "momotalk").apply { mkdirs() }
    private val avatarsDir = File(rootDir, "avatars").apply { mkdirs() }
    private val messagesDir = File(rootDir, "messages").apply { mkdirs() }
    private val providersFile = File(rootDir, "providers.json")
    private val chatsIndexFile = File(rootDir, "chats_index.json")

    private val providers = mutableListOf<ProviderConfig>()
    private val chats = mutableListOf<MomoChat>()
    private val activeMessages = mutableListOf<ChatMsg>()
    private val avatarCache = HashMap<String, Bitmap>()

    private var activeChatId: String = ""
    private var searchQuery: String = ""
    private var sortOrder: SortOrder = SortOrder.NEWEST
    private var isBuilt = false
    private var isAnimating = false
    private var isReleased = false
    var isShowing = false
        private set

    private var pendingAvatarCallback: ((String) -> Unit)? = null

    @Volatile private var activeConn: HttpURLConnection? = null
    @Volatile private var requestSeq = 0
    private var isGenerating = false
    private var typingDotAnim: ValueAnimator? = null
    private val uiHandler = Handler(Looper.getMainLooper())

    // Overlay views
    private lateinit var overlayRoot: FrameLayout
    private lateinit var dimScrim: View
    private lateinit var modalWindow: LinearLayout
    private lateinit var headerModelPill: TextView
    private lateinit var searchInput: EditText
    private lateinit var sortBtn: FrameLayout
    private lateinit var chatListContainer: LinearLayout
    private lateinit var emptyChatHint: TextView

    private lateinit var chatSubTitle: TextView
    private lateinit var chatSubModeBadge: TextView
    private lateinit var chatSubModelChip: TextView
    private lateinit var messagesContainer: LinearLayout
    private lateinit var messagesScroll: ScrollView
    private lateinit var composerInput: EditText
    private lateinit var sendBtnWrap: FrameLayout
    private lateinit var sendIconView: MomoIconView

    init {
        loadProviders()
        loadChats()
        val savedId = prefs.getString(KEY_LAST_CHAT, null)
        activeChatId = chats.firstOrNull { it.id == savedId }?.id ?: chats.firstOrNull()?.id.orEmpty()
        if (activeChatId.isNotEmpty()) loadMessages(activeChatId)
    }

    // ────────── PUBLIC LIFECYCLE ──────────
    fun show() {
        if (isReleased || isAnimating || isShowing) return
        if (!isBuilt) buildOverlayViews()

        isShowing = true
        isAnimating = true
        callbacks.onWillShow()

        overlayRoot.visibility = View.VISIBLE
        overlayRoot.bringToFront()
        dimScrim.alpha = 0f
        modalWindow.alpha = 0f
        modalWindow.scaleX = 0.90f
        modalWindow.scaleY = 0.90f
        modalWindow.translationY = px(22).toFloat()

        refreshAllViews(scrollToBottom = true)

        dimScrim.animate().alpha(1f).setDuration(220L).setInterpolator(DecelerateInterpolator()).start()
        modalWindow.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(290L)
            .setInterpolator(OvershootInterpolator(1.18f))
            .withEndAction { isAnimating = false }
            .start()
    }

    fun dismiss() {
        if (isReleased || isAnimating || !isShowing) return
        isAnimating = true
        hideKeyboard()
        stopTypingAnim()

        dimScrim.animate().alpha(0f).setDuration(180L).start()
        modalWindow.animate()
            .alpha(0f)
            .scaleX(0.92f)
            .scaleY(0.92f)
            .translationY(px(18).toFloat())
            .setDuration(190L)
            .setInterpolator(AccelerateInterpolator(1.4f))
            .withEndAction {
                overlayRoot.visibility = View.GONE
                isShowing = false
                isAnimating = false
                callbacks.onDismissed()
            }
            .start()
    }

    fun handleAvatarUri(uri: Uri) {
        val cb = pendingAvatarCallback ?: return
        Thread {
            val savedName = importSquareAvatar(uri)
            uiHandler.post {
                if (isReleased || activity.isFinishing || activity.isDestroyed) return@post
                if (savedName != null) {
                    cb(savedName)
                } else {
                    Toast.makeText(activity, "Không đọc được ảnh đại diện này.", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    fun release() {
        isReleased = true
        cancelActiveRequest()
        stopTypingAnim()
        uiHandler.removeCallbacksAndMessages(null)
        pendingAvatarCallback = null
        if (isBuilt) {
            try { parentFrame.removeView(overlayRoot) } catch (_: Exception) {}
        }
    }

    // ────────── BUILD FLOATING MOMOTALK UI ──────────
    private fun buildOverlayViews() {
        isBuilt = true
        overlayRoot = FrameLayout(activity).apply {
            visibility = View.GONE
            clipChildren = false
            clipToPadding = false
        }

        // Dim lobby background
        dimScrim = View(activity).apply {
            setBackgroundColor(Color.parseColor("#880B192C"))
            isClickable = true
            isFocusable = true
        }
        overlayRoot.addView(dimScrim, matchParent())

        // Main floating window
        modalWindow = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 12f, "#99CBD5E1", 1f)
            elevation = px(14).toFloat()
            clipChildren = false
            clipToPadding = false
        }

        modalWindow.addView(buildPinkHeaderBar())
        modalWindow.addView(
            buildBodyColumns(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        val hMargin = px(22)
        val vMargin = px(14)
        overlayRoot.addView(
            modalWindow,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            ).apply { setMargins(hMargin, vMargin, hMargin, vMargin) }
        )

        parentFrame.addView(overlayRoot, matchParent())
    }

    private fun buildPinkHeaderBar(): LinearLayout {
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = topRoundedBg(COL_HEADER_PINK, 12f)
            setPadding(px(12), 0, px(10), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                px(36)
            )
        }

        bar.addView(MomoIconView(activity, MomoIconType.PEACH_LOGO, Color.WHITE), LinearLayout.LayoutParams(px(20), px(20)).apply {
            marginEnd = px(6)
        })

        bar.addView(TextView(activity).apply {
            text = "MomoTalk"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            letterSpacing = 0.02f
        })

        // Nút [?] hướng dẫn ký hiệu RP
        val helpBox = TextView(activity).apply {
            text = "?"
            textSize = 11f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(COL_HEADER_PINK))
            background = cardBg("#FFFFFF", 3f, "#FFFFFF", 0f)
            attachBounceClick(this) { showSyntaxHelpDialog() }
        }
        bar.addView(helpBox, LinearLayout.LayoutParams(px(17), px(17)).apply {
            marginStart = px(6)
        })

        bar.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))

        headerModelPill = TextView(activity).apply {
            textSize = 9.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = cardBg("#3DFFFFFF", 10f, "#77FFFFFF", 1f)
            setPadding(px(9), px(3), px(9), px(3))
            maxWidth = px(180)
            attachBounceClick(this) {
                currentChat()?.let { showQuickModelPickerDialog(it) } ?: showProviderManagerDialog()
            }
        }
        bar.addView(headerModelPill, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = px(10) })

        // Bare X close icon (no box around it)
        val closeIcon = MomoIconView(activity, MomoIconType.CLOSE_X, Color.WHITE).apply {
            attachBounceClick(this) { dismiss() }
        }
        bar.addView(closeIcon, LinearLayout.LayoutParams(px(26), px(26)))

        return bar
    }

    private fun buildBodyColumns(): LinearLayout {
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
        }

        body.addView(buildLeftSlateRail())
        body.addView(buildMiddleChatListPane(), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.32f))
        body.addView(View(activity).apply {
            setBackgroundColor(Color.parseColor(COL_BORDER))
        }, LinearLayout.LayoutParams(px(1).coerceAtLeast(1), ViewGroup.LayoutParams.MATCH_PARENT))
        body.addView(buildRightChatPane(), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.68f))

        return body
    }

    // ────────── FAR-LEFT DARK SLATE RAIL (BARE ICONS, NO BOX FRAMES) ──────────
    private fun buildLeftSlateRail(): LinearLayout {
        val rail = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = bottomLeftRoundedBg(COL_RAIL_SLATE, 12f)
            layoutParams = LinearLayout.LayoutParams(px(46), ViewGroup.LayoutParams.MATCH_PARENT)
        }

        // Active Chat tab (highlighted strip, white speech bubble)
        val chatTab = FrameLayout(activity).apply {
            setBackgroundColor(Color.parseColor(COL_RAIL_ACTIVE))
            addView(
                MomoIconView(activity, MomoIconType.CHAT_BUBBLE, Color.WHITE),
                FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER)
            )
            attachBounceClick(this) {
                if (searchQuery.isNotEmpty()) {
                    searchInput.setText("")
                }
            }
        }
        rail.addView(chatTab, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(44)))

        // Bare "+" icon — NO frame/border/box, tinted soft pastel pink to pop against slate rail
        val newChatBtn = FrameLayout(activity).apply {
            addView(
                MomoIconView(activity, MomoIconType.BARE_PLUS, Color.parseColor("#FFB6C7")),
                FrameLayout.LayoutParams(px(23), px(23), Gravity.CENTER)
            )
            attachBounceClick(this) { showCreateOrEditChatDialog(existing = null) }
        }
        rail.addView(newChatBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(42)).apply {
            topMargin = px(4)
        })

        // Bare chip/model icon — NO frame/border/box, tinted sky cyan
        val addModelBtn = FrameLayout(activity).apply {
            addView(
                MomoIconView(activity, MomoIconType.BARE_MODEL_CHIP, Color.parseColor("#85DBFF")),
                FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER)
            )
            attachBounceClick(this) { showProviderManagerDialog() }
        }
        rail.addView(addModelBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(42)))

        rail.addView(View(activity), LinearLayout.LayoutParams(1, 0, 1f))

        // Bare gear icon at bottom for settings / context length
        val settingsBtn = FrameLayout(activity).apply {
            addView(
                MomoIconView(activity, MomoIconType.BARE_GEAR, Color.parseColor("#C6D5E6")),
                FrameLayout.LayoutParams(px(21), px(21), Gravity.CENTER)
            )
            attachBounceClick(this) { showProviderManagerDialog() }
        }
        rail.addView(settingsBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(42)).apply {
            bottomMargin = px(6)
        })

        return rail
    }

    // ────────── MIDDLE COLUMN: CONTACT / CONVERSATION LIST ──────────
    private fun buildMiddleChatListPane(): LinearLayout {
        val pane = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(COL_LIST_BG))
        }

        // Top search + sort bar
        val topStrip = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor(COL_LIST_TOP))
            setPadding(px(8), px(6), px(8), px(6))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(38))
        }

        val searchBox = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg("#FFFFFF", 14f, "#D7E0EA", 1f)
            setPadding(px(8), 0, px(8), 0)
        }
        searchBox.addView(MomoIconView(activity, MomoIconType.SEARCH, Color.parseColor("#94A3B8")), LinearLayout.LayoutParams(px(14), px(14)).apply {
            marginEnd = px(5)
        })
        searchInput = EditText(activity).apply {
            hint = "Tìm cuộc trò chuyện..."
            textSize = 10.5f
            setTextColor(Color.parseColor(COL_TEXT_DARK))
            setHintTextColor(Color.parseColor("#9AA8B8"))
            background = null
            isSingleLine = true
            setPadding(0, 0, 0, 0)
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString().orEmpty().trim()
                    renderChatList()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        searchBox.addView(searchInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        topStrip.addView(searchBox, LinearLayout.LayoutParams(0, px(26), 1f).apply { marginEnd = px(6) })

        sortBtn = FrameLayout(activity).apply {
            background = cardBg("#FFFFFF", 6f, "#D7E0EA", 1f)
            addView(
                MomoIconView(activity, MomoIconType.SORT_LINES, Color.parseColor(COL_TEXT_DARK)),
                FrameLayout.LayoutParams(px(15), px(15), Gravity.CENTER)
            )
            attachBounceClick(this) {
                sortOrder = if (sortOrder == SortOrder.NEWEST) SortOrder.NAME else SortOrder.NEWEST
                Toast.makeText(
                    activity,
                    if (sortOrder == SortOrder.NEWEST) "Sắp xếp: Mới nhất" else "Sắp xếp: Tên A→Z",
                    Toast.LENGTH_SHORT
                ).show()
                renderChatList()
            }
        }
        topStrip.addView(sortBtn, LinearLayout.LayoutParams(px(28), px(26)))

        pane.addView(topStrip)
        pane.addView(makeDivider(COL_BORDER, 1))

        chatListContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        pane.addView(
            ScrollView(activity).apply {
                isVerticalScrollBarEnabled = false
                addView(chatListContainer)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        return pane
    }

    // ────────── RIGHT COLUMN: CONVERSATION STREAM ──────────
    private fun buildRightChatPane(): LinearLayout {
        val pane = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = bottomRightRoundedBg("#FFFFFF", 12f)
        }

        // Clean compact sub-header
        val subBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#FAFBFD"))
            setPadding(px(10), 0, px(8), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(34))
        }

        chatSubTitle = TextView(activity).apply {
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(COL_TEXT_DARK))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        subBar.addView(chatSubTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        chatSubModeBadge = TextView(activity).apply {
            textSize = 8.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(px(6), px(2), px(6), px(2))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = px(5)
            }
        }
        subBar.addView(chatSubModeBadge)

        chatSubModelChip = TextView(activity).apply {
            textSize = 9f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = px(130)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#2B5C8A"))
            background = cardBg("#EBF4FC", 8f, "#BBD8F2", 0.9f)
            setPadding(px(7), px(2), px(7), px(2))
            attachBounceClick(this) {
                currentChat()?.let { showQuickModelPickerDialog(it) } ?: showProviderManagerDialog()
            }
        }
        subBar.addView(chatSubModelChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = px(4)
        })

        val editChatBtn = TextView(activity).apply {
            text = "Sửa"
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(COL_TEXT_DARK))
            background = cardBg("#F1F5F9", 6f, "#CBD5E1", 0.8f)
            setPadding(px(6), px(2), px(6), px(2))
            attachBounceClick(this) {
                currentChat()?.let { showCreateOrEditChatDialog(existing = it) }
            }
        }
        subBar.addView(editChatBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = px(4)
        })

        val regenBtn = TextView(activity).apply {
            text = "↻"
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0284C7"))
            attachBounceClick(this) { regenerateLastReply() }
        }
        subBar.addView(regenBtn, LinearLayout.LayoutParams(px(22), px(24)).apply { marginEnd = px(2) })

        val menuBtn = TextView(activity).apply {
            text = "⋮"
            textSize = 14f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(COL_TEXT_MUTED))
            attachBounceClick(this) { showCurrentChatMenu() }
        }
        subBar.addView(menuBtn, LinearLayout.LayoutParams(px(20), px(24)))

        pane.addView(subBar)
        pane.addView(makeDivider("#EAEEF4", 1))

        // Message list
        emptyChatHint = TextView(activity).apply {
            text = "Bấm dấu + màu hồng bên trái để tạo cuộc trò chuyện Sirius, Roleplay tự do hoặc Trò chuyện mới."
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(COL_TEXT_MUTED))
            setPadding(px(24), px(40), px(24), px(40))
            visibility = View.GONE
        }

        messagesContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(px(10), px(10), px(10), px(10))
        }
        messagesContainer.addView(emptyChatHint)

        messagesScroll = ScrollView(activity).apply {
            setBackgroundColor(Color.WHITE)
            clipChildren = false
            addView(messagesContainer)
        }
        pane.addView(messagesScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        pane.addView(makeDivider("#EAEEF4", 1))

        // Composer strip matching MomoTalk Editor
        val composer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bottomRightRoundedBg("#F4F6F9", 12f)
            setPadding(px(9), px(6), px(8), px(6))
        }

        composerInput = EditText(activity).apply {
            hint = "Nhập tin nhắn..."
            textSize = 11.5f
            setTextColor(Color.parseColor(COL_TEXT_DARK))
            setHintTextColor(Color.parseColor("#9AA8B8"))
            background = cardBg("#FFFFFF", 16f, "#D5DDE8", 1f)
            setPadding(px(12), px(6), px(12), px(6))
            maxLines = 3
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        composer.addView(composerInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = px(6)
        })

        sendIconView = MomoIconView(activity, MomoIconType.SEND_PLANE, Color.parseColor(COL_USER_BUBBLE))
        sendBtnWrap = FrameLayout(activity).apply {
            addView(sendIconView, FrameLayout.LayoutParams(px(23), px(23), Gravity.CENTER))
            attachBounceClick(this) {
                if (isGenerating) cancelActiveRequest() else onSendClicked()
            }
        }
        composer.addView(sendBtnWrap, LinearLayout.LayoutParams(px(34), px(34)))

        pane.addView(composer)
        return pane
    }

    // ────────── RENDERING & BOUNCE ANIMATIONS ──────────
    private fun refreshAllViews(scrollToBottom: Boolean) {
        updateModelPills()
        renderChatList()
        renderActiveChat(scrollToBottom = scrollToBottom, animateLast = false)
    }

    private fun updateModelPills() {
        val chat = currentChat()
        val p = findProvider(chat?.providerId?.ifBlank { prefs.getString(KEY_DEFAULT_PROVIDER, "").orEmpty() }.orEmpty())
        val m = chat?.modelId?.ifBlank { prefs.getString(KEY_DEFAULT_MODEL, "").orEmpty() }.orEmpty()

        val hasReady = p != null && m.isNotBlank() && decryptSecret(p.apiKeyEnc).isNotBlank()
        headerModelPill.text = when {
            hasReady -> "${p!!.name}: $m"
            providers.isEmpty() -> "+ Gắn API / Model"
            else -> "Chọn model..."
        }
        chatSubModelChip.text = if (m.isNotBlank()) m else "Chưa chọn model"
    }

    private fun renderChatList() {
        chatListContainer.removeAllViews()
        val filtered = chats.filter {
            searchQuery.isEmpty() || it.title.contains(searchQuery, ignoreCase = true) ||
                it.workTitle.contains(searchQuery, ignoreCase = true)
        }
        val sorted = when (sortOrder) {
            SortOrder.NEWEST -> filtered.sortedByDescending { it.updatedAt }
            SortOrder.NAME -> filtered.sortedBy { it.title.lowercase(Locale.US) }
        }

        if (sorted.isEmpty()) {
            chatListContainer.addView(TextView(activity).apply {
                text = if (searchQuery.isNotEmpty()) "Không tìm thấy kết quả" else "Chưa có cuộc trò chuyện"
                textSize = 10.5f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor(COL_TEXT_MUTED))
                setPadding(px(10), px(24), px(10), px(24))
            })
            return
        }

        for (c in sorted) {
            val isSelected = c.id == activeChatId
            val row = FrameLayout(activity).apply {
                setBackgroundColor(Color.parseColor(if (isSelected) COL_LIST_SELECTED else "#00000000"))
                setOnClickListener { switchChat(c.id) }
                setOnLongClickListener {
                    showCreateOrEditChatDialog(existing = c)
                    true
                }
            }
            if (isSelected) {
                row.addView(View(activity).apply {
                    setBackgroundColor(Color.parseColor(COL_HEADER_PINK))
                }, FrameLayout.LayoutParams(px(3), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))
            }

            val inner = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(9), px(7), px(8), px(7))
            }

            inner.addView(buildCircleAvatar(c.avatarPath, c.title, c.accentHex, 36))

            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(8), 0, 0, 0)
            }
            val titleRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(TextView(activity).apply {
                text = c.title
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(COL_TEXT_DARK))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            titleRow.addView(TextView(activity).apply {
                text = c.mode.shortTag
                textSize = 7.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = cardBg(c.mode.badgeHex, 4f, c.mode.badgeHex, 0f)
                setPadding(px(4), px(1), px(4), px(1))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = px(4)
            })

            col.addView(titleRow)
            col.addView(TextView(activity).apply {
                text = c.lastPreview.ifBlank { c.mode.label }
                textSize = 9.5f
                setTextColor(Color.parseColor(COL_TEXT_MUTED))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, px(1), 0, 0)
            })

            inner.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(inner, matchParent())
            chatListContainer.addView(row)
            chatListContainer.addView(makeDivider("#E6EBF2", 1))
        }
    }

    private fun renderActiveChat(scrollToBottom: Boolean, animateLast: Boolean) {
        stopTypingAnim()
        val chat = currentChat()
        messagesContainer.removeAllViews()

        if (chat == null) {
            chatSubTitle.text = "MomoTalk"
            chatSubModeBadge.visibility = View.GONE
            composerInput.hint = "Hãy bấm dấu + hồng bên trái để tạo chat..."
            emptyChatHint.visibility = View.VISIBLE
            messagesContainer.addView(emptyChatHint)
            return
        }

        chatSubTitle.text = chat.title
        chatSubModeBadge.visibility = View.VISIBLE
        chatSubModeBadge.text = chat.mode.label
        chatSubModeBadge.background = cardBg(chat.mode.badgeHex, 5f, chat.mode.badgeHex, 0f)
        composerInput.hint = when (chat.mode) {
            ChatMode.SIRIUS, ChatMode.FREE_RP -> "Nhập \"lời thoại\", *nội tâm*, [ngoài RP]..."
            ChatMode.CHAT -> "Nhập tin nhắn..."
        }

        if (activeMessages.isEmpty() && !isGenerating) {
            messagesContainer.addView(TextView(activity).apply {
                text = when (chat.mode) {
                    ChatMode.SIRIUS -> "Sẵn sàng khởi tạo Sirius System.\nGửi tin nhắn bất kỳ (hoặc dùng [bắt đầu]) để AI mở màn!"
                    ChatMode.FREE_RP -> "Sẵn sàng cho Roleplay tự do.\nHãy bổ sung kịch bản mở đầu của bạn ở bên dưới rồi gửi nhé!"
                    ChatMode.CHAT -> "Cuộc trò chuyện sạch sẽ — gửi tin nhắn đầu tiên thôi."
                }
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor(COL_TEXT_MUTED))
                setPadding(px(20), px(34), px(20), px(34))
            })
            return
        }

        var lastView: View? = null
        activeMessages.forEachIndexed { idx, msg ->
            val v = makeMessageRow(idx, msg, chat)
            messagesContainer.addView(v)
            lastView = v
        }

        if (isGenerating) {
            val typingRow = makeTypingIndicatorRow(chat)
            messagesContainer.addView(typingRow)
            animateBubblePop(typingRow)
        } else if (animateLast && lastView != null) {
            animateBubblePop(lastView!!)
        }

        if (scrollToBottom) {
            messagesScroll.post { messagesScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun makeMessageRow(index: Int, msg: ChatMsg, chat: MomoChat): View {
        if (msg.role == "system_hint") {
            return TextView(activity).apply {
                text = msg.text
                textSize = 9.5f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#64748B"))
                background = cardBg("#F1F5F9", 8f, "#E2E8F0", 0.8f)
                setPadding(px(10), px(5), px(10), px(5))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(px(18), px(2), px(18), px(8)) }
            }
        }

        val isUser = msg.role == "user"
        val prevSameAi = !isUser && index > 0 && activeMessages[index - 1].role == "assistant"
        val maxBubbleW = (activity.resources.displayMetrics.widthPixels * 0.44f).toInt().coerceAtLeast(px(180))

        if (isUser) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(7) }
            }
            val bubble = TextView(activity).apply {
                text = formatBubbleText(msg.text, isUser = true, mode = chat.mode)
                textSize = 11.5f
                setTextColor(Color.WHITE)
                background = cardBg(COL_USER_BUBBLE, 9f, COL_USER_BUBBLE, 0f)
                setPadding(px(11), px(7), px(11), px(7))
                maxWidth = maxBubbleW
                setLineSpacing(px(1).toFloat(), 1.12f)
                setOnLongClickListener {
                    showMessageActionsDialog(index, msg)
                    true
                }
            }
            row.addView(bubble)
            return row
        }

        // Incoming AI row faithfully styled like MomoTalk screenshot
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP or Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(7) }
        }

        val avatarSlot = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(8) }
        }
        if (!prevSameAi) {
            avatarSlot.addView(buildCircleAvatar(chat.avatarPath, chat.title, chat.accentHex, 34))
        }
        row.addView(avatarSlot)

        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
        }
        if (!prevSameAi) {
            col.addView(TextView(activity).apply {
                text = chat.title
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(COL_TEXT_DARK))
                setPadding(px(2), 0, 0, px(3))
            })
        }
        val bubble = TextView(activity).apply {
            text = formatBubbleText(msg.text, isUser = false, mode = chat.mode)
            textSize = 11.5f
            setTextColor(Color.WHITE)
            background = cardBg(COL_AI_BUBBLE, 9f, COL_AI_BUBBLE, 0f)
            setPadding(px(11), px(7), px(11), px(7))
            maxWidth = maxBubbleW
            setLineSpacing(px(1.5f).toFloat(), 1.14f)
            setOnLongClickListener {
                showMessageActionsDialog(index, msg)
                true
            }
        }
        col.addView(bubble)
        row.addView(col)
        return row
    }

    private fun makeTypingIndicatorRow(chat: MomoChat): LinearLayout {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(8) }
        }
        row.addView(buildCircleAvatar(chat.avatarPath, chat.title, chat.accentHex, 30), LinearLayout.LayoutParams(px(30), px(30)).apply {
            marginEnd = px(8)
        })
        val dots = mutableListOf<View>()
        val pill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = cardBg(COL_AI_BUBBLE, 9f, COL_AI_BUBBLE, 0f)
            setPadding(px(12), px(10), px(12), px(10))
        }
        repeat(3) { i ->
            val dot = View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.WHITE)
                }
            }
            dots.add(dot)
            pill.addView(dot, LinearLayout.LayoutParams(px(6), px(6)).apply {
                if (i < 2) marginEnd = px(5)
            })
        }
        row.addView(pill)

        typingDotAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { va ->
                val phase = va.animatedFraction * 3f
                dots.forEachIndexed { idx, d ->
                    val dist = kotlin.math.abs(phase - (idx + 0.5f))
                    val alpha = (1f - dist.coerceAtMost(1f) * 0.68f).coerceIn(0.32f, 1f)
                    val ty = -px(2.5f) * (1f - dist.coerceAtMost(1f))
                    d.alpha = alpha
                    d.translationY = ty
                }
            }
            start()
        }
        return row
    }

    private fun stopTypingAnim() {
        typingDotAnim?.cancel()
        typingDotAnim = null
    }

    private fun formatBubbleText(raw: String, isUser: Boolean, mode: ChatMode): CharSequence {
        if (mode == ChatMode.CHAT) return raw
        val sb = SpannableStringBuilder(raw)
        val thoughtColor = Color.parseColor(if (isUser) "#D8F2FF" else "#A9E2FF")
        val oocColor = Color.parseColor("#FDE68A")
        val quoteColor = Color.WHITE

        for (m in QUOTE_REGEX.findAll(raw)) {
            sb.setSpan(ForegroundColorSpan(quoteColor), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        for (m in THOUGHT_REGEX.findAll(raw)) {
            sb.setSpan(StyleSpan(Typeface.ITALIC), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(thoughtColor), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        for (m in OOC_REGEX.findAll(raw)) {
            sb.setSpan(ForegroundColorSpan(oocColor), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun animateBubblePop(view: View) {
        view.alpha = 0f
        view.translationY = px(18).toFloat()
        view.scaleX = 0.88f
        view.scaleY = 0.88f
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(260L)
            .setInterpolator(OvershootInterpolator(1.35f))
            .start()
    }

    private fun attachBounceClick(view: View, onClick: () -> Unit) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(70L).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate().scaleX(1f).scaleY(1f).setDuration(210L)
                        .setInterpolator(OvershootInterpolator(2.4f)).start()
                }
            }
            false
        }
        view.setOnClickListener { onClick() }
    }

    // ────────── OPTIMIZED PRESET PROMPTS ──────────
    private fun compileSystemPrompt(chat: MomoChat): String = when (chat.mode) {
        ChatMode.CHAT -> ""
        ChatMode.SIRIUS -> buildSiriusSystemPrompt(chat)
        ChatMode.FREE_RP -> buildFreeRpSystemPrompt(chat)
    }

    private fun buildSiriusSystemPrompt(chat: MomoChat): String {
        val work = chat.workTitle.ifBlank { "một tác phẩm anime/game/phim phù hợp" }
        val master = if (chat.masterName.isNotBlank()) chat.masterName else "một nhân vật canon phù hợp do bạn tự chọn"
        val timeline = if (chat.timeline.isNotBlank()) chat.timeline else "một chương/mốc thời gian cụ thể trong nguyên tác do bạn tự chọn"
        val openingRule = if (chat.repeatMeta) {
            "Trước khi vào cảnh mở đầu, hãy ghi đúng một dòng ngắn đặt trong ngoặc vuông [...] nhắc lại Linh Chủ và Timeline/Chương bạn đã chọn, rồi xuống dòng bắt đầu dẫn truyện ngay."
        } else {
            "Không cần nhắc lại thông tin thiết lập, hãy mở đầu ngay vào cảnh truyện."
        }

        return """
Bạn đang nhập vai (roleplay) cùng người dùng trong thế giới "$work". Người dùng đóng vai một nhân vật non-canon (Chân Danh được triệu hồi); bạn đảm nhận toàn bộ các nhân vật canon khác (bao gồm Linh Chủ) và phần dẫn truyện.

THIẾT LẬP HỆ THỐNG TRIỆU HỒI:
- Hệ thống có khả năng triệu hồi ngẫu nhiên các Chân Danh (những cá thể tài năng đã qua đời ở thế giới gốc hoặc thực thể tự nguyện ký hợp đồng). Sức mạnh và đặc tính của Chân Danh luôn tự thích nghi với quy luật sức mạnh của thế giới hiện tại, tuyệt đối không gây lệch pha hoặc phá vỡ cân bằng.
- Nghi thức triệu hồi luôn xuất phát từ ý chí, mong muốn hoặc hành động chủ động của Linh Chủ (bất kể chính diện hay phản diện), không bao giờ xảy ra ngẫu nhiên hay vô tình.
- Cách Chân Danh xuất hiện luôn gián tiếp và đa dạng tùy từng cá thể. Ở đoạn mở đầu, TUYỆT ĐỐI KHÔNG tự mô tả Chân Danh đã xuất hiện hoặc được triệu hồi bằng cách nào; hãy để ngỏ phần đó cho người dùng tự diễn.
- Chân Danh có thể mang tính cách thiện hoặc ác, nhưng tuyệt đối không làm hại Linh Chủ (với người thân hay đồng minh của Linh Chủ thì tùy tính cách từng Chân Danh). Không ai trong thế giới này gọi hệ thống là "Sirius" — nếu cần nhắc đến, hãy dùng tên gọi tự nhiên phù hợp với thế giới "$work".

THÔNG TIN PHIÊN CHƠI:
- Tác phẩm / Thế giới: $work
- Linh Chủ: $master
- Timeline / Mốc thời gian: $timeline
- $openingRule

QUY TẮC BẮT BUỘC:
1. Không bao giờ can thiệp, viết lời thoại, suy nghĩ hay hành động thay cho nhân vật của người dùng (hay bất kỳ nhân vật nào người dùng đã trực tiếp viết thoại).
2. Không tâng bốc hay xây dựng nhân vật của người dùng kiểu "boss khủng xuất hiện". Giữ tông truyện chân thực, tự nhiên theo nguyên tác.
3. Không tạo ảnh hoặc chèn liên kết/mô tả ảnh dưới mọi hình thức.
4. Viết hoàn toàn bằng văn xuôi liền mạch, không chia tiêu đề, đề mục hay gạch đầu dòng.
5. Sau phản ứng của các nhân vật, luôn chủ động đẩy diễn biến tiếp theo bám sát đúng timeline nguyên tác đã chọn, không bịa mạch truyện khác và không giậm chân tại chỗ.
6. Khi điều kiện cho phép, hãy đưa thêm các nhân vật canon khác vào cảnh một cách tự nhiên thay vì chỉ xoay quanh Linh Chủ và nhân vật phụ vô danh.
7. Tuân thủ nghiêm ngặt ký hiệu:
   - [nội dung]: tin nhắn/ghi chú ngoài roleplay (OOC).
   - "lời nói": lời thoại, tự độc thoại hoặc lẩm bẩm thành tiếng.
   - *suy nghĩ*: nội tâm, cảm xúc thầm kín của nhân vật.
""".trimIndent()
    }

    private fun buildFreeRpSystemPrompt(chat: MomoChat): String {
        val work = chat.workTitle.ifBlank { "một tác phẩm anime/game/phim phù hợp" }
        val master = if (chat.masterName.isNotBlank()) chat.masterName else "một nhân vật canon phù hợp do bạn tự chọn"
        val timeline = if (chat.timeline.isNotBlank()) chat.timeline else "một chương/mốc thời gian cụ thể trong nguyên tác do bạn tự chọn"
        val ocBlock = if (chat.ocDesc.isNotBlank()) chat.ocDesc else "(Người dùng sẽ tự bổ sung thêm đặc điểm qua quá trình nhập vai)"
        val extraBlock = if (chat.extraNote.isNotBlank()) "\n- Ghi chú bổ sung: ${chat.extraNote}" else ""
        val openingRule = if (chat.repeatMeta) {
            "Trước khi vào cảnh mở đầu, hãy ghi đúng một dòng ngắn trong ngoặc vuông [...] xác nhận Linh Chủ và Timeline/Chương đã chọn, rồi xuống dòng bắt đầu dẫn truyện."
        } else {
            "Không cần nhắc lại thiết lập, hãy vào thẳng cảnh truyện."
        }

        return """
Bạn đang nhập vai (roleplay) tự do cùng người dùng trong thế giới "$work". Người dùng vào vai nhân vật non-canon (Chân Danh / OC); bạn đảm nhận toàn bộ các nhân vật canon khác (bao gồm Linh Chủ) và phần dẫn truyện. Các thông tin chi tiết hơn về nhân vật của người dùng sẽ được họ bổ sung dần trong quá trình chơi — bạn chỉ xây dựng mối quan hệ ban đầu sao cho hợp lý.

THÔNG TIN PHIÊN CHƠI:
- Tác phẩm / Thế giới: $work
- Nhân vật / OC của người dùng: $ocBlock
- Linh Chủ: $master
- Timeline / Mốc thời gian: $timeline$extraBlock
- $openingRule

QUY TẮC BẮT BUỘC:
1. Không bao giờ can thiệp, viết lời thoại, suy nghĩ hay hành động thay cho nhân vật của người dùng (hay bất kỳ nhân vật nào người dùng đã trực tiếp viết thoại).
2. Không tâng bốc hay xây dựng nhân vật của người dùng kiểu "boss khủng xuất hiện". Giữ tông truyện chân thực, tự nhiên.
3. Không tạo ảnh hoặc chèn liên kết/mô tả ảnh dưới mọi hình thức.
4. Viết hoàn toàn bằng văn xuôi liền mạch, không chia tiêu đề, đề mục hay gạch đầu dòng.
5. Sau phản ứng của các nhân vật, luôn chủ động đẩy diễn biến tiếp theo bám sát đúng timeline nguyên tác đã chọn, không bịa mạch truyện lệch nguyên tác và không giậm chân tại chỗ.
6. Khi bối cảnh cho phép, hãy đưa nhiều nhân vật canon vào tương tác tự nhiên thay vì chỉ có Linh Chủ và nhân vật vô danh.
7. Tuân thủ nghiêm ngặt ký hiệu:
   - [nội dung]: tin nhắn/ghi chú ngoài roleplay (OOC).
   - "lời nói": lời thoại, tự độc thoại hoặc lẩm bẩm thành tiếng.
   - *suy nghĩ*: nội tâm, cảm xúc thầm kín của nhân vật.
""".trimIndent()
    }

    // ────────── SEND / REGENERATE / NETWORK ──────────
    private fun onSendClicked() {
        val text = composerInput.text.toString().trim()
        if (text.isEmpty()) return
        val chat = currentChat() ?: run {
            showCreateOrEditChatDialog(existing = null)
            return
        }
        val (provider, model) = resolveReadyProviderAndModel(chat) ?: return

        composerInput.setText("")
        activeMessages.add(ChatMsg("user", text, System.currentTimeMillis()))
        chat.lastPreview = text
        chat.updatedAt = System.currentTimeMillis()
        saveMessages(chat.id)
        saveChats()
        renderChatList()
        sendChatRequest(chat, provider, model)
    }

    private fun regenerateLastReply() {
        if (isGenerating) {
            Toast.makeText(activity, "Đang tạo phản hồi, bấm nút đỏ để dừng trước nhé.", Toast.LENGTH_SHORT).show()
            return
        }
        val chat = currentChat() ?: return
        val (provider, model) = resolveReadyProviderAndModel(chat) ?: return
        if (activeMessages.isEmpty()) return
        if (activeMessages.last().role == "assistant") {
            activeMessages.removeAt(activeMessages.lastIndex)
        }
        if (activeMessages.none { it.role == "user" }) {
            Toast.makeText(activity, "Chưa có tin nhắn của bạn để tạo lại phản hồi!", Toast.LENGTH_SHORT).show()
            return
        }
        saveMessages(chat.id)
        sendChatRequest(chat, provider, model)
    }

    private fun resolveReadyProviderAndModel(chat: MomoChat): Pair<ProviderConfig, String>? {
        val pId = chat.providerId.ifBlank { prefs.getString(KEY_DEFAULT_PROVIDER, "").orEmpty() }
        val p = findProvider(pId) ?: providers.firstOrNull()
        if (p == null) {
            Toast.makeText(activity, "Chưa có nhà cung cấp API! Hãy bấm icon xanh ngọc bên trái.", Toast.LENGTH_LONG).show()
            showProviderManagerDialog()
            return null
        }
        val key = decryptSecret(p.apiKeyEnc)
        if (key.isBlank()) {
            Toast.makeText(activity, "Provider \"${p.name}\" chưa có API Key!", Toast.LENGTH_LONG).show()
            showProviderEditorDialog(p)
            return null
        }
        val model = chat.modelId.ifBlank { prefs.getString(KEY_DEFAULT_MODEL, "").orEmpty() }
            .ifBlank { p.models.firstOrNull().orEmpty() }
        if (model.isBlank()) {
            Toast.makeText(activity, "Chưa chọn model! Bấm 'Chọn model' hoặc tải danh sách model.", Toast.LENGTH_LONG).show()
            showProviderEditorDialog(p)
            return null
        }
        if (p.type == ProviderType.OPENAI_COMPAT && !p.baseUrl.startsWith("http://") && !p.baseUrl.startsWith("https://")) {
            Toast.makeText(activity, "Base URL của \"${p.name}\" chưa hợp lệ!", Toast.LENGTH_LONG).show()
            showProviderEditorDialog(p)
            return null
        }
        return p to model
    }

    private fun sendChatRequest(chat: MomoChat, provider: ProviderConfig, model: String) {
        val apiKey = decryptSecret(provider.apiKeyEnc)
        val maxCtx = prefs.getInt(KEY_MAX_CONTEXT, 26).coerceIn(4, 80)
        val historySnapshot = activeMessages.filter { it.role == "user" || it.role == "assistant" }.takeLast(maxCtx)
        val sysPrompt = compileSystemPrompt(chat)
        val temperature = if (chat.mode == ChatMode.CHAT) 0.7 else 0.88
        val mySeq = ++requestSeq
        val targetChatId = chat.id

        setGenerating(true)
        renderActiveChat(scrollToBottom = true, animateLast = false)

        Thread {
            var reply: String? = null
            var errText: String? = null
            try {
                reply = when (provider.type) {
                    ProviderType.GEMINI -> callGemini(apiKey, model, sysPrompt, historySnapshot, temperature)
                    ProviderType.OPENAI_COMPAT -> callOpenAiCompat(provider.baseUrl, apiKey, model, sysPrompt, historySnapshot, temperature)
                }
            } catch (e: Exception) {
                if (mySeq == requestSeq && !isReleased) {
                    errText = humanizeError(e)
                }
            }

            uiHandler.post {
                if (isReleased || activity.isFinishing || activity.isDestroyed || mySeq != requestSeq) return@post
                setGenerating(false)
                if (activeChatId != targetChatId) return@post

                if (!reply.isNullOrBlank()) {
                    val clean = reply!!.trim()
                    activeMessages.add(ChatMsg("assistant", clean, System.currentTimeMillis()))
                    chat.lastPreview = clean.replace("\n", " ").take(64)
                    chat.updatedAt = System.currentTimeMillis()
                    saveMessages(targetChatId)
                    saveChats()
                    renderChatList()
                    renderActiveChat(scrollToBottom = true, animateLast = true)
                } else {
                    renderActiveChat(scrollToBottom = false, animateLast = false)
                    val msg = errText ?: "Không nhận được phản hồi."
                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                    showSimpleError("Lỗi gọi API", msg)
                }
            }
        }.start()
    }

    private fun cancelActiveRequest() {
        requestSeq++
        val conn = activeConn
        activeConn = null
        Thread { try { conn?.disconnect() } catch (_: Exception) {} }.start()
        setGenerating(false)
        if (isBuilt && isShowing) renderActiveChat(scrollToBottom = false, animateLast = false)
    }

    private fun setGenerating(gen: Boolean) {
        isGenerating = gen
        if (!isBuilt) return
        if (gen) {
            sendIconView.update(MomoIconType.STOP_SQUARE, Color.parseColor("#EF4444"))
        } else {
            sendIconView.update(MomoIconType.SEND_PLANE, Color.parseColor(COL_USER_BUBBLE))
        }
    }

    private fun callGemini(
        apiKey: String,
        model: String,
        systemPrompt: String,
        history: List<ChatMsg>,
        temperature: Double
    ): String {
        val cleanModel = model.removePrefix("models/").trim()
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent")

        val contents = JSONArray()
        var lastRole = ""
        var lastParts: JSONArray? = null
        for (m in history) {
            val gRole = if (m.role == "user") "user" else "model"
            if (contents.length() == 0 && gRole != "user") continue
            if (gRole == lastRole && lastParts != null) {
                val prev = lastParts!!.getJSONObject(lastParts!!.length() - 1)
                prev.put("text", prev.optString("text") + "\n\n" + m.text)
            } else {
                val parts = JSONArray().put(JSONObject().put("text", m.text))
                contents.put(JSONObject().put("role", gRole).put("parts", parts))
                lastRole = gRole
                lastParts = parts
            }
        }
        if (contents.length() == 0) throw IllegalStateException("Chưa có tin nhắn nào để gửi.")

        val bodyJson = JSONObject().apply {
            if (systemPrompt.isNotBlank()) {
                put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            }
            put("contents", contents)
            put("generationConfig", JSONObject().put("temperature", temperature))
        }

        val (code, body) = executeJson(url, "POST", mapOf("x-goog-api-key" to apiKey), bodyJson.toString())
        if (code !in 200..299) throw IllegalStateException(formatHttpError(code, body))

        val root = JSONObject(body)
        val cands = root.optJSONArray("candidates")
        if (cands == null || cands.length() == 0) {
            val reason = root.optJSONObject("promptFeedback")?.safeString("blockReason").orEmpty()
            throw IllegalStateException(if (reason.isNotEmpty()) "Phản hồi bị chặn ($reason)." else "Model không trả về nội dung.")
        }
        val first = cands.getJSONObject(0)
        val parts = first.optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                if (p.optBoolean("thought", false)) continue
                val t = p.safeString("text")
                if (t.isNotEmpty()) sb.append(t)
            }
        }
        if (sb.isEmpty()) {
            val reason = first.safeString("finishReason")
            throw IllegalStateException("Phản hồi trống${if (reason.isNotEmpty()) " ($reason)" else ""}.")
        }
        return sb.toString()
    }

    private fun callOpenAiCompat(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        history: List<ChatMsg>,
        temperature: Double
    ): String {
        val url = URL("${baseUrl.trim().trimEnd('/')}/chat/completions")
        val msgs = JSONArray()
        if (systemPrompt.isNotBlank()) {
            msgs.put(JSONObject().put("role", "system").put("content", systemPrompt))
        }
        for (m in history) {
            msgs.put(JSONObject().put("role", if (m.role == "user") "user" else "assistant").put("content", m.text))
        }
        val bodyJson = JSONObject().apply {
            put("model", model.trim())
            put("messages", msgs)
            put("temperature", temperature)
        }
        val (code, body) = executeJson(url, "POST", mapOf("Authorization" to "Bearer $apiKey"), bodyJson.toString())
        if (code !in 200..299) throw IllegalStateException(formatHttpError(code, body))

        val root = JSONObject(body)
        val choices = root.optJSONArray("choices")
        if (choices == null || choices.length() == 0) {
            throw IllegalStateException("API không trả về kết quả nào.")
        }
        val content = choices.getJSONObject(0).optJSONObject("message")?.safeString("content")?.trim().orEmpty()
        if (content.isEmpty()) throw IllegalStateException("Phản hồi trống từ model.")
        return content
    }

    private fun fetchModelsFromApi(type: ProviderType, baseUrl: String, apiKey: String): List<String> {
        val (url, headers) = when (type) {
            ProviderType.GEMINI -> URL("https://generativelanguage.googleapis.com/v1beta/models") to mapOf("x-goog-api-key" to apiKey)
            ProviderType.OPENAI_COMPAT -> URL("${baseUrl.trim().trimEnd('/')}/models") to mapOf("Authorization" to "Bearer $apiKey")
        }
        val (code, body) = executeJson(url, "GET", headers, null)
        if (code !in 200..299) throw IllegalStateException(formatHttpError(code, body))

        val root = JSONObject(body)
        val out = mutableListOf<String>()
        when (type) {
            ProviderType.GEMINI -> {
                val arr = root.optJSONArray("models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val methods = o.optJSONArray("supportedGenerationMethods")
                    var ok = methods == null
                    if (methods != null) {
                        for (j in 0 until methods.length()) {
                            if (methods.optString(j) == "generateContent") {
                                ok = true
                                break
                            }
                        }
                    }
                    if (!ok) continue
                    val n = o.safeString("name").removePrefix("models/").trim()
                    if (n.isNotEmpty()) out.add(n)
                }
            }
            ProviderType.OPENAI_COMPAT -> {
                val arr = root.optJSONArray("data") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val id = arr.optJSONObject(i)?.safeString("id")?.trim().orEmpty()
                    if (id.isNotEmpty()) out.add(id)
                }
            }
        }
        return out.distinct().sorted()
    }

    private fun executeJson(url: URL, method: String, headers: Map<String, String>, jsonBody: String?): Pair<Int, String> {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 70_000
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        activeConn = conn
        try {
            if (jsonBody != null) {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return code to body
        } finally {
            if (activeConn === conn) activeConn = null
            conn.disconnect()
        }
    }

    private fun formatHttpError(code: Int, body: String): String {
        val detail = try {
            val root = JSONObject(body)
            root.optJSONObject("error")?.safeString("message")
                ?.ifBlank { root.safeString("message") }
                ?: body.take(220)
        } catch (_: Exception) {
            body.take(220)
        }
        val tag = when (code) {
            401, 403 -> "HTTP $code — Sai API Key hoặc không đủ quyền"
            404 -> "HTTP 404 — Không tìm thấy model hoặc sai Base URL"
            429 -> "HTTP 429 — Hết hạn mức / rate limit"
            in 500..599 -> "HTTP $code — Máy chủ AI gặp lỗi"
            else -> "HTTP $code"
        }
        return if (detail.isNotBlank()) "$tag\n$detail" else tag
    }

    private fun humanizeError(e: Exception): String = when (e) {
        is UnknownHostException -> "Không kết nối được máy chủ (kiểm tra mạng / Base URL)."
        is SocketTimeoutException -> "Quá thời gian chờ phản hồi từ API."
        else -> e.message ?: "Lỗi kết nối."
    }

    // ────────── DIALOG: CREATE / EDIT CHAT (3 MODES) ──────────
    private fun showCreateOrEditChatDialog(existing: MomoChat?) {
        val isNew = existing == null
        var chosenMode = existing?.mode ?: ChatMode.SIRIUS
        var chosenAvatarPath = existing?.avatarPath.orEmpty()
        var chosenAccent = existing?.accentHex ?: AVATAR_PALETTE[chats.size % AVATAR_PALETTE.size]
        var chosenProviderId = existing?.providerId?.ifBlank { prefs.getString(KEY_DEFAULT_PROVIDER, "").orEmpty() }.orEmpty()
        var chosenModelId = existing?.modelId?.ifBlank { prefs.getString(KEY_DEFAULT_MODEL, "").orEmpty() }.orEmpty()
        if (chosenProviderId.isBlank() && providers.isNotEmpty()) {
            chosenProviderId = providers.first().id
            chosenModelId = providers.first().models.firstOrNull().orEmpty()
        }

        lateinit var dialog: AlertDialog
        val shell = makeDialogShell(
            if (isNew) "TẠO CUỘC TRÒ CHUYỆN MỚI" else "CHỈNH SỬA CUỘC TRÒ CHUYỆN",
            "Chọn chế độ, đặt tên/avatar và model riêng cho phòng chat này"
        )

        // Mode tabs (3 modes)
        val modeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val modeBtns = mutableMapOf<ChatMode, Button>()

        // Avatar + Name row
        val identityRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val avatarPreviewHolder = FrameLayout(activity)
        val titleInput = makeEdit(existing?.title.orEmpty(), "Tên cuộc trò chuyện (tùy chọn)...", singleLine = true)

        fun refreshAvatarPreview() {
            avatarPreviewHolder.removeAllViews()
            avatarPreviewHolder.addView(
                buildCircleAvatar(chosenAvatarPath, titleInput.text.toString().ifBlank { chosenMode.label }, chosenAccent, 46)
            )
        }
        refreshAvatarPreview()

        val nameAndAvatarCtrl = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        nameAndAvatarCtrl.addView(titleInput, gap(5))
        val avBtns = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        avBtns.addView(makeBtn("Chọn ảnh", "#EBF4FC", "#1D568A", "#93C5FD", 9.5f) {
            pendingAvatarCallback = { savedName ->
                chosenAvatarPath = savedName
                refreshAvatarPreview()
            }
            callbacks.onRequestPickAvatar()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(26)).apply { marginEnd = px(5) })

        avBtns.addView(makeBtn("Xóa ảnh", "#F1F5F9", "#475569", "#CBD5E1", 9.5f) {
            chosenAvatarPath = ""
            refreshAvatarPreview()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(26)).apply { marginEnd = px(8) })

        val swatchViews = mutableListOf<View>()
        fun refreshSwatches() {
            swatchViews.forEachIndexed { idx, v ->
                val hex = AVATAR_PALETTE[idx]
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(hex))
                    setStroke(px(if (hex == chosenAccent) 2.5f else 1f), Color.parseColor(if (hex == chosenAccent) "#0F172A" else "#FFFFFF"))
                }
            }
        }
        AVATAR_PALETTE.forEach { hex ->
            val dot = View(activity).apply {
                setOnClickListener {
                    chosenAccent = hex
                    chosenAvatarPath = ""
                    refreshSwatches()
                    refreshAvatarPreview()
                }
            }
            swatchViews.add(dot)
            avBtns.addView(dot, LinearLayout.LayoutParams(px(18), px(18)).apply { marginEnd = px(5) })
        }
        refreshSwatches()
        nameAndAvatarCtrl.addView(avBtns)

        identityRow.addView(avatarPreviewHolder, LinearLayout.LayoutParams(px(46), px(46)).apply { marginEnd = px(10) })
        identityRow.addView(nameAndAvatarCtrl, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // Model selector row
        val modelChipBtn = makeBtn("", "#EBF4FC", "#1D568A", "#93C5FD", 10.5f) {}
        fun refreshModelChip() {
            val p = findProvider(chosenProviderId)
            modelChipBtn.text = when {
                p != null && chosenModelId.isNotBlank() -> "Model: ${p.name} / $chosenModelId  ▾"
                providers.isEmpty() -> "Chưa có Provider — bấm để thêm  ▾"
                else -> "Chọn model cho cuộc trò chuyện này  ▾"
            }
        }
        refreshModelChip()
        modelChipBtn.setOnClickListener {
            showModelSelectionList { pid, mid ->
                chosenProviderId = pid
                chosenModelId = mid
                refreshModelChip()
            }
        }

        // Dynamic prompt fields container (ONLY shows { } fields for selected mode)
        val ocLabel = makeFieldLabel("Miêu tả Chân Danh / OC của bạn")
        val ocInput = makeEdit(existing?.ocDesc.orEmpty(), "Ngoại hình, khí chất, năng lực cơ bản...", singleLine = false, minLines = 2)

        val workLabel = makeFieldLabel("Tác phẩm / Thế giới muốn roleplay")
        val workInput = makeEdit(existing?.workTitle.orEmpty(), "VD: game / anime / phim...", singleLine = true)

        val masterLabel = makeFieldLabel("Linh Chủ (để trống = AI tự chọn ngẫu nhiên)")
        val masterInput = makeEdit(existing?.masterName.orEmpty(), "Tên nhân vật canon muốn làm Linh Chủ...", singleLine = true)

        val timelineLabel = makeFieldLabel("Timeline / Chương (để trống = AI tự chọn)")
        val timelineInput = makeEdit(existing?.timeline.orEmpty(), "VD: Chap 12 / Trước trận đánh...", singleLine = true)

        val repeatSwitch = Switch(activity).apply {
            text = "Nhắc lại Linh Chủ & Timeline đã chọn ở đầu"
            textSize = 11f
            setTextColor(Color.parseColor(COL_TEXT_DARK))
            isChecked = existing?.repeatMeta ?: true
        }

        val extraLabel = makeFieldLabel("Ghi chú / Yêu cầu bổ sung (tùy chọn)")
        val extraInput = makeEdit(existing?.extraNote.orEmpty(), "Tình huống riêng hoặc mong muốn thêm...", singleLine = false, minLines = 2)

        val autoStartSwitch = Switch(activity).apply {
            text = "Tự gửi yêu cầu mở màn ngay sau khi tạo"
            textSize = 11f
            setTextColor(Color.parseColor(COL_TEXT_DARK))
            isChecked = isNew
        }

        val modeHintText = TextView(activity).apply {
            textSize = 9.5f
            setTextColor(Color.parseColor("#64748B"))
        }

        fun syncModeFields() {
            modeBtns.forEach { (m, btn) ->
                val sel = m == chosenMode
                btn.background = cardBg(if (sel) m.badgeHex else "#F1F5F9", 8f, if (sel) m.badgeHex else "#CBD5E1", 1f)
                btn.setTextColor(Color.parseColor(if (sel) "#FFFFFF" else "#475569"))
            }
            val isSirius = chosenMode == ChatMode.SIRIUS
            val isFree = chosenMode == ChatMode.FREE_RP
            val isRp = isSirius || isFree

            ocLabel.visibility = if (isFree) View.VISIBLE else View.GONE
            ocInput.visibility = if (isFree) View.VISIBLE else View.GONE

            workLabel.visibility = if (isRp) View.VISIBLE else View.GONE
            workInput.visibility = if (isRp) View.VISIBLE else View.GONE
            masterLabel.visibility = if (isRp) View.VISIBLE else View.GONE
            masterInput.visibility = if (isRp) View.VISIBLE else View.GONE
            timelineLabel.visibility = if (isRp) View.VISIBLE else View.GONE
            timelineInput.visibility = if (isRp) View.VISIBLE else View.GONE
            repeatSwitch.visibility = if (isRp) View.VISIBLE else View.GONE

            extraLabel.visibility = if (isFree) View.VISIBLE else View.GONE
            extraInput.visibility = if (isFree) View.VISIBLE else View.GONE
            autoStartSwitch.visibility = if (isNew && isSirius) View.VISIBLE else View.GONE

            modeHintText.text = when (chosenMode) {
                ChatMode.SIRIUS -> "Prompt Sirius System sẽ tự áp dụng ngầm (không hiện đoạn dài trong chat)."
                ChatMode.FREE_RP -> "Sau khi tạo, bạn có thể nhập kịch bản mở đầu ngay trong khung chat rồi gửi."
                ChatMode.CHAT -> "Cuộc trò chuyện sạch trơn — không gắn bất kỳ prompt nhập vai nào."
            }
            refreshAvatarPreview()
        }

        ChatMode.values().forEach { mode ->
            val btn = makeBtn(mode.label, "#F1F5F9", "#475569", "#CBD5E1", 10f) {
                chosenMode = mode
                syncModeFields()
            }
            modeBtns[mode] = btn
            modeRow.addView(btn, LinearLayout.LayoutParams(0, px(31), 1f).apply {
                if (mode != ChatMode.CHAT) marginEnd = px(5)
            })
        }

        shell.addView(modeRow, gap(8))
        shell.addView(identityRow, gap(8))
        shell.addView(modelChipBtn, gap(8))
        shell.addView(ocLabel)
        shell.addView(ocInput, gap(5))
        shell.addView(workLabel)
        shell.addView(workInput, gap(5))
        shell.addView(masterLabel)
        shell.addView(masterInput, gap(5))
        shell.addView(timelineLabel)
        shell.addView(timelineInput, gap(5))
        shell.addView(repeatSwitch, gap(5))
        shell.addView(extraLabel)
        shell.addView(extraInput, gap(5))
        shell.addView(autoStartSwitch, gap(4))
        shell.addView(modeHintText, gap(9))

        syncModeFields()

        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        if (!isNew) {
            btnRow.addView(makeBtn("Xóa", "#FEE2E2", "#B91C1C", "#FCA5A5", 10.5f) {
                dialog.dismiss()
                confirmDeleteChat(existing!!)
            }, LinearLayout.LayoutParams(0, px(34), 0.75f).apply { marginEnd = px(6) })
        }
        btnRow.addView(makeBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1", 10.5f) {
            pendingAvatarCallback = null
            dialog.dismiss()
        }, LinearLayout.LayoutParams(0, px(34), 0.85f).apply { marginEnd = px(6) })

        btnRow.addView(makeBtn(if (isNew) "Bắt đầu" else "Lưu", COL_HEADER_PINK, "#FFFFFF", COL_HEADER_PINK, 11f) {
            val work = workInput.text.toString().trim()
            if ((chosenMode == ChatMode.SIRIUS || chosenMode == ChatMode.FREE_RP) && work.isEmpty()) {
                Toast.makeText(activity, "Nhập tên tác phẩm / thế giới muốn roleplay nhé!", Toast.LENGTH_SHORT).show()
                return@makeBtn
            }
            val defaultTitle = when (chosenMode) {
                ChatMode.SIRIUS -> "Sirius • ${work.take(24)}"
                ChatMode.FREE_RP -> "RP • ${work.take(24)}"
                ChatMode.CHAT -> "Trò chuyện mới"
            }
            val finalTitle = titleInput.text.toString().trim().ifBlank { defaultTitle }

            pendingAvatarCallback = null
            if (existing == null) {
                val id = "chat_" + UUID.randomUUID().toString().replace("-", "").take(10)
                val created = MomoChat(
                    id = id,
                    title = finalTitle,
                    mode = chosenMode,
                    avatarPath = chosenAvatarPath,
                    accentHex = chosenAccent,
                    providerId = chosenProviderId,
                    modelId = chosenModelId,
                    workTitle = work,
                    masterName = masterInput.text.toString().trim(),
                    timeline = timelineInput.text.toString().trim(),
                    repeatMeta = repeatSwitch.isChecked,
                    ocDesc = ocInput.text.toString().trim(),
                    extraNote = extraInput.text.toString().trim(),
                    lastPreview = chosenMode.label,
                    updatedAt = System.currentTimeMillis()
                )
                chats.add(0, created)
                saveChats()
                dialog.dismiss()
                switchChat(created.id)

                if (chosenMode == ChatMode.SIRIUS && autoStartSwitch.isChecked) {
                    val p = findProvider(chosenProviderId)
                    val ready = p != null && decryptSecret(p.apiKeyEnc).isNotBlank() && chosenModelId.isNotBlank()
                    if (ready) {
                        activeMessages.add(ChatMsg("system_hint", "[Đã áp dụng prompt Sirius System • $work]", System.currentTimeMillis()))
                        activeMessages.add(ChatMsg("user", "[Bắt đầu mở màn theo đúng kịch bản đã thiết lập.]", System.currentTimeMillis()))
                        saveMessages(created.id)
                        sendChatRequest(created, p!!, chosenModelId)
                    } else {
                        activeMessages.add(ChatMsg("system_hint", "Đã lưu kịch bản Sirius System. Hãy gắn API key/model (icon xanh ngọc bên trái) rồi gửi \"[bắt đầu]\"!", System.currentTimeMillis()))
                        saveMessages(created.id)
                        renderActiveChat(scrollToBottom = true, animateLast = true)
                    }
                }
            } else {
                existing.title = finalTitle
                existing.mode = chosenMode
                existing.avatarPath = chosenAvatarPath
                existing.accentHex = chosenAccent
                existing.providerId = chosenProviderId
                existing.modelId = chosenModelId
                existing.workTitle = work
                existing.masterName = masterInput.text.toString().trim()
                existing.timeline = timelineInput.text.toString().trim()
                existing.repeatMeta = repeatSwitch.isChecked
                existing.ocDesc = ocInput.text.toString().trim()
                existing.extraNote = extraInput.text.toString().trim()
                saveChats()
                dialog.dismiss()
                refreshAllViews(scrollToBottom = false)
            }
        }, LinearLayout.LayoutParams(0, px(34), 1.3f))
        shell.addView(btnRow)

        dialog = showStyledDialog(wrapScroll(shell))
        dialog.setOnDismissListener { pendingAvatarCallback = null }
    }

    // ────────── DIALOG: PROVIDERS & MODELS MANAGER ──────────
    private fun showProviderManagerDialog() {
        lateinit var dialog: AlertDialog
        val shell = makeDialogShell(
            "NHÀ CUNG CẤP & MODEL (BYOK)",
            "Mỗi người tự dán API key riêng. Key được mã hóa cục bộ bằng AndroidKeyStore."
        )

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun rebuildList() {
            listBox.removeAllViews()
            if (providers.isEmpty()) {
                listBox.addView(TextView(activity).apply {
                    text = "Chưa có nhà cung cấp nào. Bấm '+ Thêm Provider' bên dưới để gắn Gemini API hoặc OpenAI-Compatible."
                    textSize = 11f
                    setTextColor(Color.parseColor(COL_TEXT_MUTED))
                    setPadding(0, px(8), 0, px(10))
                })
                return
            }
            for (p in providers) {
                val hasKey = decryptSecret(p.apiKeyEnc).isNotBlank()
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = cardBg("#F8FAFC", 9f, if (hasKey) "#93C5FD" else "#FCA5A5", 1f)
                    setPadding(px(10), px(7), px(8), px(7))
                }
                val info = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                info.addView(TextView(activity).apply {
                    text = "${p.name} (${p.type.label})"
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor(COL_TEXT_DARK))
                })
                info.addView(TextView(activity).apply {
                    text = "${if (hasKey) "Đã gắn Key" else "Thiếu Key"} • ${p.models.size} model đã thêm"
                    textSize = 9.5f
                    setTextColor(Color.parseColor(if (hasKey) "#0284C7" else "#DC2626"))
                })
                card.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                card.addView(makeBtn("Sửa / Model", "#EBF4FC", "#1D568A", "#93C5FD", 9.5f) {
                    dialog.dismiss()
                    showProviderEditorDialog(p)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(28)))
                listBox.addView(card, gap(6))
            }
        }
        rebuildList()
        shell.addView(listBox)

        val ctxVal = intArrayOf(prefs.getInt(KEY_MAX_CONTEXT, 26).coerceIn(4, 80))
        val ctxLabel = makeFieldLabel("Số tin nhắn gần nhất gửi kèm (ngữ cảnh): ${ctxVal[0]}")
        val ctxBar = android.widget.SeekBar(activity).apply {
            max = 76
            progress = ctxVal[0] - 4
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                    ctxVal[0] = p + 4
                    ctxLabel.text = "Số tin nhắn gần nhất gửi kèm (ngữ cảnh): ${ctxVal[0]}"
                    prefs.edit().putInt(KEY_MAX_CONTEXT, ctxVal[0]).apply()
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
            })
        }
        shell.addView(ctxLabel)
        shell.addView(ctxBar, gap(10))

        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(makeBtn("+ Thêm Provider", COL_USER_BUBBLE, "#FFFFFF", COL_USER_BUBBLE, 10.5f) {
            dialog.dismiss()
            showProviderEditorDialog(null)
        }, LinearLayout.LayoutParams(0, px(34), 1.3f).apply { marginEnd = px(6) })
        row.addView(makeBtn("Đóng", "#F1F5F9", "#475569", "#CBD5E1", 10.5f) {
            dialog.dismiss()
            updateModelPills()
        }, LinearLayout.LayoutParams(0, px(34), 0.8f))
        shell.addView(row)

        dialog = showStyledDialog(wrapScroll(shell))
    }

    private fun showProviderEditorDialog(existing: ProviderConfig?) {
        val isNew = existing == null
        var pType = existing?.type ?: ProviderType.GEMINI
        val modelsDraft = (existing?.models ?: mutableListOf()).toMutableList()
        var showKey = false

        lateinit var dialog: AlertDialog
        val shell = makeDialogShell(
            if (isNew) "THÊM NHÀ CUNG CẤP API" else "CẤU HÌNH ${existing!!.name.uppercase(Locale.US)}",
            "Dán key rồi bấm 'Tải từ API' để tích chọn model hoặc thêm thủ công"
        )

        val tabRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val gemTab = Button(activity)
        val oaiTab = Button(activity)

        val nameInput = makeEdit(existing?.name.orEmpty(), "Tên hiển thị (VD: Gemini Cá Nhân)", singleLine = true)
        val baseLabel = makeFieldLabel("Base URL (chuẩn OpenAI, VD: https://.../v1)")
        val baseInput = makeEdit(existing?.baseUrl.orEmpty(), "https://.../v1", singleLine = true)

        val keyRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val keyInput = makeEdit(existing?.let { decryptSecret(it.apiKeyEnc) }.orEmpty(), "Dán API Key vào đây...", singleLine = true).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val eyeBtn = makeBtn("Hiện", "#EFF6FF", "#1E3A5F", "#93C5FD", 9.5f) {
            showKey = !showKey
            keyInput.inputType = if (showKey) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            keyInput.setSelection(keyInput.text.length)
        }
        keyRow.addView(keyInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = px(6) })
        keyRow.addView(eyeBtn, LinearLayout.LayoutParams(px(50), px(33)))

        val modelsSummary = TextView(activity).apply {
            textSize = 10f
            setTextColor(Color.parseColor("#334155"))
            background = cardBg("#F8FAFC", 8f, "#CBD5E1", 0.9f)
            setPadding(px(9), px(6), px(9), px(6))
        }
        fun refreshModelsSummary() {
            modelsSummary.text = if (modelsDraft.isEmpty()) {
                "Chưa có model nào được thêm."
            } else {
                "Đã thêm (${modelsDraft.size}): " + modelsDraft.joinToString(", ")
            }
        }
        refreshModelsSummary()

        val modelTools = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val fetchBtn = makeBtn("Tải từ API", "#E0F2FE", "#0369A1", "#38BDF8", 10f) {}
        fetchBtn.setOnClickListener {
            val k = keyInput.text.toString().trim()
            val b = baseInput.text.toString().trim()
            if (k.isEmpty()) {
                Toast.makeText(activity, "Dán API Key trước khi tải model nhé!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (pType == ProviderType.OPENAI_COMPAT && !b.startsWith("http://") && !b.startsWith("https://")) {
                Toast.makeText(activity, "Nhập Base URL hợp lệ (http/https) trước!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            fetchBtn.isEnabled = false
            fetchBtn.text = "Đang tải..."
            val typeSnap = pType
            Thread {
                try {
                    val fetched = fetchModelsFromApi(typeSnap, b, k)
                    uiHandler.post {
                        if (isReleased || activity.isFinishing || activity.isDestroyed) return@post
                        fetchBtn.isEnabled = true
                        fetchBtn.text = "Tải từ API"
                        if (fetched.isEmpty()) {
                            Toast.makeText(activity, "Không thấy model nào từ endpoint này.", Toast.LENGTH_LONG).show()
                            return@post
                        }
                        val checked = BooleanArray(fetched.size) { fetched[it] in modelsDraft }
                        AlertDialog.Builder(activity)
                            .setTitle("Chọn model muốn thêm (${fetched.size})")
                            .setMultiChoiceItems(fetched.toTypedArray(), checked) { _, idx, isChk ->
                                checked[idx] = isChk
                            }
                            .setNegativeButton("Hủy", null)
                            .setPositiveButton("Áp dụng") { _, _ ->
                                val picked = fetched.filterIndexed { i, _ -> checked[i] }
                                modelsDraft.clear()
                                modelsDraft.addAll(picked)
                                refreshModelsSummary()
                            }
                            .show()
                    }
                } catch (e: Exception) {
                    uiHandler.post {
                        if (isReleased || activity.isFinishing || activity.isDestroyed) return@post
                        fetchBtn.isEnabled = true
                        fetchBtn.text = "Tải từ API"
                        showSimpleError("Lỗi tải model", humanizeError(e))
                    }
                }
            }.start()
        }

        val addManualBtn = makeBtn("+ Nhập tay model", "#F1F5F9", "#1E3A5F", "#94A3B8", 10f) {
            val edit = makeEdit("", "Nhập chính xác Model ID...", singleLine = true)
            AlertDialog.Builder(activity)
                .setTitle("Thêm Model ID thủ công")
                .setView(edit)
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Thêm") { _, _ ->
                    val m = edit.text.toString().trim()
                    if (m.isNotEmpty() && m !in modelsDraft) {
                        modelsDraft.add(m)
                        refreshModelsSummary()
                    }
                }
                .show()
        }

        val clearModelsBtn = makeBtn("Xóa DS", "#FEE2E2", "#B91C1C", "#FCA5A5", 9.5f) {
            modelsDraft.clear()
            refreshModelsSummary()
        }

        modelTools.addView(fetchBtn, LinearLayout.LayoutParams(0, px(30), 1.1f).apply { marginEnd = px(5) })
        modelTools.addView(addManualBtn, LinearLayout.LayoutParams(0, px(30), 1.2f).apply { marginEnd = px(5) })
        modelTools.addView(clearModelsBtn, LinearLayout.LayoutParams(px(58), px(30)))

        fun syncType() {
            val isGem = pType == ProviderType.GEMINI
            gemTab.background = cardBg(if (isGem) COL_RAIL_SLATE else "#F1F5F9", 8f, if (isGem) COL_RAIL_SLATE else "#CBD5E1", 1f)
            gemTab.setTextColor(Color.parseColor(if (isGem) "#FFFFFF" else "#475569"))
            oaiTab.background = cardBg(if (!isGem) COL_RAIL_SLATE else "#F1F5F9", 8f, if (!isGem) COL_RAIL_SLATE else "#CBD5E1", 1f)
            oaiTab.setTextColor(Color.parseColor(if (!isGem) "#FFFFFF" else "#475569"))
            baseLabel.visibility = if (isGem) View.GONE else View.VISIBLE
            baseInput.visibility = if (isGem) View.GONE else View.VISIBLE
        }
        gemTab.apply {
            text = "Gemini API"
            isAllCaps = false
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            backgroundTintList = null
            setOnClickListener { pType = ProviderType.GEMINI; syncType() }
        }
        oaiTab.apply {
            text = "OpenAI-Compatible"
            isAllCaps = false
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            backgroundTintList = null
            setOnClickListener { pType = ProviderType.OPENAI_COMPAT; syncType() }
        }
        tabRow.addView(gemTab, LinearLayout.LayoutParams(0, px(31), 1f).apply { marginEnd = px(6) })
        tabRow.addView(oaiTab, LinearLayout.LayoutParams(0, px(31), 1f))

        shell.addView(tabRow, gap(7))
        shell.addView(makeFieldLabel("Tên hiển thị"))
        shell.addView(nameInput, gap(5))
        shell.addView(baseLabel)
        shell.addView(baseInput, gap(5))
        shell.addView(makeFieldLabel("API Key (mã hóa lưu cục bộ)"))
        shell.addView(keyRow, gap(6))
        shell.addView(makeFieldLabel("Danh sách model"))
        shell.addView(modelTools, gap(5))
        shell.addView(modelsSummary, gap(10))
        syncType()

        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        if (!isNew) {
            row.addView(makeBtn("Xóa", "#FEE2E2", "#B91C1C", "#FCA5A5", 10f) {
                providers.removeAll { it.id == existing!!.id }
                saveProviders()
                dialog.dismiss()
                updateModelPills()
                showProviderManagerDialog()
            }, LinearLayout.LayoutParams(0, px(34), 0.7f).apply { marginEnd = px(6) })
        }
        row.addView(makeBtn("Quay lại", "#F1F5F9", "#475569", "#CBD5E1", 10f) {
            dialog.dismiss()
            showProviderManagerDialog()
        }, LinearLayout.LayoutParams(0, px(34), 0.9f).apply { marginEnd = px(6) })
        row.addView(makeBtn("Lưu Provider", COL_USER_BUBBLE, "#FFFFFF", COL_USER_BUBBLE, 10.5f) {
            val dispName = nameInput.text.toString().trim().ifBlank { pType.label }
            val base = baseInput.text.toString().trim().trimEnd('/')
            val k = keyInput.text.toString().trim()
            if (pType == ProviderType.OPENAI_COMPAT && base.isNotEmpty() && !base.startsWith("http://") && !base.startsWith("https://")) {
                Toast.makeText(activity, "Base URL phải bắt đầu bằng https:// hoặc http://", Toast.LENGTH_LONG).show()
                return@makeBtn
            }
            val encKey = if (k.isEmpty()) "" else encryptSecret(k)
            val saved: ProviderConfig
            if (existing == null) {
                saved = ProviderConfig(
                    id = "prov_" + UUID.randomUUID().toString().replace("-", "").take(8),
                    name = dispName,
                    type = pType,
                    baseUrl = base,
                    apiKeyEnc = encKey,
                    models = modelsDraft.toMutableList()
                )
                providers.add(saved)
            } else {
                existing.name = dispName
                existing.type = pType
                existing.baseUrl = base
                existing.apiKeyEnc = encKey
                existing.models.clear()
                existing.models.addAll(modelsDraft)
                saved = existing
            }
            if (prefs.getString(KEY_DEFAULT_PROVIDER, "").isNullOrBlank() && saved.models.isNotEmpty()) {
                prefs.edit()
                    .putString(KEY_DEFAULT_PROVIDER, saved.id)
                    .putString(KEY_DEFAULT_MODEL, saved.models.first())
                    .apply()
            }
            saveProviders()
            dialog.dismiss()
            updateModelPills()
            showProviderManagerDialog()
        }, LinearLayout.LayoutParams(0, px(34), 1.3f))
        shell.addView(row)

        dialog = showStyledDialog(wrapScroll(shell))
    }

    private fun showQuickModelPickerDialog(chat: MomoChat) {
        showModelSelectionList { pid, mid ->
            chat.providerId = pid
            chat.modelId = mid
            prefs.edit().putString(KEY_DEFAULT_PROVIDER, pid).putString(KEY_DEFAULT_MODEL, mid).apply()
            saveChats()
            updateModelPills()
            Toast.makeText(activity, "Đã chuyển sang $mid", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showModelSelectionList(onPicked: (providerId: String, modelId: String) -> Unit) {
        val pairs = mutableListOf<Pair<ProviderConfig, String>>()
        val labels = mutableListOf<String>()
        for (p in providers) {
            for (m in p.models) {
                pairs.add(p to m)
                labels.add("${p.name} — $m")
            }
        }
        if (pairs.isEmpty()) {
            AlertDialog.Builder(activity)
                .setTitle("Chưa có model nào")
                .setMessage("Hãy thêm nhà cung cấp API và tải danh sách model trước nhé.")
                .setNegativeButton("Đóng", null)
                .setPositiveButton("Mở Quản lý API") { _, _ -> showProviderManagerDialog() }
                .show()
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Chọn mô hình AI")
            .setItems(labels.toTypedArray()) { _, which ->
                val (p, m) = pairs[which]
                onPicked(p.id, m)
            }
            .setNeutralButton("+ Quản lý API") { _, _ -> showProviderManagerDialog() }
            .setNegativeButton("Đóng", null)
            .show()
    }

    // ────────── MENUS & MESSAGE ACTIONS ──────────
    private fun showCurrentChatMenu() {
        val chat = currentChat() ?: return
        val items = arrayOf(
            "Chỉnh sửa tên / avatar / kịch bản",
            "Đổi mô hình AI",
            "Xem prompt hệ thống đang áp dụng",
            "Làm mới cuộc trò chuyện",
            "Xóa cuộc trò chuyện này"
        )
        AlertDialog.Builder(activity)
            .setTitle(chat.title)
            .setItems(items) { _, w ->
                when (w) {
                    0 -> showCreateOrEditChatDialog(chat)
                    1 -> showQuickModelPickerDialog(chat)
                    2 -> {
                        val p = compileSystemPrompt(chat).ifBlank { "(Chế độ Trò chuyện bình thường — không dùng system prompt.)" }
                        AlertDialog.Builder(activity)
                            .setTitle("Prompt hệ thống")
                            .setMessage(p)
                            .setNegativeButton("Chép") { _, _ -> copyText("sys_prompt", p, "Đã chép prompt!") }
                            .setPositiveButton("Đóng", null)
                            .show()
                    }
                    3 -> {
                        AlertDialog.Builder(activity)
                            .setTitle("Làm mới \"${chat.title}\"?")
                            .setMessage("Xóa toàn bộ tin nhắn trong phòng chat này (vẫn giữ nguyên kịch bản & avatar).")
                            .setNegativeButton("Hủy", null)
                            .setPositiveButton("Làm mới") { _, _ ->
                                cancelActiveRequest()
                                activeMessages.clear()
                                chat.lastPreview = chat.mode.label
                                saveMessages(chat.id)
                                saveChats()
                                renderChatList()
                                renderActiveChat(scrollToBottom = true, animateLast = false)
                            }
                            .show()
                    }
                    4 -> confirmDeleteChat(chat)
                }
            }
            .show()
    }

    private fun confirmDeleteChat(chat: MomoChat) {
        AlertDialog.Builder(activity)
            .setTitle("Xóa \"${chat.title}\"?")
            .setMessage("Toàn bộ lịch sử của cuộc trò chuyện này sẽ bị xóa.")
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Xóa") { _, _ ->
                if (activeChatId == chat.id) cancelActiveRequest()
                chats.removeAll { it.id == chat.id }
                msgFile(chat.id).delete()
                saveChats()
                activeChatId = chats.firstOrNull()?.id.orEmpty()
                if (activeChatId.isNotEmpty()) loadMessages(activeChatId) else activeMessages.clear()
                refreshAllViews(scrollToBottom = true)
            }
            .show()
    }

    private fun showMessageActionsDialog(index: Int, msg: ChatMsg) {
        val opts = arrayOf(
            "Sao chép",
            "Sửa tin nhắn",
            "Xóa tin nhắn này",
            "Xóa từ đoạn này trở xuống"
        )
        AlertDialog.Builder(activity)
            .setTitle("Thao tác tin nhắn")
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> copyText("momo_msg", msg.text, "Đã chép tin nhắn!")
                    1 -> {
                        val edit = makeEdit(msg.text, "", singleLine = false, minLines = 3)
                        Alert
