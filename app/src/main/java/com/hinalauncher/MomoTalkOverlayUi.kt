package com.hinalauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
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
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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

class MomoTalkOverlayUi(
    private val activity: Activity,
    private val hostRoot: FrameLayout,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onDismissed()
    }

    companion object {
        const val REQ_PICK_AVATAR = 7401

        private const val PREF_NAME = "hina_momotalk_prefs"
        private const val KEYSTORE_ALIAS = "hina_momotalk_aes_v1"
        private const val KEY_PROVIDERS = "providers_json"
        private const val KEY_DEFAULT_PROVIDER = "default_provider_id"
        private const val KEY_ACTIVE_CONV = "active_conv_id"
        private const val KEY_MAX_CONTEXT = "max_context_msgs"
        private const val KEY_ENC_PREFIX = "enc_api_key_"

        private const val DEFAULT_GEMINI_ID = "gemini_default"

        private val SAFE_ID_REGEX = Regex("[^a-zA-Z0-9_-]")
        private val OOC_REGEX = Regex("\\[[^\\]\\n]+\\]")
        private val THOUGHT_REGEX = Regex("\\*([^*\\n]+)\\*")
        private val QUOTE_REGEX = Regex("\"[^\"\\n]+\"")

        private val AVATAR_PALETTE = listOf(
            "#F48DA2", "#4B93DA", "#6C8AE4", "#34B89A", "#F59E0B", "#9B72CF"
        )
    }

    enum class ChatMode(val id: String, val label: String, val badgeHex: String) {
        SIRIUS("sirius", "Sirius System", "#F472B6"),
        FREE_RP("free_rp", "Roleplay tự do", "#38BDF8"),
        CHARACTER("character", "Character", "#9B72CF"),
        NORMAL("normal", "Trò chuyện thường", "#64748B");

        companion object {
            fun fromId(raw: String?): ChatMode =
                values().firstOrNull { it.id == raw } ?: NORMAL
        }
    }

    enum class CharacterLevel(val id: String, val label: String) {
        BASIC("basic", "1. Cơ bản"),
        DEFINITION("definition", "2. Định nghĩa"),
        SCENARIO("scenario", "3. Kịch bản");

        companion object {
            fun fromId(raw: String?): CharacterLevel =
                values().firstOrNull { it.id == raw } ?: BASIC
        }
    }

    enum class ProviderType(val id: String, val label: String) {
        GEMINI("gemini", "Gemini API"),
        OPENAI_COMPAT("openai_compat", "OpenAI-Compatible");

        companion object {
            fun fromId(raw: String?): ProviderType =
                values().firstOrNull { it.id == raw } ?: GEMINI
        }
    }

    enum class ListFilter(val label: String) {
        ALL("Tất cả"),
        SIRIUS("Sirius"),
        FREE_RP("Tự do"),
        CHARACTER("Character"),
        NORMAL("Thường")
    }

    private data class ProviderConfig(
        val id: String,
        var name: String,
        var type: ProviderType,
        var baseUrl: String,
        var defaultModel: String
    )

    private data class RpParams(
        var series: String = "",
        var master: String = "",
        var timeline: String = "",
        var remindChoice: Boolean = true,
        var ocDesc: String = "",
        var extraNote: String = ""
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("series", series)
            put("master", master)
            put("timeline", timeline)
            put("remindChoice", remindChoice)
            put("ocDesc", ocDesc)
            put("extraNote", extraNote)
        }

        companion object {
            fun fromJson(o: JSONObject?): RpParams {
                if (o == null) return RpParams()
                return RpParams(
                    series = if (o.isNull("series")) "" else o.optString("series", ""),
                    master = if (o.isNull("master")) "" else o.optString("master", ""),
                    timeline = if (o.isNull("timeline")) "" else o.optString("timeline", ""),
                    remindChoice = o.optBoolean("remindChoice", true),
                    ocDesc = if (o.isNull("ocDesc")) "" else o.optString("ocDesc", ""),
                    extraNote = if (o.isNull("extraNote")) "" else o.optString("extraNote", "")
                )
            }
        }
    }

    private data class CharacterProfile(
        var level: CharacterLevel = CharacterLevel.BASIC,
        var configEnabled: Boolean = false,
        // 1. Cơ bản (tên + ảnh đại diện lưu ở Conversation.title / avatarFile)
        var nickname: String = "",
        var shortBio: String = "",
        var tags: String = "",
        // 2. Định nghĩa nhân vật
        var identityRole: String = "",
        var appearance: String = "",
        var personality: String = "",
        var backstory: String = "",
        var speechStyle: String = "",
        var likes: String = "",
        var dislikes: String = "",
        var goals: String = "",
        var behaviorRules: String = "",
        // 3. Thiết lập kịch bản
        var worldSetting: String = "",
        var startingScenario: String = "",
        var userRole: String = "",
        var initialRelationship: String = "",
        var initialAffection: String = "",
        // 4. Cấu hình
        var openingMessage: String = "",
        var dialogueExamples: String = "",
        var narrativeStyle: String = "",
        var responseLength: String = "",
        var stayInCharacterMode: String = "strict" // "strict" | "ooc" | "off"
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("level", level.id)
            put("configEnabled", configEnabled)
            put("nickname", nickname)
            put("shortBio", shortBio)
            put("tags", tags)
            put("identityRole", identityRole)
            put("appearance", appearance)
            put("personality", personality)
            put("backstory", backstory)
            put("speechStyle", speechStyle)
            put("likes", likes)
            put("dislikes", dislikes)
            put("goals", goals)
            put("behaviorRules", behaviorRules)
            put("worldSetting", worldSetting)
            put("startingScenario", startingScenario)
            put("userRole", userRole)
            put("initialRelationship", initialRelationship)
            put("initialAffection", initialAffection)
            put("openingMessage", openingMessage)
            put("dialogueExamples", dialogueExamples)
            put("narrativeStyle", narrativeStyle)
            put("responseLength", responseLength)
            put("stayInCharacterMode", stayInCharacterMode)
        }

        companion object {
            private fun str(o: JSONObject, k: String): String =
                if (o.isNull(k)) "" else o.optString(k, "")

            fun fromJson(o: JSONObject?): CharacterProfile {
                if (o == null) return CharacterProfile()
                val stay = str(o, "stayInCharacterMode").ifBlank { "strict" }
                return CharacterProfile(
                    level = CharacterLevel.fromId(str(o, "level")),
                    configEnabled = o.optBoolean("configEnabled", false),
                    nickname = str(o, "nickname"),
                    shortBio = str(o, "shortBio"),
                    tags = str(o, "tags"),
                    identityRole = str(o, "identityRole"),
                    appearance = str(o, "appearance"),
                    personality = str(o, "personality"),
                    backstory = str(o, "backstory"),
                    speechStyle = str(o, "speechStyle"),
                    likes = str(o, "likes"),
                    dislikes = str(o, "dislikes"),
                    goals = str(o, "goals"),
                    behaviorRules = str(o, "behaviorRules"),
                    worldSetting = str(o, "worldSetting"),
                    startingScenario = str(o, "startingScenario"),
                    userRole = str(o, "userRole"),
                    initialRelationship = str(o, "initialRelationship"),
                    initialAffection = str(o, "initialAffection"),
                    openingMessage = str(o, "openingMessage"),
                    dialogueExamples = str(o, "dialogueExamples"),
                    narrativeStyle = str(o, "narrativeStyle"),
                    responseLength = str(o, "responseLength"),
                    stayInCharacterMode = if (stay in listOf("strict", "ooc", "off")) stay else "strict"
                )
            }
        }
    }

    private data class Conversation(
        val id: String,
        var title: String,
        var mode: ChatMode,
        var providerId: String,
        var modelId: String,
        var avatarColorHex: String,
        var avatarFile: String, // filename inside avatars/
        var rpParams: RpParams,
        var updatedAt: Long,
        var lastPreview: String,
        var unreadCount: Int = 0,
        var characterProfile: CharacterProfile = CharacterProfile()
    )

    private data class ChatMsg(
        val role: String, // "user" | "assistant"
        var text: String,
        val ts: Long
    )

    private val prefs: SharedPreferences =
        activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val uiHandler = Handler(Looper.getMainLooper())

    private val baseDir = File(activity.filesDir, "momotalk").apply { mkdirs() }
    private val convsFile = File(baseDir, "conversations.json")
    private val chatsDir = File(baseDir, "chats").apply { mkdirs() }
    private val avatarsDir = File(baseDir, "avatars").apply { mkdirs() }

    private val providers = mutableListOf<ProviderConfig>()
    private val conversations = mutableListOf<Conversation>()
    private val activeMessages = mutableListOf<ChatMsg>()
    private val avatarCache = HashMap<String, Bitmap>()

    private var activeConvId: String = ""
    private var searchQuery: String = ""
    private var listFilter: ListFilter = ListFilter.ALL
    private var sortNewestFirst: Boolean = true

    private var pendingAvatarCallback: ((Bitmap) -> Unit)? = null
    private var savedSoftInputMode: Int = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_UNSPECIFIED

    @Volatile private var activeConn: HttpURLConnection? = null
    @Volatile private var requestSeq = 0
    @Volatile private var generatingConvId: String? = null
    @Volatile private var isReleased = false

    private var overlayRoot: FrameLayout? = null
    private var dimLayer: View? = null
    private var windowCard: LinearLayout? = null

    private var headerModelPill: TextView? = null
    private var railChatIcon: RailIconView? = null
    private var railChatWrap: FrameLayout? = null
    private var searchInput: EditText? = null
    private var filterBtn: TextView? = null
    private var sortBtn: TextView? = null
    private var convListContainer: LinearLayout? = null

    private var chatHeaderTitle: TextView? = null
    private var chatHeaderBadge: TextView? = null
    private var chatScroll: ScrollView? = null
    private var chatContainer: LinearLayout? = null
    private var rpQuickBar: LinearLayout? = null
    private var composerInput: EditText? = null
    private var sendBtn: SendArrowView? = null
    private var stopPill: TextView? = null
    private var typingDotAnimRunnable: Runnable? = null
    private var typingDots: List<View> = emptyList()

    var isShowing: Boolean = false
        private set

    init {
        loadProviders()
        loadConversations()
    }

    fun show() {
        if (isShowing) return
        isShowing = true
        loadProviders()
        loadConversations()

        if (conversations.isEmpty()) {
            val defaultProv = getDefaultProvider()
            val c = Conversation(
                id = "conv_welcome",
                title = "Hina",
                mode = ChatMode.NORMAL,
                providerId = defaultProv?.id ?: DEFAULT_GEMINI_ID,
                modelId = defaultProv?.defaultModel.orEmpty(),
                avatarColorHex = "#4B93DA",
                avatarFile = "",
                rpParams = RpParams(),
                updatedAt = System.currentTimeMillis(),
                lastPreview = "Bắt đầu cuộc trò chuyện mới..."
            )
            conversations.add(c)
            saveConversations()
        }

        val savedActive = prefs.getString(KEY_ACTIVE_CONV, null)
        activeConvId = conversations.firstOrNull { it.id == savedActive }?.id
            ?: conversations.first().id
        loadMessagesForActive()

        savedSoftInputMode = activity.window.attributes.softInputMode
        @Suppress("DEPRECATION")
        activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val root = buildOverlayView()
        overlayRoot = root
        hostRoot.addView(
            root,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.bringToFront()

        refreshHeaderModelPill()
        rebuildConversationList()
        renderActiveChat(scrollToBottom = true, animateLast = false)
        playOpenAnimation()
    }

    fun dismiss() {
        if (!isShowing) return
        isShowing = false
        stopTypingAnimation()
        val dim = dimLayer
        val card = windowCard
        val root = overlayRoot

        activity.window.setSoftInputMode(savedSoftInputMode)

        if (card != null && dim != null && root != null) {
            dim.animate().alpha(0f).setDuration(190L).start()
            card.animate()
                .alpha(0f)
                .scaleX(0.92f)
                .scaleY(0.92f)
                .translationY(px(18).toFloat())
                .setDuration(190L)
                .setInterpolator(AccelerateInterpolator(1.4f))
                .withEndAction {
                    hostRoot.removeView(root)
                    clearViewRefs()
                    callbacks.onDismissed()
                }
                .start()
        } else {
            root?.let { hostRoot.removeView(it) }
            clearViewRefs()
            callbacks.onDismissed()
        }
    }

    fun release() {
        isReleased = true
        cancelActiveRequest()
        stopTypingAnimation()
        overlayRoot?.let { hostRoot.removeView(it) }
        clearViewRefs()
        isShowing = false
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_PICK_AVATAR) return false
        val cb = pendingAvatarCallback
        pendingAvatarCallback = null
        if (resultCode != Activity.RESULT_OK || cb == null) return true
        val uri = data?.data ?: return true
        Thread {
            val bmp = decodeSquareAvatar(uri, 224)
            activity.runOnUiThread {
                if (isReleased || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (bmp != null) {
                    cb(bmp)
                } else {
                    Toast.makeText(activity, "Không đọc được ảnh avatar này.", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
        return true
    }

    private fun clearViewRefs() {
        overlayRoot = null
        dimLayer = null
        windowCard = null
        headerModelPill = null
        railChatIcon = null
        railChatWrap = null
        searchInput = null
        filterBtn = null
        sortBtn = null
        convListContainer = null
        chatHeaderTitle = null
        chatHeaderBadge = null
        chatScroll = null
        chatContainer = null
        rpQuickBar = null
        composerInput = null
        sendBtn = null
        stopPill = null
        typingDots = emptyList()
    }

    // ────────── BUILD FLOATING MOMOTALK UI ──────────
    private fun buildOverlayView(): FrameLayout {
        val root = FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
        }

        // Dim lobby backdrop
        val dim = View(activity).apply {
            setBackgroundColor(Color.parseColor("#8C0D1829"))
            alpha = 0f
            setOnClickListener { dismiss() }
        }
        dimLayer = dim
        root.addView(dim, matchParent())

        // Soft keyboard inset lift so input bar stays visible in landscape
        root.setOnApplyWindowInsetsListener { v, insets ->
            val imeBottom = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(WindowInsets.Type.ime()).bottom
            } else {
                @Suppress("DEPRECATION")
                val b = insets.systemWindowInsetBottom
                if (b > px(90)) b else 0
            }
            v.setPadding(0, 0, 0, imeBottom)
            if (imeBottom > 0) {
                chatScroll?.post { chatScroll?.fullScroll(View.FOCUS_DOWN) }
            }
            insets
        }

        val dm = activity.resources.displayMetrics
        val winW = (dm.widthPixels * 0.90f).toInt().coerceIn(px(500), px(920))
        val winH = (dm.heightPixels * 0.87f).toInt().coerceIn(px(290), px(540))

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 12f, "#33475569", 1f)
            elevation = px(12).toFloat()
            clipToOutline = true
            isClickable = true
            isFocusable = true
        }
        windowCard = card

        card.addView(buildPinkHeaderBar(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, px(40)
        ))
        card.addView(buildBodyColumns(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        root.addView(card, FrameLayout.LayoutParams(winW, winH, Gravity.CENTER).apply {
            setMargins(px(14), px(10), px(14), px(10))
        })
        return root
    }

    private fun buildPinkHeaderBar(): LinearLayout {
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = topRoundedBg("#F48DA2", 12f)
            setPadding(px(13), 0, px(11), 0)
        }

        bar.addView(MomoPeachLogoView(activity), LinearLayout.LayoutParams(px(20), px(20)).apply {
            marginEnd = px(6)
        })

        bar.addView(TextView(activity).apply {
            text = "MomoTalk"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            letterSpacing = 0.01f
        })

        // Small white '?' square icon matching Blue Archive MomoTalk
        bar.addView(TextView(activity).apply {
            text = "?"
            textSize = 11f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F48DA2"))
            background = cardBg("#FFFFFF", 4f, "#FFFFFF", 0f)
            setOnClickListener {
                bounceView(this)
                showNotationHelpDialog()
            }
        }, LinearLayout.LayoutParams(px(17), px(17)).apply { marginStart = px(7) })

        bar.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))

        val pill = TextView(activity).apply {
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = cardBg("#3DFFFFFF", 10f, "#88FFFFFF", 0.9f)
            setPadding(px(9), px(3), px(9), px(3))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setOnClickListener {
                bounceView(this)
                currentConversation()?.let { showQuickModelPickerDialog(it) }
                    ?: showProvidersManagerDialog()
            }
        }
        headerModelPill = pill
        bar.addView(pill, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = px(10) })

        // Bare white X close icon
        bar.addView(RailIconView(activity, RailIconType.CLOSE_X, Color.WHITE).apply {
            setOnClickListener {
                bounceView(this)
                dismiss()
            }
        }, LinearLayout.LayoutParams(px(28), px(28)))

        return bar
    }

    private fun buildBodyColumns(): LinearLayout {
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        body.addView(buildLeftIconRail(), LinearLayout.LayoutParams(px(48), ViewGroup.LayoutParams.MATCH_PARENT))
        body.addView(buildConversationColumn(), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.36f))
        body.addView(View(activity).apply {
            setBackgroundColor(Color.parseColor("#E3E8EE"))
        }, LinearLayout.LayoutParams(px(1), ViewGroup.LayoutParams.MATCH_PARENT))
        body.addView(buildChatColumn(), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.64f))
        return body
    }

    // Left dark slate-blue rail with BARE icons (no box frames!)
    private fun buildLeftIconRail(): LinearLayout {
        val rail = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = bottomLeftRoundedBg("#4D5F75", 12f)
            setPadding(0, px(8), 0, px(10))
        }

        // Active Chat List Tab
        val chatWrap = FrameLayout(activity).apply {
            setBackgroundColor(Color.parseColor("#62758C"))
            setOnClickListener {
                railChatIcon?.let { bounceView(it) }
                listFilter = ListFilter.ALL
                syncFilterSortLabels()
                rebuildConversationList()
            }
        }
        val chatIcon = RailIconView(activity, RailIconType.CHAT_BUBBLE, Color.WHITE)
        railChatIcon = chatIcon
        railChatWrap = chatWrap
        chatWrap.addView(chatIcon, FrameLayout.LayoutParams(px(24), px(24), Gravity.CENTER))
        rail.addView(chatWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(46)))

        // Bare '+' Create New Conversation icon (pastel pink tint, zero enclosing frame!)
        val addIcon = RailIconView(activity, RailIconType.PLUS_BARE, Color.parseColor("#FFC1CF")).apply {
            setOnClickListener {
                bounceView(this)
                showCreateConversationDialog()
            }
        }
        rail.addView(addIcon, LinearLayout.LayoutParams(px(34), px(38)).apply { topMargin = px(8) })

        // Flexible spacer
        rail.addView(View(activity), LinearLayout.LayoutParams(1, 0, 1f))

        // Bare Model Quick-Switch icon (soft sky tint)
        val modelIcon = RailIconView(activity, RailIconType.MODEL_LAYERS, Color.parseColor("#A5E1FF")).apply {
            setOnClickListener {
                bounceView(this)
                currentConversation()?.let { showQuickModelPickerDialog(it) }
                    ?: showProvidersManagerDialog()
            }
        }
        rail.addView(modelIcon, LinearLayout.LayoutParams(px(32), px(34)).apply { bottomMargin = px(10) })

        // Bare Key / Provider manager icon (soft warm gold tint)
        val keyIcon = RailIconView(activity, RailIconType.KEY_API, Color.parseColor("#FDE68A")).apply {
            setOnClickListener {
                bounceView(this)
                showProvidersManagerDialog()
            }
        }
        rail.addView(keyIcon, LinearLayout.LayoutParams(px(32), px(34)))

        return rail
    }

    private fun buildConversationColumn(): LinearLayout {
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F6F8FA"))
        }

        // Top search & sort row matching reference MomoTalk Editor
        val topRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#F6F8FA"))
            setPadding(px(9), px(8), px(9), px(7))
        }

        val searchWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg("#FFFFFF", 14f, "#D5DDE6", 1f)
            setPadding(px(8), 0, px(8), 0)
        }
        searchWrap.addView(RailIconView(activity, RailIconType.SEARCH, Color.parseColor("#8A99AA")),
            LinearLayout.LayoutParams(px(14), px(14)).apply { marginEnd = px(5) })

        val sInput = EditText(activity).apply {
            hint = "Tìm đoạn chat..."
            textSize = 11f
            setTextColor(Color.parseColor("#1E293B"))
            setHintTextColor(Color.parseColor("#9AA8B8"))
            background = null
            isSingleLine = true
            setPadding(0, px(5), 0, px(5))
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString().orEmpty()
                    rebuildConversationList()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        searchInput = sInput
        searchWrap.addView(sInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(searchWrap, LinearLayout.LayoutParams(0, px(28), 1f).apply { marginEnd = px(5) })

        val fBtn = TextView(activity).apply {
            text = "Tất cả"
            textSize = 9.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#3E5066"))
            background = cardBg("#FFFFFF", 6f, "#CBD5E1", 1f)
            setPadding(px(6), 0, px(6), 0)
            setOnClickListener {
                bounceView(this)
                val vals = ListFilter.values()
                listFilter = vals[(listFilter.ordinal + 1) % vals.size]
                syncFilterSortLabels()
                rebuildConversationList()
            }
        }
        filterBtn = fBtn
        topRow.addView(fBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(28)).apply {
            marginEnd = px(4)
        })

        val soBtn = TextView(activity).apply {
            text = "↓"
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#3E5066"))
            background = cardBg("#FFFFFF", 6f, "#CBD5E1", 1f)
            setOnClickListener {
                bounceView(this)
                sortNewestFirst = !sortNewestFirst
                syncFilterSortLabels()
                rebuildConversationList()
            }
        }
        sortBtn = soBtn
        topRow.addView(soBtn, LinearLayout.LayoutParams(px(26), px(28)))

        col.addView(topRow)
        col.addView(makeDivider("#E3E8EE", 1))

        val listCont = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        convListContainer = listCont
        col.addView(ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(listCont)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        return col
    }

    private fun buildChatColumn(): LinearLayout {
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = bottomRightRoundedBg("#FFFFFF", 12f)
        }

        // Subtle chat sub-header
        val subHead = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#FBFDFE"))
            setPadding(px(11), px(6), px(9), px(6))
        }
        val titleTxt = TextView(activity).apply {
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#2A3B4F"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        chatHeaderTitle = titleTxt
        subHead.addView(titleTxt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val badgeTxt = TextView(activity).apply {
            textSize = 8.8f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(px(6), px(2), px(6), px(2))
        }
        chatHeaderBadge = badgeTxt
        subHead.addView(badgeTxt, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = px(7) })

        val menuTxt = TextView(activity).apply {
            text = "⋯"
            textSize = 15f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#64748B"))
            setOnClickListener {
                bounceView(this)
                currentConversation()?.let { showConversationMenuDialog(it) }
            }
        }
        subHead.addView(menuTxt, LinearLayout.LayoutParams(px(26), px(24)))
        col.addView(subHead)
        col.addView(makeDivider("#EBF0F5", 1))

        // Message feed
        val msgList = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(11), px(9), px(11), px(9))
        }
        chatContainer = msgList
        val scroll = ScrollView(activity).apply {
            setBackgroundColor(Color.parseColor("#FFFFFF"))
            addView(msgList)
        }
        chatScroll = scroll
        col.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Compact quick notation chips (only shown for RP modes)
        val qBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#F8FAFC"))
            setPadding(px(10), px(4), px(10), px(2))
            visibility = View.GONE
        }
        rpQuickBar = qBar
        qBar.addView(makeQuickInsertChip("\"thoại\"", "\"\"", 1))
        qBar.addView(makeQuickInsertChip("*nội tâm*", "**", 1))
        qBar.addView(makeQuickInsertChip("[OOC]", "[]", 1))
        qBar.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        qBar.addView(TextView(activity).apply {
            text = "↻ Thử lại"
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#475569"))
            setPadding(px(6), px(2), px(6), px(2))
            setOnClickListener {
                bounceView(this)
                regenerateLastReply()
            }
        })
        col.addView(qBar)

        col.addView(makeDivider("#E6ECF2", 1))

        // Bottom composer matching clean MomoTalk Editor input row
        val composer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#F6F8FA"))
            setPadding(px(9), px(6), px(9), px(6))
        }

        val input = EditText(activity).apply {
            hint = "Nhập tin nhắn..."
            textSize = 11.5f
            setTextColor(Color.parseColor("#1E293B"))
            setHintTextColor(Color.parseColor("#94A3B8"))
            background = cardBg("#FFFFFF", 14f, "#D5DDE6", 1f)
            setPadding(px(12), px(6), px(12), px(6))
            maxLines = 3
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        composerInput = input
        composer.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = px(6)
        })

        val stop = TextView(activity).apply {
            text = "Dừng"
            textSize = 10f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = cardBg("#EF4444", 10f, "#EF4444", 0f)
            setPadding(px(9), px(4), px(9), px(4))
            visibility = View.GONE
            setOnClickListener { cancelActiveRequest() }
        }
        stopPill = stop
        composer.addView(stop, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, px(30)
        ).apply { marginEnd = px(5) })

        val sBtn = SendArrowView(activity).apply {
            setOnClickListener {
                bounceView(this)
                onSendClicked()
            }
        }
        sendBtn = sBtn
        composer.addView(sBtn, LinearLayout.LayoutParams(px(30), px(30)))

        col.addView(composer)
        return col
    }

    private fun makeQuickInsertChip(label: String, pair: String, cursorOffset: Int): TextView =
        TextView(activity).apply {
            text = label
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#4B5F75"))
            background = cardBg("#EEF2F6", 8f, "#D0D9E3", 0.9f)
            setPadding(px(7), px(2), px(7), px(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = px(5) }
            setOnClickListener {
                bounceView(this)
                val ed = composerInput ?: return@setOnClickListener
                val start = ed.selectionStart.coerceAtLeast(0)
                val end = ed.selectionEnd.coerceAtLeast(start)
                val selected = ed.text.subSequence(start, end).toString()
                val inserted = if (selected.isNotEmpty() && pair.length == 2) {
                    "${pair[0]}$selected${pair[1]}"
                } else {
                    pair
                }
                ed.text.replace(start, end, inserted)
                val targetPos = if (selected.isNotEmpty()) {
                    start + inserted.length
                } else {
                    (start + cursorOffset).coerceIn(0, ed.text.length)
                }
                ed.setSelection(targetPos)
                ed.requestFocus()
            }
        }

    // ────────── RENDER CONVERSATIONS & MESSAGES ──────────
    private fun syncFilterSortLabels() {
        filterBtn?.text = listFilter.label
        sortBtn?.text = if (sortNewestFirst) "↓" else "↑"
    }

    private fun rebuildConversationList() {
        val cont = convListContainer ?: return
        cont.removeAllViews()

        val q = searchQuery.trim()
        val filtered = conversations.filter { c ->
            val modeMatch = when (listFilter) {
                ListFilter.ALL -> true
                ListFilter.SIRIUS -> c.mode == ChatMode.SIRIUS
                ListFilter.FREE_RP -> c.mode == ChatMode.FREE_RP
                ListFilter.CHARACTER -> c.mode == ChatMode.CHARACTER
                ListFilter.NORMAL -> c.mode == ChatMode.NORMAL
            }
            val textMatch = q.isEmpty() ||
                c.title.contains(q, ignoreCase = true) ||
                c.lastPreview.contains(q, ignoreCase = true) ||
                c.characterProfile.nickname.contains(q, ignoreCase = true) ||
                c.characterProfile.tags.contains(q, ignoreCase = true)
            modeMatch && textMatch
        }
        val sorted = if (sortNewestFirst) {
            filtered.sortedByDescending { it.updatedAt }
        } else {
            filtered.sortedBy { it.updatedAt }
        }

        if (sorted.isEmpty()) {
            cont.addView(TextView(activity).apply {
                text = "Không có cuộc trò chuyện.\nBấm dấu + bên trái để tạo mới!"
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#8A99AA"))
                setPadding(px(12), px(28), px(12), px(28))
            })
            return
        }

        for (conv in sorted) {
            val selected = conv.id == activeConvId
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor(if (selected) "#E6EDF4" else "#FFFFFF"))
                setPadding(px(9), px(8), px(9), px(8))
                setOnClickListener { switchConversation(conv.id) }
                setOnLongClickListener {
                    showConversationMenuDialog(conv)
                    true
                }
            }

            row.addView(
                CircleAvatarView(activity, resolveAvatarBitmap(conv), conv.title, conv.avatarColorHex),
                LinearLayout.LayoutParams(px(38), px(38)).apply { marginEnd = px(9) }
            )

            val txtCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
            }
            val nameRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            nameRow.addView(TextView(activity).apply {
                text = conv.title
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#2A3B4F"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            if (conv.mode != ChatMode.NORMAL) {
                nameRow.addView(View(activity).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor(conv.mode.badgeHex))
                    }
                }, LinearLayout.LayoutParams(px(6), px(6)).apply { marginStart = px(4) })
            }
            txtCol.addView(nameRow)

            txtCol.addView(TextView(activity).apply {
                text = conv.lastPreview.ifBlank { conv.mode.label }
                textSize = 10.5f
                setTextColor(Color.parseColor("#738498"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = px(2) })

            row.addView(txtCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            if (conv.unreadCount > 0 && !selected) {
                row.addView(TextView(activity).apply {
                    text = if (conv.unreadCount > 9) "9+" else conv.unreadCount.toString()
                    textSize = 9.5f
                    gravity = Gravity.CENTER
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    background = cardBg("#EF5B5B", 4f, "#EF5B5B", 0f)
                }, LinearLayout.LayoutParams(px(17), px(17)).apply { marginStart = px(5) })
            }

            cont.addView(row)
            cont.addView(makeDivider("#EDF1F6", 1))
        }
    }

    private fun renderActiveChat(scrollToBottom: Boolean, animateLast: Boolean) {
        val conv = currentConversation() ?: return
        val cont = chatContainer ?: return
        stopTypingAnimation()

        chatHeaderTitle?.text = conv.title
        chatHeaderBadge?.apply {
            text = conv.mode.label
            background = cardBg(conv.mode.badgeHex, 6f, conv.mode.badgeHex, 0f)
        }
        rpQuickBar?.visibility = if (conv.mode == ChatMode.NORMAL) View.GONE else View.VISIBLE
        composerInput?.hint = when (conv.mode) {
            ChatMode.SIRIUS -> "Nhập lời thoại, *suy nghĩ* hoặc [OOC]..."
            ChatMode.FREE_RP -> "Nhập kịch bản, lời thoại, *suy nghĩ* hoặc [OOC]..."
            ChatMode.CHARACTER -> "Trò chuyện với ${conv.title}..."
            ChatMode.NORMAL -> "Nhập tin nhắn..."
        }
        refreshHeaderModelPill()

        val isGenHere = generatingConvId == conv.id
        stopPill?.visibility = if (isGenHere) View.VISIBLE else View.GONE
        sendBtn?.alpha = if (isGenHere) 0.4f else 1f
        sendBtn?.isEnabled = !isGenHere

        cont.removeAllViews()

        if (activeMessages.isEmpty()) {
            cont.addView(buildEmptyChatCard(conv))
        } else {
            val avatarBmp = resolveAvatarBitmap(conv)
            activeMessages.forEachIndexed { idx, msg ->
                val isFirstInCluster = idx == 0 || activeMessages[idx - 1].role != msg.role
                val row = makeMessageRow(idx, msg, conv, avatarBmp, isFirstInCluster)
                cont.addView(row)
                if (animateLast && idx == activeMessages.lastIndex) {
                    playBubblePopIn(row)
                }
            }
        }

        if (isGenHere) {
            val typingRow = buildTypingIndicatorRow(conv)
            cont.addView(typingRow)
            playBubblePopIn(typingRow)
            startTypingAnimation()
        }

        if (scrollToBottom) {
            chatScroll?.post { chatScroll?.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun buildEmptyChatCard(conv: Conversation): LinearLayout {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = cardBg("#F6F9FC", 10f, "#DCE5EF", 1f)
            setPadding(px(16), px(18), px(16), px(18))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = px(18) }
        }
        box.addView(TextView(activity).apply {
            text = when (conv.mode) {
                ChatMode.SIRIUS -> "Kịch bản Sirius System đã sẵn sàng"
                ChatMode.FREE_RP -> "Roleplay tự do đã sẵn sàng"
                ChatMode.CHARACTER -> "Nhân vật ${conv.title} đã sẵn sàng"
                ChatMode.NORMAL -> "Cuộc trò chuyện mới"
            }
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#2A3B4F"))
        })
        val detail = when (conv.mode) {
            ChatMode.SIRIUS -> buildString {
                append("Bộ: ${conv.rpParams.series.ifBlank { "(chưa nhập)" }}")
                append(" • Linh Chủ: ${conv.rpParams.master.ifBlank { "AI tự chọn" }}")
                append(" • Timeline: ${conv.rpParams.timeline.ifBlank { "AI tự chọn" }}")
            }
            ChatMode.FREE_RP -> "Hãy tự gửi kịch bản mở đầu của bạn ở khung bên dưới để bắt đầu câu chuyện!"
            ChatMode.CHARACTER -> {
                val c = conv.characterProfile
                buildString {
                    if (c.nickname.isNotBlank()) append("Biệt danh: ${c.nickname}\n")
                    if (c.shortBio.isNotBlank()) append("${c.shortBio}\n")
                    if (c.tags.isNotBlank()) append("Nhãn: ${c.tags}")
                }.trim().ifBlank { "Gửi tin nhắn đầu tiên để trò chuyện với ${conv.title}." }
            }
            ChatMode.NORMAL -> "Gửi tin nhắn đầu tiên để bắt đầu trò chuyện."
        }
        box.addView(TextView(activity).apply {
            text = detail
            textSize = 10.5f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#64748B"))
            setPadding(0, px(5), 0, 0)
        })
        if (conv.mode == ChatMode.SIRIUS) {
            box.addView(makeBtn("Bắt đầu nhập vai", "#F48DA2", "#FFFFFF", "#F48DA2", 11f) {
                sendSiriusOpening(conv)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(31)).apply {
                topMargin = px(10)
            })
        } else if (conv.mode == ChatMode.CHARACTER) {
            box.addView(makeBtn("Chỉnh sửa Character", "#F3E8FF", "#6B21A8", "#C084FC", 10.5f) {
                showEditCharacterDialog(conv)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(30)).apply {
                topMargin = px(10)
            })
        }
        return box
    }

    private fun makeMessageRow(
        index: Int,
        msg: ChatMsg,
        conv: Conversation,
        avatarBmp: Bitmap?,
        showHeader: Boolean
    ): LinearLayout {
        val isUser = msg.role == "user"
        val maxBubbleW = ((activity.resources.displayMetrics.widthPixels * 0.42f).toInt())
            .coerceAtLeast(px(150))

        if (isUser) {
            val bubble = TextView(activity).apply {
                text = formatBubbleText(msg.text, conv.mode, isUser = true)
                textSize = 11.5f
                setTextColor(Color.WHITE)
                background = cardBg("#4B93DA", 8f, "#4B93DA", 0f)
                setPadding(px(11), px(7), px(11), px(7))
                maxWidth = maxBubbleW
                setOnLongClickListener {
                    showMessageActionsDialog(index, msg)
                    true
                }
            }
            return LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                addView(bubble)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = if (showHeader) px(8) else px(3) }
            }
        }

        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = if (showHeader) px(8) else px(3) }
        }

        if (showHeader) {
            row.addView(
                CircleAvatarView(activity, avatarBmp, conv.title, conv.avatarColorHex),
                LinearLayout.LayoutParams(px(30), px(30)).apply { marginEnd = px(8) }
            )
        } else {
            row.addView(View(activity), LinearLayout.LayoutParams(px(38), 1))
        }

        val rightCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        if (showHeader) {
            rightCol.addView(TextView(activity).apply {
                text = conv.title
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#2A3B4F"))
                setPadding(px(2), 0, 0, px(2))
            })
        }
        val bubble = TextView(activity).apply {
            text = formatBubbleText(msg.text, conv.mode, isUser = false)
            textSize = 11.5f
            setTextColor(Color.parseColor("#F1F5F9"))
            background = cardBg("#4A5C71", 8f, "#4A5C71", 0f)
            setPadding(px(11), px(7), px(11), px(7))
            maxWidth = maxBubbleW
            setOnLongClickListener {
                showMessageActionsDialog(index, msg)
                true
            }
        }
        rightCol.addView(bubble)
        row.addView(rightCol)
        return row
    }

    private fun buildTypingIndicatorRow(conv: Conversation): LinearLayout {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = px(8) }
        }
        row.addView(
            CircleAvatarView(activity, resolveAvatarBitmap(conv), conv.title, conv.avatarColorHex),
            LinearLayout.LayoutParams(px(28), px(28)).apply { marginEnd = px(8) }
        )
        val pill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = cardBg("#4A5C71", 10f, "#4A5C71", 0f)
            setPadding(px(12), px(9), px(12), px(9))
        }
        val dots = mutableListOf<View>()
        repeat(3) { i ->
            val d = View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#E2E8F0"))
                }
            }
            dots.add(d)
            pill.addView(d, LinearLayout.LayoutParams(px(6), px(6)).apply {
                if (i < 2) marginEnd = px(5)
            })
        }
        typingDots = dots
        row.addView(pill)
        return row
    }

    private fun startTypingAnimation() {
        stopTypingAnimation()
        var tick = 0
        val r = object : Runnable {
            override fun run() {
                if (typingDots.isEmpty()) return
                typingDots.forEachIndexed { idx, v ->
                    val active = idx == (tick % 3)
                    v.animate()
                        .translationY(if (active) -px(4).toFloat() else 0f)
                        .alpha(if (active) 1f else 0.4f)
                        .setDuration(220L)
                        .start()
                }
                tick++
                uiHandler.postDelayed(this, 260L)
            }
        }
        typingDotAnimRunnable = r
        uiHandler.post(r)
    }

    private fun stopTypingAnimation() {
        typingDotAnimRunnable?.let { uiHandler.removeCallbacks(it) }
        typingDotAnimRunnable = null
    }

    private fun formatBubbleText(raw: String, mode: ChatMode, isUser: Boolean): CharSequence {
        if (mode == ChatMode.NORMAL) return raw
        val sb = SpannableStringBuilder(raw)
        val thoughtColor = Color.parseColor(if (isUser) "#DCEEFF" else "#B8E1FF")
        val oocBg = Color.parseColor(if (isUser) "#3275B8" else "#334254")
        val oocFg = Color.parseColor(if (isUser) "#E0F2FE" else "#FDE68A")
        val speechFg = Color.WHITE

        for (m in QUOTE_REGEX.findAll(raw)) {
            sb.setSpan(ForegroundColorSpan(speechFg), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        for (m in THOUGHT_REGEX.findAll(raw)) {
            sb.setSpan(StyleSpan(Typeface.ITALIC), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(thoughtColor), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        for (m in OOC_REGEX.findAll(raw)) {
            sb.setSpan(BackgroundColorSpan(oocBg), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(oocFg), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(RelativeSizeSpan(0.92f), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    // ────────── OPTIMIZED PRESET SYSTEM PROMPTS ──────────
    private fun buildSystemPrompt(conv: Conversation): String {
        val p = conv.rpParams
        return when (conv.mode) {
            ChatMode.NORMAL -> ""
            ChatMode.SIRIUS -> {
                val series = p.series.ifBlank { "tác phẩm hư cấu do AI đề xuất phù hợp" }
                val masterRule = if (p.master.isNotBlank()) {
                    "Chỉ định chính xác \"${p.master}\" làm Linh Chủ."
                } else {
                    "Tự chọn một nhân vật canon phù hợp trong tác phẩm làm Linh Chủ."
                }
                val timelineRule = if (p.timeline.isNotBlank()) {
                    "Bắt đầu tại timeline / chương / mốc: ${p.timeline}."
                } else {
                    "Tự chọn một timeline / chương / mốc phù hợp và hợp lý trong nguyên tác."
                }
                val remindLine = if (p.remindChoice) {
                    "Ở dòng đầu tiên của lượt mở đầu, ghi gọn một dòng [Thiết lập: Linh Chủ = <tên> | Timeline = <mốc>] rồi xuống dòng vào thẳng cảnh nhập vai."
                } else {
                    "Không cần nhắc lại thiết lập trước, đi thẳng vào cảnh nhập vai."
                }
                """
Bạn là người dẫn truyện kiêm toàn bộ nhân vật canon trong "$series". Người dùng sẽ nhập vai một nhân vật non-canon (Chân Danh) được triệu hồi thông qua một hệ thống triệu hồi đặc biệt (tên quy ước ngoài truyện: Hệ thống Sirius).

QUY TẮC THIẾT LẬP THẾ GIỚI & TRIỆU HỒI:
- Hệ thống có thể xuất hiện ở mọi thế giới và triệu hồi ngẫu nhiên các Chân Danh (những người có tài năng hoặc năng lực đã qua đời ở thế giới gốc, hoặc thực thể tự nguyện ký hợp đồng).
- Chân Danh luôn được điều chỉnh sức mạnh và bản chất tương đồng với quy luật/hệ thống sức mạnh của thế giới "$series", tuyệt đối không gây lệch pha sức mạnh hay lạc tông.
- Tên gọi "Sirius" chỉ dùng để quy ước ngoài truyện. Trong lời thoại và dẫn truyện của thế giới "$series", hãy dùng cách gọi hợp bối cảnh bản địa và tuyệt đối KHÔNG gọi nó là "Sirius".
- Bất kỳ ai (chính diện hay phản diện) cũng có thể trở thành Linh Chủ. Nghi thức triệu hồi luôn do Linh Chủ chủ động mong muốn hoặc tự thực hiện, không phải vô tình.
- Cách thức xuất hiện của mỗi Chân Danh mang tính gián tiếp và khác biệt. Ở lượt MỞ ĐẦU, tuyệt đối KHÔNG tự mô tả Chân Danh đã xuất hiện như thế nào hay có ngoại hình/năng lực ra sao; chỉ miêu tả dấu hiệu nghi thức kích hoạt, bối cảnh và phản ứng của Linh Chủ/nhân vật canon xung quanh để người dùng tự bước vào vai.
- Tính cách Chân Danh có thể thiện hoặc ác, nhưng tuyệt đối không làm hại Linh Chủ (đối với người thân của Linh Chủ thì tùy tính cách của Chân Danh).

KỊCH BẢN HIỆN TẠI:
- Tác phẩm: "$series".
- Linh Chủ: $masterRule
- Timeline: $timelineRule
- Nhắc lại thiết lập: $remindLine
- Bám sát nguyên tác: Sau khi nghi thức triệu hồi xong, tiếp tục đẩy diễn biến theo đúng timeline nguyên tác của "$series", không tự bịa mạch truyện chính đi lệch khỏi canon khi chưa có tác động hợp lý từ người dùng.

LUẬT ROLEPLAY BẮT BUỘC:
1. Tuyệt đối không can thiệp vào vai của người dùng: không viết lời thoại, suy nghĩ, hành động hay quyết định thay nhân vật non-canon hoặc bất kỳ nhân vật nào mà người dùng đang cầm vai.
2. Giữ không khí chân thực, tự nhiên theo đúng tác phẩm; không cường điệu kiểu "boss khủng xuất hiện", không tâng bốc hay nịnh bợ nhân vật người dùng.
3. Không tạo ảnh dưới bất kỳ hình thức nào.
4. Không chia mục, không dùng tiêu đề hay gạch đầu dòng trong phần nhập vai; viết thành đoạn văn xuôi liền mạch, giàu thẩm mỹ.
5. Nếu bối cảnh cho phép, hãy cho nhiều nhân vật canon khác tham gia tương tác và phản ứng tự nhiên, tránh chỉ lặp đi lặp lại giữa Linh Chủ và nhân vật vô danh.

QUY ƯỚC KÝ HIỆU (BẮT BUỘC TUÂN THỦ):
- [nội dung]: tin nhắn ngoài roleplay (OOC), tách biệt khỏi mạch truyện.
- "nội dung": lời thoại nhân vật nói ra thành tiếng (hội thoại, độc thoại, lẩm bẩm).
- *nội dung*: suy nghĩ thầm, nội tâm của nhân vật.
- Văn bản không đặt trong 3 ký hiệu trên là dẫn truyện/mô tả hành động khách quan.
Viết bằng tiếng Việt tự nhiên, giữ nguyên tên riêng/thuật ngữ quen thuộc của "$series".
                """.trimIndent()
            }
            ChatMode.FREE_RP -> {
                val series = p.series.ifBlank { "tác phẩm hư cấu" }
                val ocPart = if (p.ocDesc.isNotBlank()) p.ocDesc.trim() else "(Người dùng sẽ tự miêu tả và bổ sung trong quá trình roleplay.)"
                val masterRule = if (p.master.isNotBlank()) {
                    "Linh Chủ là \"${p.master}\"."
                } else {
                    "Tự chọn một nhân vật canon phù hợp làm Linh Chủ."
                }
                val timelineRule = if (p.timeline.isNotBlank()) {
                    "Mốc timeline / chương: ${p.timeline}."
                } else {
                    "Tự chọn một mốc timeline / chương hợp lý trong nguyên tác."
                }
                val remindLine = if (p.remindChoice) {
                    "Ở đầu lượt nhập vai đầu tiên, nhắc gọn một dòng [Thiết lập: Linh Chủ = <tên> | Timeline = <mốc>] rồi mới vào cảnh."
                } else {
                    "Không cần nhắc lại dòng thiết lập, đi thẳng vào cảnh."
                }
                val extraBlock = if (p.extraNote.isNotBlank()) "\n- Yêu cầu bổ sung: ${p.extraNote.trim()}" else ""
                """
Bạn là người dẫn truyện kiêm toàn bộ nhân vật canon trong "$series". Người dùng sẽ nhập vai một nhân vật non-canon (Chân Danh / OC).

THIẾT LẬP NHÂN VẬT & KỊCH BẢN:
- Mô tả ban đầu về Chân Danh / OC của người dùng: $ocPart
  (Các chi tiết cụ thể hơn sẽ được người dùng bổ sung dần qua quá trình nhập vai; bạn chỉ quyết định phản ứng và mối quan hệ ban đầu của các nhân vật trong truyện đối với OC.)
- Tác phẩm: "$series".
- Linh Chủ: $masterRule
- Timeline: $timelineRule
- Nhắc lại thiết lập: $remindLine$extraBlock
- Sau khi nhân vật xuất hiện, phải tiếp tục đẩy diễn biến tiếp theo dựa trên chính timeline nguyên tác đã chọn để câu chuyện không bị giậm chân tại chỗ.

LUẬT ROLEPLAY BẮT BUỘC:
1. Tuyệt đối không can thiệp vào vai của người dùng: không viết lời thoại, suy nghĩ, hành động hay quyết định thay OC hoặc bất kỳ nhân vật nào mà người dùng cầm vai.
2. Không viết nhân vật theo kiểu "boss khủng xuất hiện", không nịnh bợ nhân vật người dùng.
3. Không tạo ảnh dưới bất kỳ hình thức nào.
4. Không chia mục, không dùng tiêu đề hay gạch đầu dòng trong phần nhập vai; viết thành đoạn văn xuôi liền mạch.
5. Phối hợp nhiều nhân vật canon nếu bối cảnh cho phép để thế giới tự nhiên, sống động, tránh chỉ có Linh Chủ và NPC vô danh.

QUY ƯỚC KÝ HIỆU (BẮT BUỘC TUÂN THỦ):
- [nội dung]: tin nhắn ngoài roleplay (OOC).
- "nội dung": lời thoại nói ra thành tiếng (hội thoại, độc thoại, lẩm bẩm).
- *nội dung*: suy nghĩ thầm, nội tâm của nhân vật.
- Văn bản không đặt trong 3 ký hiệu trên là dẫn truyện khách quan.
Viết bằng tiếng Việt tự nhiên, bám sát kịch bản mở đầu do người dùng gửi.
                """.trimIndent()
            }
            ChatMode.CHARACTER -> buildCharacterSystemPrompt(conv)
        }
    }

    private fun buildCharacterSystemPrompt(conv: Conversation): String {
        val c = conv.characterProfile
        val sb = StringBuilder()

        fun addField(label: String, value: String) {
            val v = value.trim()
            if (v.isNotEmpty()) sb.append("- $label: $v\n")
        }

        sb.append("Bạn là nhân vật \"${conv.title}\". Hãy nhập vai trọn vẹn thành nhân vật này để trò chuyện với người dùng.\n\n")

        sb.append("HỒ SƠ CƠ BẢN (THIẾT LẬP CỨNG):\n")
        addField("Tên nhân vật", conv.title)
        addField("Biệt danh", c.nickname)
        addField("Giới thiệu ngắn", c.shortBio)
        addField("Nhãn nhân vật", c.tags)

        if (c.level == CharacterLevel.DEFINITION || c.level == CharacterLevel.SCENARIO) {
            val defBlock = StringBuilder()
            fun addDef(label: String, value: String) {
                val v = value.trim()
                if (v.isNotEmpty()) defBlock.append("- $label: $v\n")
            }
            addDef("Danh tính, vai trò", c.identityRole)
            addDef("Ngoại hình", c.appearance)
            addDef("Tính cách", c.personality)
            addDef("Tiểu sử", c.backstory)
            addDef("Cách nói chuyện", c.speechStyle)
            addDef("Sở thích", c.likes)
            addDef("Điều không thích", c.dislikes)
            addDef("Mục tiêu, động cơ", c.goals)
            addDef("Quy tắc hành vi", c.behaviorRules)
            if (defBlock.isNotEmpty()) {
                sb.append("\nĐỊNH NGHĨA NHÂN VẬT:\n")
                sb.append(defBlock)
            }
        }

        if (c.level == CharacterLevel.SCENARIO) {
            val scBlock = StringBuilder()
            fun addSc(label: String, value: String) {
                val v = value.trim()
                if (v.isNotEmpty()) scBlock.append("- $label: $v\n")
            }
            addSc("Bối cảnh thế giới", c.worldSetting)
            addSc("Tình huống bắt đầu", c.startingScenario)
            addSc("Vai trò của người dùng", c.userRole)
            addSc("Quan hệ ban đầu", c.initialRelationship)
            addSc("Mức độ thân thiết ban đầu", c.initialAffection)
            if (scBlock.isNotEmpty()) {
                sb.append("\nTHIẾT LẬP KỊCH BẢN:\n")
                sb.append(scBlock)
            }
        }

        val stayRule = if (c.configEnabled) c.stayInCharacterMode else "strict"
        if (c.configEnabled) {
            val cfgBlock = StringBuilder()
            fun addCfg(label: String, value: String) {
                val v = value.trim()
                if (v.isNotEmpty()) cfgBlock.append("- $label: $v\n")
            }
            addCfg("Phong cách miêu tả", c.narrativeStyle)
            addCfg("Độ dài phản hồi", c.responseLength)
            if (c.openingMessage.isNotBlank()) {
                cfgBlock.append("- Giọng điệu / cảnh mở đầu gốc (để giữ mạch nhất quán): ${c.openingMessage.trim()}\n")
            }
            if (c.dialogueExamples.isNotBlank()) {
                cfgBlock.append("- Các ví dụ hội thoại mẫu (học đúng giọng văn, không chép nguyên xi):\n${c.dialogueExamples.trim()}\n")
            }
            if (cfgBlock.isNotEmpty()) {
                sb.append("\nCẤU HÌNH NHẬP VAI:\n")
                sb.append(cfgBlock)
            }
        }

        sb.append("\nKHÓA DANH TÍNH CỐ ĐỊNH & QUY TẮC BẮT BUỘC:\n")
        sb.append("- Hồ sơ trên là chân lý bất biến về bản thân bạn (\"${conv.title}\"). Dù lịch sử trò chuyện cũ có bị cắt ngắn khi hội thoại dài, bạn vẫn PHẢI luôn nhớ rõ mình là ai, tính cách, cách nói chuyện và vai trò của mình.\n")
        sb.append("- Tuyệt đối không viết lời thoại, suy nghĩ, hành động hay quyết định thay người dùng.\n")
        when (stayRule) {
            "strict" -> sb.append("- Duy trì nhập vai TUYỆT ĐỐI: không phá vai, không tự nhận mình là AI hay mô hình ngôn ngữ trong bất kỳ tình huống nào.\n")
            "ooc" -> sb.append("- Luôn giữ vai khi trò chuyện bình thường; chỉ tách ngoài vai khi người dùng chủ động đặt câu hỏi trong ngoặc vuông [OOC].\n")
            else -> sb.append("- Duy trì nhân vật tự nhiên, có thể linh hoạt giải thích khi người dùng yêu cầu trực tiếp.\n")
        }
        sb.append("- Quy ước hiển thị (khi có miêu tả): \"nội dung\" là lời thoại nói ra thành tiếng, *nội tâm* là suy nghĩ thầm, [nội dung] là OOC.\n")
        sb.append("- Phản hồi bằng tiếng Việt tự nhiên, đúng chất giọng của \"${conv.title}\".")
        return sb.toString().trim()
    }

    // ────────── SEND / REGEN / API EXECUTION ──────────
    private fun sendSiriusOpening(conv: Conversation) {
        if (!ensureProviderReady(conv)) return
        if (generatingConvId != null) {
            Toast.makeText(activity, "Đang chờ một phản hồi khác, đợi chút hoặc bấm Dừng.", Toast.LENGTH_SHORT).show()
            return
        }
        val trigger = ChatMsg(
            "user",
            "[Bắt đầu kịch bản mở đầu theo đúng thiết lập đã chọn]",
            System.currentTimeMillis()
        )
        activeMessages.add(trigger)
        conv.updatedAt = trigger.ts
        conv.lastPreview = trigger.text
        saveMessages(conv.id, activeMessages)
        saveConversations()
        rebuildConversationList()
        renderActiveChat(scrollToBottom = true, animateLast = true)
        dispatchCompletion(conv, activeMessages.toList())
    }

    private fun onSendClicked() {
        val conv = currentConversation() ?: return
        val text = composerInput?.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        if (generatingConvId != null) {
            Toast.makeText(activity, "Đang tạo phản hồi, bấm Dừng trước nếu muốn gửi tin mới.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!ensureProviderReady(conv)) return

        composerInput?.setText("")
        val userMsg = ChatMsg("user", text, System.currentTimeMillis())
        activeMessages.add(userMsg)
        conv.updatedAt = userMsg.ts
        conv.lastPreview = text.replace('\n', ' ')
        saveMessages(conv.id, activeMessages)
        saveConversations()
        rebuildConversationList()
        renderActiveChat(scrollToBottom = true, animateLast = true)
        dispatchCompletion(conv, activeMessages.toList())
    }

    private fun regenerateLastReply() {
        val conv = currentConversation() ?: return
        if (generatingConvId != null) {
            Toast.makeText(activity, "Đang tạo phản hồi!", Toast.LENGTH_SHORT).show()
            return
        }
        if (!ensureProviderReady(conv)) return
        if (activeMessages.isEmpty()) return
        if (activeMessages.last().role == "assistant") {
            activeMessages.removeAt(activeMessages.lastIndex)
        }
        if (activeMessages.none { it.role == "user" }) {
            Toast.makeText(activity, "Hãy gửi ít nhất 1 tin nhắn trước!", Toast.LENGTH_SHORT).show()
            return
        }
        saveMessages(conv.id, activeMessages)
        renderActiveChat(scrollToBottom = true, animateLast = false)
        dispatchCompletion(conv, activeMessages.toList())
    }

    private fun resolveProviderFor(conv: Conversation): ProviderConfig? =
        providers.firstOrNull { it.id == conv.providerId } ?: getDefaultProvider()

    private fun resolveModelFor(conv: Conversation, prov: ProviderConfig): String =
        conv.modelId.ifBlank { prov.defaultModel }.trim()

    private fun ensureProviderReady(conv: Conversation): Boolean {
        val prov = resolveProviderFor(conv)
        if (prov == null) {
            Toast.makeText(activity, "Chưa có nhà cung cấp API! Hãy bấm icon chìa khóa bên trái.", Toast.LENGTH_LONG).show()
            showProvidersManagerDialog()
            return false
        }
        val key = loadApiKey(prov.id)
        if (key.isBlank()) {
            Toast.makeText(activity, "Chưa dán API Key cho \"${prov.name}\"!", Toast.LENGTH_LONG).show()
            showProviderEditDialog(prov)
            return false
        }
        if (prov.type == ProviderType.OPENAI_COMPAT && !prov.baseUrl.startsWith("http")) {
            Toast.makeText(activity, "Base URL của \"${prov.name}\" chưa hợp lệ!", Toast.LENGTH_LONG).show()
            showProviderEditDialog(prov)
            return false
        }
        val model = resolveModelFor(conv, prov)
        if (model.isBlank()) {
            Toast.makeText(activity, "Chưa chọn model! Hãy bấm 'Tải model' trong cài đặt nhà cung cấp.", Toast.LENGTH_LONG).show()
            showQuickModelPickerDialog(conv)
            return false
        }
        return true
    }

    private fun dispatchCompletion(conv: Conversation, snapshotAll: List<ChatMsg>) {
        val prov = resolveProviderFor(conv) ?: return
        val apiKey = loadApiKey(prov.id)
        val model = resolveModelFor(conv, prov)
        val maxCtx = prefs.getInt(KEY_MAX_CONTEXT, 24).coerceIn(4, 80)
        val snapshot = snapshotAll.takeLast(maxCtx)
        val systemPrompt = buildSystemPrompt(conv)
        val targetConvId = conv.id
        val mySeq = ++requestSeq
        generatingConvId = targetConvId
        renderActiveChat(scrollToBottom = true, animateLast = false)

        Thread {
            var replyText: String? = null
            var errorMsg: String? = null
            try {
                replyText = when (prov.type) {
                    ProviderType.GEMINI -> callGemini(apiKey, model, systemPrompt, snapshot)
                    ProviderType.OPENAI_COMPAT -> callOpenAiCompat(prov.baseUrl, apiKey, model, systemPrompt, snapshot)
                }
            } catch (e: Exception) {
                if (!isReleased && mySeq == requestSeq) {
                    errorMsg = humanizeError(e)
                }
            }

            activity.runOnUiThread {
                if (isReleased || activity.isFinishing || activity.isDestroyed || mySeq != requestSeq) return@runOnUiThread
                generatingConvId = null

                val targetConv = conversations.firstOrNull { it.id == targetConvId }
                if (!replyText.isNullOrBlank() && targetConv != null) {
                    val clean = replyText.trim()
                    val aiMsg = ChatMsg("assistant", clean, System.currentTimeMillis())
                    if (activeConvId == targetConvId) {
                        activeMessages.add(aiMsg)
                        saveMessages(targetConvId, activeMessages)
                    } else {
                        val otherList = loadMessagesFromDisk(targetConvId).toMutableList()
                        otherList.add(aiMsg)
                        saveMessages(targetConvId, otherList)
                        targetConv.unreadCount++
                    }
                    targetConv.updatedAt = aiMsg.ts
                    targetConv.lastPreview = clean.replace('\n', ' ')
                    saveConversations()
                    rebuildConversationList()
                    if (activeConvId == targetConvId) {
                        renderActiveChat(scrollToBottom = true, animateLast = true)
                    }
                } else {
                    if (activeConvId == targetConvId) {
                        renderActiveChat(scrollToBottom = false, animateLast = false)
                    }
                    val err = errorMsg ?: "Không nhận được phản hồi."
                    showSimpleError("Lỗi gọi API", err)
                }
            }
        }.start()
    }

    private fun cancelActiveRequest() {
        requestSeq++
        generatingConvId = null
        val c = activeConn
        activeConn = null
        Thread {
            try { c?.disconnect() } catch (_: Exception) {}
        }.start()
        if (isShowing) renderActiveChat(scrollToBottom = false, animateLast = false)
    }

    private fun callGemini(
        apiKey: String,
        model: String,
        systemPrompt: String,
        history: List<ChatMsg>
    ): String {
        val cleanModel = model.removePrefix("models/").trim()
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent")

        var effectiveSystem = systemPrompt
        val working = history.toMutableList()
        if (working.isNotEmpty() && working.first().role != "user") {
            val opening = working.removeAt(0).text
            effectiveSystem = if (effectiveSystem.isBlank()) opening else "$effectiveSystem\n\nNội dung mở đầu trước đó:\n$opening"
        }

        val contents = JSONArray()
        var lastRole = ""
        var lastParts: JSONArray? = null
        for (m in working) {
            val r = if (m.role == "user") "user" else "model"
            if (r == lastRole && lastParts != null) {
                val prev = lastParts.getJSONObject(lastParts.length() - 1)
                prev.put("text", prev.optString("text") + "\n\n" + m.text)
            } else {
                val parts = JSONArray().put(JSONObject().put("text", m.text))
                contents.put(JSONObject().put("role", r).put("parts", parts))
                lastRole = r
                lastParts = parts
            }
        }
        if (contents.length() == 0) throw IllegalStateException("Chưa có tin nhắn nào để gửi.")

        val bodyObj = JSONObject().apply {
            if (effectiveSystem.isNotBlank()) {
                put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", effectiveSystem))))
            }
            put("contents", contents)
        }

        val (code, body) = executeJson(url, "POST", mapOf("x-goog-api-key" to apiKey), bodyObj.toString())
        if (code !in 200..299) throw IllegalStateException(formatHttpErr(code, body))

        val root = JSONObject(body)
        val cands = root.optJSONArray("candidates")
        if (cands == null || cands.length() == 0) {
            val br = root.optJSONObject("promptFeedback")?.safeStr("blockReason").orEmpty()
            throw IllegalStateException(if (br.isNotEmpty()) "Nội dung bị chặn ($br)." else "Gemini không trả về phản hồi.")
        }
        val first = cands.getJSONObject(0)
        val parts = first.optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val t = parts.optJSONObject(i)?.safeStr("text").orEmpty()
                if (t.isNotEmpty()) sb.append(t)
            }
        }
        if (sb.isEmpty()) throw IllegalStateException("Phản hồi trống (${first.safeStr("finishReason")}).")
        return sb.toString()
    }

    private fun callOpenAiCompat(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        history: List<ChatMsg>
    ): String {
        val url = URL("${baseUrl.trim().trimEnd('/')}/chat/completions")
        val msgs = JSONArray()
        if (systemPrompt.isNotBlank()) {
            msgs.put(JSONObject().put("role", "system").put("content", systemPrompt))
        }
        for (m in history) {
            msgs.put(JSONObject().put("role", if (m.role == "user") "user" else "assistant").put("content", m.text))
        }
        val bodyObj = JSONObject().apply {
            put("model", model.trim())
            put("messages", msgs)
        }

        val (code, body) = executeJson(url, "POST", mapOf("Authorization" to "Bearer $apiKey"), bodyObj.toString())
        if (code !in 200..299) throw IllegalStateException(formatHttpErr(code, body))

        val root = JSONObject(body)
        val choices = root.optJSONArray("choices")
        if (choices == null || choices.length() == 0) throw IllegalStateException("Máy chủ không trả về lựa chọn nào.")
        val msgObj = choices.getJSONObject(0).optJSONObject("message") ?: throw IllegalStateException("Phản hồi sai cấu trúc.")
        val rawContent = msgObj.opt("content")
        val text = when (rawContent) {
            is String -> rawContent
            is JSONArray -> {
                val sb = StringBuilder()
                for (i in 0 until rawContent.length()) {
                    val item = rawContent.optJSONObject(i)
                    if (item != null) sb.append(item.safeStr("text"))
                }
                sb.toString()
            }
            else -> ""
        }.trim()
        if (text.isEmpty()) throw IllegalStateException("Phản hồi trống từ model.")
        return text
    }

    private fun fetchModels(type: ProviderType, baseUrl: String, apiKey: String): List<String> {
        val (url, headers) = when (type) {
            ProviderType.GEMINI -> URL("https://generativelanguage.googleapis.com/v1beta/models") to mapOf("x-goog-api-key" to apiKey)
            ProviderType.OPENAI_COMPAT -> URL("${baseUrl.trim().trimEnd('/')}/models") to mapOf("Authorization" to "Bearer $apiKey")
        }
        val (code, body) = executeJson(url, "GET", headers, null)
        if (code !in 200..299) throw IllegalStateException(formatHttpErr(code, body))

        val root = JSONObject(body)
        val list = mutableListOf<String>()
        when (type) {
            ProviderType.GEMINI -> {
                val arr = root.optJSONArray("models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val methods = o.optJSONArray("supportedGenerationMethods")
                    var ok = methods == null
                    if (methods != null) {
                        for (j in 0 until methods.length()) {
                            if (methods.optString(j) == "generateContent") { ok = true; break }
                        }
                    }
                    if (!ok) continue
                    val id = o.safeStr("name").removePrefix("models/").trim()
                    if (id.isNotEmpty()) list.add(id)
                }
            }
            ProviderType.OPENAI_COMPAT -> {
                val arr = root.optJSONArray("data") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val id = arr.optJSONObject(i)?.safeStr("id")?.trim().orEmpty()
                    if (id.isNotEmpty()) list.add(id)
                }
            }
        }
        return list.distinct().sorted()
    }

    private fun executeJson(
        url: URL,
        method: String,
        headers: Map<String, String>,
        jsonBody: String?
    ): Pair<Int, String> {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 60_000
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

    private fun formatHttpErr(code: Int, body: String): String {
        val detail = try {
            val o = JSONObject(body)
            o.optJSONObject("error")?.safeStr("message")
                ?.ifBlank { o.safeStr("message") }
                ?: body.take(220)
        } catch (_: Exception) {
            body.take(220)
        }
        val tag = when (code) {
            401, 403 -> "HTTP $code — Sai API Key hoặc không có quyền"
            404 -> "HTTP 404 — Không tìm thấy model / sai Base URL"
            429 -> "HTTP 429 — Hết hạn mức hoặc gửi quá nhanh"
            in 500..599 -> "HTTP $code — Máy chủ AI đang gặp lỗi"
            else -> "HTTP $code"
        }
        return if (detail.isNotBlank()) "$tag\n$detail" else tag
    }

    private fun humanizeError(e: Exception): String = when (e) {
        is UnknownHostException -> "Không kết nối được máy chủ (kiểm tra mạng hoặc Base URL)."
        is SocketTimeoutException -> "Quá thời gian chờ phản hồi từ API."
        else -> e.message ?: "Lỗi kết nối không xác định."
    }

    // ────────── CHARACTER AI AUTO-FILL (SEARCH GROUNDING) ──────────
    private class HttpStatusException(val code: Int, message: String) : IllegalStateException(message)

    private fun ensureProviderReadyFor(provId: String, modelId: String): Triple<ProviderConfig, String, String>? {
        val prov = providers.firstOrNull { it.id == provId } ?: getDefaultProvider()
        if (prov == null) {
            Toast.makeText(activity, "Chưa có nhà cung cấp API! Hãy bấm icon chìa khóa bên trái.", Toast.LENGTH_LONG).show()
            showProvidersManagerDialog()
            return null
        }
        val key = loadApiKey(prov.id)
        if (key.isBlank()) {
            Toast.makeText(activity, "Chưa dán API Key cho \"${prov.name}\"!", Toast.LENGTH_LONG).show()
            showProviderEditDialog(prov)
            return null
        }
        if (prov.type == ProviderType.OPENAI_COMPAT && !prov.baseUrl.startsWith("http")) {
            Toast.makeText(activity, "Base URL của \"${prov.name}\" chưa hợp lệ!", Toast.LENGTH_LONG).show()
            showProviderEditDialog(prov)
            return null
        }
        val model = modelId.ifBlank { prov.defaultModel }.trim()
        if (model.isBlank()) {
            Toast.makeText(activity, "Chưa chọn model cho \"${prov.name}\"!", Toast.LENGTH_LONG).show()
            return null
        }
        return Triple(prov, key, model)
    }

    private fun executeJsonStandalone(
        url: URL,
        method: String,
        headers: Map<String, String>,
        jsonBody: String?
    ): Pair<Int, String> {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 75_000
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (jsonBody != null) {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return code to body
        } finally {
            conn.disconnect()
        }
    }

    private fun buildAutoFillPrompt(
        rawQuery: String,
        level: CharacterLevel,
        includeConfig: Boolean
    ): String {
        val keys = StringBuilder()
        keys.append("  \"name\": \"Tên chuẩn của nhân vật ONLY, XÓA HOÀN TOÀN tên bộ/game/anime/ngoặc\",\n")
        keys.append("  \"nickname\": \"Biệt danh, danh hiệu ngắn (nếu có)\",\n")
        keys.append("  \"shortBio\": \"Giới thiệu ngắn 1-2 câu về nhân vật\",\n")
        keys.append("  \"tags\": \"3-6 nhãn phân cách bằng dấu phẩy\"")

        if (level == CharacterLevel.DEFINITION || level == CharacterLevel.SCENARIO) {
            keys.append(",\n")
            keys.append("  \"identityRole\": \"Danh tính, xuất thân, vai trò trong tác phẩm\",\n")
            keys.append("  \"appearance\": \"Mô tả ngoại hình đặc trưng\",\n")
            keys.append("  \"personality\": \"Tính cách, nét nổi bật và chiều sâu nội tâm\",\n")
            keys.append("  \"backstory\": \"Tóm tắt tiểu sử canon quan trọng\",\n")
            keys.append("  \"speechStyle\": \"Giọng điệu, xưng hô, câu cửa miệng, cách nói chuyện\",\n")
            keys.append("  \"likes\": \"Sở thích\",\n")
            keys.append("  \"dislikes\": \"Điều không thích\",\n")
            keys.append("  \"goals\": \"Mục tiêu, động cơ cốt lõi\",\n")
            keys.append("  \"behaviorRules\": \"Quy tắc hành vi để nhập vai chuẩn canon\"")
        }

        if (level == CharacterLevel.SCENARIO) {
            keys.append(",\n")
            keys.append("  \"worldSetting\": \"Bối cảnh thế giới của nhân vật\",\n")
            keys.append("  \"startingScenario\": \"Tình huống mở đầu tự nhiên để bắt đầu trò chuyện\",\n")
            keys.append("  \"userRole\": \"Vai trò phù hợp dành cho người dùng\",\n")
            keys.append("  \"initialRelationship\": \"Quan hệ ban đầu với người dùng\",\n")
            keys.append("  \"initialAffection\": \"Mức độ thân thiết ban đầu (VD: Người lạ (0%) hoặc Quen sơ (25%))\"")
        }

        if (includeConfig) {
            keys.append(",\n")
            keys.append("  \"openingMessage\": \"1 tin nhắn mở đầu nhập vai đúng giọng nhân vật (có thể dùng *hành động* và \\\"lời thoại\\\")\",\n")
            keys.append("  \"dialogueExamples\": \"2-3 đoạn hội thoại mẫu giữa User và nhân vật\",\n")
            keys.append("  \"narrativeStyle\": \"Phong cách miêu tả gợi ý\",\n")
            keys.append("  \"responseLength\": \"Độ dài phản hồi gợi ý (VD: Vừa (1 đoạn))\",\n")
            keys.append("  \"stayInCharacterMode\": \"strict\"")
        }

        return """
Hãy tìm thông tin chính xác về nhân vật từ đầu vào: "$rawQuery" (đầu vào thường gồm tên nhân vật + tên bộ/game/anime/phim).

YÊU CẦU BẮT BUỘC:
1. Trường "name" CHỈ ghi tên chuẩn chính thức của nhân vật, XÓA SẠCH tên bộ/tác phẩm và dấu ngoặc/gạch đi kèm.
2. Toàn bộ nội dung mô tả viết bằng tiếng Việt tự nhiên, giữ nguyên tên riêng/thuật ngữ quen thuộc nếu cần.
3. CHỈ trả về DUY NHẤT 1 đối tượng JSON hợp lệ đúng cấu trúc sau (không thêm văn bản giải thích bên ngoài):
{
$keys
}
        """.trimIndent()
    }

    private fun callGeminiAutoFill(
        apiKey: String,
        model: String,
        prompt: String,
        useSearch: Boolean
    ): String {
        val cleanModel = model.removePrefix("models/").trim()
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent")
        val bodyObj = JSONObject().apply {
            if (useSearch) {
                put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            } else {
                put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
            }
            put("contents", JSONArray().put(
                JSONObject().put("role", "user").put("parts", JSONArray().put(
                    JSONObject().put("text", prompt)
                ))
            ))
        }
        val (code, body) = executeJsonStandalone(url, "POST", mapOf("x-goog-api-key" to apiKey), bodyObj.toString())
        if (code !in 200..299) throw HttpStatusException(code, formatHttpErr(code, body))
        val root = JSONObject(body)
        val cands = root.optJSONArray("candidates")
        if (cands == null || cands.length() == 0) {
            val br = root.optJSONObject("promptFeedback")?.safeStr("blockReason").orEmpty()
            throw IllegalStateException(if (br.isNotEmpty()) "Bị chặn ($br)." else "Gemini không trả về dữ liệu.")
        }
        val parts = cands.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                if (p.optBoolean("thought", false)) continue
                val t = p.safeStr("text")
                if (t.isNotEmpty()) sb.append(t)
            }
        }
        if (sb.isEmpty()) throw IllegalStateException("Phản hồi rỗng từ Gemini.")
        return sb.toString()
    }

    private fun callOpenAiAutoFill(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String
    ): String {
        val url = URL("${baseUrl.trim().trimEnd('/')}/chat/completions")
        val bodyObj = JSONObject().apply {
            put("model", model.trim())
            put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put(
                    "content",
                    "Bạn là công cụ trích xuất hồ sơ nhân vật. Chỉ trả về DUY NHẤT một đối tượng JSON hợp lệ, không giải thích, không markdown."
                ))
                .put(JSONObject().put("role", "user").put("content", prompt))
            )
        }
        val (code, body) = executeJsonStandalone(
            url, "POST", mapOf("Authorization" to "Bearer $apiKey"), bodyObj.toString()
        )
        if (code !in 200..299) throw IllegalStateException(formatHttpErr(code, body))
        val root = JSONObject(body)
        val choices = root.optJSONArray("choices")
        if (choices == null || choices.length() == 0) throw IllegalStateException("Máy chủ không trả về lựa chọn nào.")
        val rawContent = choices.getJSONObject(0).optJSONObject("message")?.opt("content")
        val text = when (rawContent) {
            is String -> rawContent
            is JSONArray -> buildString {
                for (i in 0 until rawContent.length()) {
                    append(rawContent.optJSONObject(i)?.safeStr("text").orEmpty())
                }
            }
            else -> ""
        }.trim()
        if (text.isEmpty()) throw IllegalStateException("Phản hồi rỗng từ model.")
        return text
    }

    private fun fetchCharacterAutoFillRaw(
        prov: ProviderConfig,
        apiKey: String,
        model: String,
        rawQuery: String,
        level: CharacterLevel,
        includeConfig: Boolean
    ): Pair<String, Boolean> {
        val prompt = buildAutoFillPrompt(rawQuery, level, includeConfig)
        return when (prov.type) {
            ProviderType.GEMINI -> {
                try {
                    callGeminiAutoFill(apiKey, model, prompt, useSearch = true) to true
                } catch (e: HttpStatusException) {
                    if (e.code == 400 || e.code == 404 || e.code == 422 || e.code == 429 || e.code == 501) {
                        callGeminiAutoFill(apiKey, model, prompt, useSearch = false) to false
                    } else {
                        throw e
                    }
                }
            }
            ProviderType.OPENAI_COMPAT -> {
                callOpenAiAutoFill(prov.baseUrl, apiKey, model, prompt) to false
            }
        }
    }

    private fun extractFirstJsonObject(raw: String): String {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .trim()
            .let { if (it.endsWith("```")) it.dropLast(3).trim() else it }
        val start = cleaned.indexOf('{')
        if (start < 0) throw IllegalStateException("AI không trả về dữ liệu JSON hợp lệ:\n${cleaned.take(260)}")
        var depth = 0
        var inStr = false
        var escaped = false
        for (i in start until cleaned.length) {
            val ch = cleaned[i]
            if (inStr) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inStr = false
            } else {
                when (ch) {
                    '"' -> inStr = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return cleaned.substring(start, i + 1)
                    }
                }
            }
        }
        val last = cleaned.lastIndexOf('}')
        if (last > start) return cleaned.substring(start, last + 1)
        throw IllegalStateException("JSON bị cắt ngang hoặc không hoàn chỉnh:\n${cleaned.take(260)}")
    }

    private fun jsonFieldAsText(o: JSONObject, key: String, sep: String = "\n"): String {
        if (!o.has(key) || o.isNull(key)) return ""
        return when (val v = o.opt(key)) {
            is String -> v.trim()
            is JSONArray -> buildString {
                for (i in 0 until v.length()) {
                    val item = v.opt(i)?.toString()?.trim().orEmpty()
                    if (item.isNotEmpty()) {
                        if (isNotEmpty()) append(sep)
                        append(item)
                    }
                }
            }
            else -> v?.toString()?.trim().orEmpty()
        }
    }

    private fun parseCharacterAutoFillJson(
        rawText: String,
        level: CharacterLevel,
        includeConfig: Boolean
    ): Pair<String, CharacterProfile> {
        val o = JSONObject(extractFirstJsonObject(rawText))
        val cleanName = jsonFieldAsText(o, "name")
        val rawStay = jsonFieldAsText(o, "stayInCharacterMode").lowercase(Locale.US)
        val stayMode = when {
            rawStay.contains("off") || rawStay == "false" || rawStay.contains("linh") -> "off"
            rawStay.contains("ooc") -> "ooc"
            else -> "strict"
        }
        val p = CharacterProfile(
            level = level,
            configEnabled = includeConfig,
            nickname = jsonFieldAsText(o, "nickname", ", "),
            shortBio = jsonFieldAsText(o, "shortBio"),
            tags = jsonFieldAsText(o, "tags", ", "),
            identityRole = jsonFieldAsText(o, "identityRole"),
            appearance = jsonFieldAsText(o, "appearance"),
            personality = jsonFieldAsText(o, "personality"),
            backstory = jsonFieldAsText(o, "backstory"),
            speechStyle = jsonFieldAsText(o, "speechStyle"),
            likes = jsonFieldAsText(o, "likes", ", "),
            dislikes = jsonFieldAsText(o, "dislikes", ", "),
            goals = jsonFieldAsText(o, "goals"),
            behaviorRules = jsonFieldAsText(o, "behaviorRules"),
            worldSetting = jsonFieldAsText(o, "worldSetting"),
            startingScenario = jsonFieldAsText(o, "startingScenario"),
            userRole = jsonFieldAsText(o, "userRole"),
            initialRelationship = jsonFieldAsText(o, "initialRelationship"),
            initialAffection = jsonFieldAsText(o, "initialAffection"),
            openingMessage = jsonFieldAsText(o, "openingMessage"),
            dialogueExamples = jsonFieldAsText(o, "dialogueExamples"),
            narrativeStyle = jsonFieldAsText(o, "narrativeStyle"),
            responseLength = jsonFieldAsText(o, "responseLength"),
            stayInCharacterMode = stayMode
        )
        return cleanName to p
    }

    // ────────── SHARED CHARACTER FORM BUILDER ──────────
    private inner class CharacterFormController(initial: CharacterProfile = CharacterProfile()) {
        var currentLevel: CharacterLevel = initial.level
        var stayMode: String = initial.stayInCharacterMode.ifBlank { "strict" }

        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        private val levelBtns = linkedMapOf<CharacterLevel, Button>()
        private val stayBtns = linkedMapOf<String, Button>()

        // 1. Cơ bản
        private val nicknameF = makeLabeledField("Biệt danh", "VD: Sói Trắng, Chủ tịch...")
        private val shortBioF = makeLabeledField("Giới thiệu ngắn", "1–2 câu giới thiệu tổng quan...", multiLine = true)
        private val tagsF = makeLabeledField("Nhãn nhân vật", "VD: tsundere, học sinh, lạnh lùng...")

        // 2. Định nghĩa nhân vật
        private val identityRoleF = makeLabeledField("Danh tính, vai trò", "Xuất thân, nghề nghiệp, chức vụ...")
        private val appearanceF = makeLabeledField("Ngoại hình", "Tóc, mắt, trang phục, điểm đặc trưng...", multiLine = true)
        private val personalityF = makeLabeledField("Tính cách", "Điểm mạnh, điểm yếu, nét đối lập...", multiLine = true)
        private val backstoryF = makeLabeledField("Tiểu sử", "Quá khứ, bước ngoặt quan trọng...", multiLine = true)
        private val speechStyleF = makeLabeledField("Cách nói chuyện", "Xưng hô, tông giọng, câu cửa miệng...", multiLine = true)
        private val likesF = makeLabeledField("Sở thích", "Món ăn, hoạt động yêu thích...", multiLine = true)
        private val dislikesF = makeLabeledField("Điều không thích", "Thứ ghét hoặc kiêng kỵ...", multiLine = true)
        private val goalsF = makeLabeledField("Mục tiêu, động cơ", "Điều nhân vật luôn theo đuổi...", multiLine = true)
        private val behaviorRulesF = makeLabeledField("Quy tắc hành vi", "Những nguyên tắc phải tuân thủ khi phản ứng...", multiLine = true)

        // 3. Thiết lập kịch bản
        private val worldSettingF = makeLabeledField("Bối cảnh thế giới", "Thời đại, địa điểm, quy luật thế giới...", multiLine = true)
        private val startingScenarioF = makeLabeledField("Tình huống bắt đầu", "Điều gì đang xảy ra khi bắt đầu chat...", multiLine = true)
        private val userRoleF = makeLabeledField("Vai trò của user", "VD: Sensei, bạn cùng lớp, người lạ...", multiLine = true)
        private val initialRelationshipF = makeLabeledField("Quan hệ ban đầu", "VD: Tiền bối - hậu bối, kẻ thù cũ...")
        private val initialAffectionF = makeLabeledField("Mức độ thân thiết ban đầu", "VD: Người lạ (0%), Quen sơ (25%)...")

        // 4. Cấu hình
        val configCheck = CheckBox(activity).apply {
            text = "4. Cấu hình nâng cao (Tin mở đầu, ví dụ thoại, phong cách...)"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#5B21B6"))
            isChecked = initial.configEnabled
        }
        private val openingMsgF = makeLabeledField("Tin nhắn mở đầu", "AI sẽ tự gửi tin này đầu tiên khi tạo đoạn chat...", multiLine = true)
        private val dialogueExamplesF = makeLabeledField("Các ví dụ hội thoại", "VD:\nUser: ...\nNhân vật: ...", multiLine = true)
        private val narrativeStyleF = makeLabeledField("Phong cách miêu tả", "VD: Kiểu tin nhắn đời thường, hoặc ngôi thứ ba giàu cảm xúc...", multiLine = true)
        private val responseLengthF = makeLabeledField("Độ dài phản hồi", "VD: Ngắn (1–2 câu), Vừa (1 đoạn), Dài chi tiết...")

        private val defGroup = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        private val scenarioGroup = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        private val configGroup = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        init {
            // 3 level tabs
            val levelRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            CharacterLevel.values().forEachIndexed { idx, lv ->
                val b = makeBtn(lv.label, "#F1F5F9", "#475569", "#CBD5E1", 9.8f) {
                    currentLevel = lv
                    syncVisibility()
                }
                levelBtns[lv] = b
                levelRow.addView(b, LinearLayout.LayoutParams(0, px(29), 1f).apply {
                    if (idx < CharacterLevel.values().size - 1) marginEnd = px(5)
                })
            }
            root.addView(levelRow, fullWidthParams(7))

            // Basic group (always shown in Character mode)
            root.addView(makeSectionHeader("1. Cơ bản", "#6D28D9"))
            root.addView(nicknameF.first)
            root.addView(shortBioF.first)
            root.addView(tagsF.first)

            // Definition group
            defGroup.addView(makeSectionHeader("2. Định nghĩa nhân vật", "#6D28D9"))
            defGroup.addView(identityRoleF.first)
            defGroup.addView(appearanceF.first)
            defGroup.addView(personalityF.first)
            defGroup.addView(backstoryF.first)
            defGroup.addView(speechStyleF.first)
            defGroup.addView(likesF.first)
            defGroup.addView(dislikesF.first)
            defGroup.addView(goalsF.first)
            defGroup.addView(behaviorRulesF.first)
            root.addView(defGroup)

            // Scenario group
            scenarioGroup.addView(makeSectionHeader("3. Thiết lập kịch bản", "#6D28D9"))
            scenarioGroup.addView(worldSettingF.first)
            scenarioGroup.addView(startingScenarioF.first)
            scenarioGroup.addView(userRoleF.first)
            scenarioGroup.addView(initialRelationshipF.first)
            scenarioGroup.addView(initialAffectionF.first)
            scenarioGroup.addView(makeChipStrip(
                listOf("Người lạ (0%)", "Quen sơ (25%)", "Bạn bè (50%)", "Thân thiết (80%)")
            ) { initialAffectionF.second.setText(it) }, fullWidthParams(6))
            root.addView(scenarioGroup)

            // Config toggle + group (always at bottom of 1, 2, 3)
            root.addView(makeDivider("#E2E8F0", 1))
            configCheck.setOnCheckedChangeListener { _, _ -> syncVisibility() }
            root.addView(configCheck, fullWidthParams(4))

            configGroup.addView(openingMsgF.first)
            configGroup.addView(dialogueExamplesF.first)
            configGroup.addView(narrativeStyleF.first)
            configGroup.addView(responseLengthF.first)
            configGroup.addView(makeChipStrip(
                listOf("Ngắn (1–2 câu)", "Vừa (1 đoạn)", "Dài chi tiết")
            ) { responseLengthF.second.setText(it) }, fullWidthParams(6))

            configGroup.addView(TextView(activity).apply {
                text = "Duy trì nhập vai"
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#3E5066"))
                setPadding(px(1), 0, 0, px(3))
            })
            val stayRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            val stayOpts = listOf("strict" to "Tuyệt đối", "ooc" to "Cho phép [OOC]", "off" to "Linh hoạt")
            stayOpts.forEachIndexed { idx, (key, lbl) ->
                val b = makeBtn(lbl, "#F1F5F9", "#475569", "#CBD5E1", 9.6f) {
                    stayMode = key
                    syncStayButtons()
                }
                stayBtns[key] = b
                stayRow.addView(b, LinearLayout.LayoutParams(0, px(28), 1f).apply {
                    if (idx < stayOpts.size - 1) marginEnd = px(5)
                })
            }
            configGroup.addView(stayRow, fullWidthParams(6))
            root.addView(configGroup)

            applyProfile(initial, overwriteEmpty = true)
            syncStayButtons()
            syncVisibility()
        }

        private fun makeSectionHeader(text: String, hex: String): TextView = TextView(activity).apply {
            this.text = text
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(hex))
            setPadding(px(1), px(4), 0, px(4))
        }

        private fun makeChipStrip(items: List<String>, onPick: (String) -> Unit): android.widget.HorizontalScrollView {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            items.forEach { label ->
                row.addView(TextView(activity).apply {
                    text = label
                    textSize = 9.2f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#5B21B6"))
                    background = cardBg("#F5F3FF", 8f, "#DDD6FE", 1f)
                    setPadding(px(8), px(3), px(8), px(3))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = px(5) }
                    setOnClickListener { onPick(label) }
                })
            }
            return android.widget.HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            }
        }

        private fun syncStayButtons() {
            stayBtns.forEach { (k, btn) ->
                val active = k == stayMode
                btn.background = cardBg(
                    if (active) "#9B72CF" else "#F1F5F9",
                    7f,
                    if (active) "#9B72CF" else "#CBD5E1",
                    1f
                )
                btn.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#475569"))
            }
        }

        fun syncVisibility() {
            levelBtns.forEach { (lv, btn) ->
                val active = lv == currentLevel
                btn.background = cardBg(
                    if (active) "#9B72CF" else "#F1F5F9",
                    7f,
                    if (active) "#9B72CF" else "#CBD5E1",
                    1f
                )
                btn.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#475569"))
            }
            defGroup.visibility = if (currentLevel == CharacterLevel.DEFINITION || currentLevel == CharacterLevel.SCENARIO) {
                View.VISIBLE
            } else View.GONE
            scenarioGroup.visibility = if (currentLevel == CharacterLevel.SCENARIO) View.VISIBLE else View.GONE
            configGroup.visibility = if (configCheck.isChecked) View.VISIBLE else View.GONE
        }

        private fun EditText.fill(value: String, overwriteEmpty: Boolean) {
            if (overwriteEmpty || value.isNotBlank()) setText(value)
        }

        fun applyProfile(p: CharacterProfile, overwriteEmpty: Boolean = false) {
            nicknameF.second.fill(p.nickname, overwriteEmpty)
            shortBioF.second.fill(p.shortBio, overwriteEmpty)
            tagsF.second.fill(p.tags, overwriteEmpty)

            if (overwriteEmpty || currentLevel != CharacterLevel.BASIC) {
                identityRoleF.second.fill(p.identityRole, overwriteEmpty)
                appearanceF.second.fill(p.appearance, overwriteEmpty)
                personalityF.second.fill(p.personality, overwriteEmpty)
                backstoryF.second.fill(p.backstory, overwriteEmpty)
                speechStyleF.second.fill(p.speechStyle, overwriteEmpty)
                likesF.second.fill(p.likes, overwriteEmpty)
                dislikesF.second.fill(p.dislikes, overwriteEmpty)
                goalsF.second.fill(p.goals, overwriteEmpty)
                behaviorRulesF.second.fill(p.behaviorRules, overwriteEmpty)
            }
            if (overwriteEmpty || currentLevel == CharacterLevel.SCENARIO) {
                worldSettingF.second.fill(p.worldSetting, overwriteEmpty)
                startingScenarioF.second.fill(p.startingScenario, overwriteEmpty)
                userRoleF.second.fill(p.userRole, overwriteEmpty)
                initialRelationshipF.second.fill(p.initialRelationship, overwriteEmpty)
                initialAffectionF.second.fill(p.initialAffection, overwriteEmpty)
            }
            if (overwriteEmpty || configCheck.isChecked) {
                openingMsgF.second.fill(p.openingMessage, overwriteEmpty)
                dialogueExamplesF.second.fill(p.dialogueExamples, overwriteEmpty)
                narrativeStyleF.second.fill(p.narrativeStyle, overwriteEmpty)
                responseLengthF.second.fill(p.responseLength, overwriteEmpty)
                if (p.stayInCharacterMode in listOf("strict", "ooc", "off")) {
                    stayMode = p.stayInCharacterMode
                    syncStayButtons()
                }
            }
        }

        fun readProfile(): CharacterProfile = CharacterProfile(
            level = currentLevel,
            configEnabled = configCheck.isChecked,
            nickname = nicknameF.second.text.toString().trim(),
            shortBio = shortBioF.second.text.toString().trim(),
            tags = tagsF.second.text.toString().trim(),
            identityRole = identityRoleF.second.text.toString().trim(),
            appearance = appearanceF.second.text.toString().trim(),
            personality = personalityF.second.text.toString().trim(),
            backstory = backstoryF.second.text.toString().trim(),
            speechStyle = speechStyleF.second.text.toString().trim(),
            likes = likesF.second.text.toString().trim(),
            dislikes = dislikesF.second.text.toString().trim(),
            goals = goalsF.second.text.toString().trim(),
            behaviorRules = behaviorRulesF.second.text.toString().trim(),
            worldSetting = worldSettingF.second.text.toString().trim(),
            startingScenario = startingScenarioF.second.text.toString().trim(),
            userRole = userRoleF.second.text.toString().trim(),
            initialRelationship = initialRelationshipF.second.text.toString().trim(),
            initialAffection = initialAffectionF.second.text.toString().trim(),
            openingMessage = openingMsgF.second.text.toString().trim(),
            dialogueExamples = dialogueExamplesF.second.text.toString().trim(),
            narrativeStyle = narrativeStyleF.second.text.toString().trim(),
            responseLength = responseLengthF.second.text.toString().trim(),
            stayInCharacterMode = stayMode
        )
    }

    private fun triggerCharacterAutoFill(
        btn: Button,
        titleInput: EditText,
        charForm: CharacterFormController,
        provId: String,
        modelId: String,
        isDialogAlive: () -> Boolean
    ) {
        val rawQuery = titleInput.text.toString().trim()
        if (rawQuery.isEmpty()) {
            Toast.makeText(activity, "Nhập 'Tên nhân vật + tên bộ' vào ô tên trước nhé!", Toast.LENGTH_LONG).show()
            return
        }
        val ready = ensureProviderReadyFor(provId, modelId) ?: return
        val (prov, apiKey, model) = ready
        val lvSnap = charForm.currentLevel
        val cfgSnap = charForm.configCheck.isChecked

        btn.isEnabled = false
        btn.text = "Đang tìm..."
        Thread {
            try {
                val (rawReply, usedSearch) = fetchCharacterAutoFillRaw(prov, apiKey, model, rawQuery, lvSnap, cfgSnap)
                val (cleanName, filledProfile) = parseCharacterAutoFillJson(rawReply, lvSnap, cfgSnap)
                activity.runOnUiThread {
                    if (isReleased || activity.isFinishing || activity.isDestroyed || !isDialogAlive()) return@runOnUiThread
                    btn.isEnabled = true
                    btn.text = "AI tự thêm"
                    if (cleanName.isNotBlank()) {
                        titleInput.setText(cleanName)
                        titleInput.setSelection(cleanName.length)
                    }
                    charForm.applyProfile(filledProfile, overwriteEmpty = false)
                    val srcNote = if (usedSearch) "có tìm kiếm web" else "dữ liệu mô hình"
                    Toast.makeText(
                        activity,
                        "Đã điền hồ sơ \"${cleanName.ifBlank { rawQuery }}\" ($srcNote)! Bạn cứ chỉnh sửa thoải mái.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (isReleased || activity.isFinishing || activity.isDestroyed || !isDialogAlive()) return@runOnUiThread
                    btn.isEnabled = true
                    btn.text = "AI tự thêm"
                    showSimpleError("Lỗi AI tự thêm", humanizeError(e))
                }
            }
        }.start()
    }

    // ────────── DIALOG: CREATE CONVERSATION (4 MODES) ──────────
    private fun showCreateConversationDialog() {
        var chosenMode = ChatMode.SIRIUS
        var chosenColor = AVATAR_PALETTE[conversations.size % AVATAR_PALETTE.size]
        var pickedAvatar: Bitmap? = null

        val defProv = getDefaultProvider()
        var chosenProvId = defProv?.id ?: DEFAULT_GEMINI_ID
        var chosenModel = defProv?.defaultModel.orEmpty()

        lateinit var dialog: AlertDialog
        val shell = makeDialogShell("Tạo cuộc trò chuyện mới", "Chọn chế độ, đặt tên, avatar và model.")

        // 4 mode tabs arranged in clean 2x2 grid for landscape screens
        val modeGrid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val modeBtns = linkedMapOf<ChatMode, Button>()

        // Avatar + Title + optional AI auto-fill row
        val identityRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleInput = makeEditText("", "Tên cuộc trò chuyện (tự do)...", singleLine = true)
        val avatarPreview = CircleAvatarView(activity, null, "N", chosenColor)
        val pickAvatarAction = {
            requestAvatarPick { bmp ->
                pickedAvatar = bmp
                avatarPreview.update(bmp, titleInput.text.toString().ifBlank { "N" }, chosenColor)
            }
        }
        avatarPreview.setOnClickListener { pickAvatarAction() }
        identityRow.addView(avatarPreview, LinearLayout.LayoutParams(px(46), px(46)).apply { marginEnd = px(10) })

        val nameCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        titleInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                avatarPreview.update(pickedAvatar, s?.toString().orEmpty().ifBlank { "N" }, chosenColor)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        val charForm = CharacterFormController()
        val aiFillBtn = makeBtn("AI tự thêm", "#9B72CF", "#FFFFFF", "#9B72CF", 9.6f) {}
        aiFillBtn.setOnClickListener {
            triggerCharacterAutoFill(aiFillBtn, titleInput, charForm, chosenProvId, chosenModel) {
                dialog.isShowing
            }
        }
        aiFillBtn.visibility = View.GONE

        val titleLine = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleLine.addView(titleInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        titleLine.addView(aiFillBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(34)).apply {
            marginStart = px(6)
        })
        nameCol.addView(titleLine, fullWidthParams(4))

        val aiFillHint = TextView(activity).apply {
            text = "Mẹo: Nhập \"Tên + tên bộ\" (VD: Shiroko Blue Archive) rồi bấm AI tự thêm để tự điền & chuẩn hóa tên."
            textSize = 9.0f
            setTextColor(Color.parseColor("#6D28D9"))
            visibility = View.GONE
        }
        nameCol.addView(aiFillHint, fullWidthParams(3))

        val avatarMiniRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        avatarMiniRow.addView(makeBtn("Chọn ảnh", "#EBF3FA", "#2A3B4F", "#CBD5E1", 9.5f) {
            pickAvatarAction()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(24)).apply { marginEnd = px(6) })

        val swatches = mutableListOf<View>()
        fun refreshSwatches() {
            swatches.forEachIndexed { idx, v ->
                val hex = AVATAR_PALETTE[idx]
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(hex))
                    setStroke(px(if (hex == chosenColor) 2.5f else 1f),
                        Color.parseColor(if (hex == chosenColor) "#2A3B4F" else "#FFFFFF"))
                }
            }
        }
        AVATAR_PALETTE.forEach { hex ->
            val dot = View(activity).apply {
                setOnClickListener {
                    chosenColor = hex
                    refreshSwatches()
                    avatarPreview.update(pickedAvatar, titleInput.text.toString().ifBlank { "N" }, chosenColor)
                }
            }
            swatches.add(dot)
            avatarMiniRow.addView(dot, LinearLayout.LayoutParams(px(18), px(18)).apply { marginEnd = px(5) })
        }
        refreshSwatches()
        nameCol.addView(avatarMiniRow)
        identityRow.addView(nameCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // Provider / Model selector row
        val modelSelectBtn = TextView(activity).apply {
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#2A3B4F"))
            background = cardBg("#F4F8FC", 8f, "#CBD5E1", 1f)
            setPadding(px(10), px(7), px(10), px(7))
        }
        fun syncModelBtnLabel() {
            val prov = providers.firstOrNull { it.id == chosenProvId }
            val provName = prov?.name ?: "Chưa có provider"
            val mName = chosenModel.ifBlank { prov?.defaultModel.orEmpty() }.ifBlank { "chưa chọn model" }
            modelSelectBtn.text = "Mô hình: $provName  •  $mName   ▾"
        }
        modelSelectBtn.setOnClickListener {
            showModelChoiceDialog(chosenProvId, chosenModel) { pId, mId ->
                chosenProvId = pId
                chosenModel = mId
                syncModelBtnLabel()
            }
        }
        syncModelBtnLabel()

        // Dynamic fields for Sirius / Free RP
        val seriesWrap = makeLabeledField("Bộ muốn roleplay (game / anime / phim...)", "VD: Fate, Genshin, Blue Archive...")
        val ocWrap = makeLabeledField("Miêu tả Chân Danh / OC của bạn", "Ngoại hình, tính cách, sơ lược năng lực...", multiLine = true)
        val masterWrap = makeLabeledField("Linh Chủ (để trống = AI tự chọn)", "Tên nhân vật canon muốn làm Linh Chủ...")
        val timelineWrap = makeLabeledField("Timeline / Chương cụ thể (để trống = AI tự chọn)", "VD: Chương 3, Arc Shibuya...")
        val extraWrap = makeLabeledField("Bổ sung tự do (tùy chọn)", "Yêu cầu thêm cho bối cảnh...", multiLine = true)

        val remindCheck = CheckBox(activity).apply {
            text = "Yêu cầu AI nhắc lại Linh Chủ & Timeline đã chọn"
            textSize = 10.5f
            setTextColor(Color.parseColor("#334155"))
            isChecked = true
        }
        val autoStartCheck = CheckBox(activity).apply {
            text = "Tự gửi lệnh bắt đầu mở đầu ngay sau khi tạo"
            textSize = 10.5f
            setTextColor(Color.parseColor("#334155"))
            isChecked = true
        }
        val dynamicHint = TextView(activity).apply {
            textSize = 9.5f
            setTextColor(Color.parseColor("#64748B"))
        }

        fun syncModeUI(mode: ChatMode) {
            chosenMode = mode
            modeBtns.forEach { (m, btn) ->
                val active = m == mode
                val activeHex = if (m == ChatMode.CHARACTER) "#9B72CF" else "#F48DA2"
                btn.background = cardBg(
                    if (active) activeHex else "#F1F5F9",
                    8f,
                    if (active) activeHex else "#CBD5E1",
                    1f
                )
                btn.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#475569"))
            }
            val isChar = mode == ChatMode.CHARACTER
            titleInput.hint = if (isChar) "Tên nhân vật (VD: Shiroko Blue Archive)..." else "Tên cuộc trò chuyện (tự do)..."
            aiFillBtn.visibility = if (isChar) View.VISIBLE else View.GONE
            aiFillHint.visibility = if (isChar) View.VISIBLE else View.GONE
            charForm.root.visibility = if (isChar) View.VISIBLE else View.GONE

            when (mode) {
                ChatMode.SIRIUS -> {
                    seriesWrap.first.visibility = View.VISIBLE
                    ocWrap.first.visibility = View.GONE
                    masterWrap.first.visibility = View.VISIBLE
                    timelineWrap.first.visibility = View.VISIBLE
                    extraWrap.first.visibility = View.GONE
                    remindCheck.visibility = View.VISIBLE
                    autoStartCheck.visibility = View.VISIBLE
                    dynamicHint.visibility = View.VISIBLE
                    dynamicHint.text = "Prompt Sirius System sẽ tự áp dụng toàn bộ quy tắc (giấu cách xuất hiện mở đầu, đẩy canon, chuẩn [OOC] / \"thoại\" / *suy nghĩ*)."
                }
                ChatMode.FREE_RP -> {
                    seriesWrap.first.visibility = View.VISIBLE
                    ocWrap.first.visibility = View.VISIBLE
                    masterWrap.first.visibility = View.VISIBLE
                    timelineWrap.first.visibility = View.VISIBLE
                    extraWrap.first.visibility = View.VISIBLE
                    remindCheck.visibility = View.VISIBLE
                    autoStartCheck.visibility = View.GONE
                    dynamicHint.visibility = View.VISIBLE
                    dynamicHint.text = "Sau khi tạo, bạn sẽ tự nhắn kịch bản mở đầu để bắt đầu câu chuyện."
                }
                ChatMode.CHARACTER -> {
                    seriesWrap.first.visibility = View.GONE
                    ocWrap.first.visibility = View.GONE
                    masterWrap.first.visibility = View.GONE
                    timelineWrap.first.visibility = View.GONE
                    extraWrap.first.visibility = View.GONE
                    remindCheck.visibility = View.GONE
                    autoStartCheck.visibility = View.GONE
                    dynamicHint.visibility = View.VISIBLE
                    dynamicHint.text = "Thiết lập Character được ghim cứng trong system prompt — dù chat dài đến đâu AI vẫn luôn nhớ bản thân là ai."
                }
                ChatMode.NORMAL -> {
                    seriesWrap.first.visibility = View.GONE
                    ocWrap.first.visibility = View.GONE
                    masterWrap.first.visibility = View.GONE
                    timelineWrap.first.visibility = View.GONE
                    extraWrap.first.visibility = View.GONE
                    remindCheck.visibility = View.GONE
                    autoStartCheck.visibility = View.GONE
                    dynamicHint.visibility = View.VISIBLE
                    dynamicHint.text = "Cuộc trò chuyện văn bản sạch, không gắn prompt nhập vai."
                }
            }
        }

        val rows = listOf(
            listOf(ChatMode.SIRIUS, ChatMode.FREE_RP),
            listOf(ChatMode.CHARACTER, ChatMode.NORMAL)
        )
        rows.forEachIndexed { rIdx, pair ->
            val r = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { cIdx, m ->
                val b = makeBtn(m.label, "#F1F5F9", "#475569", "#CBD5E1", 10f) { syncModeUI(m) }
                modeBtns[m] = b
                r.addView(b, LinearLayout.LayoutParams(0, px(30), 1f).apply {
                    if (cIdx == 0) marginEnd = px(5)
                })
            }
            modeGrid.addView(r, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { if (rIdx == 0) bottomMargin = px(5) })
        }

        shell.addView(modeGrid, fullWidthParams(8))
        shell.addView(identityRow, fullWidthParams(8))
        shell.addView(modelSelectBtn, fullWidthParams(8))
        shell.addView(seriesWrap.first)
        shell.addView(ocWrap.first)
        shell.addView(masterWrap.first)
        shell.addView(timelineWrap.first)
        shell.addView(extraWrap.first)
        shell.addView(charForm.root, fullWidthParams(6))
        shell.addView(remindCheck)
        shell.addView(autoStartCheck)
        shell.addView(dynamicHint, fullWidthParams(9))

        syncModeUI(ChatMode.SIRIUS)

        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(makeBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }, LinearLayout.LayoutParams(0, px(35), 0.9f).apply { marginEnd = px(7) })

        btnRow.addView(makeBtn("Tạo cuộc trò chuyện", "#F48DA2", "#FFFFFF", "#F48DA2") {
            val seriesText = seriesWrap.second.text.toString().trim()
            val rawTitle = titleInput.text.toString().trim()

            if ((chosenMode == ChatMode.SIRIUS || chosenMode == ChatMode.FREE_RP) && seriesText.isEmpty()) {
                Toast.makeText(activity, "Nhập tên bộ muốn roleplay trước nhé!", Toast.LENGTH_SHORT).show()
                return@makeBtn
            }
            if (chosenMode == ChatMode.CHARACTER && rawTitle.isEmpty()) {
                Toast.makeText(activity, "Nhập tên nhân vật trước nhé!", Toast.LENGTH_SHORT).show()
                return@makeBtn
            }

            val finalTitle = rawTitle.ifBlank {
                when (chosenMode) {
                    ChatMode.SIRIUS -> "Sirius • $seriesText"
                    ChatMode.FREE_RP -> seriesText
                    ChatMode.CHARACTER -> "Character"
                    ChatMode.NORMAL -> "Chat mới"
                }
            }
            val id = "conv_" + UUID.randomUUID().toString().replace("-", "").take(10)
            var savedAvatarName = ""
            pickedAvatar?.let { bmp -> savedAvatarName = saveAvatarBitmap(id, bmp) }

            val now = System.currentTimeMillis()
            val rp = RpParams(
                series = seriesText,
                master = masterWrap.second.text.toString().trim(),
                timeline = timelineWrap.second.text.toString().trim(),
                remindChoice = remindCheck.isChecked,
                ocDesc = ocWrap.second.text.toString().trim(),
                extraNote = extraWrap.second.text.toString().trim()
            )
            val charProfile = if (chosenMode == ChatMode.CHARACTER) charForm.readProfile() else CharacterProfile()
            val openingText = if (chosenMode == ChatMode.CHARACTER && charProfile.configEnabled) {
                charProfile.openingMessage.trim()
            } else ""

            val conv = Conversation(
                id = id,
                title = finalTitle,
                mode = chosenMode,
                providerId = chosenProvId,
                modelId = chosenModel,
                avatarColorHex = chosenColor,
                avatarFile = savedAvatarName,
                rpParams = rp,
                updatedAt = now,
                lastPreview = when (chosenMode) {
                    ChatMode.SIRIUS -> "Sirius • $seriesText"
                    ChatMode.FREE_RP -> "Gửi kịch bản mở đầu..."
                    ChatMode.CHARACTER -> openingText.ifBlank {
                        charProfile.shortBio.ifBlank { charProfile.tags.ifBlank { "Character • $finalTitle" } }
                    }.replace('\n', ' ')
                    ChatMode.NORMAL -> "Cuộc trò chuyện mới"
                },
                characterProfile = charProfile
            )
            conversations.add(0, conv)
            saveConversations()
            if (openingText.isNotEmpty()) {
                saveMessages(id, listOf(ChatMsg("assistant", openingText, now)))
            }
            dialog.dismiss()

            listFilter = ListFilter.ALL
            syncFilterSortLabels()
            switchConversation(conv.id)

            if (chosenMode == ChatMode.SIRIUS && autoStartCheck.isChecked) {
                val prov = resolveProviderFor(conv)
                val ready = prov != null && loadApiKey(prov.id).isNotBlank() && resolveModelFor(conv, prov).isNotBlank()
                if (ready) {
                    sendSiriusOpening(conv)
                } else {
                    Toast.makeText(activity, "Đã tạo! Gắn API Key & model rồi bấm 'Bắt đầu nhập vai'.", Toast.LENGTH_LONG).show()
                }
            }
        }, LinearLayout.LayoutParams(0, px(35), 1.4f))
        shell.addView(btnRow)

        dialog = showStyledDialog(wrapScroll(shell))
    }

    // ────────── DIALOG: EDIT EXISTING CHARACTER ──────────
    private fun showEditCharacterDialog(conv: Conversation) {
        var chosenColor = conv.avatarColorHex
        var pickedAvatar: Bitmap? = null
        var avatarCleared = false
        val existingBmp = resolveAvatarBitmap(conv)

        lateinit var dialog: AlertDialog
        val shell = makeDialogShell("Chỉnh sửa Character", "Mọi thay đổi áp dụng ngay vào thiết lập cứng của đoạn chat.")

        val titleInput = makeEditText(conv.title, "Tên nhân vật (VD: Shiroko Blue Archive)...", singleLine = true)
        val preview = CircleAvatarView(activity, existingBmp, conv.title, chosenColor)
        val charForm = CharacterFormController(conv.characterProfile)

        val aiFillBtn = makeBtn("AI tự thêm", "#9B72CF", "#FFFFFF", "#9B72CF", 9.6f) {}
        aiFillBtn.setOnClickListener {
            triggerCharacterAutoFill(aiFillBtn, titleInput, charForm, conv.providerId, conv.modelId) {
                dialog.isShowing
            }
        }

        val identityRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        preview.setOnClickListener {
            requestAvatarPick { bmp ->
                pickedAvatar = bmp
                avatarCleared = false
                preview.update(bmp, titleInput.text.toString().ifBlank { "?" }, chosenColor)
            }
        }
        identityRow.addView(preview, LinearLayout.LayoutParams(px(46), px(46)).apply { marginEnd = px(10) })

        val nameCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val titleLine = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleLine.addView(titleInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        titleLine.addView(aiFillBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(34)).apply {
            marginStart = px(6)
        })
        nameCol.addView(titleLine, fullWidthParams(4))

        val paletteRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        paletteRow.addView(makeBtn("Chọn ảnh", "#EBF3FA", "#2A3B4F", "#CBD5E1", 9.5f) {
            requestAvatarPick { bmp ->
                pickedAvatar = bmp
                avatarCleared = false
                preview.update(bmp, titleInput.text.toString().ifBlank { "?" }, chosenColor)
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(24)).apply { marginEnd = px(6) })
        AVATAR_PALETTE.forEach { hex ->
            val dot = View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(hex))
                }
                setOnClickListener {
                    chosenColor = hex
                    pickedAvatar = null
                    avatarCleared = true
                    preview.update(null, titleInput.text.toString().ifBlank { "?" }, chosenColor)
                }
            }
            paletteRow.addView(dot, LinearLayout.LayoutParams(px(18), px(18)).apply { marginEnd = px(5) })
        }
        nameCol.addView(paletteRow)
        identityRow.addView(nameCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        shell.addView(identityRow, fullWidthParams(8))
        shell.addView(charForm.root, fullWidthParams(6))

        val syncOpeningCheck = CheckBox(activity).apply {
            text = "Cập nhật tin nhắn mở đầu (nếu tin đầu là của AI)"
            textSize = 10f
            setTextColor(Color.parseColor("#475569"))
            isChecked = false
        }
        shell.addView(syncOpeningCheck, fullWidthParams(8))

        val actions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(makeBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }, LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) })
        actions.addView(makeBtn("Lưu Character", "#9B72CF", "#FFFFFF", "#9B72CF") {
            val newTitle = titleInput.text.toString().trim()
            if (newTitle.isEmpty()) {
                Toast.makeText(activity, "Tên nhân vật không được để trống!", Toast.LENGTH_SHORT).show()
                return@makeBtn
            }
            conv.title = newTitle
            conv.avatarColorHex = chosenColor
            if (pickedAvatar != null) {
                conv.avatarFile = saveAvatarBitmap(conv.id, pickedAvatar!!)
            } else if (avatarCleared && conv.avatarFile.isNotEmpty()) {
                File(avatarsDir, conv.avatarFile).delete()
                conv.avatarFile = ""
                avatarCache.remove(conv.id)
            }
            val updatedProfile = charForm.readProfile()
            conv.characterProfile = updatedProfile

            if (syncOpeningCheck.isChecked && updatedProfile.configEnabled && updatedProfile.openingMessage.isNotBlank()) {
                val list = if (activeConvId == conv.id) activeMessages else loadMessagesFromDisk(conv.id).toMutableList()
                val newOpening = updatedProfile.openingMessage.trim()
                if (list.isEmpty()) {
                    list.add(ChatMsg("assistant", newOpening, System.currentTimeMillis()))
                } else if (list.first().role == "assistant") {
                    list[0].text = newOpening
                }
                saveMessages(conv.id, list)
                conv.lastPreview = list.last().text.replace('\n', ' ')
            }

            saveConversations()
            rebuildConversationList()
            if (activeConvId == conv.id) renderActiveChat(scrollToBottom = false, animateLast = false)
            Toast.makeText(activity, "Đã cập nhật ${conv.title}!", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }, LinearLayout.LayoutParams(0, px(34), 1.3f))
        shell.addView(actions)

        dialog = showStyledDialog(wrapScroll(shell))
    }

    private fun nameHint(nameHint: String? = null, nameEditOrNull: EditText?): String =
        nameEditOrNull?.text?.toString()?.trim()?.ifBlank { "N" } ?: (nameHint ?: "N")

    // ────────── CONVERSATION MENU / EDIT IDENTITY ──────────
    private fun showConversationMenuDialog(conv: Conversation) {
        val isChar = conv.mode == ChatMode.CHARACTER
        val options = if (isChar) {
            arrayOf(
                "Chỉnh sửa Character (prompt)",
                "Đổi mô hình (provider / model)",
                "Làm mới tin nhắn",
                "Xóa cuộc trò chuyện"
            )
        } else {
            arrayOf(
                "Đổi tên & avatar",
                "Đổi mô hình (provider / model)",
                "Làm mới tin nhắn",
                "Xóa cuộc trò chuyện"
            )
        }
        AlertDialog.Builder(activity)
            .setTitle(conv.title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> if (isChar) showEditCharacterDialog(conv) else showEditIdentityDialog(conv)
                    1 -> showQuickModelPickerDialog(conv)
                    2 -> {
                        AlertDialog.Builder(activity)
                            .setTitle("Làm mới \"${conv.title}\"?")
                            .setMessage("Xóa toàn bộ tin nhắn trong cuộc trò chuyện này.")
                            .setNegativeButton("Hủy", null)
                            .setPositiveButton("Xóa tin nhắn") { _, _ ->
                                if (generatingConvId == conv.id) cancelActiveRequest()
                                saveMessages(conv.id, emptyList())
                                if (activeConvId == conv.id) activeMessages.clear()
                                conv.lastPreview = "Đã làm mới"
                                conv.unreadCount = 0
                                saveConversations()
                                rebuildConversationList()
                                if (activeConvId == conv.id) renderActiveChat(scrollToBottom = true, animateLast = false)
                            }
                            .show()
                    }
                    3 -> {
                        AlertDialog.Builder(activity)
                            .setTitle("Xóa \"${conv.title}\"?")
                            .setMessage("Cuộc trò chuyện và lịch sử chat sẽ bị xóa khỏi máy.")
                            .setNegativeButton("Hủy", null)
                            .setPositiveButton("Xóa") { _, _ ->
                                if (generatingConvId == conv.id) cancelActiveRequest()
                                conversations.removeAll { it.id == conv.id }
                                chatFile(conv.id).delete()
                                if (conv.avatarFile.isNotEmpty()) File(avatarsDir, conv.avatarFile).delete()
                                avatarCache.remove(conv.id)
                                if (conversations.isEmpty()) {
                                    val def = getDefaultProvider()
                                    conversations.add(
                                        Conversation(
                                            id = "conv_welcome",
                                            title = "Hina",
                                            mode = ChatMode.NORMAL,
                                            providerId = def?.id ?: DEFAULT_GEMINI_ID,
                                            modelId = def?.defaultModel.orEmpty(),
                                            avatarColorHex = "#4B93DA",
                                            avatarFile = "",
                                            rpParams = RpParams(),
                                            updatedAt = System.currentTimeMillis(),
                                            lastPreview = "Cuộc trò chuyện mới"
                                        )
                                    )
                                }
                                saveConversations()
                                if (activeConvId == conv.id) {
                                    activeConvId = conversations.first().id
                                    prefs.edit().putString(KEY_ACTIVE_CONV, activeConvId).apply()
                                    loadMessagesForActive()
                                }
                                rebuildConversationList()
                                renderActiveChat(scrollToBottom = true, animateLast = false)
                            }
                            .show()
                    }
                }
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun showEditIdentityDialog(conv: Conversation) {
        var chosenColor = conv.avatarColorHex
        var pickedAvatar: Bitmap? = null
        val existingBmp = resolveAvatarBitmap(conv)

        lateinit var dialog: AlertDialog
        val shell = makeDialogShell("Đổi tên & avatar", conv.mode.label)
        val preview = CircleAvatarView(activity, existingBmp, conv.title, chosenColor)
        val titleInput = makeEditText(conv.title, "Tên cuộc trò chuyện", singleLine = true)

        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        preview.setOnClickListener {
            requestAvatarPick { bmp ->
                pickedAvatar = bmp
                preview.update(bmp, titleInput.text.toString().ifBlank { "?" }, chosenColor)
            }
        }
        row.addView(preview, LinearLayout.LayoutParams(px(46), px(46)).apply { marginEnd = px(10) })
        row.addView(titleInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        shell.addView(row, fullWidthParams(8))

        val paletteRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        paletteRow.addView(makeBtn("Chọn ảnh", "#EBF3FA", "#2A3B4F", "#CBD5E1", 9.5f) {
            requestAvatarPick { bmp ->
                pickedAvatar = bmp
                preview.update(bmp, titleInput.text.toString().ifBlank { "?" }, chosenColor)
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(26)).apply { marginEnd = px(8) })
        AVATAR_PALETTE.forEach { hex ->
            val dot = View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(hex))
                }
                setOnClickListener {
                    chosenColor = hex
                    pickedAvatar = null
                    preview.update(null, titleInput.text.toString().ifBlank { "?" }, chosenColor)
                }
            }
            paletteRow.addView(dot, LinearLayout.LayoutParams(px(20), px(20)).apply { marginEnd = px(5) })
        }
        shell.addView(paletteRow, fullWidthParams(10))

        val actions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(makeBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }, LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) })
        actions.addView(makeBtn("Lưu", "#F48DA2", "#FFFFFF", "#F48DA2") {
            val newTitle = titleInput.text.toString().trim()
            if (newTitle.isNotEmpty()) conv.title = newTitle
            conv.avatarColorHex = chosenColor
            if (pickedAvatar != null) {
                conv.avatarFile = saveAvatarBitmap(conv.id, pickedAvatar!!)
            } else if (conv.avatarFile.isNotEmpty() && existingBmp != null && pickedAvatar == null && chosenColor != conv.avatarColorHex) {
                File(avatarsDir, conv.avatarFile).delete()
                conv.avatarFile = ""
                avatarCache.remove(conv.id)
            }
            saveConversations()
            rebuildConversationList()
            if (activeConvId == conv.id) renderActiveChat(scrollToBottom = false, animateLast = false)
            dialog.dismiss()
        }, LinearLayout.LayoutParams(0, px(34), 1.2f))
        shell.addView(actions)
        dialog = showStyledDialog(shell)
    }

    // ────────── DIALOG: PROVIDERS & BYOK MODELS ──────────
    private fun showProvidersManagerDialog() {
        lateinit var dialog: AlertDialog
        val shell = makeDialogShell(
            "Nhà cung cấp & API Key (BYOK)",
            "API key mã hóa lưu cục bộ bằng AndroidKeyStore trên máy bạn."
        )

        val defId = prefs.getString(KEY_DEFAULT_PROVIDER, DEFAULT_GEMINI_ID)
        for (prov in providers) {
            val hasKey = loadApiKey(prov.id).isNotBlank()
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardBg("#F6F9FC", 9f, if (prov.id == defId) "#F48DA2" else "#DCE5EF", 1.1f)
                setPadding(px(10), px(8), px(9), px(8))
                setOnClickListener {
                    dialog.dismiss()
                    showProviderEditDialog(prov)
                }
            }
            val info = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            info.addView(TextView(activity).apply {
                text = prov.name + if (prov.id == defId) "  ★" else ""
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#2A3B4F"))
            })
            info.addView(TextView(activity).apply {
                val status = if (hasKey) "Đã gắn key" else "Chưa gắn key"
                val model = prov.defaultModel.ifBlank { "chưa chọn model" }
                text = "${prov.type.label} • $status • $model"
                textSize = 9.5f
                setTextColor(Color.parseColor(if (hasKey) "#0284C7" else "#B45309"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(activity).apply {
                text = "Sửa"
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#4B93DA"))
                setPadding(px(6), px(2), px(4), px(2))
            })
            shell.addView(row, fullWidthParams(6))
        }

        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(makeBtn("+ Thêm nhà cung cấp", "#4B93DA", "#FFFFFF", "#4B93DA", 10.5f) {
            dialog.dismiss()
            showProviderEditDialog(null)
        }, LinearLayout.LayoutParams(0, px(34), 1.3f).apply { marginEnd = px(6) })
        btnRow.addView(makeBtn("Đóng", "#F1F5F9", "#475569", "#CBD5E1", 10.5f) {
            dialog.dismiss()
        }, LinearLayout.LayoutParams(0, px(34), 0.7f))
        shell.addView(btnRow)

        dialog = showStyledDialog(wrapScroll(shell))
    }

    private fun showProviderEditDialog(existing: ProviderConfig?) {
        val isNew = existing == null
        var type = existing?.type ?: ProviderType.OPENAI_COMPAT
        var keyShown = false

        lateinit var dialog: AlertDialog
        val shell = makeDialogShell(
            if (isNew) "Thêm nhà cung cấp mới" else "Cấu hình ${existing!!.name}",
            "Không nhúng sẵn key trong app — mỗi người tự nhập key riêng."
        )

        val nameInput = makeEditText(existing?.name ?: "", "Tên hiển thị (VD: OpenRouter, Proxy riêng...)", singleLine = true)

        val typeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val gemBtn = Button(activity)
        val oaiBtn = Button(activity)

        val baseWrap = makeLabeledField("Base URL (chuẩn OpenAI, kết thúc bằng /v1)", "https://.../v1")
        baseWrap.second.setText(existing?.baseUrl ?: "")

        val keyWrap = makeLabeledField("API Key cá nhân", "Dán API Key vào đây...")
        keyWrap.second.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        if (existing != null) keyWrap.second.setText(loadApiKey(existing.id))
        val eyeBtn = makeBtn("Hiện", "#EFF6FF", "#1E3A5F", "#93C5FD", 9.5f) {
            keyShown = !keyShown
            keyWrap.second.inputType = if (keyShown) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            keyWrap.second.setSelection(keyWrap.second.text.length)
        }
        val keyLine = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        keyWrap.first.removeView(keyWrap.second)
        keyLine.addView(keyWrap.second, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = px(6)
        })
        keyLine.addView(eyeBtn, LinearLayout.LayoutParams(px(52), px(34)))
        keyWrap.first.addView(keyLine)

        val modelWrap = makeLabeledField("Model mặc định (hoặc bấm Tải model)", "Bấm Tải model sau khi nhập key")
        modelWrap.second.setText(existing?.defaultModel ?: "")
        val modelLine = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        modelWrap.first.removeView(modelWrap.second)
        val fetchBtn = makeBtn("Tải model", "#E0F2FE", "#0369A1", "#38BDF8", 9.5f) {}
        modelLine.addView(modelWrap.second, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = px(6)
        })
        modelLine.addView(fetchBtn, LinearLayout.LayoutParams(px(74), px(34)))
        modelWrap.first.addView(modelLine)

        fun syncType(t: ProviderType) {
            type = t
            val isGem = t == ProviderType.GEMINI
            gemBtn.background = cardBg(if (isGem) "#4D5F75" else "#F1F5F9", 8f, if (isGem) "#4D5F75" else "#CBD5E1", 1f)
            gemBtn.setTextColor(Color.parseColor(if (isGem) "#FFFFFF" else "#475569"))
            oaiBtn.background = cardBg(if (!isGem) "#4D5F75" else "#F1F5F9", 8f, if (!isGem) "#4D5F75" else "#CBD5E1", 1f)
            oaiBtn.setTextColor(Color.parseColor(if (!isGem) "#FFFFFF" else "#475569"))
            baseWrap.first.visibility = if (isGem) View.GONE else View.VISIBLE
        }

        gemBtn.apply {
            text = "Gemini API"
            isAllCaps = false
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            backgroundTintList = null
            setOnClickListener { syncType(ProviderType.GEMINI) }
        }
        oaiBtn.apply {
            text = "OpenAI-Compatible"
            isAllCaps = false
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            backgroundTintList = null
            setOnClickListener { syncType(ProviderType.OPENAI_COMPAT) }
        }
        typeRow.addView(gemBtn, LinearLayout.LayoutParams(0, px(30), 1f).apply { marginEnd = px(6) })
        typeRow.addView(oaiBtn, LinearLayout.LayoutParams(0, px(30), 1f))
        syncType(type)

        fetchBtn.setOnClickListener {
            val k = keyWrap.second.text.toString().trim()
            val b = baseWrap.second.text.toString().trim()
            if (k.isEmpty()) {
                Toast.makeText(activity, "Nhập API Key trước khi tải model!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (type == ProviderType.OPENAI_COMPAT && !b.startsWith("http")) {
                Toast.makeText(activity, "Nhập Base URL bắt đầu bằng https:// hoặc http://", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            fetchBtn.isEnabled = false
            fetchBtn.text = "..."
            val tSnap = type
            Thread {
                try {
                    val models = fetchModels(tSnap, b, k)
                    activity.runOnUiThread {
                        if (isReleased || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        fetchBtn.isEnabled = true
                        fetchBtn.text = "Tải model"
                        if (models.isEmpty()) {
                            Toast.makeText(activity, "Không thấy model khả dụng từ key này.", Toast.LENGTH_LONG).show()
                        } else {
                            AlertDialog.Builder(activity)
                                .setTitle("Chọn model (${models.size})")
                                .setItems(models.toTypedArray()) { _, which ->
                                    modelWrap.second.setText(models[which])
                                }
                                .setNegativeButton("Đóng", null)
                                .show()
                        }
                    }
                } catch (e: Exception) {
                    activity.runOnUiThread {
                        if (isReleased || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        fetchBtn.isEnabled = true
                        fetchBtn.text = "Tải model"
                        showSimpleError("Lỗi tải model", humanizeError(e))
                    }
                }
            }.start()
        }

        val defaultCheck = CheckBox(activity).apply {
            text = "Đặt làm nhà cung cấp mặc định"
            textSize = 10.5f
            setTextColor(Color.parseColor("#334155"))
            isChecked = isNew || existing!!.id == prefs.getString(KEY_DEFAULT_PROVIDER, DEFAULT_GEMINI_ID)
        }

        shell.addView(nameInput, fullWidthParams(6))
        shell.addView(typeRow, fullWidthParams(6))
        shell.addView(baseWrap.first)
        shell.addView(keyWrap.first)
        shell.addView(modelWrap.first)
        shell.addView(defaultCheck, fullWidthParams(8))

        val actions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        if (!isNew && providers.size > 1) {
            actions.addView(makeBtn("Xóa", "#FEE2E2", "#B91C1C", "#FCA5A5", 10f) {
                providers.removeAll { it.id == existing!!.id }
                saveApiKey(existing!!.id, "")
                if (prefs.getString(KEY_DEFAULT_PROVIDER, null) == existing.id) {
                    prefs.edit().putString(KEY_DEFAULT_PROVIDER, providers.first().id).apply()
                }
                saveProviders()
                refreshHeaderModelPill()
                dialog.dismiss()
            }, LinearLayout.LayoutParams(0, px(34), 0.7f).apply { marginEnd = px(6) })
        }
        actions.addView(makeBtn("Xóa Key", "#FFF7ED", "#C2410C", "#FDBA74", 10f) {
            if (existing != null) saveApiKey(existing.id, "")
            keyWrap.second.setText("")
            refreshHeaderModelPill()
            Toast.makeText(activity, "Đã xóa API Key!", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, px(34), 0.85f).apply { marginEnd = px(6) })

        actions.addView(makeBtn("Lưu", "#4B93DA", "#FFFFFF", "#4B93DA", 10.5f) {
            val nm = nameInput.text.toString().trim().ifBlank { type.label }
            val b = baseWrap.second.text.toString().trim().trimEnd('/')
            val k = keyWrap.second.text.toString().trim()
            val m = modelWrap.second.text.toString().trim()
            if (type == ProviderType.OPENAI_COMPAT && b.isNotEmpty() && !b.startsWith("http")) {
                Toast.makeText(activity, "Base URL phải bắt đầu bằng https:// hoặc http://", Toast.LENGTH_SHORT).show()
                return@makeBtn
            }
            val savedId = if (existing == null) {
                val id = "prov_" + UUID.randomUUID().toString().replace("-", "").take(8)
                providers.add(ProviderConfig(id, nm, type, b, m))
                id
            } else {
                existing.name = nm
                existing.type = type
                existing.baseUrl = b
                existing.defaultModel = m
                existing.id
            }
            saveApiKey(savedId, k)
            if (defaultCheck.isChecked) {
                prefs.edit().putString(KEY_DEFAULT_PROVIDER, savedId).apply()
            }
            saveProviders()
            refreshHeaderModelPill()
            Toast.makeText(activity, "Đã lưu $nm!", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }, LinearLayout.LayoutParams(0, px(34), 1.15f))
        shell.addView(actions)

        dialog = showStyledDialog(wrapScroll(shell))
    }

    private fun showQuickModelPickerDialog(conv: Conversation) {
        showModelChoiceDialog(conv.providerId, conv.modelId) { pId, mId ->
            conv.providerId = pId
            conv.modelId = mId
            saveConversations()
            refreshHeaderModelPill()
            Toast.makeText(activity, "Đã chuyển model cho \"${conv.title}\"!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showModelChoiceDialog(
        currentProvId: String,
        currentModelId: String,
        onChosen: (String, String) -> Unit
    ) {
        var selectedProv = providers.firstOrNull { it.id == currentProvId } ?: getDefaultProvider()
        if (selectedProv == null) {
            showProvidersManagerDialog()
            return
        }

        lateinit var dialog: AlertDialog
        val shell = makeDialogShell("Chọn nhà cung cấp & model", "Có thể chọn riêng model cho từng cuộc trò chuyện.")

        val provBtn = TextView(activity).apply {
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#2A3B4F"))
            background = cardBg("#F4F8FC", 8f, "#CBD5E1", 1f)
            setPadding(px(10), px(8), px(10), px(8))
        }
        val modelInput = makeEditText(currentModelId.ifBlank { selectedProv!!.defaultModel }, "Tên model ID...", singleLine = true)
        fun syncProvText() {
            provBtn.text = "Nhà cung cấp: ${selectedProv?.name ?: ""}  ▾"
        }
        syncProvText()
        provBtn.setOnClickListener {
            val names = providers.map { it.name }.toTypedArray()
            AlertDialog.Builder(activity)
                .setTitle("Chọn nhà cung cấp")
                .setItems(names) { _, which ->
                    selectedProv = providers[which]
                    syncProvText()
                    modelInput.setText(selectedProv?.defaultModel.orEmpty())
                }
                .show()
        }

        val fetchBtn = makeBtn("Tải model", "#E0F2FE", "#0369A1", "#38BDF8", 10f) {
            val sp = selectedProv ?: return@makeBtn
            val k = loadApiKey(sp.id)
            if (k.isBlank()) {
                Toast.makeText(activity, "Chưa gắn API Key cho ${sp.name}!", Toast.LENGTH_SHORT).show()
                return@makeBtn
            }
            Toast.makeText(activity, "Đang tải danh sách model...", Toast.LENGTH_SHORT).show()
            Thread {
                try {
                    val models = fetchModels(sp.type, sp.baseUrl, k)
                    activity.runOnUiThread {
                        if (isReleased || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        if (models.isEmpty()) {
                            Toast.makeText(activity, "Không thấy model khả dụng.", Toast.LENGTH_LONG).show()
                        } else {
                            AlertDialog.Builder(activity)
                                .setTitle("Chọn model (${models.size})")
                                .setItems(models.toTypedArray()) { _, which ->
                                    modelInput.setText(models[which])
                                }
                                .show()
                        }
                    }
                } catch (e: Exception) {
                    activity.runOnUiThread {
                        if (isReleased || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        showSimpleError("Lỗi tải model", humanizeError(e))
                    }
                }
            }.start()
        }

        val modelRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        modelRow.addView(modelInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = px(6) })
        modelRow.addView(fetchBtn, LinearLayout.LayoutParams(px(74), px(34)))

        shell.addView(provBtn, fullWidthParams(7))
        shell.addView(modelRow, fullWidthParams(10))

        val actions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(makeBtn("Quản lý API", "#F1F5F9", "#334155", "#CBD5E1", 10f) {
            dialog.dismiss()
            showProvidersManagerDialog()
        }, LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) })
        actions.addView(makeBtn("Áp dụng", "#4B93DA", "#FFFFFF", "#4B93DA", 10.5f) {
            val sp = selectedProv ?: return@makeBtn
            onChosen(sp.id, modelInput.text.toString().trim())
            dialog.dismiss()
        }, LinearLayout.LayoutParams(0, px(34), 1.2f))
        shell.addView(actions)

        dialog = showStyledDialog(shell)
    }

    // ────────── MESSAGE & HELP DIALOGS ──────────
    private fun showMessageActionsDialog(index: Int, msg: ChatMsg) {
        val opts = arrayOf("Chép nội dung", "Sửa tin nhắn", "Xóa riêng tin này", "Xóa từ tin này trở xuống")
        AlertDialog.Builder(activity)
            .setTitle("Thao tác tin nhắn")
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> copyText("momotalk_msg", msg.text, "Đã chép tin nhắn!")
                    1 -> showEditMsgDialog(index, msg)
                    2 -> {
                        if (index in activeMessages.indices) {
                            activeMessages.removeAt(index)
                            syncPreviewAndSaveActive()
                        }
                    }
                    3 -> {
                        if (index in activeMessages.indices) {
                            while (activeMessages.size > index) activeMessages.removeAt(activeMessages.lastIndex)
                            syncPreviewAndSaveActive()
                        }
                    }
                }
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun showEditMsgDialog(index: Int, msg: ChatMsg) {
        lateinit var dialog: AlertDialog
        val shell = makeDialogShell("Sửa tin nhắn", if (msg.role == "user") "Của bạn" else "Của AI")
        val edit = makeEditText(msg.text, "", singleLine = false, minLines = 3)
        shell.addView(edit, fullWidthParams(9))
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(makeBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }, LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) })
        row.addView(makeBtn("Lưu", "#4B93DA", "#FFFFFF", "#4B93DA") {
            val txt = edit.text.toString().trim()
            if (txt.isNotEmpty() && index in activeMessages.indices) {
                activeMessages[index].text = txt
                syncPreviewAndSaveActive()
            }
            dialog.dismiss()
        }, LinearLayout.LayoutParams(0, px(34), 1.2f))
        shell.addView(row)
        dialog = showStyledDialog(wrapScroll(shell))
    }

    private fun syncPreviewAndSaveActive() {
        val conv = currentConversation() ?: return
        saveMessages(conv.id, activeMessages)
        conv.lastPreview = activeMessages.lastOrNull()?.text?.replace('\n', ' ') ?: conv.mode.label
        saveConversations()
        rebuildConversationList()
        renderActiveChat(scrollToBottom = false, animateLast = false)
    }

    private fun showNotationHelpDialog() {
        AlertDialog.Builder(activity)
            .setTitle("Quy ước & Hướng dẫn MomoTalk")
            .setMessage(
                "• [nội dung] : Tin nhắn ngoài roleplay (OOC)\n" +
                "• \"nội dung\" : Lời thoại nhân vật nói ra\n" +
                "• *nội tâm* : Suy nghĩ thầm của nhân vật\n\n" +
                "• Thanh bên trái: icon trần + tạo đoạn chat mới (Sirius / Tự do / Character / Thường), icon tầng để đổi nhanh model cho đoạn chat hiện tại, icon chìa khóa để gắn API Key riêng (BYOK)."
            )
            .setPositiveButton("Đã hiểu", null)
            .show()
    }

    private fun showSimpleError(title: String, msg: String) {
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(msg)
            .setNegativeButton("Chép lỗi") { _, _ -> copyText("momotalk_err", msg, "Đã chép lỗi!") }
            .setPositiveButton("Đóng", null)
            .show()
    }

    private fun requestAvatarPick(onPicked: (Bitmap) -> Unit) {
        pendingAvatarCallback = onPicked
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        @Suppress("DEPRECATION")
        activity.startActivityForResult(intent, REQ_PICK_AVATAR)
    }

    // ────────── STATE & PERSISTENCE ──────────
    private fun switchConversation(id: String) {
        if (id == activeConvId) return
        activeConvId = id
        prefs.edit().putString(KEY_ACTIVE_CONV, id).apply()
        currentConversation()?.unreadCount = 0
        saveConversations()
        loadMessagesForActive()
        rebuildConversationList()
        renderActiveChat(scrollToBottom = true, animateLast = false)
    }

    private fun currentConversation(): Conversation? =
        conversations.firstOrNull { it.id == activeConvId } ?: conversations.firstOrNull()

    private fun getDefaultProvider(): ProviderConfig? {
        val defId = prefs.getString(KEY_DEFAULT_PROVIDER, DEFAULT_GEMINI_ID)
        return providers.firstOrNull { it.id == defId } ?: providers.firstOrNull()
    }

    private fun refreshHeaderModelPill() {
        val conv = currentConversation()
        val prov = conv?.let { resolveProviderFor(it) } ?: getDefaultProvider()
        val pill = headerModelPill ?: return
        if (prov == null) {
            pill.text = "Chưa gắn API"
            return
        }
        val hasKey = loadApiKey(prov.id).isNotBlank()
        val m = conv?.let { resolveModelFor(it, prov) } ?: prov.defaultModel
        pill.text = when {
            !hasKey -> "${prov.name} • chưa có key"
            m.isBlank() -> "${prov.name} • chọn model"
            else -> m
        }
    }

    private fun loadProviders() {
        providers.clear()
        val raw = prefs.getString(KEY_PROVIDERS, null)
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    providers.add(
                        ProviderConfig(
                            id = o.safeStr("id").ifBlank { "prov_$i" },
                            name = o.safeStr("name").ifBlank { "API" },
                            type = ProviderType.fromId(o.safeStr("type")),
                            baseUrl = o.safeStr("baseUrl"),
                            defaultModel = o.safeStr("defaultModel")
                        )
                    )
                }
            } catch (_: Exception) {}
        }
        if (providers.isEmpty()) {
            providers.add(
                ProviderConfig(
                    id = DEFAULT_GEMINI_ID,
                    name = "Gemini API",
                    type = ProviderType.GEMINI,
                    baseUrl = "",
                    defaultModel = ""
                )
            )
            saveProviders()
        }
    }

    private fun saveProviders() {
        val arr = JSONArray()
        for (p in providers) {
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("type", p.type.id)
                put("baseUrl", p.baseUrl)
                put("defaultModel", p.defaultModel)
            })
        }
        prefs.edit().putString(KEY_PROVIDERS, arr.toString()).apply()
    }

    private fun loadConversations() {
        conversations.clear()
        if (!convsFile.exists()) return
        try {
            val arr = JSONArray(convsFile.readText(Charsets.UTF_8))
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                conversations.add(
                    Conversation(
                        id = o.safeStr("id").replace(SAFE_ID_REGEX, "").ifBlank { "conv_$i" },
                        title = o.safeStr("title").ifBlank { "Chat" },
                        mode = ChatMode.fromId(o.safeStr("mode")),
                        providerId = o.safeStr("providerId").ifBlank { DEFAULT_GEMINI_ID },
                        modelId = o.safeStr("modelId"),
                        avatarColorHex = o.safeStr("avatarColorHex").ifBlank { "#4B93DA" },
                        avatarFile = o.safeStr("avatarFile"),
                        rpParams = RpParams.fromJson(o.optJSONObject("rpParams")),
                        updatedAt = o.optLong("updatedAt", 0L),
                        lastPreview = o.safeStr("lastPreview"),
                        unreadCount = o.optInt("unreadCount", 0),
                        characterProfile = CharacterProfile.fromJson(o.optJSONObject("characterProfile"))
                    )
                )
            }
        } catch (_: Exception) {}
    }

    private fun saveConversations() {
        try {
            val arr = JSONArray()
            for (c in conversations) {
                arr.put(JSONObject().apply {
                    put("id", c.id)
                    put("title", c.title)
                    put("mode", c.mode.id)
                    put("providerId", c.providerId)
                    put("modelId", c.modelId)
                    put("avatarColorHex", c.avatarColorHex)
                    put("avatarFile", c.avatarFile)
                    put("rpParams", c.rpParams.toJson())
                    put("updatedAt", c.updatedAt)
                    put("lastPreview", c.lastPreview)
                    put("unreadCount", c.unreadCount)
                    put("characterProfile", c.characterProfile.toJson())
                })
            }
            convsFile.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    private fun chatFile(convId: String): File =
        File(chatsDir, "${convId.replace(SAFE_ID_REGEX, "_")}.json")

    private fun loadMessagesForActive() {
        activeMessages.clear()
        activeMessages.addAll(loadMessagesFromDisk(activeConvId))
    }

    private fun loadMessagesFromDisk(convId: String): List<ChatMsg> {
        val f = chatFile(convId)
        if (!f.exists()) return emptyList()
        val out = mutableListOf<ChatMsg>()
        try {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val role = if (o.safeStr("role") == "user") "user" else "assistant"
                val txt = o.safeStr("text")
                if (txt.isNotEmpty()) out.add(ChatMsg(role, txt, o.optLong("ts", 0L)))
            }
        } catch (_: Exception) {}
        return out
    }

    private fun saveMessages(convId: String, msgs: List<ChatMsg>) {
        try {
            val arr = JSONArray()
            for (m in msgs) {
                arr.put(JSONObject().apply {
                    put("role", m.role)
                    put("text", m.text)
                    put("ts", m.ts)
                })
            }
            chatFile(convId).writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    // ────────── AVATAR STORAGE ──────────
    private fun decodeSquareAvatar(uri: Uri, targetPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            activity.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > targetPx * 2 && bounds.outHeight / sample > targetPx * 2) {
                sample *= 2
            }
            val raw = activity.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return null
            val minSide = minOf(raw.width, raw.height)
            val crop = Bitmap.createBitmap(
                raw,
                (raw.width - minSide) / 2,
                (raw.height - minSide) / 2,
                minSide,
                minSide
            )
            Bitmap.createScaledBitmap(crop, targetPx, targetPx, true)
        } catch (_: Exception) {
            null
        }
    }

    private fun saveAvatarBitmap(convId: String, bmp: Bitmap): String {
        val fileName = "${convId.replace(SAFE_ID_REGEX, "_")}.jpg"
        val out = File(avatarsDir, fileName)
        return try {
            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            avatarCache[convId] = bmp
            fileName
        } catch (_: Exception) {
            ""
        }
    }

    private fun resolveAvatarBitmap(conv: Conversation): Bitmap? {
        if (conv.avatarFile.isEmpty()) return null
        avatarCache[conv.id]?.let { return it }
        val f = File(avatarsDir, conv.avatarFile)
        if (!f.exists()) return null
        return BitmapFactory.decodeFile(f.absolutePath)?.also { avatarCache[conv.id] = it }
    }

    // ────────── ANDROID KEYSTORE ENCRYPTION ──────────
    private fun saveApiKey(providerId: String, plainKey: String) {
        val k = KEY_ENC_PREFIX + providerId
        if (plainKey.isBlank()) {
            prefs.edit().remove(k).apply()
            return
        }
        prefs.edit().putString(k, encryptSecret(plainKey)).apply()
    }

    private fun loadApiKey(providerId: String): String {
        val stored = prefs.getString(KEY_ENC_PREFIX + providerId, "") ?: ""
        return if (stored.isEmpty()) "" else decryptSecret(stored)
    }

    private fun getOrCreateKey(): SecretKey? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        return try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey) ?: run {
                val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                kg.init(
                    KeyGenParameterSpec.Builder(
                        KEYSTORE_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build()
                )
                kg.generateKey()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun encryptSecret(plain: String): String {
        val key = getOrCreateKey()
            ?: return "b64:" + Base64.encodeToString(plain.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key)
            val iv = Base64.encodeToString(c.iv, Base64.NO_WRAP)
            val enc = Base64.encodeToString(c.doFinal(plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
            "gcm:$iv:$enc"
        } catch (_: Exception) {
            "b64:" + Base64.encodeToString(plain.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }
    }

    private fun decryptSecret(stored: String): String = try {
        when {
            stored.startsWith("gcm:") -> {
                val parts = stored.split(":")
                if (parts.size != 3) "" else {
                    val key = getOrCreateKey() ?: return ""
                    val c = Cipher.getInstance("AES/GCM/NoPadding")
                    c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.decode(parts[1], Base64.NO_WRAP)))
                    String(c.doFinal(Base64.decode(parts[2], Base64.NO_WRAP)), Charsets.UTF_8)
                }
            }
            stored.startsWith("b64:") -> String(Base64.decode(stored.removePrefix("b64:"), Base64.NO_WRAP), Charsets.UTF_8)
            else -> ""
        }
    } catch (_: Exception) { "" }

    // ────────── ANIMATIONS & SMALL HELPERS ──────────
    private fun playOpenAnimation() {
        val dim = dimLayer ?: return
        val card = windowCard ?: return
        dim.alpha = 0f
        card.alpha = 0f
        card.scaleX = 0.90f
        card.scaleY = 0.90f
        card.translationY = px(20).toFloat()

        dim.animate().alpha(1f).setDuration(220L).start()
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(290L)
            .setInterpolator(OvershootInterpolator(1.2f))
            .start()
    }

    private fun playBubblePopIn(v: View) {
        v.alpha = 0f
        v.scaleX = 0.80f
        v.scaleY = 0.80f
        v.translationY = px(14).toFloat()
        v.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(260L)
            .setInterpolator(OvershootInterpolator(1.75f))
            .start()
    }

    private fun bounceView(v: View) {
        v.animate().cancel()
        v.scaleX = 0.84f
        v.scaleY = 0.84f
        v.animate().scaleX(1f).scaleY(1f).setDuration(210L).setInterpolator(OvershootInterpolator(2.2f)).start()
    }

    private fun JSONObject.safeStr(key: String): String = if (isNull(key)) "" else optString(key, "")

    private fun makeDialogShell(title: String, sub: String): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = cardBg("#FFFFFF", 13f, "#F48DA2", 1.3f)
        setPadding(px(15), px(12), px(15), px(12))
        addView(TextView(activity).apply {
            text = title
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#2A3B4F"))
        })
        addView(TextView(activity).apply {
            text = sub
            textSize = 9.8f
            setTextColor(Color.parseColor("#64748B"))
            setPadding(0, px(2), 0, px(8))
        })
    }

    private fun makeLabeledField(
        label: String,
        hintText: String,
        multiLine: Boolean = false
    ): Pair<LinearLayout, EditText> {
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = fullWidthParams(6)
        }
        wrap.addView(TextView(activity).apply {
            text = label
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#3E5066"))
            setPadding(px(1), 0, 0, px(2))
        })
        val ed = makeEditText("", hintText, singleLine = !multiLine, minLines = if (multiLine) 2 else 1)
        wrap.addView(ed)
        return wrap to ed
    }

    private fun makeEditText(
        initial: String,
        hintText: String,
        singleLine: Boolean,
        minLines: Int = 1
    ): EditText = EditText(activity).apply {
        setText(initial)
        hint = hintText
        textSize = 11.2f
        setTextColor(Color.parseColor("#1E293B"))
        setHintTextColor(Color.parseColor("#94A3B8"))
        background = cardBg("#F6F9FC", 8f, "#CBD5E1", 1f)
        setPadding(px(10), px(7), px(10), px(7))
        isSingleLine = singleLine
        if (!singleLine) {
            gravity = Gravity.TOP or Gravity.START
            setMinLines(minLines)
            setMaxLines(5)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
    }

    private fun makeBtn(
        label: String,
        bgHex: String,
        fgHex: String,
        strokeHex: String,
        textSp: Float = 11f,
        onClick: () -> Unit
    ): Button = Button(activity).apply {
        text = label
        isAllCaps = false
        textSize = textSp
        setTextColor(Color.parseColor(fgHex))
        setTypeface(null, Typeface.BOLD)
        background = cardBg(bgHex, 8f, strokeHex, 1f)
        backgroundTintList = null
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        setPadding(px(10), 0, px(10), 0)
        setOnClickListener { onClick() }
    }

    private fun fullWidthParams(bottomDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = px(bottomDp) }

    private fun wrapScroll(view: View): ScrollView = ScrollView(activity).apply {
        background = ColorDrawable(Color.TRANSPARENT)
        addView(view)
    }

    private fun showStyledDialog(content: View): AlertDialog =
        AlertDialog.Builder(activity).setView(content).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            show()
        }

    private fun copyText(label: String, text: String, toast: String) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(activity, toast, Toast.LENGTH_SHORT).show()
    }

    private fun makeDivider(hex: String, heightDp: Int): View = View(activity).apply {
        setBackgroundColor(Color.parseColor(hex))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(heightDp).coerceAtLeast(1))
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
    )

    private fun cardBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float): GradientDrawable {
        val d = activity.resources.displayMetrics.density
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * d
            if (strokeDp > 0f) {
                setStroke((strokeDp * d).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
            }
        }
    }

    private fun topRoundedBg(fillHex: String, radiusDp: Float): GradientDrawable {
        val r = radiusDp * activity.resources.displayMetrics.density
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }

    private fun bottomLeftRoundedBg(fillHex: String, radiusDp: Float): GradientDrawable {
        val r = radiusDp * activity.resources.displayMetrics.density
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, r, r)
        }
    }

    private fun bottomRightRoundedBg(fillHex: String, radiusDp: Float): GradientDrawable {
        val r = radiusDp * activity.resources.displayMetrics.density
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, 0f, 0f)
        }
    }

    private fun px(v: Int): Int = (v * activity.resources.displayMetrics.density).toInt()
    private fun px(v: Float): Int = (v * activity.resources.displayMetrics.density).toInt()

    // ────────── CUSTOM VECTOR VIEWS (ZERO EXTERNAL ASSETS) ──────────
    private class CircleAvatarView(
        context: Context,
        private var bmp: Bitmap?,
        private var title: String,
        private var fallbackHex: String
    ) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val shaderMatrix = Matrix()

        fun update(newBmp: Bitmap?, newTitle: String, newHex: String) {
            bmp = newBmp
            title = newTitle
            fallbackHex = newHex
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = minOf(w, h) * 0.5f
            if (r <= 1f) return
            val b = bmp
            if (b != null) {
                val shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                val scale = maxOf(w / b.width.toFloat(), h / b.height.toFloat())
                val dx = (w - b.width * scale) * 0.5f
                val dy = (h - b.height * scale) * 0.5f
                shaderMatrix.setScale(scale, scale)
                shaderMatrix.postTranslate(dx, dy)
                shader.setLocalMatrix(shaderMatrix)
                fillPaint.shader = shader
                canvas.drawCircle(w * 0.5f, h * 0.5f, r, fillPaint)
            } else {
                fillPaint.shader = null
                fillPaint.color = try { Color.parseColor(fallbackHex) } catch (_: Exception) { Color.parseColor("#4B93DA") }
                canvas.drawCircle(w * 0.5f, h * 0.5f, r, fillPaint)
                textPaint.textSize = r * 0.92f
                val ch = title.trim().take(1).uppercase(Locale.US).ifEmpty { "?" }
                val ty = h * 0.5f - (textPaint.descent() + textPaint.ascent()) * 0.5f
                canvas.drawText(ch, w * 0.5f, ty, textPaint)
            }
        }
    }

    private class MomoPeachLogoView(context: Context) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val path = Path()
        override fun onDraw(canvas: Canvas) {
            val s = minOf(width, height).toFloat()
            if (s <= 2f) return
            path.reset()
            path.moveTo(s * 0.5f, s * 0.16f)
            path.cubicTo(s * 0.86f, s * 0.24f, s * 0.92f, s * 0.72f, s * 0.5f, s * 0.88f)
            path.cubicTo(s * 0.08f, s * 0.72f, s * 0.14f, s * 0.24f, s * 0.5f, s * 0.16f)
            path.close()
            canvas.drawPath(path, p)

            p.color = Color.parseColor("#F48DA2")
            p.style = Paint.Style.STROKE
            p.strokeWidth = s * 0.08f
            p.strokeCap = Paint.Cap.ROUND
            path.reset()
            path.moveTo(s * 0.5f, s * 0.18f)
            path.quadTo(s * 0.55f, s * 0.45f, s * 0.34f, s * 0.62f)
            canvas.drawPath(path, p)
            p.style = Paint.Style.FILL
            p.color = Color.WHITE
        }
    }

    private enum class RailIconType { CHAT_BUBBLE, PLUS_BARE, MODEL_LAYERS, KEY_API, SEARCH, CLOSE_X }

    private class RailIconView(
        context: Context,
        private val type: RailIconType,
        private val tintColor: Int
    ) : View(context) {
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = tintColor
        }
        private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = tintColor
        }
        private val path = Path()
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val s = minOf(w, h)
            if (s <= 2f) return
            val cx = w * 0.5f
            val cy = h * 0.5f
            when (type) {
                RailIconType.CHAT_BUBBLE -> {
                    rect.set(cx - s * 0.38f, cy - s * 0.32f, cx + s * 0.38f, cy + s * 0.18f)
                    canvas.drawRoundRect(rect, s * 0.12f, s * 0.12f, fillP)
                    path.reset()
                    path.moveTo(cx - s * 0.18f, cy + s * 0.16f)
                    path.lineTo(cx - s * 0.28f, cy + s * 0.38f)
                    path.lineTo(cx + s * 0.02f, cy + s * 0.16f)
                    path.close()
                    canvas.drawPath(path, fillP)
                    fillP.color = Color.parseColor("#62758C")
                    for (i in -1..1) canvas.drawCircle(cx + i * s * 0.16f, cy - s * 0.07f, s * 0.055f, fillP)
                    fillP.color = tintColor
                }
                RailIconType.PLUS_BARE -> {
                    strokeP.strokeWidth = s * 0.12f
                    canvas.drawLine(cx - s * 0.28f, cy, cx + s * 0.28f, cy, strokeP)
                    canvas.drawLine(cx, cy - s * 0.28f, cx, cy + s * 0.28f, strokeP)
                }
                RailIconType.MODEL_LAYERS -> {
                    strokeP.strokeWidth = s * 0.08f
                    path.reset()
                    path.moveTo(cx, cy - s * 0.30f)
                    path.lineTo(cx + s * 0.32f, cy - s * 0.10f)
                    path.lineTo(cx, cy + s * 0.08f)
                    path.lineTo(cx - s * 0.32f, cy - s * 0.10f)
                    path.close()
                    canvas.drawPath(path, strokeP)
                    path.reset()
                    path.moveTo(cx - s * 0.30f, cy + s * 0.08f)
                    path.lineTo(cx, cy + s * 0.26f)
                    path.lineTo(cx + s * 0.30f, cy + s * 0.08f)
                    canvas.drawPath(path, strokeP)
                }
                RailIconType.KEY_API -> {
                    strokeP.strokeWidth = s * 0.09f
                    canvas.drawCircle(cx - s * 0.15f, cy, s * 0.17f, strokeP)
                    canvas.drawLine(cx + s * 0.02f, cy, cx + s * 0.34f, cy, strokeP)
                    canvas.drawLine(cx + s * 0.22f, cy, cx + s * 0.22f, cy + s * 0.15f, strokeP)
                    canvas.drawLine(cx + s * 0.34f, cy, cx + s * 0.34f, cy + s * 0.12f, strokeP)
                }
                RailIconType.SEARCH -> {
                    strokeP.strokeWidth = s * 0.13f
                    canvas.drawCircle(cx - s * 0.08f, cy - s * 0.08f, s * 0.28f, strokeP)
                    canvas.drawLine(cx + s * 0.12f, cy + s * 0.12f, cx + s * 0.36f, cy + s * 0.36f, strokeP)
                }
                RailIconType.CLOSE_X -> {
                    strokeP.strokeWidth = s * 0.09f
                    canvas.drawLine(cx - s * 0.22f, cy - s * 0.22f, cx + s * 0.22f, cy + s * 0.22f, strokeP)
                    canvas.drawLine(cx + s * 0.22f, cy - s * 0.22f, cx - s * 0.22f, cy + s * 0.22f, strokeP)
                }
            }
        }
    }

    private class SendArrowView(context: Context) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8C9BAA")
            style = Paint.Style.FILL
        }
        private val path = Path()
        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            path.reset()
            path.moveTo(w * 0.16f, h * 0.16f)
            path.lineTo(w * 0.90f, h * 0.50f)
            path.lineTo(w * 0.16f, h * 0.84f)
            path.lineTo(w * 0.30f, h * 0.50f)
            path.close()
            canvas.drawPath(path, p)
        }
    }
}
