package com.wh1tesh1t.hlwst.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.view.Choreographer
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.wh1tesh1t.hlwst.R
import com.wh1tesh1t.hlwst.model.StudioModel
import com.wh1tesh1t.hlwst.model.StudioModelReader
import com.wh1tesh1t.hlwst.model.StudioModelRuntimeState
import com.wh1tesh1t.hlwst.render.StudioModelRenderer
import com.wh1tesh1t.hlwst.render.TexturePreviewOverride
import com.wh1tesh1t.hlwst.ui.components.TextureOverlayPreview
import com.wh1tesh1t.hlwst.ui.components.TextureFlagsControl
import com.wh1tesh1t.hlwst.ui.components.AttachmentLabelsOverlay
import com.wh1tesh1t.hlwst.ui.components.AnimationContactSheetView
import com.wh1tesh1t.hlwst.ui.components.CheckerboardView
import com.wh1tesh1t.hlwst.ui.components.TextureUvOverlay
import com.wh1tesh1t.hlwst.ui.components.ModelComparisonOverlayView
import com.wh1tesh1t.hlwst.ui.components.OverlayToggleControl
import com.wh1tesh1t.hlwst.ui.components.ColorPickerView
import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONException

class MainActivity : ComponentActivity() {
    private enum class EditorPage(val titleResource: Int, val icon: Int) {
        MODEL(R.string.page_view, R.drawable.ic_preview),
        BONES(R.string.page_bones, R.drawable.ic_bone),
        TEXTURES(R.string.page_textures, R.drawable.ic_overlay)
    }

    private fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    private fun requestAllFilesAccessIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || hasAllFilesAccess()) return
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.all_files_access_title)
            .setMessage(R.string.all_files_access_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.all_files_access_open_settings) { _, _ ->
                openAllFilesAccessSettings()
            }
            .show()
    }

    private fun openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val appSettingsIntent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:$packageName")
        )
        awaitingAllFilesAccessSettings = true
        try {
            startActivity(appSettingsIntent)
        } catch (error: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (fallbackError: ActivityNotFoundException) {
                awaitingAllFilesAccessSettings = false
                showError(getString(R.string.all_files_access_settings_error))
            } catch (fallbackError: SecurityException) {
                awaitingAllFilesAccessSettings = false
                showError(getString(R.string.all_files_access_settings_error))
            }
        } catch (error: SecurityException) {
            awaitingAllFilesAccessSettings = false
            showError(getString(R.string.all_files_access_settings_error))
        }
    }

    private enum class KeyBindingAction(
        val titleResource: Int,
        val defaultKeyCode: Int,
        val defaultModifiers: Int
    ) {
        OPEN_MODEL(R.string.keybind_open_model, KeyEvent.KEYCODE_O, KeyEvent.META_CTRL_ON),
        SAVE_MODEL(R.string.keybind_save_model, KeyEvent.KEYCODE_S, KeyEvent.META_CTRL_ON),
        SAVE_MODEL_AS(
            R.string.keybind_save_model_as,
            KeyEvent.KEYCODE_S,
            KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON
        ),
        UNDO(R.string.keybind_undo, KeyEvent.KEYCODE_Z, KeyEvent.META_CTRL_ON),
        REDO(R.string.keybind_redo, KeyEvent.KEYCODE_Y, KeyEvent.META_CTRL_ON),
        VIEW_PAGE(R.string.keybind_view_page, KeyEvent.KEYCODE_1, KeyEvent.META_CTRL_ON),
        BONES_PAGE(R.string.keybind_bones_page, KeyEvent.KEYCODE_2, KeyEvent.META_CTRL_ON),
        TEXTURES_PAGE(R.string.keybind_textures_page, KeyEvent.KEYCODE_3, KeyEvent.META_CTRL_ON),
        FRONT_VIEW(R.string.keybind_front_view, KeyEvent.KEYCODE_NUMPAD_1, 0),
        SIDE_VIEW(R.string.keybind_side_view, KeyEvent.KEYCODE_NUMPAD_3, 0),
        TOP_VIEW(R.string.keybind_top_view, KeyEvent.KEYCODE_NUMPAD_7, 0),
        RESET_VIEW(R.string.keybind_reset_view, KeyEvent.KEYCODE_NUMPAD_0, 0)
    }

    private data class KeyBinding(val keyCode: Int, val modifiers: Int)

    private fun parseMarkdownLinks(markdown: String): CharSequence {
        val builder = SpannableStringBuilder()
        val linkPattern = Regex("""\[([^\]]+)]\((https?://[^\s)]+)\)""")
        var index = 0
        linkPattern.findAll(markdown).forEach { match ->
            builder.append(markdown.substring(index, match.range.first))
            val linkStart = builder.length
            builder.append(match.groupValues[1])
            builder.setSpan(
                URLSpan(match.groupValues[2]),
                linkStart,
                builder.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            index = match.range.last + 1
        }
        builder.append(markdown.substring(index))
        Regex("""(?<![\w/])t\.me/[A-Za-z0-9_]+""").findAll(builder).forEach { match ->
            builder.setSpan(
                URLSpan("https://${match.value}"),
                match.range.first,
                match.range.last + 1,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return builder
    }

    private enum class ViewOrigin {
        FREE,
        WEAPON
    }

    private data class TextureExportSnapshot(val width: Int, val height: Int, val rgba: ByteArray)
    private data class ComparisonViewport(val view: GLSurfaceView, val renderer: StudioModelRenderer)
    private data class ModelEditSnapshot(
        val mainBytes: ByteArray,
        val externalTextureBytes: ByteArray?,
        val runtimeState: StudioModelRuntimeState,
        val mainModified: Boolean,
        val externalTexturesModified: Boolean
    ) {
        val byteCount: Long
            get() = mainBytes.size.toLong() + (externalTextureBytes?.size ?: 0)
    }
    private class ModelEditHistory {
        val undo = ArrayDeque<ModelEditSnapshot>()
        val redo = ArrayDeque<ModelEditSnapshot>()
    }

    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var modelView: GLSurfaceView
    private lateinit var modelViewport: FrameLayout
    private lateinit var attachmentLabelsOverlay: AttachmentLabelsOverlay
    private lateinit var bonesViewport: FrameLayout
    private lateinit var modelRenderer: StudioModelRenderer
    private lateinit var toolbar: LinearLayout
    private lateinit var fullscreenButton: ImageButton
    private lateinit var status: TextView
    private lateinit var details: TextView
    private lateinit var undoButton: ImageButton
    private lateinit var redoButton: ImageButton
    private lateinit var assetTabs: LinearLayout
    private lateinit var assetTabsScroll: HorizontalScrollView
    private lateinit var sequenceSpinner: Spinner
    private lateinit var textureSpinner: Spinner
    private lateinit var boneSpinner: Spinner
    private lateinit var bonePageSpinner: Spinner
    private lateinit var bonePageSummary: TextView
    private lateinit var boneEditButton: ImageButton
    private lateinit var hitboxEditButton: ImageButton
    private lateinit var attachmentEditButton: ImageButton
    private lateinit var showHitboxesToggle: OverlayToggleControl
    private lateinit var showAttachmentsToggle: OverlayToggleControl
    private lateinit var frameSeekBar: SeekBar
    private lateinit var playButton: ImageButton
    private lateinit var animationBlendControls: LinearLayout
    private lateinit var importTextureButton: ImageButton
    private lateinit var exportTextureButton: ImageButton
    private lateinit var modelPage: LinearLayout
    private lateinit var bonesPage: LinearLayout
    private lateinit var playbackControls: LinearLayout
    private lateinit var viewOriginOptions: RadioGroup
    private lateinit var bodyGroupsControls: LinearLayout
    private lateinit var viewOriginControls: LinearLayout
    private var viewFooter: ScrollView? = null
    private var modelFullscreen = false
    private var fullscreenParent: ViewGroup? = null
    private var fullscreenParentIndex = -1
    private var fullscreenLayoutParams: ViewGroup.LayoutParams? = null
    private var fullscreenChromeVisibility = IntArray(0)
    private lateinit var texturesPage: LinearLayout
    private lateinit var textureFlagsControl: TextureFlagsControl
    private lateinit var pages: FrameLayout
    private lateinit var bottomNavigation: LinearLayout
    private var navigationRailEnabled = false
    private lateinit var texturePreview: ImageView
    private lateinit var texturePreviewContainer: FrameLayout
    private lateinit var textureUvOverlay: TextureUvOverlay
    private lateinit var textureUvToggle: OverlayToggleControl
    private var overlayModelPreviewView: GLSurfaceView? = null
    private var comparisonResume: (() -> Unit)? = null
    private var comparisonPause: (() -> Unit)? = null
    private var texturePreviewBitmap: Bitmap? = null
    private var activePage = EditorPage.MODEL
    private val openModels = mutableListOf<StudioModel>()
    private val modelEditHistories = mutableMapOf<StudioModel, ModelEditHistory>()
    private val pendingModelEditCounts = mutableMapOf<StudioModel, Int>()
    private var modelEditHistoryBytes = 0L
    private var suppressModelViewStatePersistence = false
    private val keyBindings = mutableMapOf<KeyBindingAction, KeyBinding>()
    private val modelUris = mutableMapOf<StudioModel, Uri>()
    private val modelViewStateStore by lazy {
        ModelViewStateStore(
            getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE),
            ::modelViewStatePreferenceKey
        )
    }
    private val modelRecoveryStore by lazy {
        ModelRecoveryStore(File(filesDir, MODEL_RECOVERY_DIRECTORY), ::recoveryErrorMessage)
    }
    private val rememberedModelUris = mutableListOf<Uri>()
    private var activeModelUri: Uri? = null
    private var currentModel: StudioModel? = null
    private var playing = false
    private var lastAnimationTickAtNanos = 0L
    private var lastTurntableTickAtNanos = 0L
    private var turntableEnabled = false
    private var playbackSpeedMultiplier = 1f
    private var autoPlayAnimation = false
    private var animationLooping = true
    private var awaitingAllFilesAccessSettings = false
    private var rotationSensitivity = 0.5f
    private var viewerBackgroundColor = Color.rgb(62, 134, 147)
    private var wireframeColor = Color.RED
    private var boneLineColor = Color.rgb(255, 184, 46)
    private var hitboxColor = Color.rgb(255, 91, 91)
    private var attachmentColor = Color.rgb(90, 235, 160)
    private var viewOrigin = ViewOrigin.FREE
    private var wireframeOverlayEnabled = false
    private var useSystemTheme = true
    private var selectedTheme = THEME_DEFAULT
    private var effectiveTheme = THEME_DEFAULT
    private var selectedLanguage = LANGUAGE_ENGLISH
    private var freeViewFieldOfView = 45f
    private var weaponOriginFieldOfView = 120f
    private var freeViewRotationX = -15f
    private var freeViewRotationY = 25f
    private var freeViewZoom = 1f
    private var previousX = 0f
    private var previousY = 0f
    private var previousSpan = 0f
    private var pendingMainSave: ByteArray? = null
    private var pendingMainSaveAs = false
    private var pendingCompanionSave: ByteArray? = null
    private var pendingMainSaveModel: StudioModel? = null
    private var pendingCompanionSaveModel: StudioModel? = null
    private var pendingTextureExport: TextureExportSnapshot? = null
    private var pendingContactSheetBitmap: Bitmap? = null
    private var pendingTextureImport: Pair<StudioModel, Int>? = null
    private val fullscreenBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            setModelFullscreen(false)
        }
    }

    private val openModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadModel(uri, persistModelPermission(uri))
    }

    private val openCompanion = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadCompanion(uri)
    }

    private val openTextureImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = pendingTextureImport
        pendingTextureImport = null
        if (uri != null && target != null) importTexture(uri, target.first, target.second)
    }

    private val saveModelDocument = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val bytes = pendingMainSave
        val model = pendingMainSaveModel
        val saveAs = pendingMainSaveAs
        pendingMainSave = null
        pendingMainSaveModel = null
        pendingMainSaveAs = false
        if (uri != null && bytes != null && model != null) {
            saveMainModelToUri(model, uri, bytes, saveAs)
        }
    }

    private val saveCompanionDocument = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val bytes = pendingCompanionSave
        val model = pendingCompanionSaveModel
        pendingCompanionSave = null
        pendingCompanionSaveModel = null
        if (uri != null && bytes != null && model != null) {
            saveBytes(uri, bytes, getString(R.string.companion_saved)) {
                model.markExternalTexturesSaved()
                val recoveryUri = recoveryUriFor(model)
                if (recoveryUri == null) {
                    updateAssetTabs()
                } else {
                    persistModelRecoverySnapshot(model, recoveryUri) { updateAssetTabs() }
                }
            }
        }
    }

    private val exportTextureDocument = registerForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val snapshot = pendingTextureExport
        pendingTextureExport = null
        if (uri != null && snapshot != null) exportTexture(uri, snapshot)
    }

    private val exportContactSheetDocument = registerForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val bitmap = pendingContactSheetBitmap
        pendingContactSheetBitmap = null
        if (uri != null && bitmap != null) {
            try {
                val output = contentResolver.openOutputStream(uri)
                    ?: throw IOException(getString(R.string.contact_sheet_export_error))
                output.use { stream ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                        throw IOException(getString(R.string.contact_sheet_export_error))
                    }
                }
                status.text = getString(R.string.contact_sheet_exported)
            } catch (error: IOException) {
                showError(error.message ?: getString(R.string.contact_sheet_export_error))
            } catch (error: SecurityException) {
                showError(getString(R.string.image_write_permission_error))
            } finally {
                bitmap.recycle()
            }
        } else {
            bitmap?.recycle()
        }
    }

    private val animationTick = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!playing) return
            val model = currentModel ?: run {
                setPlaying(false)
                return
            }
            val sequence = model.sequences.getOrNull(modelRenderer.sequenceIndex) ?: run {
                setPlaying(false)
                return
            }
            val elapsedNanos = if (lastAnimationTickAtNanos == 0L) {
                0L
            } else {
                (frameTimeNanos - lastAnimationTickAtNanos)
                    .coerceIn(0L, MAX_ANIMATION_DELTA_NANOS)
            }
            lastAnimationTickAtNanos = frameTimeNanos
            val step = (
                sequence.fps * (elapsedNanos / 1_000_000_000f) * playbackSpeedMultiplier
                ).coerceIn(0f, 1f)
            val frameCount = sequence.frameCount.coerceAtLeast(1)
            val nextFrame = modelRenderer.frame + step
            if (animationLooping) {
                modelRenderer.frame = nextFrame % frameCount
            } else if (frameCount <= 1 || nextFrame >= frameCount - 1f) {
                modelRenderer.frame = (frameCount - 1).coerceAtLeast(0).toFloat()
                setPlaying(false)
            } else {
                modelRenderer.frame = nextFrame
            }
            val displayedFrame = modelRenderer.frame.roundToInt().coerceIn(0, frameSeekBar.max)
            if (frameSeekBar.progress != displayedFrame) frameSeekBar.progress = displayedFrame
            modelView.requestRender()
            if (playing) Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val turntableTick = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!turntableEnabled || viewOrigin != ViewOrigin.FREE ||
                activePage != EditorPage.MODEL || currentModel == null
            ) return
            val elapsedNanos = if (lastTurntableTickAtNanos == 0L) {
                0L
            } else {
                (frameTimeNanos - lastTurntableTickAtNanos)
                    .coerceIn(0L, MAX_ANIMATION_DELTA_NANOS)
            }
            lastTurntableTickAtNanos = frameTimeNanos
            modelRenderer.rotationY = (modelRenderer.rotationY +
                TURN_TABLE_DEGREES_PER_SECOND * elapsedNanos / 1_000_000_000f) % 360f
            freeViewRotationY = modelRenderer.rotationY
            modelView.requestRender()
            if (turntableEnabled && viewOrigin == ViewOrigin.FREE &&
                activePage == EditorPage.MODEL
            ) {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        val language = newBase.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getString(PREFERENCE_LANGUAGE, LANGUAGE_ENGLISH)
            ?: LANGUAGE_ENGLISH
        val configuration = Configuration(newBase.resources.configuration)
        configuration.setLocale(Locale(if (language == LANGUAGE_RUSSIAN) "ru" else "en"))
        super.attachBaseContext(newBase.createConfigurationContext(configuration))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applySavedTheme()
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, fullscreenBackCallback)
        val preferences = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
        playbackSpeedMultiplier = preferences.getFloat(PREFERENCE_PLAYBACK_SPEED, 1f)
        autoPlayAnimation = preferences.getBoolean(PREFERENCE_AUTO_PLAY_ANIMATION, false)
        animationLooping = preferences.getBoolean(PREFERENCE_LOOP_ANIMATION, true)
        rotationSensitivity = preferences.getFloat(PREFERENCE_ROTATION_SENSITIVITY, 0.5f)
        viewerBackgroundColor = preferences.getInt(PREFERENCE_BACKGROUND_COLOR, Color.rgb(62, 134, 147))
        wireframeColor = preferences.getInt(PREFERENCE_WIREFRAME_COLOR, Color.RED)
        boneLineColor = preferences.getInt(PREFERENCE_BONE_LINE_COLOR, Color.rgb(255, 184, 46))
        hitboxColor = preferences.getInt(PREFERENCE_HITBOX_COLOR, Color.rgb(255, 91, 91))
        attachmentColor = preferences.getInt(PREFERENCE_ATTACHMENT_COLOR, Color.rgb(90, 235, 160))
        useSystemTheme = preferences.getBoolean(PREFERENCE_USE_SYSTEM_THEME, true)
        selectedTheme = preferences.getString(PREFERENCE_THEME, THEME_DEFAULT) ?: THEME_DEFAULT
        selectedLanguage = preferences.getString(PREFERENCE_LANGUAGE, LANGUAGE_ENGLISH)
            ?: LANGUAGE_ENGLISH
        freeViewFieldOfView = preferences.getFloat(PREFERENCE_FREE_VIEW_FOV, 45f).coerceIn(10f, 320f)
        weaponOriginFieldOfView = preferences.getFloat(PREFERENCE_WEAPON_FOV, 120f).coerceIn(10f, 320f)
        viewOrigin = if (preferences.getString(PREFERENCE_VIEW_ORIGIN, null) == ViewOrigin.WEAPON.name) {
            ViewOrigin.WEAPON
        } else {
            ViewOrigin.FREE
        }
        wireframeOverlayEnabled = preferences.getBoolean(PREFERENCE_WIREFRAME_OVERLAY, false)
        freeViewRotationX = preferences.getFloat(PREFERENCE_FREE_VIEW_ROTATION_X, -15f)
        freeViewRotationY = preferences.getFloat(PREFERENCE_FREE_VIEW_ROTATION_Y, 25f)
        freeViewZoom = preferences.getFloat(PREFERENCE_FREE_VIEW_ZOOM, 1f).coerceIn(0.2f, 5f)
        activePage = preferences.getString(PREFERENCE_ACTIVE_PAGE, EditorPage.MODEL.name)
            ?.let { savedPage -> EditorPage.entries.firstOrNull { it.name == savedPage } }
            ?: EditorPage.MODEL
        loadKeyBindings(preferences)
        window.statusBarColor = uiColor(Color.rgb(16, 20, 28))
        window.navigationBarColor = uiColor(Color.rgb(16, 20, 28))
        buildInterface()
        restoreOpenModels()
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri -> loadModel(uri, persistModelPermission(uri)) }
        }
        requestAllFilesAccessIfNeeded()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        return if (dispatchKeyBinding(keyCode, event)) true else super.onKeyDown(keyCode, event)
    }

    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        return if (dispatchKeyBinding(keyCode, event)) true else super.onKeyShortcut(keyCode, event)
    }

    private fun dispatchKeyBinding(keyCode: Int, event: KeyEvent): Boolean {
        val modifiers = modifiersFor(event)
        if (currentFocus is EditText &&
            (modifiers == 0 ||
                ((keyCode == KeyEvent.KEYCODE_Z || keyCode == KeyEvent.KEYCODE_Y) &&
                    (modifiers and KeyEvent.META_CTRL_ON) != 0))
        ) {
            return false
        }
        val binding = KeyBinding(keyCode, modifiers)
        val action = keyBindings.entries.firstOrNull { it.value == binding }?.key
            ?: return false
        if (event.repeatCount > 0) return true
        when (action) {
            KeyBindingAction.OPEN_MODEL -> {
                openModel.launch(arrayOf("application/octet-stream", "*/*"))
            }
            KeyBindingAction.SAVE_MODEL -> {
                saveModel()
            }
            KeyBindingAction.SAVE_MODEL_AS -> {
                saveModelAs()
            }
            KeyBindingAction.UNDO -> {
                undoModelEdit()
            }
            KeyBindingAction.REDO -> {
                redoModelEdit()
            }
            KeyBindingAction.VIEW_PAGE -> {
                showPage(EditorPage.MODEL)
            }
            KeyBindingAction.BONES_PAGE -> {
                showPage(EditorPage.BONES)
            }
            KeyBindingAction.TEXTURES_PAGE -> {
                showPage(EditorPage.TEXTURES)
            }
            KeyBindingAction.FRONT_VIEW -> {
                setViewPreset(0f, 0f)
            }
            KeyBindingAction.SIDE_VIEW -> {
                setViewPreset(0f, 90f)
            }
            KeyBindingAction.TOP_VIEW -> {
                setViewPreset(-89f, 0f)
            }
            KeyBindingAction.RESET_VIEW -> {
                setViewPreset(-15f, 25f, resetZoom = true)
            }
        }
        return true
    }

    private fun loadKeyBindings(preferences: android.content.SharedPreferences) {
        val loaded = KeyBindingAction.entries.associateWith { action ->
            val saved = preferences.getString(keyBindingPreferenceKey(action), null)
                ?: return@associateWith KeyBinding(action.defaultKeyCode, action.defaultModifiers)
            val parts = saved.split(':')
            val keyCode = parts.getOrNull(0)?.toIntOrNull()
            val modifiers = parts.getOrNull(1)?.toIntOrNull()
            if (parts.size != 2 || keyCode == null || modifiers == null ||
                !isValidKeyBinding(KeyBinding(keyCode, modifiers))
            ) {
                null
            } else {
                KeyBinding(keyCode, modifiers)
            }
        }
        val hasInvalidBindings = loaded.values.any { it == null } ||
            loaded.values.filterNotNull().toSet().size != loaded.size
        keyBindings.clear()
        if (hasInvalidBindings) {
            setDefaultKeyBindings()
            Toast.makeText(this, R.string.keybindings_invalid, Toast.LENGTH_LONG).show()
        } else {
            loaded.forEach { (action, binding) -> keyBindings[action] = requireNotNull(binding) }
        }
    }

    private fun isValidKeyBinding(binding: KeyBinding): Boolean {
        val supportedModifiers = KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON or
            KeyEvent.META_ALT_ON or KeyEvent.META_META_ON
        return binding.keyCode > KeyEvent.KEYCODE_UNKNOWN &&
            !isModifierKeyCode(binding.keyCode) &&
            !isSystemReservedKeyCode(binding.keyCode) &&
            (binding.modifiers and supportedModifiers) == binding.modifiers
    }

    private fun isSystemReservedKeyCode(keyCode: Int): Boolean = keyCode in setOf(
        KeyEvent.KEYCODE_BACK,
        KeyEvent.KEYCODE_HOME,
        KeyEvent.KEYCODE_POWER,
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_CAMERA,
        KeyEvent.KEYCODE_CALL,
        KeyEvent.KEYCODE_ENDCALL
    )

    private fun isModifierKeyCode(keyCode: Int): Boolean = keyCode in setOf(
        KeyEvent.KEYCODE_SHIFT_LEFT,
        KeyEvent.KEYCODE_SHIFT_RIGHT,
        KeyEvent.KEYCODE_ALT_LEFT,
        KeyEvent.KEYCODE_ALT_RIGHT,
        KeyEvent.KEYCODE_CTRL_LEFT,
        KeyEvent.KEYCODE_CTRL_RIGHT,
        KeyEvent.KEYCODE_META_LEFT,
        KeyEvent.KEYCODE_META_RIGHT
    )

    private fun modifiersFor(event: KeyEvent): Int {
        var modifiers = 0
        if (event.isCtrlPressed) modifiers = modifiers or KeyEvent.META_CTRL_ON
        if (event.isShiftPressed) modifiers = modifiers or KeyEvent.META_SHIFT_ON
        if (event.isAltPressed) modifiers = modifiers or KeyEvent.META_ALT_ON
        if (event.isMetaPressed) modifiers = modifiers or KeyEvent.META_META_ON
        return modifiers
    }

    private fun keyBindingPreferenceKey(action: KeyBindingAction): String =
        PREFERENCE_KEYBIND_PREFIX + action.name.lowercase(Locale.ROOT)

    private fun formatKeyBinding(binding: KeyBinding): String = buildList {
        if ((binding.modifiers and KeyEvent.META_CTRL_ON) != 0) add(getString(R.string.key_modifier_ctrl))
        if ((binding.modifiers and KeyEvent.META_ALT_ON) != 0) add(getString(R.string.key_modifier_alt))
        if ((binding.modifiers and KeyEvent.META_SHIFT_ON) != 0) add(getString(R.string.key_modifier_shift))
        if ((binding.modifiers and KeyEvent.META_META_ON) != 0) add(getString(R.string.key_modifier_meta))
        add(KeyEvent.keyCodeToString(binding.keyCode).removePrefix("KEYCODE_").replace('_', ' '))
    }.joinToString("+")

    private fun captureKeyBinding(
        action: KeyBindingAction,
        onChanged: () -> Unit
    ) {
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(getString(action.titleResource))
            .setMessage(getString(R.string.keybinding_capture_instructions))
            .setNegativeButton(getString(R.string.cancel), null)
            .create()
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) {
                return@setOnKeyListener true
            }
            if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
                dialog.dismiss()
                return@setOnKeyListener true
            }
            if (isModifierKeyCode(keyCode)) return@setOnKeyListener true
            val binding = KeyBinding(keyCode, modifiersFor(event))
            val conflict = keyBindings.entries.firstOrNull {
                it.key != action && it.value == binding
            }
            if (conflict != null) {
                Toast.makeText(this, R.string.keybinding_conflict, Toast.LENGTH_SHORT).show()
                return@setOnKeyListener true
            }
            if (!isValidKeyBinding(binding)) {
                Toast.makeText(this, R.string.keybinding_unavailable, Toast.LENGTH_SHORT).show()
                return@setOnKeyListener true
            }
            keyBindings[action] = binding
            getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                .putString(keyBindingPreferenceKey(action), "${binding.keyCode}:${binding.modifiers}")
                .apply()
            onChanged()
            dialog.dismiss()
            true
        }
        dialog.setOnShowListener {
            dialog.window?.decorView?.apply {
                isFocusableInTouchMode = true
                requestFocus()
            }
        }
        dialog.show()
    }

    private fun setDefaultKeyBindings() {
        val editor = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
        keyBindings.clear()
        KeyBindingAction.entries.forEach { action ->
            val binding = KeyBinding(action.defaultKeyCode, action.defaultModifiers)
            keyBindings[action] = binding
            editor.putString(keyBindingPreferenceKey(action), "${binding.keyCode}:${binding.modifiers}")
        }
        editor.apply()
    }

    override fun onResume() {
        super.onResume()
        if (awaitingAllFilesAccessSettings) {
            awaitingAllFilesAccessSettings = false
            if (!hasAllFilesAccess()) {
                Toast.makeText(this, R.string.all_files_access_not_granted, Toast.LENGTH_LONG).show()
            }
        }
        if (::modelView.isInitialized && activePage != EditorPage.TEXTURES) modelView.onResume()
        overlayModelPreviewView?.onResume()
        comparisonResume?.invoke()
        if (modelFullscreen) applyFullscreenSystemUi()
        if (playing) {
            lastAnimationTickAtNanos = 0L
            Choreographer.getInstance().removeFrameCallback(animationTick)
            Choreographer.getInstance().postFrameCallback(animationTick)
        }
        updateTurntableAnimation()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::modelView.isInitialized) return
        rebuildInterface()
    }

    private fun rebuildInterface() {
        val restoreFullscreen = modelFullscreen
        if (restoreFullscreen) setModelFullscreen(false)
        Choreographer.getInstance().removeFrameCallback(animationTick)
        modelView.onPause()
        buildInterface()
        currentModel?.let(::showModelInfo)
        if (activePage != EditorPage.TEXTURES) modelView.onResume()
        if (restoreFullscreen && activePage == EditorPage.MODEL) setModelFullscreen(true)
        setPlaying(playing)
        updateTurntableAnimation()
        refreshModelPreview()
    }

    override fun onPause() {
        Choreographer.getInstance().removeFrameCallback(animationTick)
        Choreographer.getInstance().removeFrameCallback(turntableTick)
        lastAnimationTickAtNanos = 0L
        lastTurntableTickAtNanos = 0L
        currentModel?.let(::persistModelViewState)
        if (::modelView.isInitialized) modelView.onPause()
        overlayModelPreviewView?.onPause()
        comparisonPause?.invoke()
        saveViewerPreferences(commit = true)
        saveOpenModelSession(commit = true)
        super.onPause()
    }

    override fun onDestroy() {
        texturePreviewBitmap?.recycle()
        texturePreviewBitmap = null
        executor.shutdown()
        super.onDestroy()
    }

    private fun buildInterface() {
        val configuration = resources.configuration
        navigationRailEnabled = configuration.screenWidthDp >= 840 ||
            configuration.smallestScreenWidthDp >= 600
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(uiColor(Color.rgb(11, 15, 22)))
        }
        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = roundedSurface(uiColor(Color.rgb(21, 28, 39)), 20)
        }
        val title = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 18f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
        }
        toolbar.addView(title)
        toolbar.addView(iconButton(R.drawable.ic_settings, getString(R.string.settings)) { showSettings() })
        toolbar.addView(iconButton(R.drawable.ic_open, getString(R.string.open_model)) {
            openModel.launch(arrayOf("application/octet-stream", "*/*"))
        })
        undoButton = iconButton(R.drawable.ic_undo, getString(R.string.undo)) { undoModelEdit() }
        redoButton = iconButton(R.drawable.ic_redo, getString(R.string.redo)) { redoModelEdit() }
        toolbar.addView(undoButton)
        toolbar.addView(redoButton)
        lateinit var toolbarActionsButton: ImageButton
        toolbarActionsButton = iconButton(R.drawable.ic_more, getString(R.string.more_actions)) {
            showToolbarActions(toolbarActionsButton)
        }
        toolbar.addView(toolbarActionsButton)
        root.addView(toolbar)

        assetTabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), dp(3), dp(6), dp(3))
        }
        assetTabsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(assetTabs)
        }
        root.addView(assetTabsScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(52)
        ))

        status = TextView(this).apply {
            text = getString(R.string.open_prompt)
            textSize = 12f
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setTextIsSelectable(true)
            background = roundedSurface(uiColor(Color.rgb(21, 28, 39)), 16)
        }
        root.addView(status)

        if (!::modelRenderer.isInitialized) {
            modelRenderer = StudioModelRenderer().apply {
                rotationX = freeViewRotationX
                rotationY = freeViewRotationY
                zoom = freeViewZoom
            }
        }
        modelRenderer.backgroundColor = viewerBackgroundColor
        modelRenderer.wireframeColor = wireframeColor
        modelRenderer.boneLineColor = boneLineColor
        modelRenderer.hitboxColor = hitboxColor
        modelRenderer.attachmentColor = attachmentColor
        modelRenderer.fieldOfView = currentFieldOfView()
        modelRenderer.weaponOriginView = viewOrigin == ViewOrigin.WEAPON
        modelRenderer.showWireframeOverlay = wireframeOverlayEnabled
        modelPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        if (!::modelView.isInitialized) {
            modelView = GLSurfaceView(this).apply {
                setEGLContextClientVersion(2)
                setRenderer(modelRenderer)
                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                setOnTouchListener(::onModelTouch)
            }
        }
        modelViewport = FrameLayout(this).apply {
            (modelView.parent as? ViewGroup)?.removeView(modelView)
            addView(modelView, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        attachmentLabelsOverlay = AttachmentLabelsOverlay(this) {
            modelRenderer.attachmentMarkerCoordinates
        }.apply {
            visibility = if (modelRenderer.showAttachments) View.VISIBLE else View.GONE
        }
        modelViewport.addView(attachmentLabelsOverlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        fullscreenButton = iconButton(R.drawable.ic_fullscreen, getString(R.string.enter_fullscreen)) {
            setModelFullscreen(!modelFullscreen)
        }
        modelViewport.addView(fullscreenButton, FrameLayout.LayoutParams(
            dp(48),
            dp(48),
            Gravity.BOTTOM or Gravity.END
        ).apply {
            marginEnd = dp(12)
            bottomMargin = dp(12)
        })
        modelRenderer.model = currentModel

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = roundedSurface(uiColor(Color.rgb(21, 28, 39)), 20)
        }
        playbackControls = controls
        val sequenceRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        sequenceSpinner = Spinner(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (currentModel == null) return
                    val sequenceChanged = modelRenderer.sequenceIndex != position
                    if (sequenceChanged) {
                        setPlaying(false)
                        modelRenderer.frame = 0f
                    }
                    modelRenderer.sequenceIndex = position
                    val frameCount = currentModel?.sequences?.getOrNull(position)?.frameCount ?: 1
                    frameSeekBar.max = (frameCount - 1).coerceAtLeast(0)
                    frameSeekBar.progress = if (sequenceChanged) 0 else modelRenderer.frame.roundToInt()
                    updateAnimationBlendControls(currentModel, position)
                    modelRenderer.modelRevision++
                    currentModel?.let(::updateModelDetails)
                    modelView.requestRender()
                    currentModel?.let(::persistModelViewState)
                    if (sequenceChanged && autoPlayAnimation) setPlaying(true)
                }
            }
        }
        sequenceRow.addView(sequenceSpinner)
        playButton = iconButton(R.drawable.ic_play, getString(R.string.play_animation)) {
            if (playing) {
                setPlaying(false)
                modelRenderer.frame = 0f
                frameSeekBar.progress = 0
                modelView.requestRender()
                currentModel?.let(::persistModelViewState)
            } else {
                setPlaying(true)
            }
        }
        sequenceRow.addView(playButton)
        lateinit var playbackActionsButton: ImageButton
        playbackActionsButton = iconButton(R.drawable.ic_more, getString(R.string.more_actions)) {
            showPlaybackActions(playbackActionsButton)
        }
        sequenceRow.addView(playbackActionsButton)
        controls.addView(sequenceRow)

        frameSeekBar = SeekBar(this).apply {
            max = 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        setPlaying(false)
                        modelRenderer.frame = progress.toFloat()
                        modelView.requestRender()
                        currentModel?.let(::persistModelViewState)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        controls.addView(frameSeekBar)
        animationBlendControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        controls.addView(animationBlendControls)

        val textureRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        textureSpinner = Spinner(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    currentModel?.let(::showModelInfo)
                }
            }
        }
        textureRow.addView(textureSpinner)
        importTextureButton = iconButton(R.drawable.ic_overlay, getString(R.string.overlay_image)) { requestTextureImport() }
        exportTextureButton = iconButton(R.drawable.ic_export, getString(R.string.export_texture)) { createTextureExport() }
        textureRow.addView(importTextureButton)
        textureRow.addView(exportTextureButton)

        details = TextView(this).apply {
            textSize = 12f
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        bodyGroupsControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedSurface(uiColor(Color.rgb(21, 28, 39)), 18)
        }
        viewOriginControls = createViewOriginControls()
        val contentWidthDp = resources.configuration.screenWidthDp -
            (if (navigationRailEnabled) 80 else 0)
        val wideLayout = contentWidthDp >= 700
        viewFooter = null
        if (wideLayout) {
            val workspace = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            workspace.addView(modelViewport, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            val sidePanel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(4), 0, 0, 0)
            }
            sidePanel.addView(
                controls,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            sidePanel.addView(
                bodyGroupsControls,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            sidePanel.addView(
                details,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            sidePanel.addView(
                viewOriginControls,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            workspace.addView(ScrollView(this).apply {
                isFillViewport = true
                addView(sidePanel, ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ))
            }, LinearLayout.LayoutParams(dp(320), ViewGroup.LayoutParams.MATCH_PARENT))
            modelPage.addView(workspace, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ))
            modelPage.orientation = LinearLayout.VERTICAL
        } else {
            modelPage.addView(modelViewport, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ))
            modelPage.addView(controls)
            val footer = ScrollView(this).apply {
                isFillViewport = true
                val infoPanel = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        details,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    )
                    addView(
                        bodyGroupsControls,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    )
                    addView(
                        viewOriginControls,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    )
                }
                addView(infoPanel, ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ))
            }
            viewFooter = footer
            modelPage.addView(footer, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(220)
            ))
        }

        texturesPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(textureRow, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        textureFlagsControl = TextureFlagsControl(
            this,
            0,
            uiColor(Color.rgb(205, 213, 226)),
            uiColor(Color.rgb(166, 227, 233))
        ) { flags ->
            val model = currentModel ?: return@TextureFlagsControl
            updateTextureFlags(model, textureSpinner.selectedItemPosition, flags)
        }
        texturesPage.addView(textureFlagsControl, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        textureUvToggle = OverlayToggleControl(
            this,
            getString(R.string.show_uv_layout),
            false,
            uiColor(Color.rgb(205, 213, 226)),
            uiColor(Color.rgb(166, 227, 233))
        ) { show ->
            textureUvOverlay.visibility = if (show) View.VISIBLE else View.GONE
        }
        texturesPage.addView(textureUvToggle)
        texturePreview = ImageView(this).apply {
            contentDescription = getString(R.string.selected_texture_preview)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        textureUvOverlay = TextureUvOverlay(this).apply {
            visibility = View.GONE
        }
        texturePreviewContainer = FrameLayout(this).apply {
            background = roundedSurface(uiColor(Color.rgb(18, 22, 30)), 20)
            clipToOutline = true
            addView(CheckerboardView(this@MainActivity), FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            addView(texturePreview, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            addView(textureUvOverlay, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        texturesPage.addView(texturePreviewContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        bonePageSpinner = Spinner(this).apply {
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    updateBonePageSummary(currentModel)
                }
            }
        }
        bonePageSummary = TextView(this).apply {
            text = getString(R.string.empty_bones)
            textSize = 14f
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = roundedSurface(uiColor(Color.rgb(21, 28, 39)), 20)
        }
        boneEditButton = iconButton(R.drawable.ic_edit, getString(R.string.edit_bone)) {
            editSelectedBone(bonePageSpinner.selectedItemPosition)
        }
        hitboxEditButton = iconButton(R.drawable.ic_edit, getString(R.string.edit_hitboxes)) {
            editHitboxes()
        }
        attachmentEditButton = iconButton(R.drawable.ic_edit, getString(R.string.edit_attachments)) {
            editAttachments()
        }
        bonesViewport = FrameLayout(this)
        bonesPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            addView(bonesViewport, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ))
            val boneControls = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
                val selectionRow = LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedSurface(uiColor(Color.rgb(21, 28, 39)), 20)
                    setPadding(dp(12), dp(4), dp(4), dp(4))
                    addView(bonePageSpinner, LinearLayout.LayoutParams(0, dp(56), 1f))
                    addView(boneEditButton)
                }
                addView(selectionRow)
                addView(bonePageSummary, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) })
                val metadataEditRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    val hitboxControl = LinearLayout(this@MainActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(TextView(this@MainActivity).apply {
                            text = getString(R.string.edit_hitboxes)
                            textSize = 13f
                            maxLines = 2
                            setTextColor(uiColor(Color.rgb(205, 213, 226)))
                            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
                        })
                        addView(hitboxEditButton)
                    }
                    val attachmentControl = LinearLayout(this@MainActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        isClickable = true
                        isFocusable = true
                        contentDescription = getString(R.string.edit_attachments)
                        setOnClickListener { editAttachments() }
                        addView(TextView(this@MainActivity).apply {
                            text = getString(R.string.edit_attachments)
                            textSize = 13f
                            maxLines = 2
                            setTextColor(uiColor(Color.rgb(205, 213, 226)))
                            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
                            setOnClickListener { editAttachments() }
                        })
                        addView(attachmentEditButton)
                    }
                    addView(hitboxControl, LinearLayout.LayoutParams(0, dp(48), 1f))
                    addView(attachmentControl, LinearLayout.LayoutParams(0, dp(48), 1f))
                }
                addView(metadataEditRow)
            }
            addView(boneControls, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }

        pages = FrameLayout(this)
        pages.addView(modelPage, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        pages.addView(bonesPage, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        pages.addView(texturesPage, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        bottomNavigation = LinearLayout(this).apply {
            orientation = if (navigationRailEnabled) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = roundedSurface(uiColor(Color.rgb(21, 28, 39)), 22)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        EditorPage.entries.forEach { page ->
            bottomNavigation.addView(createNavigationItem(page, navigationRailEnabled))
        }
        if (navigationRailEnabled) {
            val workspace = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            workspace.addView(
                bottomNavigation,
                LinearLayout.LayoutParams(dp(80), ViewGroup.LayoutParams.MATCH_PARENT)
            )
            workspace.addView(pages, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            root.addView(workspace, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ))
        } else {
            root.addView(pages, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ))
            root.addView(bottomNavigation, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(68)
            ))
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(dp(8) + bars.left, dp(8) + bars.top, dp(8) + bars.right, dp(8) + bars.bottom)
            insets
        }
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        updateControls(currentModel)
        updateHistoryButtons()
        updateAssetTabs()
        showPage(activePage, manageSurface = false)
    }

    private fun createNavigationItem(page: EditorPage, inRail: Boolean): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = getString(page.titleResource)
            setPadding(dp(4), dp(8), dp(4), dp(8))
            layoutParams = if (inRail) {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            } else {
                LinearLayout.LayoutParams(0, dp(60), 1f)
            }
            val icon = ImageView(this@MainActivity).apply {
                setImageResource(page.icon)
                imageTintList = ColorStateList.valueOf(uiColor(Color.rgb(166, 227, 233)))
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            }
            val label = TextView(this@MainActivity).apply {
                text = getString(page.titleResource)
                textSize = 12f
                setTextColor(uiColor(Color.rgb(205, 213, 226)))
            }
            addView(icon)
            addView(label)
            setOnClickListener { showPage(page) }
        }

    private fun createViewOriginControls(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedSurface(uiColor(Color.rgb(21, 28, 39)), 18)
        }
        panel.addView(TextView(this).apply {
            text = getString(R.string.view_origin)
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
        })
        val originOptions = RadioGroup(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        viewOriginOptions = originOptions
        val freeViewOption = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.free_view)
            buttonTintList = ColorStateList.valueOf(uiColor(Color.rgb(166, 227, 233)))
            layoutParams = RadioGroup.LayoutParams(0, dp(44), 1f)
        }
        val weaponOriginOption = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.weapon_origin)
            buttonTintList = ColorStateList.valueOf(uiColor(Color.rgb(166, 227, 233)))
            layoutParams = RadioGroup.LayoutParams(0, dp(44), 1f)
        }
        originOptions.addView(freeViewOption)
        originOptions.addView(weaponOriginOption)
        val fovLabel = TextView(this).apply {
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
        }
        val fovInput = EditText(this).apply {
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            filters = arrayOf(android.text.InputFilter.LengthFilter(6))
            hint = getString(R.string.fov_hint)
        }
        val fovSeekBar = SeekBar(this).apply {
            max = 310
        }

        fun updateFovControls() {
            val value = currentFieldOfView()
            fovLabel.text = if (viewOrigin == ViewOrigin.FREE) {
                getString(R.string.field_of_view)
            } else {
                getString(R.string.first_person_fov)
            }
            fovInput.setText(String.format(Locale.US, "%.1f", value))
            fovSeekBar.progress = value.roundToInt().minus(10).coerceIn(0, fovSeekBar.max)
        }

        fovSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) fovInput.setText((progress + 10).toString())
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        val setFovButton = TextView(this).apply {
            text = getString(R.string.set_fov)
            gravity = Gravity.CENTER
            setTextColor(uiColor(Color.rgb(166, 227, 233)))
            setPadding(dp(12), 0, dp(12), 0)
            background = RippleDrawable(
                ColorStateList.valueOf(uiColor(Color.rgb(69, 82, 105))),
                roundedSurface(uiColor(Color.rgb(36, 46, 61)), 12),
                null
            )
            setOnClickListener {
                val value = fovInput.text.toString().trim().replace(',', '.').toFloatOrNull()
                if (value == null || !value.isFinite() || value !in 10f..320f) {
                    showError(getString(R.string.fov_range_error))
                    return@setOnClickListener
                }
                if (viewOrigin == ViewOrigin.FREE) {
                    freeViewFieldOfView = value
                } else {
                    weaponOriginFieldOfView = value
                }
                modelRenderer.fieldOfView = value
                fovSeekBar.progress = value.roundToInt().minus(10).coerceIn(0, fovSeekBar.max)
                saveViewerPreferences()
                modelView.requestRender()
            }
        }
        val fovRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(fovInput, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(setFovButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(40)
            ).apply { marginStart = dp(8) })
        }

        originOptions.check(
            if (viewOrigin == ViewOrigin.FREE) freeViewOption.id else weaponOriginOption.id
        )
        originOptions.setOnCheckedChangeListener { _, checkedId ->
            val nextOrigin = if (checkedId == weaponOriginOption.id) {
                ViewOrigin.WEAPON
            } else {
                ViewOrigin.FREE
            }
            setViewOrigin(nextOrigin)
            updateFovControls()
        }
        updateFovControls()
        panel.addView(originOptions)
        panel.addView(TextView(this).apply {
            text = getString(R.string.viewport_presets)
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
            setPadding(0, dp(8), 0, dp(4))
        })
        val presetsRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        val resetViewButton = TextView(this).apply {
            text = getString(R.string.view_reset)
            gravity = Gravity.CENTER
            setTextColor(uiColor(Color.rgb(166, 227, 233)))
            setPadding(dp(4), 0, dp(4), 0)
            background = RippleDrawable(
                ColorStateList.valueOf(uiColor(Color.rgb(69, 82, 105))),
                roundedSurface(uiColor(Color.rgb(36, 46, 61)), 10),
                null
            )
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginEnd = dp(4)
            }
            setOnClickListener { setViewPreset(-15f, 25f, resetZoom = true) }
        }
        presetsRow.addView(resetViewButton)
        lateinit var viewportPresetMenuButton: ImageButton
        viewportPresetMenuButton = iconButton(R.drawable.ic_more, getString(R.string.more_actions)) {
            showViewportPresetMenu(viewportPresetMenuButton)
        }
        presetsRow.addView(viewportPresetMenuButton)
        panel.addView(presetsRow)
        panel.addView(fovLabel)
        panel.addView(fovRow)
        panel.addView(fovSeekBar)
        panel.addView(OverlayToggleControl(
            this,
            getString(R.string.wireframe_overlay),
            modelRenderer.showWireframeOverlay,
            uiColor(Color.rgb(205, 213, 226)),
            uiColor(Color.rgb(166, 227, 233))
        ) { visible ->
            wireframeOverlayEnabled = visible
            modelRenderer.showWireframeOverlay = visible
            saveViewerPreferences()
            modelView.requestRender()
        })
        showHitboxesToggle = OverlayToggleControl(
            this,
            getString(R.string.show_hitboxes),
            modelRenderer.showHitboxes,
            uiColor(Color.rgb(205, 213, 226)),
            uiColor(Color.rgb(166, 227, 233))
        ) { visible ->
            modelRenderer.showHitboxes = visible
            modelView.requestRender()
            currentModel?.let(::persistModelViewState)
        }
        panel.addView(showHitboxesToggle)
        showAttachmentsToggle = OverlayToggleControl(
            this,
            getString(R.string.show_attachments),
            modelRenderer.showAttachments,
            uiColor(Color.rgb(205, 213, 226)),
            uiColor(Color.rgb(166, 227, 233))
        ) { visible ->
            modelRenderer.showAttachments = visible
            attachmentLabelsOverlay.visibility = if (visible) View.VISIBLE else View.GONE
            modelView.requestRender()
            currentModel?.let(::persistModelViewState)
        }
        panel.addView(showAttachmentsToggle)
        return panel
    }

    private fun currentFieldOfView(): Float =
        if (viewOrigin == ViewOrigin.FREE) freeViewFieldOfView else weaponOriginFieldOfView

    private fun setModelFullscreen(enabled: Boolean) {
        if (modelFullscreen == enabled) return
        if (enabled) {
            if (activePage != EditorPage.MODEL) return
            val parent = modelViewport.parent as? ViewGroup ?: return
            fullscreenParent = parent
            fullscreenParentIndex = parent.indexOfChild(modelViewport)
            fullscreenLayoutParams = modelViewport.layoutParams
            fullscreenChromeVisibility = intArrayOf(
                toolbar.visibility,
                assetTabsScroll.visibility,
                status.visibility,
                bottomNavigation.visibility
            )
            parent.removeView(modelViewport)
            pages.addView(modelViewport, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            toolbar.visibility = View.GONE
            assetTabsScroll.visibility = View.GONE
            status.visibility = View.GONE
            bottomNavigation.visibility = View.GONE
            fullscreenBackCallback.isEnabled = true
            modelFullscreen = true
            applyFullscreenSystemUi()
        } else {
            val parent = fullscreenParent ?: return
            val parentIndex = fullscreenParentIndex
            val layoutParams = fullscreenLayoutParams ?: return
            pages.removeView(modelViewport)
            parent.addView(
                modelViewport,
                parentIndex.coerceIn(0, parent.childCount),
                layoutParams
            )
            fullscreenParent = null
            fullscreenParentIndex = -1
            fullscreenLayoutParams = null
            toolbar.visibility = fullscreenChromeVisibility[0]
            assetTabsScroll.visibility = fullscreenChromeVisibility[1]
            status.visibility = fullscreenChromeVisibility[2]
            bottomNavigation.visibility = fullscreenChromeVisibility[3]
            WindowInsetsControllerCompat(window, window.decorView)
                .show(WindowInsetsCompat.Type.systemBars())
            fullscreenBackCallback.isEnabled = false
            modelFullscreen = false
            updateFullscreenButton()
        }
        ViewCompat.requestApplyInsets(window.decorView)
        modelView.requestRender()
    }

    private fun applyFullscreenSystemUi() {
        toolbar.visibility = View.GONE
        assetTabsScroll.visibility = View.GONE
        status.visibility = View.GONE
        bottomNavigation.visibility = View.GONE
        fullscreenButton.visibility = View.VISIBLE
        updateFullscreenButton()
        val insetsController = WindowInsetsControllerCompat(window, window.decorView)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController.hide(WindowInsetsCompat.Type.systemBars())
        ViewCompat.requestApplyInsets(window.decorView)
    }

    private fun updateFullscreenButton() {
        val icon = if (modelFullscreen) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen
        val description = getString(
            if (modelFullscreen) R.string.exit_fullscreen else R.string.enter_fullscreen
        )
        fullscreenButton.setImageResource(icon)
        fullscreenButton.contentDescription = description
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            fullscreenButton.tooltipText = description
        }
    }

    private fun setViewOrigin(origin: ViewOrigin) {
        if (viewOrigin == origin) return
        if (origin == ViewOrigin.WEAPON) {
            freeViewRotationX = modelRenderer.rotationX
            freeViewRotationY = modelRenderer.rotationY
            freeViewZoom = modelRenderer.zoom
            modelRenderer.rotationX = 0f
            modelRenderer.rotationY = 0f
        } else {
            modelRenderer.rotationX = freeViewRotationX
            modelRenderer.rotationY = freeViewRotationY
            modelRenderer.zoom = freeViewZoom
        }
        viewOrigin = origin
        if (::viewOriginOptions.isInitialized) {
            val optionIndex = if (origin == ViewOrigin.FREE) 0 else 1
            viewOriginOptions.check(viewOriginOptions.getChildAt(optionIndex).id)
        }
        modelRenderer.weaponOriginView = origin == ViewOrigin.WEAPON
        modelRenderer.fieldOfView = currentFieldOfView()
        saveViewerPreferences()
        refreshModelPreview()
        updateTurntableAnimation()
    }

    private fun setViewPreset(rotationX: Float, rotationY: Float, resetZoom: Boolean = false) {
        if (viewOrigin != ViewOrigin.FREE) setViewOrigin(ViewOrigin.FREE)
        freeViewRotationX = rotationX
        freeViewRotationY = rotationY
        modelRenderer.rotationX = rotationX
        modelRenderer.rotationY = rotationY
        if (resetZoom) {
            freeViewZoom = 1f
            modelRenderer.zoom = freeViewZoom
        }
        saveViewerPreferences()
        modelView.requestRender()
    }

    private fun showViewportPresetMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(getString(R.string.view_front)).setOnMenuItemClickListener {
                setViewPreset(0f, 0f)
                true
            }
            menu.add(getString(R.string.view_side)).setOnMenuItemClickListener {
                setViewPreset(0f, 90f)
                true
            }
            menu.add(getString(R.string.view_top)).setOnMenuItemClickListener {
                setViewPreset(-89f, 0f)
                true
            }
            show()
        }
    }

    private fun showToolbarActions(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(getString(R.string.load_companion)).apply {
                isEnabled = currentModel?.canLoadCompanion == true
                setOnMenuItemClickListener {
                    openCompanion.launch(arrayOf("application/octet-stream", "*/*"))
                    true
                }
            }
            menu.add(getString(R.string.compare_models)).apply {
                isEnabled = openModels.size > 1
                setOnMenuItemClickListener {
                    chooseComparisonModel()
                    true
                }
            }
            menu.add(getString(R.string.turntable_rotation)).apply {
                isCheckable = true
                isChecked = turntableEnabled
                isEnabled = currentModel != null
                setOnMenuItemClickListener {
                    setTurntableEnabled(!turntableEnabled)
                    true
                }
            }
            menu.add(getString(R.string.save_model)).apply {
                isEnabled = currentModel != null
                setOnMenuItemClickListener {
                    saveModel()
                    true
                }
            }
            menu.add(getString(R.string.save_model_as)).apply {
                isEnabled = currentModel != null
                setOnMenuItemClickListener {
                    saveModelAs()
                    true
                }
            }
            show()
        }
    }

    private fun setTurntableEnabled(enabled: Boolean) {
        if (turntableEnabled == enabled) return
        turntableEnabled = enabled
        if (enabled && viewOrigin != ViewOrigin.FREE) setViewOrigin(ViewOrigin.FREE)
        updateTurntableAnimation()
        if (!enabled) {
            freeViewRotationY = modelRenderer.rotationY
            saveViewerPreferences()
        }
    }

    private fun updateTurntableAnimation() {
        Choreographer.getInstance().removeFrameCallback(turntableTick)
        lastTurntableTickAtNanos = 0L
        if (turntableEnabled && viewOrigin == ViewOrigin.FREE &&
            activePage == EditorPage.MODEL && currentModel != null
        ) {
            Choreographer.getInstance().postFrameCallback(turntableTick)
        }
    }

    private fun showPlaybackActions(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(getString(R.string.loop_animation)).apply {
                isCheckable = true
                isChecked = animationLooping
                setOnMenuItemClickListener {
                    animationLooping = !animationLooping
                    modelRenderer.animationPlaying = playing && animationLooping
                    saveViewerPreferences()
                    modelView.requestRender()
                    true
                }
            }
            menu.add(getString(R.string.previous_frame)).setOnMenuItemClickListener {
                stepAnimationFrame(-1)
                true
            }
            menu.add(getString(R.string.next_frame)).setOnMenuItemClickListener {
                stepAnimationFrame(1)
                true
            }
            menu.add(getString(R.string.edit_sequence)).setOnMenuItemClickListener {
                editSelectedSequence()
                true
            }
            menu.add(getString(R.string.animation_contact_sheet)).setOnMenuItemClickListener {
                showAnimationContactSheet()
                true
            }
            menu.add(getString(R.string.model_integrity_check)).setOnMenuItemClickListener {
                checkModelIntegrity()
                true
            }
            menu.add(getString(R.string.model_bookmarks)).setOnMenuItemClickListener {
                showModelBookmarks()
                true
            }
            show()
        }
    }

    private fun stepAnimationFrame(amount: Int) {
        val model = currentModel ?: return
        val sequence = model.sequences.getOrNull(modelRenderer.sequenceIndex) ?: return
        setPlaying(false)
        modelRenderer.frame = (modelRenderer.frame + amount)
            .coerceIn(0f, (sequence.frameCount - 1).coerceAtLeast(0).toFloat())
        frameSeekBar.progress = modelRenderer.frame.roundToInt()
        modelView.requestRender()
        persistModelViewState(model)
    }

    private fun showPage(page: EditorPage, manageSurface: Boolean = true) {
        if (modelFullscreen && page != EditorPage.MODEL) setModelFullscreen(false)
        val previousPage = activePage
        activePage = page
        val previousUsesModelView = previousPage != EditorPage.TEXTURES
        val pageUsesModelView = page != EditorPage.TEXTURES
        val targetViewport = when (page) {
            EditorPage.MODEL -> modelViewport
            EditorPage.BONES -> bonesViewport
            EditorPage.TEXTURES -> null
        }
        if (manageSurface && previousPage != page && previousUsesModelView) modelView.onPause()
        if (targetViewport != null && modelView.parent !== targetViewport) {
            (modelView.parent as? ViewGroup)?.removeView(modelView)
            targetViewport.addView(modelView, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        if (targetViewport != null && attachmentLabelsOverlay.parent !== targetViewport) {
            (attachmentLabelsOverlay.parent as? ViewGroup)?.removeView(attachmentLabelsOverlay)
            targetViewport.addView(attachmentLabelsOverlay, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        modelPage.visibility = if (page == EditorPage.MODEL) View.VISIBLE else View.GONE
        bonesPage.visibility = if (page == EditorPage.BONES) View.VISIBLE else View.GONE
        texturesPage.visibility = if (page == EditorPage.TEXTURES) View.VISIBLE else View.GONE
        modelRenderer.showBones = page == EditorPage.BONES
        playbackControls.visibility = if (page == EditorPage.MODEL) View.VISIBLE else View.GONE
        viewOriginControls.visibility = if (page == EditorPage.MODEL) View.VISIBLE else View.GONE
        viewFooter?.visibility = if (page == EditorPage.MODEL) View.VISIBLE else View.GONE
        for (index in EditorPage.entries.indices) {
            val item = bottomNavigation.getChildAt(index)
            val selected = EditorPage.entries[index] == page
            item.background = roundedSurface(
                if (selected) uiColor(Color.rgb(48, 69, 84)) else Color.TRANSPARENT,
                18
            )
            (item as ViewGroup).getChildAt(0).let { icon ->
                (icon as ImageView).imageTintList = ColorStateList.valueOf(
                    uiColor(if (selected) Color.rgb(166, 227, 233) else Color.rgb(205, 213, 226))
                )
            }
            item.getChildAt(1).let { label ->
                (label as TextView).setTextColor(
                    uiColor(if (selected) Color.rgb(166, 227, 233) else Color.rgb(205, 213, 226))
                )
            }
        }
        if (manageSurface && previousPage != page && pageUsesModelView) modelView.onResume()
        if (page == EditorPage.MODEL) {
            fullscreenButton.visibility = View.VISIBLE
            fullscreenButton.bringToFront()
            updateFullscreenButton()
            refreshModelPreview()
        }
        if (page == EditorPage.TEXTURES) currentModel?.let(::showModelInfo)
        saveViewerPreferences()
        updateTurntableAnimation()
    }

    private fun iconButton(icon: Int, description: String, action: () -> Unit): ImageButton =
        ImageButton(this).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(uiColor(Color.rgb(166, 227, 233)))
            contentDescription = description
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) tooltipText = description
            scaleType = android.widget.ImageView.ScaleType.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = RippleDrawable(
                ColorStateList.valueOf(uiColor(Color.rgb(69, 82, 105))),
                roundedSurface(uiColor(Color.rgb(36, 46, 61)), 14),
                null
            )
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { action() }
        }

    private fun roundedSurface(color: Int, cornerDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(cornerDp).toFloat()
        }

    private fun applySavedTheme() {
        val preferences = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
        val useSystem = preferences.getBoolean(PREFERENCE_USE_SYSTEM_THEME, true)
        val themeName = preferences.getString(PREFERENCE_THEME, THEME_DEFAULT) ?: THEME_DEFAULT
        val selected = if (useSystem) {
            val nightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            if (nightMode == Configuration.UI_MODE_NIGHT_YES) THEME_DARK else THEME_WHITE
        } else {
            themeName
        }
        effectiveTheme = selected
        setTheme(
            when (selected) {
                THEME_DARK -> R.style.DarkTheme
                THEME_WHITE -> R.style.WhiteTheme
                THEME_RED -> R.style.RedTheme
                else -> R.style.AppTheme
            }
        )
    }

    private fun uiColor(color: Int): Int {
        val light = effectiveTheme == THEME_WHITE
        val red = effectiveTheme == THEME_RED
        val dark = effectiveTheme == THEME_DARK
        return when (color) {
            Color.rgb(11, 15, 22) -> when {
                light -> Color.rgb(239, 242, 247)
                red -> Color.rgb(24, 10, 13)
                dark -> Color.rgb(9, 11, 16)
                else -> Color.rgb(11, 15, 22)
            }
            Color.rgb(18, 22, 30) -> when {
                light -> Color.rgb(229, 233, 240)
                red -> Color.rgb(35, 14, 18)
                dark -> Color.rgb(14, 17, 24)
                else -> Color.rgb(18, 22, 30)
            }
            Color.rgb(21, 28, 39) -> when {
                light -> Color.WHITE
                red -> Color.rgb(46, 20, 25)
                dark -> Color.rgb(23, 26, 34)
                else -> Color.rgb(21, 28, 39)
            }
            Color.rgb(26, 34, 47) -> when {
                light -> Color.rgb(226, 232, 240)
                red -> Color.rgb(60, 25, 32)
                dark -> Color.rgb(30, 34, 43)
                else -> Color.rgb(26, 34, 47)
            }
            Color.rgb(36, 46, 61) -> when {
                light -> Color.rgb(214, 222, 233)
                red -> Color.rgb(79, 32, 41)
                dark -> Color.rgb(43, 48, 59)
                else -> Color.rgb(36, 46, 61)
            }
            Color.rgb(48, 69, 84) -> when {
                light -> Color.rgb(219, 234, 254)
                red -> Color.rgb(105, 39, 50)
                dark -> Color.rgb(50, 67, 72)
                else -> Color.rgb(48, 69, 84)
            }
            Color.rgb(69, 82, 105) -> when {
                light -> Color.rgb(148, 163, 184)
                red -> Color.rgb(145, 58, 68)
                dark -> Color.rgb(76, 96, 101)
                else -> Color.rgb(69, 82, 105)
            }
            Color.rgb(166, 227, 233) -> when {
                light -> Color.rgb(37, 99, 235)
                red -> Color.rgb(255, 112, 128)
                dark -> Color.rgb(128, 203, 196)
                else -> Color.rgb(166, 227, 233)
            }
            Color.rgb(205, 213, 226) -> when {
                light -> Color.rgb(51, 65, 85)
                red -> Color.rgb(242, 215, 218)
                dark -> Color.rgb(204, 213, 221)
                else -> Color.rgb(205, 213, 226)
            }
            else -> color
        }
    }

    private data class RgbColorControl(
        val view: View,
        val color: () -> Int?
    )

    private fun createRgbColorControl(title: String, initialColor: Int): RgbColorControl {
        var color = initialColor
        var updatingFields = false
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        root.addView(TextView(this).apply {
            text = title
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
        })
        var fields = emptyArray<EditText>()
        val preview = View(this)
        val picker = ColorPickerView(this, color) { picked ->
            color = picked
            updatingFields = true
            fields.forEachIndexed { index, field ->
                field.setText(
                    when (index) {
                        0 -> Color.red(picked).toString()
                        1 -> Color.green(picked).toString()
                        else -> Color.blue(picked).toString()
                    }
                )
            }
            updatingFields = false
            preview.background = roundedSurface(picked, 10)
        }
        fields = Array(3) { index ->
            EditText(this).apply {
                setSingleLine()
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                filters = arrayOf(android.text.InputFilter.LengthFilter(3))
                setEms(4)
                setText(
                    when (index) {
                        0 -> Color.red(color).toString()
                        1 -> Color.green(color).toString()
                        else -> Color.blue(color).toString()
                    }
                )
            }
        }
        root.addView(picker, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(176)
        ))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fields.forEachIndexed { index, field ->
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(TextView(this@MainActivity).apply {
                    text = listOf(
                        getString(R.string.rgb_red),
                        getString(R.string.rgb_green),
                        getString(R.string.rgb_blue)
                    )[index]
                    setTextColor(uiColor(Color.rgb(205, 213, 226)))
                })
                addView(field, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(column)
            field.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (updatingFields) return
                    val channels = fields.map { it.text.toString().toIntOrNull() }
                    if (channels.any { it == null || it !in 0..255 }) return
                    color = Color.rgb(channels[0]!!, channels[1]!!, channels[2]!!)
                    picker.setColor(color)
                    preview.background = roundedSurface(color, 10)
                }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
        }
        root.addView(row)
        preview.apply {
            background = roundedSurface(color, 10)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(18)
            ).apply { topMargin = dp(6) }
        }
        root.addView(preview)
        return RgbColorControl(root) {
            val channels = fields.map { it.text.toString().trim().toIntOrNull() }
            if (channels.any { it == null || it !in 0..255 }) null
            else Color.rgb(channels[0]!!, channels[1]!!, channels[2]!!)
        }
    }

    private fun showSettings() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
            background = roundedSurface(uiColor(Color.rgb(21, 28, 39)), 18)
        }
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedSurface(uiColor(Color.rgb(21, 28, 39)), 16)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val pageContainer = FrameLayout(this)

        val playbackLabel = TextView(this)
        val playbackSeek = SeekBar(this).apply {
            max = 175
            progress = ((playbackSpeedMultiplier * 100f).roundToInt() - 25).coerceIn(0, max)
        }
        val autoPlaySwitch = Switch(this).apply {
            text = getString(R.string.auto_play_animation)
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
            isChecked = autoPlayAnimation
        }
        fun updatePlaybackLabel(progress: Int) {
            playbackLabel.text = getString(R.string.animation_speed, progress + 25)
        }
        updatePlaybackLabel(playbackSeek.progress)
        playbackSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updatePlaybackLabel(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        val animationContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(playbackLabel)
            addView(playbackSeek)
            addView(autoPlaySwitch)
        }
        val animationPage = ScrollView(this).apply { addView(animationContent) }

        val rotationLabel = TextView(this)
        val rotationSeek = SeekBar(this).apply {
            max = 190
            progress = ((rotationSensitivity * 100f).roundToInt() - 10).coerceIn(0, max)
        }
        fun updateRotationLabel(progress: Int) {
            rotationLabel.text = getString(R.string.rotation_sensitivity, progress + 10)
        }
        updateRotationLabel(rotationSeek.progress)
        rotationSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateRotationLabel(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        val wireframeColorControl = createRgbColorControl(getString(R.string.wireframe_color), wireframeColor)
        val boneColorControl = createRgbColorControl(getString(R.string.bone_line_color), boneLineColor)
        val hitboxColorControl = createRgbColorControl(getString(R.string.hitbox_color), hitboxColor)
        val attachmentColorControl =
            createRgbColorControl(getString(R.string.attachment_color), attachmentColor)
        val backgroundColorControl =
            createRgbColorControl(getString(R.string.viewer_background), viewerBackgroundColor)
        val viewerContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(rotationLabel)
            addView(rotationSeek)
            addView(wireframeColorControl.view)
            addView(boneColorControl.view)
            addView(hitboxColorControl.view)
            addView(attachmentColorControl.view)
            addView(backgroundColorControl.view)
        }
        val viewerPage = ScrollView(this).apply { addView(viewerContent) }

        val useSystemThemeSwitch = Switch(this).apply {
            text = getString(R.string.using_system)
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
            isChecked = useSystemTheme
        }
        val themePicker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                listOf(
                    getString(R.string.theme_dark),
                    getString(R.string.theme_default),
                    getString(R.string.theme_white),
                    getString(R.string.theme_red)
                )
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(
                listOf(THEME_DARK, THEME_DEFAULT, THEME_WHITE, THEME_RED)
                    .indexOf(selectedTheme).coerceAtLeast(0)
            )
            isEnabled = !useSystemTheme
        }
        useSystemThemeSwitch.setOnCheckedChangeListener { _, checked ->
            themePicker.isEnabled = !checked
        }
        val languagePicker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                listOf(
                    getString(R.string.language_english),
                    getString(R.string.language_russian)
                )
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(if (selectedLanguage == LANGUAGE_RUSSIAN) 1 else 0)
        }
        val menuContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(useSystemThemeSwitch)
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.theme)
                setTextColor(uiColor(Color.rgb(205, 213, 226)))
            })
            addView(themePicker, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            ))
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.language)
                setTextColor(uiColor(Color.rgb(205, 213, 226)))
            })
            addView(languagePicker, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            ))
        }
        val menuPage = ScrollView(this).apply { addView(menuContent) }

        val keyBindingLabels = mutableMapOf<KeyBindingAction, TextView>()
        val keyBindingsContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.keybindings_help)
                setTextColor(uiColor(Color.rgb(205, 213, 226)))
                setPadding(0, 0, 0, dp(8))
            })
            KeyBindingAction.entries.forEach { action ->
                val value = TextView(this@MainActivity).apply {
                    text = formatKeyBinding(keyBindings.getValue(action))
                    gravity = Gravity.CENTER
                    setTextColor(uiColor(Color.rgb(166, 227, 233)))
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                    background = roundedSurface(uiColor(Color.rgb(36, 46, 61)), 10)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        dp(40)
                    )
                }
                keyBindingLabels[action] = value
                val row = LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = true
                    isFocusable = true
                    contentDescription = getString(action.titleResource)
                    setPadding(0, dp(4), 0, dp(4))
                    addView(TextView(this@MainActivity).apply {
                        text = getString(action.titleResource)
                        setTextColor(uiColor(Color.rgb(205, 213, 226)))
                        layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
                    })
                    addView(value)
                    setOnClickListener {
                        captureKeyBinding(action) {
                            value.text = formatKeyBinding(keyBindings.getValue(action))
                        }
                    }
                }
                addView(row)
            }
            val resetBindings = TextView(this@MainActivity).apply {
                text = getString(R.string.keybindings_restore_defaults)
                gravity = Gravity.CENTER
                setTextColor(uiColor(Color.rgb(166, 227, 233)))
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = roundedSurface(uiColor(Color.rgb(36, 46, 61)), 12)
                setOnClickListener {
                    android.app.AlertDialog.Builder(this@MainActivity)
                        .setMessage(getString(R.string.keybindings_restore_confirmation))
                        .setNegativeButton(getString(R.string.cancel), null)
                        .setPositiveButton(getString(R.string.apply)) { _, _ ->
                            setDefaultKeyBindings()
                            keyBindingLabels.forEach { (action, label) ->
                                label.text = formatKeyBinding(keyBindings.getValue(action))
                            }
                        }
                        .show()
                }
            }
            addView(resetBindings, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply { topMargin = dp(8) })
        }
        val keyBindingsPage = ScrollView(this).apply { addView(keyBindingsContent) }

        val aboutPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(TextView(this@MainActivity).apply {
                textSize = 14f
                setTextColor(uiColor(Color.rgb(205, 213, 226)))
                movementMethod = LinkMovementMethod.getInstance()
                text = parseMarkdownLinks(getString(R.string.about_text))
            })
        }

        val settingsPages = listOf(animationPage, viewerPage, menuPage, keyBindingsPage, aboutPage)
        settingsPages.forEach { page ->
            pageContainer.addView(page, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        val settingsTabs = listOf(
            getString(R.string.tab_animation),
            getString(R.string.tab_viewer),
            getString(R.string.tab_menu),
            getString(R.string.tab_keybinds),
            getString(R.string.tab_about)
        )
        val tabViews = settingsTabs.mapIndexed { index, label ->
            TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 12f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(uiColor(Color.rgb(205, 213, 226)))
                setPadding(dp(4), dp(12), dp(4), dp(12))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    settingsPages.forEachIndexed { pageIndex, page ->
                        page.visibility = if (index == pageIndex) View.VISIBLE else View.GONE
                    }
                    tabViewsColor(tabs, index)
                }
            }
        }
        tabViews.forEach { tabs.addView(it) }
        panel.addView(tabs)
        panel.addView(pageContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(if (resources.configuration.screenWidthDp >= 700) 400 else 300)
        ))
        settingsPages.forEachIndexed { index, page ->
            page.visibility = if (index == 0) View.VISIBLE else View.GONE
        }
        tabViewsColor(tabs, 0)

        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.settings_dialog_title))
            .setView(panel)
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.save), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val nextBackgroundColor = backgroundColorControl.color()
                val nextWireframeColor = wireframeColorControl.color()
                val nextBoneColor = boneColorControl.color()
                val nextHitboxColor = hitboxColorControl.color()
                val nextAttachmentColor = attachmentColorControl.color()
                if (nextBackgroundColor == null || nextWireframeColor == null ||
                    nextBoneColor == null || nextHitboxColor == null || nextAttachmentColor == null
                ) {
                    showError(getString(R.string.rgb_range_error))
                    return@setOnClickListener
                }
                val nextSystemTheme = useSystemThemeSwitch.isChecked
                val nextTheme = when (themePicker.selectedItemPosition) {
                    0 -> THEME_DARK
                    2 -> THEME_WHITE
                    3 -> THEME_RED
                    else -> THEME_DEFAULT
                }
                val themeChanged = nextSystemTheme != useSystemTheme || nextTheme != selectedTheme
                val nextLanguage = if (languagePicker.selectedItemPosition == 1) {
                    LANGUAGE_RUSSIAN
                } else {
                    LANGUAGE_ENGLISH
                }
                val languageChanged = nextLanguage != selectedLanguage
                playbackSpeedMultiplier = (playbackSeek.progress + 25) / 100f
                autoPlayAnimation = autoPlaySwitch.isChecked
                rotationSensitivity = (rotationSeek.progress + 10) / 100f
                viewerBackgroundColor = nextBackgroundColor
                wireframeColor = nextWireframeColor
                boneLineColor = nextBoneColor
                hitboxColor = nextHitboxColor
                attachmentColor = nextAttachmentColor
                useSystemTheme = nextSystemTheme
                selectedTheme = nextTheme
                selectedLanguage = nextLanguage
                modelRenderer.backgroundColor = viewerBackgroundColor
                modelRenderer.wireframeColor = wireframeColor
                modelRenderer.boneLineColor = boneLineColor
                modelRenderer.hitboxColor = hitboxColor
                modelRenderer.attachmentColor = attachmentColor
                saveViewerPreferences()
                modelView.requestRender()
                dialog.dismiss()
                if (languageChanged) {
                    recreate()
                } else if (themeChanged) {
                    applySavedTheme()
                    rebuildInterface()
                }
            }
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(roundedSurface(uiColor(Color.rgb(21, 28, 39)), 20))
    }

    private fun tabViewsColor(tabs: LinearLayout, selectedIndex: Int) {
        for (index in 0 until tabs.childCount) {
            val tab = tabs.getChildAt(index) as TextView
            tab.background = roundedSurface(
                if (index == selectedIndex) uiColor(Color.rgb(48, 69, 84)) else Color.TRANSPARENT,
                14
            )
            tab.setTextColor(
                if (index == selectedIndex) uiColor(Color.rgb(166, 227, 233)) else uiColor(Color.rgb(205, 213, 226))
            )
        }
    }

    private fun persistModelPermission(
        uri: Uri,
        permissionError: Int = R.string.load_model_permission_error,
        permissionFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION
    ): Boolean {
        val alreadyPersisted = contentResolver.persistedUriPermissions.any {
            it.uri == uri &&
                ((permissionFlags and Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0 || it.isReadPermission) &&
                ((permissionFlags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == 0 || it.isWritePermission)
        }
        if (alreadyPersisted) return true
        return try {
            contentResolver.takePersistableUriPermission(uri, permissionFlags)
            true
        } catch (error: SecurityException) {
            if (contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }) {
                return true
            }
            showError(getString(permissionError))
            false
        } catch (error: IllegalArgumentException) {
            if (contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }) {
                return true
            }
            showError(getString(permissionError))
            false
        }
    }

    private fun releaseModelPermission(uri: Uri) {
        val permission = contentResolver.persistedUriPermissions.firstOrNull { it.uri == uri } ?: return
        var permissionFlags = 0
        if (permission.isReadPermission) {
            permissionFlags = permissionFlags or Intent.FLAG_GRANT_READ_URI_PERMISSION
        }
        if (permission.isWritePermission) {
            permissionFlags = permissionFlags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        }
        if (permissionFlags == 0) return
        try {
            contentResolver.releasePersistableUriPermission(uri, permissionFlags)
        } catch (error: SecurityException) {
            showError(getString(R.string.release_permission_error))
        }
    }

    private fun restoreOpenModels() {
        val preferences = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
        val storedUris = try {
            val array = JSONArray(preferences.getString(PREFERENCE_OPEN_MODEL_URIS, "[]") ?: "[]")
            (0 until array.length())
                .mapNotNull { index ->
                    array.optString(index).takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                }
                .distinctBy { it.toString() }
        } catch (error: JSONException) {
            getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                .remove(PREFERENCE_OPEN_MODEL_URIS)
                .remove(PREFERENCE_ACTIVE_MODEL_URI)
                .apply()
            showError(getString(R.string.saved_session_invalid))
            return
        }
        rememberedModelUris.clear()
        rememberedModelUris.addAll(storedUris)
        activeModelUri = preferences.getString(PREFERENCE_ACTIVE_MODEL_URI, null)
            ?.takeIf { it.isNotBlank() }
            ?.let { Uri.parse(it) }
        if (storedUris.isEmpty()) return

        val selectedUri = activeModelUri
        status.text = getString(R.string.restore_models_progress)
        executor.execute {
            val restored = mutableListOf<Pair<Uri, StudioModel>>()
            val failed = mutableListOf<Uri>()
            storedUris.forEach { uri ->
                try {
                    val model = readModel(uri)
                    loadAvailableCompanions(model, uri, saveRecoverySnapshot = true)
                    restored += uri to model
                } catch (error: IOException) {
                    failed += uri
                } catch (error: SecurityException) {
                    failed += uri
                } catch (error: IllegalArgumentException) {
                    failed += uri
                }
            }
            runOnUiThread {
                restored.forEach { (uri, model) ->
                    openModels += model
                    modelUris[model] = uri
                }
                val modelToActivate = restored.firstOrNull { it.first == selectedUri }?.second
                    ?: restored.lastOrNull()?.second
                if (modelToActivate != null) activateModel(modelToActivate, showModelPage = false)
                if (failed.isNotEmpty()) {
                    showError(getString(R.string.restore_models_failed, failed.size))
                } else if (restored.isNotEmpty()) {
                    status.text = getString(R.string.restore_models_success, restored.size)
                }
            }
        }
    }

    private fun saveOpenModelSession(commit: Boolean = false): Boolean {
        val array = JSONArray()
        rememberedModelUris.forEach { array.put(it.toString()) }
        val editor = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
            .putString(PREFERENCE_OPEN_MODEL_URIS, array.toString())
        val selectedUri = activeModelUri?.takeIf { it in rememberedModelUris }
        if (selectedUri == null) {
            editor.remove(PREFERENCE_ACTIVE_MODEL_URI)
        } else {
            editor.putString(PREFERENCE_ACTIVE_MODEL_URI, selectedUri.toString())
        }
        if (commit) {
            val saved = editor.commit()
            if (!saved) showError(getString(R.string.open_models_session_save_failed))
            return saved
        }
        editor.apply()
        return true
    }

    private fun saveViewerPreferences(commit: Boolean = false) {
        if (::modelRenderer.isInitialized && viewOrigin == ViewOrigin.FREE) {
            freeViewRotationX = modelRenderer.rotationX
            freeViewRotationY = modelRenderer.rotationY
            freeViewZoom = modelRenderer.zoom
        }
        val editor = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
            .putFloat(PREFERENCE_PLAYBACK_SPEED, playbackSpeedMultiplier)
            .putBoolean(PREFERENCE_AUTO_PLAY_ANIMATION, autoPlayAnimation)
            .putBoolean(PREFERENCE_LOOP_ANIMATION, animationLooping)
            .putFloat(PREFERENCE_ROTATION_SENSITIVITY, rotationSensitivity)
            .putInt(PREFERENCE_BACKGROUND_COLOR, viewerBackgroundColor)
            .putInt(PREFERENCE_WIREFRAME_COLOR, wireframeColor)
            .putInt(PREFERENCE_BONE_LINE_COLOR, boneLineColor)
            .putInt(PREFERENCE_HITBOX_COLOR, hitboxColor)
            .putInt(PREFERENCE_ATTACHMENT_COLOR, attachmentColor)
            .putFloat(PREFERENCE_FREE_VIEW_FOV, freeViewFieldOfView)
            .putFloat(PREFERENCE_WEAPON_FOV, weaponOriginFieldOfView)
            .putBoolean(PREFERENCE_USE_SYSTEM_THEME, useSystemTheme)
            .putString(PREFERENCE_THEME, selectedTheme)
            .putString(PREFERENCE_LANGUAGE, selectedLanguage)
            .putString(PREFERENCE_VIEW_ORIGIN, viewOrigin.name)
            .putBoolean(PREFERENCE_WIREFRAME_OVERLAY, wireframeOverlayEnabled)
            .putFloat(PREFERENCE_FREE_VIEW_ROTATION_X, freeViewRotationX)
            .putFloat(PREFERENCE_FREE_VIEW_ROTATION_Y, freeViewRotationY)
            .putFloat(PREFERENCE_FREE_VIEW_ZOOM, freeViewZoom)
            .putString(PREFERENCE_ACTIVE_PAGE, activePage.name)
        if (commit) {
            if (!editor.commit()) showError(getString(R.string.viewer_settings_save_failed))
        } else {
            editor.apply()
        }
    }

    private fun readModel(uri: Uri): StudioModel {
        modelRecoveryStore.read(uri)?.let { return it }
        val sourceName = displayPath(uri)
        val input = contentResolver.openInputStream(uri)
            ?: throw IOException(getString(R.string.model_read_error))
        return input.use { StudioModelReader.read(it, sourceName) }
    }

    private fun modelRecoveryFile(uri: Uri): File = modelRecoveryStore.fileFor(uri)

    private fun recoveryErrorMessage(failure: ModelRecoveryFailure): String =
        getString(
            when (failure) {
                ModelRecoveryFailure.FILE_TOO_LARGE -> R.string.recovery_too_large
                ModelRecoveryFailure.DATA_INVALID -> R.string.recovery_data_invalid
                ModelRecoveryFailure.MODEL_LENGTH_INVALID -> R.string.recovery_model_length_invalid
                ModelRecoveryFailure.TEXTURE_LENGTH_INVALID -> R.string.recovery_texture_length_invalid
                ModelRecoveryFailure.TRAILING_DATA -> R.string.recovery_trailing_data
                ModelRecoveryFailure.FOLDER_CREATE_FAILED -> R.string.recovery_folder_create_error
                ModelRecoveryFailure.FOLDER_UNAVAILABLE -> R.string.recovery_folder_unavailable
            }
        )

    private fun recoveryUriFor(model: StudioModel): Uri? =
        modelUris[model]?.takeIf { it in rememberedModelUris }

    private fun loadAvailableCompanions(
        model: StudioModel,
        uri: Uri,
        saveRecoverySnapshot: Boolean = false
    ) {
        val expectedNames = linkedSetOf<String>()
        if (model.externalTexturesExpected && model.externalTextureBytes == null) {
            val modelName = model.sourceName.substringAfterLast('/').substringAfterLast('\\')
            val extension = modelName.lastIndexOf('.')
            if (extension > 0) expectedNames += "${modelName.substring(0, extension)}T.mdl"
        }
        model.sequences.asSequence()
            .filter {
                it.animationOffset != 0 &&
                    it.groupIndex > 0 &&
                    it.groupIndex !in model.loadedSequenceGroups
            }
            .mapNotNull { model.sequenceGroups.getOrNull(it.groupIndex)?.name }
            .map { it.substringAfterLast('/').substringAfterLast('\\') }
            .filter { it.isNotBlank() }
            .forEach(expectedNames::add)
        if (expectedNames.isEmpty()) return

        val expectedByName = expectedNames.associateBy { it.lowercase(Locale.ROOT) }
        val siblings = when {
            uri.scheme == "file" ||
                (uri.scheme == "content" &&
                    uri.authority == "com.android.externalstorage.documents" &&
                    DocumentsContract.isDocumentUri(this, uri) &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    hasAllFilesAccess()) -> {
                try {
                    val sourcePath = if (uri.scheme == "file") uri.path.orEmpty() else displayPath(uri)
                    File(sourcePath).parentFile?.listFiles()
                        ?.filter { it.isFile && it.name.lowercase(Locale.ROOT) in expectedByName }
                        ?.associate { it.name.lowercase(Locale.ROOT) to Uri.fromFile(it) }
                        .orEmpty()
                } catch (error: SecurityException) {
                    emptyMap()
                } catch (error: IllegalArgumentException) {
                    emptyMap()
                }
            }
            uri.scheme == "content" && DocumentsContract.isDocumentUri(this, uri) -> {
                val authority = uri.authority ?: return
                val documentId = try {
                    DocumentsContract.getDocumentId(uri)
                } catch (error: IllegalArgumentException) {
                    return
                }
                val separator = documentId.lastIndexOf('/')
                val parentDocumentId = when {
                    separator >= 0 -> documentId.substring(0, separator)
                    documentId.contains(':') -> "${documentId.substringBefore(':')}:"
                    else -> return
                }
                val childrenUri = DocumentsContract.buildChildDocumentsUri(authority, parentDocumentId)
                try {
                    contentResolver.query(
                        childrenUri,
                        arrayOf(
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME
                        ),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        val idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        val nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        if (idColumn < 0 || nameColumn < 0) return@use emptyMap()
                        buildMap {
                            while (cursor.moveToNext()) {
                                val name = cursor.getString(nameColumn).orEmpty()
                                val key = name.lowercase(Locale.ROOT)
                                if (key in expectedByName) {
                                    val childId = cursor.getString(idColumn) ?: continue
                                    put(key, DocumentsContract.buildDocumentUri(authority, childId))
                                }
                            }
                        }
                    }.orEmpty()
                } catch (error: SecurityException) {
                    emptyMap()
                } catch (error: UnsupportedOperationException) {
                    emptyMap()
                } catch (error: IllegalArgumentException) {
                    emptyMap()
                }
            }
            else -> emptyMap()
        }

        var loadedCompanion = false
        expectedNames.forEach { name ->
            val companionUri = siblings[name.lowercase(Locale.ROOT)] ?: return@forEach
            try {
                val input = contentResolver.openInputStream(companionUri)
                    ?: throw IOException(getString(R.string.companion_read_error))
                input.use { StudioModelReader.attachCompanion(model, name, it) }
                loadedCompanion = true
            } catch (error: IOException) {
                model.warnings += getString(R.string.warning_companion_auto_load_failed, name)
            } catch (error: SecurityException) {
                model.warnings += getString(R.string.warning_companion_auto_load_failed, name)
            } catch (error: IllegalArgumentException) {
                model.warnings += getString(R.string.warning_companion_auto_load_failed, name)
            } catch (error: UnsupportedOperationException) {
                model.warnings += getString(R.string.warning_companion_auto_load_failed, name)
            }
        }
        if (loadedCompanion && saveRecoverySnapshot) {
            try {
                modelRecoveryStore.write(model, uri)
            } catch (error: IOException) {
                model.warnings += getString(R.string.warning_companion_recovery_failed)
            }
        }
    }

    private fun persistModelRecoverySnapshot(model: StudioModel, uri: Uri, onSaved: () -> Unit) {
        executor.execute {
            try {
                modelRecoveryStore.write(model, uri)
                runOnUiThread(onSaved)
            } catch (error: IOException) {
                showError(error.message ?: getString(R.string.model_recovery_save_error))
            }
        }
    }

    private fun loadModel(uri: Uri, rememberInSession: Boolean = false) {
        val existing = openModels.firstOrNull { modelUris[it] == uri }
        if (existing != null) {
            if (rememberInSession) {
                modelUris[existing] = uri
                if (uri !in rememberedModelUris) rememberedModelUris += uri
            }
            activateModel(existing)
            if (rememberInSession) saveOpenModelSession(commit = true)
            return
        }
        status.text = getString(R.string.loading_model)
        executor.execute {
            try {
                val model = readModel(uri)
                loadAvailableCompanions(model, uri, saveRecoverySnapshot = rememberInSession)
                runOnUiThread {
                    val alreadyOpen = openModels.firstOrNull { modelUris[it] == uri }
                    if (alreadyOpen != null) {
                        if (rememberInSession) {
                            modelUris[alreadyOpen] = uri
                            if (uri !in rememberedModelUris) rememberedModelUris += uri
                        }
                        activateModel(alreadyOpen)
                        if (rememberInSession) saveOpenModelSession(commit = true)
                        return@runOnUiThread
                    }
                    openModels += model
                    modelUris[model] = uri
                    if (rememberInSession) {
                        if (uri !in rememberedModelUris) rememberedModelUris += uri
                    }
                    activateModel(model)
                    if (rememberInSession) saveOpenModelSession(commit = true)
                }
            } catch (error: IOException) {
                showError(error.message ?: getString(R.string.model_read_error))
            } catch (error: SecurityException) {
                showError(error.message ?: getString(R.string.model_permission_error))
            } catch (error: IllegalArgumentException) {
                showError(error.message ?: getString(R.string.model_invalid))
            }
        }
    }

    private fun loadCompanion(uri: Uri) {
        val model = currentModel ?: run {
            showError(getString(R.string.open_main_model_first))
            return
        }
        val recoveryUri = recoveryUriFor(model)
        val name = displayName(uri)
        status.text = getString(R.string.loading_companion)
        executor.execute {
            try {
                val input = contentResolver.openInputStream(uri)
                    ?: throw IOException(getString(R.string.companion_read_error))
                val result = input.use { StudioModelReader.attachCompanion(model, name, it) }
                if (recoveryUri != null) modelRecoveryStore.write(model, recoveryUri)
                runOnUiThread {
                    if (currentModel !== model) {
                        finishPendingModelEdit(model)
                        return@runOnUiThread
                    }
                    modelRenderer.modelRevision++
                    updateControls(model)
                    showModelInfo(model)
                    status.text = localizeModelMessage(result)
                    modelView.requestRender()
                }
            } catch (error: IOException) {
                showError(error.message ?: getString(R.string.companion_read_error))
            } catch (error: SecurityException) {
                showError(error.message ?: getString(R.string.companion_permission_error))
            } catch (error: IllegalArgumentException) {
                showError(error.message ?: getString(R.string.companion_invalid))
            }
        }
    }

    private fun updateControls(model: StudioModel?) {
        val sequenceNames = model?.sequences?.map { it.name }.orEmpty()
        sequenceSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, sequenceNames).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        textureSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            model?.textures?.map { it.name }.orEmpty()
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        bonePageSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            model?.bones?.mapIndexed { index, bone ->
                "$index: ${bone.name.ifBlank { getString(R.string.bone_label) }}"
            }.orEmpty()
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val hasTextures = !model?.textures.isNullOrEmpty()
        textureSpinner.isEnabled = hasTextures
        importTextureButton.isEnabled = hasTextures
        exportTextureButton.isEnabled = hasTextures
        bonePageSpinner.isEnabled = !model?.bones.isNullOrEmpty()
        boneEditButton.isEnabled = !model?.bones.isNullOrEmpty()
        hitboxEditButton.isEnabled = !model?.hitboxes.isNullOrEmpty()
        attachmentEditButton.isEnabled = !model?.attachments.isNullOrEmpty()
        val selectedSequenceIndex = model?.let {
            modelRenderer.sequenceIndex.coerceIn(0, it.sequences.lastIndex.coerceAtLeast(0))
        } ?: 0
        val selectedSequence = model?.sequences?.getOrNull(selectedSequenceIndex)
        val frameCount = selectedSequence?.frameCount ?: 1
        frameSeekBar.max = (frameCount - 1).coerceAtLeast(0)
        frameSeekBar.progress = modelRenderer.frame.roundToInt().coerceIn(0, frameSeekBar.max)
        modelRenderer.sequenceIndex = selectedSequenceIndex
        sequenceSpinner.setSelection(selectedSequenceIndex)
        textureSpinner.setSelection(0)
        bonePageSpinner.setSelection(0)
        updateBodyGroupControls(model)
        updateBonePageSummary(model)
        refreshTexturePreview(model)
        updateTextureFlagControls(model)
    }

    private fun updateBodyGroupControls(model: StudioModel?) {
        bodyGroupsControls.removeAllViews()
        val activeModel = model ?: run {
            bodyGroupsControls.visibility = View.GONE
            return
        }

        val selectableBodyParts = activeModel.bodyParts
            .mapIndexedNotNull { index, bodyPart ->
                if (bodyPart.modelNames.size > 1) index to bodyPart else null
            }
        val hasSkinFamilies = activeModel.skinFamilyCount > 1
        bodyGroupsControls.visibility =
            if (selectableBodyParts.isEmpty() && !hasSkinFamilies) View.GONE else View.VISIBLE
        if (hasSkinFamilies) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(this).apply {
                text = getString(R.string.skin_family)
                setTextColor(uiColor(Color.rgb(205, 213, 226)))
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            })
            row.addView(Spinner(this).apply {
                contentDescription = getString(R.string.skin_family)
                adapter = ArrayAdapter(
                    this@MainActivity,
                    android.R.layout.simple_spinner_item,
                    (0 until activeModel.skinFamilyCount).map {
                        getString(R.string.skin_family_option, it + 1)
                    }
                ).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
                setSelection(activeModel.selectedSkinFamilyIndex())
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onNothingSelected(parent: AdapterView<*>?) = Unit

                    override fun onItemSelected(
                        parent: AdapterView<*>?,
                        view: View?,
                        position: Int,
                        id: Long
                    ) {
                        if (currentModel !== activeModel ||
                            activeModel.selectedSkinFamilyIndex() == position
                        ) {
                            return
                        }
                        try {
                            activeModel.updateSkinFamily(position)
                            modelRenderer.modelRevision++
                            updateModelDetails(activeModel)
                            status.text = getString(R.string.skin_family_updated)
                            modelView.requestRender()
                            persistModelViewState(activeModel)
                        } catch (error: IOException) {
                            showError(error.message ?: getString(R.string.skin_family_update_error))
                        }
                    }
                }
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            })
            bodyGroupsControls.addView(row)
        }
        if (selectableBodyParts.isEmpty()) return

        bodyGroupsControls.addView(TextView(this).apply {
            text = getString(R.string.body_groups)
            textSize = 14f
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
        })
        selectableBodyParts.forEach { (bodyPartIndex, bodyPart) ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            val label = TextView(this).apply {
                text = bodyPart.name
                setTextColor(uiColor(Color.rgb(205, 213, 226)))
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            }
            val spinner = Spinner(this).apply {
                id = View.generateViewId()
                contentDescription = getString(R.string.body_group_selection, bodyPart.name)
                adapter = ArrayAdapter(
                    this@MainActivity,
                    android.R.layout.simple_spinner_item,
                    bodyPart.modelNames
                ).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
                setSelection(activeModel.selectedBodyModelIndex(bodyPartIndex))
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onNothingSelected(parent: AdapterView<*>?) = Unit

                    override fun onItemSelected(
                        parent: AdapterView<*>?,
                        view: View?,
                        position: Int,
                        id: Long
                    ) {
                        if (currentModel !== activeModel ||
                            activeModel.selectedBodyModelIndex(bodyPartIndex) == position
                        ) {
                            return
                        }
                        try {
                            activeModel.updateBodyModel(bodyPartIndex, position)
                            modelRenderer.modelRevision++
                            updateModelDetails(activeModel)
                            status.text = getString(R.string.body_group_updated)
                            modelView.requestRender()
                            persistModelViewState(activeModel)
                        } catch (error: IOException) {
                            showError(error.message ?: getString(R.string.body_group_update_error))
                        }
                    }
                }
            }
            label.labelFor = spinner.id
            row.addView(label)
            row.addView(spinner, LinearLayout.LayoutParams(0, dp(48), 1f))
            bodyGroupsControls.addView(row)
        }
    }

    private fun updateAnimationBlendControls(model: StudioModel?, sequenceIndex: Int) {
        animationBlendControls.removeAllViews()
        val activeModel = model ?: run {
            animationBlendControls.visibility = View.GONE
            return
        }
        val sequence = activeModel.sequences.getOrNull(sequenceIndex)
        val axisCount = sequence?.blendAxisCount ?: 0
        animationBlendControls.visibility = if (axisCount == 0) View.GONE else View.VISIBLE
        if (sequence == null || axisCount == 0) return

        repeat(axisCount) { axis ->
            val label = TextView(this).apply {
                setTextColor(uiColor(Color.rgb(205, 213, 226)))
            }
            val start = sequence.blendStarts[axis]
            val end = sequence.blendEnds[axis]
            val seekBar = SeekBar(this).apply {
                max = 1000
                isEnabled = start != end
                progress = if (start == end) {
                    0
                } else {
                    (((activeModel.selectedBlendParameter(sequenceIndex, axis) - start) /
                        (end - start)) * max).roundToInt().coerceIn(0, max)
                }
            }
            fun updateLabel(value: Float) {
                label.text = getString(
                    R.string.blend_axis_value,
                    axis + 1,
                    sequence.blendTypes[axis],
                    value
                )
            }
            updateLabel(activeModel.selectedBlendParameter(sequenceIndex, axis))
            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser || currentModel !== activeModel ||
                        modelRenderer.sequenceIndex != sequenceIndex
                    ) {
                        return
                    }
                    val value = start + (end - start) * progress / 1000f
                    try {
                        activeModel.updateBlendParameter(sequenceIndex, axis, value)
                        updateLabel(value)
                        modelRenderer.modelRevision++
                        modelView.requestRender()
                        persistModelViewState(activeModel)
                    } catch (error: IOException) {
                        showError(error.message ?: getString(R.string.blend_update_error))
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
            animationBlendControls.addView(label)
            animationBlendControls.addView(seekBar)
        }
    }

    private fun modelViewStatePreferenceKey(model: StudioModel): String? =
        modelUris[model]?.let { uri ->
            PREFERENCE_MODEL_VIEW_STATE_PREFIX + modelRecoveryFile(uri).nameWithoutExtension
        }

    private fun persistModelViewState(model: StudioModel) {
        if (suppressModelViewStatePersistence) return
        val active = model === currentModel
        modelViewStateStore.write(
            model,
            if (active) modelRenderer.showHitboxes else false,
            if (active) modelRenderer.showAttachments else false,
            if (active) modelRenderer.sequenceIndex else 0,
            if (active) modelRenderer.frame else 0f
        )
    }

    private fun readModelViewState(model: StudioModel): ModelViewState? {
        return try {
            modelViewStateStore.read(model)
        } catch (error: IOException) {
            showError(getString(R.string.model_view_settings_invalid))
            null
        }
    }

    private fun activateModel(model: StudioModel, showModelPage: Boolean = true) {
        currentModel?.takeIf { it !== model }?.let(::persistModelViewState)
        var savedViewState = readModelViewState(model)
        savedViewState?.let { state ->
            try {
                modelViewStateStore.apply(model, state)
            } catch (error: IOException) {
                showError(error.message ?: getString(R.string.model_view_settings_invalid))
                savedViewState = null
            }
        }
        setPlaying(false)
        currentModel = model
        activeModelUri = modelUris[model]
        modelRenderer.model = model
        modelRenderer.showHitboxes = savedViewState?.showHitboxes ?: false
        modelRenderer.showAttachments = savedViewState?.showAttachments ?: false
        attachmentLabelsOverlay.visibility =
            if (modelRenderer.showAttachments) View.VISIBLE else View.GONE
        modelRenderer.modelRevision++
        modelRenderer.sequenceIndex = savedViewState?.sequenceIndex
            ?.coerceIn(0, model.sequences.lastIndex.coerceAtLeast(0))
            ?: 0
        val frameCount = model.sequences.getOrNull(modelRenderer.sequenceIndex)?.frameCount ?: 1
        modelRenderer.frame = savedViewState?.frame?.coerceIn(0f, (frameCount - 1).toFloat()) ?: 0f
        if (showModelPage && activePage != EditorPage.MODEL) showPage(EditorPage.MODEL)
        updateAssetTabs()
        suppressModelViewStatePersistence = true
        try {
            updateControls(model)
            showHitboxesToggle.isChecked = modelRenderer.showHitboxes
            showAttachmentsToggle.isChecked = modelRenderer.showAttachments
            sequenceSpinner.setSelection(modelRenderer.sequenceIndex)
            frameSeekBar.max = (frameCount - 1).coerceAtLeast(0)
            frameSeekBar.progress = modelRenderer.frame.roundToInt()
        } finally {
            suppressModelViewStatePersistence = false
        }
        updateHistoryButtons()
        showModelInfo(model)
        modelView.requestRender()
        persistModelViewState(model)
        if (autoPlayAnimation) setPlaying(true)
        updateTurntableAnimation()
        saveOpenModelSession()
    }

    private fun refreshModelPreview() {
        val model = currentModel ?: return
        modelRenderer.model = model
        modelRenderer.modelRevision++
        modelView.requestRender()
    }

    private fun showAnimationContactSheet() {
        val model = currentModel ?: return
        val sequenceIndex = modelRenderer.sequenceIndex.coerceIn(
            0,
            model.sequences.lastIndex.coerceAtLeast(0)
        )
        val preview = AnimationContactSheetView(this, model, sequenceIndex).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(340)
            )
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.animation_contact_sheet))
            .setView(preview)
            .setNegativeButton(getString(R.string.close), null)
            .setPositiveButton(getString(R.string.export_contact_sheet), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (preview.width <= 0 || preview.height <= 0) {
                    showError(getString(R.string.contact_sheet_export_error))
                    return@setOnClickListener
                }
                val bitmap = Bitmap.createBitmap(preview.width, preview.height, Bitmap.Config.ARGB_8888)
                preview.draw(android.graphics.Canvas(bitmap))
                pendingContactSheetBitmap?.recycle()
                pendingContactSheetBitmap = bitmap
                exportContactSheetDocument.launch(
                    "${File(model.sourceName).nameWithoutExtension}_sequence_${sequenceIndex}_contact_sheet.png"
                )
            }
        }
        dialog.show()
    }

    private fun checkModelIntegrity() {
        val model = currentModel ?: return
        status.text = getString(R.string.model_integrity_check)
        executor.execute {
            val report = try {
                val parsed = StudioModelReader.read(model.mainBytes.copyOf(), model.sourceName)
                model.externalTextureBytes?.let { bytes ->
                    StudioModelReader.attachCompanion(
                        parsed,
                        "${File(model.sourceName).nameWithoutExtension}T.mdl",
                        bytes.copyOf()
                    )
                }
                val warnings = parsed.warnings.distinct()
                buildString {
                    appendLine(getString(R.string.model_summary, parsed.boneCount, parsed.meshCount, parsed.textures.size))
                    appendLine(getString(R.string.polygon_count, parsed.polygonCount))
                    if (warnings.isEmpty()) {
                        append(getString(R.string.model_integrity_valid))
                    } else {
                        append(warnings.joinToString("\n") { "• $it" })
                    }
                }
            } catch (error: IOException) {
                error.message ?: getString(R.string.model_invalid)
            } catch (error: IllegalArgumentException) {
                error.message ?: getString(R.string.model_invalid)
            }
            runOnUiThread {
                status.text = File(model.sourceName).name
                android.app.AlertDialog.Builder(this)
                    .setTitle(getString(R.string.model_integrity_check))
                    .setMessage(getString(R.string.model_integrity_report, report))
                    .setPositiveButton(getString(R.string.close), null)
                    .show()
            }
        }
    }

    private fun modelBookmarkPreferenceKey(model: StudioModel): String {
        val uri = modelUris[model]
        val identity = uri?.let { modelRecoveryFile(it).nameWithoutExtension }
            ?: model.sourceName.hashCode().toString()
        return "model_bookmarks_$identity"
    }

    private fun showModelBookmarks() {
        val model = currentModel ?: return
        val preferences = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
        val key = modelBookmarkPreferenceKey(model)
        val bookmarks = try {
            val stored = JSONArray(preferences.getString(key, "[]") ?: "[]")
            (0 until stored.length()).mapNotNull { index -> stored.optJSONObject(index) }
        } catch (error: JSONException) {
            showError(getString(R.string.model_view_settings_invalid))
            return
        }
        if (bookmarks.isEmpty()) {
            android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.model_bookmarks))
                .setMessage(getString(R.string.no_bookmarks))
                .setNegativeButton(getString(R.string.close), null)
                .setPositiveButton(getString(R.string.save_bookmark)) { _, _ ->
                    promptSaveModelBookmark(model, key, bookmarks)
                }
                .show()
            return
        }
        val options = bookmarks.map { it.optString("name") } + getString(R.string.save_bookmark)
        android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.model_bookmarks))
            .setItems(options.toTypedArray()) { _, index ->
                if (index == options.lastIndex) {
                    promptSaveModelBookmark(model, key, bookmarks)
                } else {
                    applyModelBookmark(model, bookmarks[index])
                }
            }
            .setNegativeButton(getString(R.string.close), null)
            .show()
    }

    private fun promptSaveModelBookmark(
        model: StudioModel,
        key: String,
        bookmarks: List<org.json.JSONObject>
    ) {
        val nameInput = EditText(this).apply {
            hint = getString(R.string.bookmark_name)
            setSingleLine()
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.save_bookmark))
            .setView(nameInput)
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                val name = nameInput.text.toString().trim()
                if (name.isEmpty()) {
                    showError(getString(R.string.bookmark_name_required))
                    return@setPositiveButton
                }
                val updated = JSONArray()
                bookmarks.forEach { updated.put(it) }
                updated.put(
                    org.json.JSONObject()
                        .put("name", name)
                        .put("rotationX", modelRenderer.rotationX)
                        .put("rotationY", modelRenderer.rotationY)
                        .put("zoom", modelRenderer.zoom)
                        .put("fieldOfView", modelRenderer.fieldOfView)
                        .put("sequence", modelRenderer.sequenceIndex)
                        .put("frame", modelRenderer.frame)
                )
                getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                    .putString(key, updated.toString())
                    .apply()
                status.text = getString(R.string.bookmark_saved)
            }
            .show()
    }

    private fun applyModelBookmark(model: StudioModel, bookmark: org.json.JSONObject) {
        val sequenceIndex = bookmark.optInt("sequence", 0)
            .coerceIn(0, model.sequences.lastIndex.coerceAtLeast(0))
        val frameCount = model.sequences.getOrNull(sequenceIndex)?.frameCount ?: 1
        modelRenderer.sequenceIndex = sequenceIndex
        modelRenderer.frame = bookmark.optDouble("frame", 0.0).toFloat()
            .coerceIn(0f, (frameCount - 1).coerceAtLeast(0).toFloat())
        modelRenderer.rotationX = bookmark.optDouble("rotationX", modelRenderer.rotationX.toDouble()).toFloat()
        modelRenderer.rotationY = bookmark.optDouble("rotationY", modelRenderer.rotationY.toDouble()).toFloat()
        modelRenderer.zoom = bookmark.optDouble("zoom", modelRenderer.zoom.toDouble()).toFloat()
        modelRenderer.fieldOfView = bookmark.optDouble(
            "fieldOfView",
            modelRenderer.fieldOfView.toDouble()
        ).toFloat()
        sequenceSpinner.setSelection(sequenceIndex)
        frameSeekBar.max = (frameCount - 1).coerceAtLeast(0)
        frameSeekBar.progress = modelRenderer.frame.roundToInt()
        modelView.requestRender()
        persistModelViewState(model)
    }

    private fun chooseComparisonModel() {
        val firstModel = currentModel ?: return
        val candidates = openModels.filter { it !== firstModel }
        if (candidates.isEmpty()) return
        android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.compare_with_model))
            .setItems(candidates.map { File(it.sourceName).name }.toTypedArray()) { _, index ->
                candidates.getOrNull(index)?.let { showModelComparison(firstModel, it) }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showModelComparison(firstModel: StudioModel, secondModel: StudioModel) {
        val models = listOf(firstModel, secondModel)
        val sourceSequence = firstModel.sequences.getOrNull(modelRenderer.sequenceIndex)
        val initialSequenceIndex = modelRenderer.sequenceIndex.coerceIn(
            0,
            firstModel.sequences.lastIndex.coerceAtLeast(0)
        )
        val firstFrameCount = firstModel.sequences.getOrNull(initialSequenceIndex)?.frameCount ?: 1
        val initialPhase = if (firstFrameCount > 1) {
            (modelRenderer.frame / (firstFrameCount - 1)).coerceIn(0f, 1f)
        } else {
            0f
        }
        val renderers = models.mapIndexed { index, model ->
            val sequenceIndex = if (index == 0) {
                initialSequenceIndex
            } else {
                val matchingIndex = sourceSequence?.let { source ->
                    model.sequences.indexOfFirst { it.name.equals(source.name, ignoreCase = true) }
                } ?: -1
                if (matchingIndex >= 0) {
                    matchingIndex
                } else {
                    initialSequenceIndex.coerceIn(0, model.sequences.lastIndex.coerceAtLeast(0))
                }
            }
            StudioModelRenderer().apply {
                this.model = model
                this.sequenceIndex = sequenceIndex
                val targetFrameCount = model.sequences.getOrNull(sequenceIndex)?.frameCount ?: 1
                frame = initialPhase * (targetFrameCount - 1).coerceAtLeast(0)
                rotationX = modelRenderer.rotationX
                rotationY = modelRenderer.rotationY
                zoom = modelRenderer.zoom
                fieldOfView = modelRenderer.fieldOfView
                backgroundColor = viewerBackgroundColor
                wireframeColor = this@MainActivity.wireframeColor
                boneLineColor = this@MainActivity.boneLineColor
                hitboxColor = this@MainActivity.hitboxColor
                attachmentColor = this@MainActivity.attachmentColor
                showWireframeOverlay = modelRenderer.showWireframeOverlay
                showHitboxes = modelRenderer.showHitboxes
                showAttachments = modelRenderer.showAttachments
            }
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val modelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val viewports = models.mapIndexed { index, model ->
            val preview = GLSurfaceView(this).apply {
                setEGLContextClientVersion(2)
                setRenderer(renderers[index])
                renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(300)
                ).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
            }
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(this@MainActivity).apply {
                    text = File(model.sourceName).name
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                    setTextColor(uiColor(Color.rgb(205, 213, 226)))
                    gravity = Gravity.CENTER
                })
                addView(preview)
            }
            modelRow.addView(column)
            ComparisonViewport(preview, renderers[index])
        }
        viewports.forEach { viewport ->
            attachPreviewCameraControls(viewport.view, viewport.renderer, viewports)
        }
        val comparisonOverlay = ModelComparisonOverlayView(this).apply {
            visibility = View.GONE
        }
        var currentPhase = initialPhase
        var comparisonOverlayAlpha = 0.5f
        val comparisonViewport = FrameLayout(this).apply {
            addView(modelRow, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(comparisonOverlay, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(300)
            ))
        }
        container.addView(comparisonViewport)
        val overlayToggle = OverlayToggleControl(
            this,
            getString(R.string.comparison_overlay),
            false,
            uiColor(Color.rgb(205, 213, 226)),
            uiColor(Color.rgb(166, 227, 233))
        ) { enabled ->
            modelRow.visibility = if (enabled) View.GONE else View.VISIBLE
            comparisonOverlay.visibility = if (enabled) View.VISIBLE else View.GONE
            if (enabled) {
                comparisonOverlay.setComparison(
                    models,
                    renderers.map { it.sequenceIndex },
                    currentPhase,
                    comparisonOverlayAlpha
                )
            }
        }
        container.addView(overlayToggle)
        container.addView(TextView(this).apply {
            text = getString(R.string.comparison_overlay_opacity)
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
            setPadding(dp(8), dp(2), dp(8), 0)
        })
        val overlayOpacity = SeekBar(this).apply {
            max = 100
            progress = 50
            contentDescription = getString(R.string.comparison_overlay_opacity)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    comparisonOverlayAlpha = progress / 100f
                    if (comparisonOverlay.visibility == View.VISIBLE) {
                        comparisonOverlay.setComparison(
                            models,
                            renderers.map { it.sequenceIndex },
                            currentPhase,
                            comparisonOverlayAlpha
                        )
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        container.addView(overlayOpacity)

        val sequencePicker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                firstModel.sequences.map { it.name }
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(initialSequenceIndex)
        }
        val frameControl = SeekBar(this)
        val comparisonControls = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(sequencePicker, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(frameControl, LinearLayout.LayoutParams(0, dp(48), 2f))
        }
        container.addView(comparisonControls)

        var comparisonPlaying = false
        var lastFrameTimeNanos = 0L
        lateinit var comparisonPlayButton: ImageButton
        lateinit var comparisonAnimationTick: Choreographer.FrameCallback

        fun renderAtPhase(phase: Float) {
            currentPhase = phase.coerceIn(0f, 1f)
            viewports.forEach { viewport ->
                val sequence = viewport.renderer.model?.sequences
                    ?.getOrNull(viewport.renderer.sequenceIndex)
                val frameCount = sequence?.frameCount ?: 1
                viewport.renderer.frame = currentPhase * (frameCount - 1).coerceAtLeast(0)
                viewport.view.requestRender()
            }
            if (comparisonOverlay.visibility == View.VISIBLE) {
                comparisonOverlay.setComparison(
                    models,
                    renderers.map { it.sequenceIndex },
                    currentPhase,
                    comparisonOverlayAlpha
                )
            }
        }

        fun updateComparisonSequence(sequenceIndex: Int) {
            val reference = firstModel.sequences.getOrNull(sequenceIndex) ?: return
            viewports.forEachIndexed { index, viewport ->
                val model = models[index]
                val matchingIndex = if (index == 0) {
                    sequenceIndex
                } else {
                    model.sequences.indexOfFirst { it.name.equals(reference.name, ignoreCase = true) }
                        .takeIf { it >= 0 }
                        ?: sequenceIndex.coerceIn(0, model.sequences.lastIndex.coerceAtLeast(0))
                }
                viewport.renderer.sequenceIndex = matchingIndex
            }
            if (comparisonOverlay.visibility == View.VISIBLE) {
                comparisonOverlay.setComparison(
                    models,
                    renderers.map { it.sequenceIndex },
                    currentPhase,
                    comparisonOverlayAlpha
                )
            }
            val frameCount = reference.frameCount.coerceAtLeast(1)
            frameControl.max = (frameCount - 1).coerceAtLeast(0)
            renderAtPhase(currentPhase)
            frameControl.progress = (currentPhase * frameControl.max).roundToInt()
        }

        fun setComparisonPlaying(playing: Boolean) {
            comparisonPlaying = playing
            lastFrameTimeNanos = 0L
            viewports.forEach { viewport ->
                viewport.renderer.animationPlaying = playing
            }
            comparisonPlayButton.setImageResource(
                if (playing) R.drawable.ic_stop else R.drawable.ic_play
            )
            comparisonPlayButton.contentDescription = getString(
                if (playing) R.string.stop_animation else R.string.play_animation
            )
            Choreographer.getInstance().removeFrameCallback(comparisonAnimationTick)
            if (playing) Choreographer.getInstance().postFrameCallback(comparisonAnimationTick)
            viewports.forEach { it.view.requestRender() }
        }

        comparisonAnimationTick = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!comparisonPlaying) return
                val sequence = firstModel.sequences.getOrNull(
                    viewports.first().renderer.sequenceIndex
                ) ?: run {
                    setComparisonPlaying(false)
                    return
                }
                val elapsedNanos = if (lastFrameTimeNanos == 0L) {
                    0L
                } else {
                    (frameTimeNanos - lastFrameTimeNanos)
                        .coerceIn(0L, MAX_ANIMATION_DELTA_NANOS)
                }
                lastFrameTimeNanos = frameTimeNanos
                val frameCount = sequence.frameCount.coerceAtLeast(1)
                val step = (
                    sequence.fps * (elapsedNanos / 1_000_000_000f) * playbackSpeedMultiplier
                    ).coerceIn(0f, 1f)
                val frame = (
                    viewports.first().renderer.frame +
                        step
                    ) % frameCount
                renderAtPhase(if (frameCount > 1) frame / (frameCount - 1) else 0f)
                frameControl.progress = (currentPhase * frameControl.max).roundToInt()
                if (comparisonPlaying) Choreographer.getInstance().postFrameCallback(this)
            }
        }
        comparisonPlayButton = iconButton(R.drawable.ic_play, getString(R.string.play_animation)) {
            setComparisonPlaying(!comparisonPlaying)
        }
        comparisonControls.addView(comparisonPlayButton)
        sequencePicker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                setComparisonPlaying(false)
                updateComparisonSequence(position)
            }
        }
        frameControl.max = (firstFrameCount - 1).coerceAtLeast(0)
        frameControl.progress = (currentPhase * frameControl.max).roundToInt()
        frameControl.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && frameControl.max > 0) {
                    renderAtPhase(progress.toFloat() / frameControl.max)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.compare_models))
            .setView(container)
            .setPositiveButton(getString(R.string.close), null)
            .create()
        fun resumeComparison() {
            viewports.forEach { it.view.onResume() }
            if (comparisonPlaying) {
                lastFrameTimeNanos = 0L
                Choreographer.getInstance().removeFrameCallback(comparisonAnimationTick)
                Choreographer.getInstance().postFrameCallback(comparisonAnimationTick)
            }
        }
        fun pauseComparison() {
            Choreographer.getInstance().removeFrameCallback(comparisonAnimationTick)
            lastFrameTimeNanos = 0L
            viewports.forEach { it.view.onPause() }
        }
        comparisonResume = { resumeComparison() }
        comparisonPause = { pauseComparison() }
        dialog.setOnShowListener {
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels - dp(24)).coerceAtLeast(dp(280)),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            resumeComparison()
        }
        dialog.setOnDismissListener {
            setComparisonPlaying(false)
            pauseComparison()
            comparisonResume = null
            comparisonPause = null
        }
        dialog.show()
    }

    private fun updateAssetTabs() {
        assetTabs.removeAllViews()
        openModels.forEachIndexed { index, model ->
            val tab = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(4), 0)
                background = roundedSurface(
                    if (model === currentModel) uiColor(Color.rgb(48, 69, 84)) else uiColor(Color.rgb(26, 34, 47)),
                    16
                )
                minimumWidth = dp(120)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                ).apply {
                    marginEnd = dp(4)
                }
                setOnClickListener { activateModel(model) }
            }
            val name = TextView(this).apply {
                text = (if (model.isModified) "*" else "") + File(model.sourceName).name
                textSize = 13f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                setTextColor(uiColor(Color.rgb(205, 213, 226)))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val closeButton = iconButton(
                R.drawable.ic_close,
                getString(R.string.close_model, File(model.sourceName).name)
            ) {
                closeModel(index)
            }.apply {
                setPadding(dp(4), dp(4), dp(4), dp(4))
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            }
            tab.addView(name)
            tab.addView(closeButton)
            assetTabs.addView(tab)
        }
        assetTabsScroll.visibility = if (openModels.isEmpty()) View.GONE else View.VISIBLE
        val selected = openModels.indexOf(currentModel)
        if (selected >= 0) {
            assetTabsScroll.post {
                assetTabs.getChildAt(selected)?.let { assetTabsScroll.smoothScrollTo(it.left, 0) }
            }
        }
    }

    private fun captureModelEditSnapshot(model: StudioModel): ModelEditSnapshot? = synchronized(model) {
        val snapshotSize = model.mainBytes.size.toLong() + (model.externalTextureBytes?.size ?: 0)
        if (snapshotSize > MAX_MODEL_HISTORY_SNAPSHOT_BYTES) {
            showError(getString(R.string.undo_history_model_too_large))
            return@synchronized null
        }
        ModelEditSnapshot(
            mainBytes = model.mainBytes.copyOf(),
            externalTextureBytes = model.externalTextureBytes?.copyOf(),
            runtimeState = model.captureRuntimeState(),
            mainModified = model.mainModified,
            externalTexturesModified = model.externalTexturesModified
        )
    }

    private fun pushModelUndoSnapshot(model: StudioModel, snapshot: ModelEditSnapshot?) {
        if (snapshot == null || model !in openModels) return
        val history = modelEditHistories.getOrPut(model, ::ModelEditHistory)
        while (history.redo.isNotEmpty()) {
            modelEditHistoryBytes -= history.redo.removeLast().byteCount
        }
        history.undo.addLast(snapshot)
        modelEditHistoryBytes += snapshot.byteCount
        while (history.undo.size > MAX_MODEL_HISTORY_ENTRIES) {
            modelEditHistoryBytes -= history.undo.removeFirst().byteCount
        }
        trimModelEditHistory()
        updateHistoryButtons()
    }

    private fun trimModelEditHistory() {
        while (modelEditHistoryBytes > MAX_MODEL_HISTORY_BYTES) {
            val entry = modelEditHistories.entries.firstOrNull {
                it.value.undo.isNotEmpty() || it.value.redo.isNotEmpty()
            } ?: break
            val history = entry.value
            val dropped = if (history.undo.isNotEmpty()) {
                history.undo.removeFirst()
            } else {
                history.redo.removeFirst()
            }
            modelEditHistoryBytes -= dropped.byteCount
            if (history.undo.isEmpty() && history.redo.isEmpty()) {
                modelEditHistories.remove(entry.key)
            }
        }
    }

    private fun discardModelHistory(model: StudioModel) {
        modelEditHistories.remove(model)?.let { history ->
            (history.undo.asSequence() + history.redo.asSequence())
                .forEach { modelEditHistoryBytes -= it.byteCount }
        }
        updateHistoryButtons()
    }

    private fun updateHistoryButtons() {
        if (!::undoButton.isInitialized || !::redoButton.isInitialized) return
        val activeModel = currentModel
        val history = activeModel?.let(modelEditHistories::get)
        val canEditHistory = activeModel != null && pendingModelEditCounts[activeModel] == null
        undoButton.isEnabled = canEditHistory && history?.undo?.isNotEmpty() == true
        redoButton.isEnabled = canEditHistory && history?.redo?.isNotEmpty() == true
        undoButton.alpha = if (undoButton.isEnabled) 1f else 0.45f
        redoButton.alpha = if (redoButton.isEnabled) 1f else 0.45f
    }

    private fun undoModelEdit() = restoreModelEdit(undo = true)

    private fun redoModelEdit() = restoreModelEdit(undo = false)

    private fun beginPendingModelEdit(model: StudioModel) {
        pendingModelEditCounts[model] = (pendingModelEditCounts[model] ?: 0) + 1
        updateHistoryButtons()
    }

    private fun finishPendingModelEdit(model: StudioModel) {
        val pendingCount = pendingModelEditCounts[model] ?: return
        if (pendingCount <= 1) {
            pendingModelEditCounts.remove(model)
        } else {
            pendingModelEditCounts[model] = pendingCount - 1
        }
        updateHistoryButtons()
    }

    private fun restoreModelEdit(undo: Boolean) {
        val previousModel = currentModel ?: return
        if (pendingModelEditCounts[previousModel] != null) return
        val history = modelEditHistories[previousModel] ?: return
        val source = if (undo) history.undo else history.redo
        val destination = if (undo) history.redo else history.undo
        if (source.isEmpty()) return
        val modelIndex = openModels.indexOf(previousModel)
        if (modelIndex < 0) return
        val currentSnapshot = captureModelEditSnapshot(previousModel) ?: return
        val targetSnapshot = source.peekLast()
        val restoredModel = try {
            StudioModelReader.read(targetSnapshot.mainBytes.copyOf(), previousModel.sourceName).also { restored ->
                targetSnapshot.externalTextureBytes?.let { bytes ->
                    val companionName = "${File(previousModel.sourceName).nameWithoutExtension}T.mdl"
                    StudioModelReader.attachCompanion(restored, companionName, bytes.copyOf())
                }
                restored.restoreRuntimeState(targetSnapshot.runtimeState)
                restored.markRecoveredStateModified(
                    targetSnapshot.mainModified,
                    targetSnapshot.externalTexturesModified
                )
            }
        } catch (error: IOException) {
            showError(error.message ?: getString(R.string.undo_restore_error))
            return
        }
        source.removeLast()
        modelEditHistoryBytes -= targetSnapshot.byteCount
        destination.addLast(currentSnapshot)
        modelEditHistoryBytes += currentSnapshot.byteCount
        openModels[modelIndex] = restoredModel
        val modelUri = modelUris.remove(previousModel)
        if (modelUri != null) modelUris[restoredModel] = modelUri
        modelEditHistories.remove(previousModel)
        modelEditHistories[restoredModel] = history
        val previousSequence = modelRenderer.sequenceIndex
        val previousFrame = modelRenderer.frame
        currentModel = restoredModel
        activeModelUri = modelUri
        setPlaying(false)
        modelRenderer.model = restoredModel
        modelRenderer.modelRevision++
        updateControls(restoredModel)
        modelRenderer.sequenceIndex = previousSequence.coerceIn(0, restoredModel.sequences.lastIndex.coerceAtLeast(0))
        sequenceSpinner.setSelection(modelRenderer.sequenceIndex)
        val frameCount = restoredModel.sequences.getOrNull(modelRenderer.sequenceIndex)?.frameCount ?: 1
        modelRenderer.frame = previousFrame.coerceIn(0f, (frameCount - 1).toFloat())
        frameSeekBar.max = (frameCount - 1).coerceAtLeast(0)
        frameSeekBar.progress = modelRenderer.frame.roundToInt()
        updateAssetTabs()
        showModelInfo(restoredModel)
        updateHistoryButtons()
        status.text = getString(if (undo) R.string.undo_applied else R.string.redo_applied)
        modelView.requestRender()
        persistModelViewState(restoredModel)
        saveOpenModelSession()
        recoveryUriFor(restoredModel)?.let { uri ->
            persistModelRecoverySnapshot(restoredModel, uri) {
                if (currentModel === restoredModel) {
                    status.text = getString(if (undo) R.string.undo_applied else R.string.redo_applied)
                }
            }
        }
    }

    private fun closeModel(index: Int) {
        if (index !in openModels.indices) return
        val model = openModels[index]
        if (model.isModified) {
            android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.unsaved_changes))
                .setMessage(getString(R.string.discard_changes_message, File(model.sourceName).name))
                .setNegativeButton(getString(R.string.cancel), null)
                .setPositiveButton(getString(R.string.discard)) { _, _ -> removeModel(index) }
                .show()
            return
        }
        removeModel(index)
    }

    private fun removeModel(index: Int) {
        if (index !in openModels.indices) return
        val closing = openModels[index]
        if (closing === currentModel) persistModelViewState(closing)
        openModels.removeAt(index)
        discardModelHistory(closing)
        val closingUri = modelUris.remove(closing)
        if (closingUri != null) rememberedModelUris.remove(closingUri)
        if (closing !== currentModel) {
            updateAssetTabs()
            if (saveOpenModelSession(commit = true)) closingUri?.let(::finishClosingModel)
            return
        }
        val replacement = openModels.getOrNull(index.coerceAtMost(openModels.lastIndex))
        if (replacement != null) {
            activateModel(replacement)
            if (saveOpenModelSession(commit = true)) closingUri?.let(::finishClosingModel)
            return
        }
        setPlaying(false)
        currentModel = null
        activeModelUri = null
        modelRenderer.model = null
        modelRenderer.modelRevision++
        if (activePage != EditorPage.MODEL) showPage(EditorPage.MODEL)
        updateAssetTabs()
        updateControls(null)
        updateHistoryButtons()
        details.text = ""
        status.text = getString(R.string.open_prompt)
        modelView.requestRender()
        if (saveOpenModelSession(commit = true)) closingUri?.let(::finishClosingModel)
    }

    private fun finishClosingModel(uri: Uri) {
        releaseModelPermission(uri)
        executor.execute {
            modelRecoveryStore.delete(uri)
        }
    }

    private fun showModelInfo(model: StudioModel) {
        status.text = model.sourceName
        updateModelDetails(model)
        updateTextureFlagControls(model)
        updateBonePageSummary(model)
        refreshTexturePreview(model)
    }

    private fun updateTextureFlagControls(model: StudioModel?) {
        val texture = model?.textures?.getOrNull(textureSpinner.selectedItemPosition)
        textureFlagsControl.setControlsEnabled(texture != null)
        textureFlagsControl.setFlags(texture?.flags ?: 0)
    }

    private fun updateModelDetails(model: StudioModel) {
        details.text = buildString {
            appendLine(getString(R.string.model_summary, model.boneCount, model.meshCount, model.textures.size))
            appendLine(getString(R.string.sequence_count, model.sequences.size))
            model.textures.getOrNull(textureSpinner.selectedItemPosition)?.let {
                appendLine(getString(R.string.selected_texture_info, it.name, it.width, it.height))
            }
            model.sequences.getOrNull(sequenceSpinner.selectedItemPosition)?.let {
                appendLine(getString(R.string.frame_rate_info, it.frameCount, it.fps))
            }
            appendLine(getString(R.string.polygon_count, model.polygonCount))
            model.warnings.forEach {
                appendLine()
                append(localizeModelMessage(it))
            }
        }
    }

    private fun updateBonePageSummary(model: StudioModel?) {
        val bone = model?.bones?.getOrNull(bonePageSpinner.selectedItemPosition)
        bonePageSummary.text = if (bone == null) {
            getString(R.string.empty_bones)
        } else {
            buildString {
                appendLine(bone.name.ifBlank {
                    getString(R.string.bone_name_index, bonePageSpinner.selectedItemPosition)
                })
                appendLine(getString(
                    R.string.bone_position,
                    bone.values.take(3).joinToString(", ") { "%.2f".format(Locale.US, it) }
                ))
                append(getString(R.string.bone_rotation, bone.values.drop(3).take(3).joinToString(", ") {
                    "%.1f°".format(Locale.US, Math.toDegrees(it.toDouble()))
                }))
            }
        }
    }

    private fun refreshTexturePreview(model: StudioModel?) {
        val texture = model?.textures?.getOrNull(textureSpinner.selectedItemPosition)
        val nextBitmap = texture?.let { rgbaBitmap(it.width, it.height, it.rgba) }
        val previous = texturePreviewBitmap
        texturePreview.setImageBitmap(nextBitmap)
        texturePreviewBitmap = nextBitmap
        val uvLines = if (model != null && texture != null) {
            model.textureUvLines(textureSpinner.selectedItemPosition)
        } else {
            FloatArray(0)
        }
        textureUvOverlay.setUvLayout(texture?.width ?: 0, texture?.height ?: 0, uvLines)
        if (previous !== nextBitmap) previous?.recycle()
    }

    private fun setPlaying(value: Boolean) {
        playing = value
        lastAnimationTickAtNanos = 0L
        modelRenderer.animationPlaying = value && animationLooping
        playButton.setImageResource(if (playing) R.drawable.ic_stop else R.drawable.ic_play)
        playButton.contentDescription = getString(
            if (playing) R.string.stop_animation else R.string.play_animation
        )
        Choreographer.getInstance().removeFrameCallback(animationTick)
        if (playing) Choreographer.getInstance().postFrameCallback(animationTick)
    }

    private fun editSelectedSequence() {
        val model = currentModel ?: return
        val index = sequenceSpinner.selectedItemPosition
        val sequence = model.sequences.getOrNull(index) ?: return
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val nameInput = EditText(this).apply {
            setSingleLine()
            setText(sequence.name)
            hint = getString(R.string.sequence_name_hint)
        }
        val fpsInput = EditText(this).apply {
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(sequence.fps.toString())
            hint = getString(R.string.frames_per_second_hint)
        }
        panel.addView(nameInput)
        panel.addView(fpsInput)
        android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.edit_sequence))
            .setView(panel)
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.apply)) { _, _ ->
                try {
                    val undoSnapshot = captureModelEditSnapshot(model)
                    synchronized(model) {
                        model.updateSequence(
                            index,
                            nameInput.text.toString().trim(),
                            fpsInput.text.toString().toFloat()
                        )
                    }
                    pushModelUndoSnapshot(model, undoSnapshot)
                    modelRenderer.modelRevision++
                    updateAssetTabs()
                    updateControls(model)
                    sequenceSpinner.setSelection(index)
                    showModelInfo(model)
                    val recoveryUri = recoveryUriFor(model)
                    if (recoveryUri != null) {
                        status.text = getString(R.string.saving_sequence_recovery)
                        persistModelRecoverySnapshot(model, recoveryUri) {
                            if (currentModel === model) {
                                status.text = getString(R.string.sequence_updated)
                            }
                        }
                    } else {
                        status.text = getString(R.string.sequence_updated)
                    }
                } catch (error: IOException) {
                    showError(error.message ?: getString(R.string.sequence_update_error))
                } catch (error: NumberFormatException) {
                    showError(getString(R.string.fps_invalid))
                }
            }
            .show()
    }

    private fun editSelectedBone(initialIndex: Int = 0) {
        val model = currentModel ?: return
        if (model.bones.isEmpty()) return
        val previewModel = try {
            StudioModelReader.read(model.mainBytes.copyOf(), model.sourceName).also { preview ->
                model.externalTextureBytes?.let { bytes ->
                    val companionName = "${File(model.sourceName).nameWithoutExtension}T.mdl"
                    StudioModelReader.attachCompanion(preview, companionName, bytes.copyOf())
                }
            }
        } catch (error: IOException) {
            showError(error.message ?: getString(R.string.model_read_error))
            return
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            background = roundedSurface(uiColor(Color.rgb(21, 28, 39)), 18)
        }
        val previewRenderer = StudioModelRenderer().apply {
            this.model = previewModel
            sequenceIndex = modelRenderer.sequenceIndex.coerceIn(0, model.sequences.lastIndex.coerceAtLeast(0))
            frame = modelRenderer.frame
            rotationX = modelRenderer.rotationX
            rotationY = modelRenderer.rotationY
            zoom = modelRenderer.zoom
            showBones = true
            showWireframeOverlay = modelRenderer.showWireframeOverlay
            wireframeColor = this@MainActivity.wireframeColor
            boneLineColor = this@MainActivity.boneLineColor
            fieldOfView = modelRenderer.fieldOfView
            backgroundColor = viewerBackgroundColor
        }
        val previewView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            setRenderer(previewRenderer)
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(200)
            )
        }
        attachPreviewCameraControls(previewView, previewRenderer)
        overlayModelPreviewView = previewView
        panel.addView(TextView(this).apply {
            text = getString(R.string.model_preview)
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
            setPadding(0, dp(4), 0, dp(4))
        })
        panel.addView(previewView)
        boneSpinner = Spinner(this)
        boneSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            model.bones.mapIndexed { index, bone ->
                "$index: ${bone.name.ifBlank { getString(R.string.bone_label) }}"
            }
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val selectedBoneIndex = initialIndex.coerceIn(0, model.bones.lastIndex)
        boneSpinner.setSelection(selectedBoneIndex)
        panel.addView(boneSpinner)

        var refreshBonePreview: () -> Unit = {}
        val coordinateFields = Array(6) {
            EditText(this).apply {
                setSingleLine()
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                    android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or
                    android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            }
        }
        val fieldLabels = listOf(
            getString(R.string.position_x),
            getString(R.string.position_y),
            getString(R.string.position_z),
            getString(R.string.rotation_x_degrees),
            getString(R.string.rotation_y_degrees),
            getString(R.string.rotation_z_degrees)
        )
        var updatingPositionControls = false
        val positionSeekBars = Array(3) { SeekBar(this).apply { max = 20_000 } }
        val positionValueLabels = Array(3) { TextView(this).apply {
            setTextColor(uiColor(Color.rgb(166, 227, 233)))
        } }
        coordinateFields.forEachIndexed { index, field ->
            panel.addView(TextView(this).apply {
                text = fieldLabels[index]
                setPadding(0, dp(4), 0, 0)
            })
            panel.addView(field)
            if (index < 3) {
                val valueRow = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(positionValueLabels[index], LinearLayout.LayoutParams(0, dp(32), 1f))
                    addView(TextView(this@MainActivity).apply {
                        text = getString(
                            R.string.reset_axis_position,
                            listOf("X", "Y", "Z")[index]
                        )
                        textSize = 12f
                        gravity = Gravity.CENTER
                        setTextColor(uiColor(Color.rgb(166, 227, 233)))
                        setPadding(dp(10), 0, dp(10), 0)
                        background = RippleDrawable(
                            ColorStateList.valueOf(uiColor(Color.rgb(69, 82, 105))),
                            roundedSurface(uiColor(Color.rgb(36, 46, 61)), 12),
                            null
                        )
                        setOnClickListener {
                            val bone = model.bones.getOrNull(boneSpinner.selectedItemPosition) ?: return@setOnClickListener
                            coordinateFields[index].setText(bone.originalValues[index].toString())
                        }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)))
                }
                panel.addView(valueRow)
                panel.addView(positionSeekBars[index])
                positionSeekBars[index].setOnSeekBarChangeListener(
                    object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(
                            seekBar: SeekBar?,
                            progress: Int,
                            fromUser: Boolean
                        ) {
                            val value = progress / 10f - 1000f
                            positionValueLabels[index].text =
                                getString(R.string.axis_value, listOf("X", "Y", "Z")[index], value)
                            if (fromUser) {
                                updatingPositionControls = true
                                field.setText(String.format(Locale.US, "%.1f", value))
                                field.setSelection(field.text.length)
                                updatingPositionControls = false
                                refreshBonePreview()
                            }
                        }

                        override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                        override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
                    }
                )
                field.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: android.text.Editable?) {
                        if (updatingPositionControls) return
                        val value = s?.toString()?.trim()?.replace(',', '.')?.toFloatOrNull() ?: return
                        updatingPositionControls = true
                        positionSeekBars[index].progress =
                            ((value + 1000f) * 10f).roundToInt().coerceIn(0, positionSeekBars[index].max)
                        positionValueLabels[index].text =
                            getString(R.string.axis_value, listOf("X", "Y", "Z")[index], value)
                        updatingPositionControls = false
                        refreshBonePreview()
                    }
                })
            }
        }
        coordinateFields.drop(3).forEach { field ->
            field.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) {
                    if (!updatingPositionControls) refreshBonePreview()
                }
            })
        }
        fun populateBone(index: Int) {
            val bone = model.bones.getOrNull(index) ?: return
            updatingPositionControls = true
            for (axis in 0..2) {
                coordinateFields[axis].setText(bone.values[axis].toString())
                positionSeekBars[axis].progress =
                    ((bone.values[axis] + 1000f) * 10f).roundToInt()
                        .coerceIn(0, positionSeekBars[axis].max)
                positionValueLabels[axis].text =
                    getString(R.string.axis_value, listOf("X", "Y", "Z")[axis], bone.values[axis])
                coordinateFields[axis + 3].setText(
                    String.format(Locale.US, "%.6f", Math.toDegrees(bone.values[axis + 3].toDouble()))
                )
            }
            updatingPositionControls = false
            refreshBonePreview()
        }
        var previewBoneIndex: Int? = null
        refreshBonePreview = refresh@{
            val index = boneSpinner.selectedItemPosition
            val values = FloatArray(coordinateFields.size)
            for (fieldIndex in coordinateFields.indices) {
                values[fieldIndex] = coordinateFields[fieldIndex].text.toString()
                    .trim()
                    .replace(',', '.')
                    .toFloatOrNull() ?: return@refresh
            }
            if (values.any { !it.isFinite() } ||
                values.take(3).any { abs(it) > 100_000f } ||
                values.drop(3).any { abs(it) > 36_000f }
            ) {
                return@refresh
            }
            try {
                previewBoneIndex?.takeIf { it != index }?.let { previousIndex ->
                    val previousBone = model.bones[previousIndex]
                    previewModel.updateBone(
                        previousIndex,
                        previousBone.values.copyOfRange(0, 3),
                        FloatArray(3) {
                            Math.toDegrees(previousBone.values[it + 3].toDouble()).toFloat()
                        }
                    )
                }
                previewModel.updateBone(index, values.copyOfRange(0, 3), values.copyOfRange(3, 6))
                previewBoneIndex = index
                previewRenderer.modelRevision++
                previewView.requestRender()
            } catch (error: IOException) {
                showError(error.message ?: getString(R.string.bone_update_error))
            }
        }
        boneSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                populateBone(position)
            }
        }
        populateBone(selectedBoneIndex)

        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.bone_transform))
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.apply)) { _, _ ->
                try {
                    fun valueAt(index: Int): Float =
                        coordinateFields[index].text.toString().trim().replace(',', '.').toFloat()
                    val undoSnapshot = captureModelEditSnapshot(model)
                    synchronized(model) {
                        model.updateBone(
                            boneSpinner.selectedItemPosition,
                            FloatArray(3) { valueAt(it) },
                            FloatArray(3) { valueAt(it + 3) }
                        )
                    }
                    pushModelUndoSnapshot(model, undoSnapshot)
                    modelRenderer.modelRevision++
                    updateAssetTabs()
                    showModelInfo(model)
                    modelView.requestRender()
                    val recoveryUri = recoveryUriFor(model)
                    if (recoveryUri != null) {
                        status.text = getString(R.string.saving_bone_recovery)
                        persistModelRecoverySnapshot(model, recoveryUri) {
                            if (currentModel === model) {
                                status.text = getString(R.string.bone_updated)
                            }
                        }
                    } else {
                        status.text = getString(R.string.bone_updated)
                    }
                } catch (error: IOException) {
                    showError(error.message ?: getString(R.string.bone_update_error))
                } catch (error: NumberFormatException) {
                    showError(getString(R.string.bone_values_invalid))
                }
            }
            .create()
        dialog.setOnDismissListener {
            previewView.onPause()
            if (overlayModelPreviewView === previewView) overlayModelPreviewView = null
        }
        dialog.setOnShowListener {
            previewView.onResume()
            dialog.window?.setBackgroundDrawable(roundedSurface(uiColor(Color.rgb(21, 28, 39)), 20))
        }
        dialog.show()
    }

    private fun requestTextureImport() {
        val model = currentModel ?: return
        val textureIndex = textureSpinner.selectedItemPosition
        if (model.textures.getOrNull(textureIndex) == null) return
        pendingTextureImport = model to textureIndex
        openTextureImage.launch(arrayOf("image/*"))
    }

    private fun editHitboxes() {
        val model = currentModel ?: return
        if (model.hitboxes.isEmpty()) {
            showError(getString(R.string.no_hitboxes))
            return
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val hitboxPicker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                model.hitboxes.indices.map { getString(R.string.hitbox_number, it + 1) }
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
        }
        val bonePicker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                model.bones.mapIndexed { index, bone ->
                    "$index: ${bone.name.ifBlank { getString(R.string.bone_label) }}"
                }
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
        }
        val groupInput = EditText(this).apply {
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.hitbox_group)
        }
        val coordinateLabels = listOf(
            R.string.hitbox_min_x,
            R.string.hitbox_min_y,
            R.string.hitbox_min_z,
            R.string.hitbox_max_x,
            R.string.hitbox_max_y,
            R.string.hitbox_max_z
        )
        val coordinateInputs = Array(6) { index ->
            EditText(this).apply {
                setSingleLine()
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                    android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or
                    android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
                hint = getString(coordinateLabels[index])
            }
        }
        panel.addView(hitboxPicker)
        panel.addView(TextView(this).apply {
            text = getString(R.string.bone_label)
            setPadding(0, dp(8), 0, 0)
        })
        panel.addView(bonePicker)
        panel.addView(groupInput)
        coordinateInputs.forEach { panel.addView(it) }

        fun populateHitbox(index: Int) {
            val hitbox = model.hitboxes.getOrNull(index) ?: return
            bonePicker.setSelection(hitbox.boneIndex)
            groupInput.setText(hitbox.group.toString())
            hitbox.minimum.forEachIndexed { axis, value ->
                coordinateInputs[axis].setText(value.toString())
            }
            hitbox.maximum.forEachIndexed { axis, value ->
                coordinateInputs[axis + 3].setText(value.toString())
            }
        }
        hitboxPicker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                populateHitbox(position)
            }
        }
        populateHitbox(0)
        android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.edit_hitboxes))
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.apply)) { _, _ ->
                val group = groupInput.text.toString().trim().toIntOrNull()
                val values = coordinateInputs.map {
                    it.text.toString().trim().replace(',', '.').toFloatOrNull()
                }
                val coordinates = values.filterNotNull()
                if (group == null || coordinates.size != coordinateInputs.size) {
                    showError(getString(R.string.hitbox_values_invalid))
                    return@setPositiveButton
                }
                val selected = hitboxPicker.selectedItemPosition
                applyModelMetadataEdit(model, R.string.hitbox_updated) {
                    updateHitbox(
                        selected,
                        bonePicker.selectedItemPosition,
                        group,
                        FloatArray(3) { coordinates[it] },
                        FloatArray(3) { coordinates[it + 3] }
                    )
                }
            }
            .show()
    }

    private fun editAttachments() {
        val model = currentModel ?: return
        if (model.attachments.isEmpty()) {
            showError(getString(R.string.no_attachments))
            return
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val attachmentPicker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                model.attachments.indices.map { getString(R.string.attachment_number, it + 1) }
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
        }
        val typeInput = EditText(this).apply {
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.attachment_type)
        }
        val bonePicker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                model.bones.mapIndexed { index, bone ->
                    "$index: ${bone.name.ifBlank { getString(R.string.bone_label) }}"
                }
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
        }
        val originInputs = Array(3) { axis ->
            EditText(this).apply {
                setSingleLine()
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                    android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or
                    android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
                hint = getString(
                    when (axis) {
                        0 -> R.string.position_x
                        1 -> R.string.position_y
                        else -> R.string.position_z
                    }
                )
            }
        }
        val vectorInputs = Array(3) { axis ->
            val componentLabels = listOf(
                getString(R.string.position_x),
                getString(R.string.position_y),
                getString(R.string.position_z)
            )
            Array(3) { component ->
                EditText(this).apply {
                    setSingleLine()
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                        android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or
                        android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
                    hint = getString(
                        R.string.attachment_vector_component,
                        axis + 1,
                        componentLabels[component]
                    )
                }
            }
        }
        panel.addView(attachmentPicker)
        panel.addView(typeInput)
        panel.addView(TextView(this).apply {
            text = getString(R.string.bone_label)
            setPadding(0, dp(8), 0, 0)
        })
        panel.addView(bonePicker)
        originInputs.forEach { panel.addView(it) }
        vectorInputs.forEachIndexed { axis, axisInputs ->
            panel.addView(TextView(this).apply {
                text = getString(R.string.attachment_axis, axis + 1)
                setPadding(0, dp(8), 0, 0)
            })
            axisInputs.forEach { panel.addView(it) }
        }

        fun populateAttachment(index: Int) {
            val attachment = model.attachments.getOrNull(index) ?: return
            typeInput.setText(attachment.type.toString())
            bonePicker.setSelection(attachment.boneIndex)
            attachment.origin.forEachIndexed { axis, value ->
                originInputs[axis].setText(value.toString())
            }
            attachment.vectors.forEachIndexed { index, value ->
                vectorInputs[index / 3][index % 3].setText(value.toString())
            }
        }
        attachmentPicker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                populateAttachment(position)
            }
        }
        populateAttachment(0)
        android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.edit_attachments))
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.apply)) { _, _ ->
                val type = typeInput.text.toString().trim().toIntOrNull()
                val origin = originInputs.map {
                    it.text.toString().trim().replace(',', '.').toFloatOrNull()
                }
                val vectors = vectorInputs.flatMap { axisInputs ->
                    axisInputs.map { it.text.toString().trim().replace(',', '.').toFloatOrNull() }
                }
                val coordinates = origin.filterNotNull()
                val vectorCoordinates = vectors.filterNotNull()
                if (type == null || coordinates.size != originInputs.size ||
                    vectorCoordinates.size != vectors.size
                ) {
                    showError(getString(R.string.attachment_values_invalid))
                    return@setPositiveButton
                }
                val selected = attachmentPicker.selectedItemPosition
                applyModelMetadataEdit(model, R.string.attachment_updated) {
                    updateAttachment(
                        selected,
                        type,
                        bonePicker.selectedItemPosition,
                        FloatArray(3) { coordinates[it] },
                        FloatArray(9) { vectorCoordinates[it] }
                    )
                }
            }
            .show()
    }

    private fun applyModelMetadataEdit(
        model: StudioModel,
        successMessage: Int,
        update: StudioModel.() -> Unit
    ) {
        try {
            val undoSnapshot = captureModelEditSnapshot(model)
            synchronized(model) { model.update() }
            pushModelUndoSnapshot(model, undoSnapshot)
            modelRenderer.modelRevision++
            updateAssetTabs()
            if (currentModel === model) {
                updateModelDetails(model)
                status.text = getString(successMessage)
                modelView.requestRender()
            }
            recoveryUriFor(model)?.let { uri ->
                persistModelRecoverySnapshot(model, uri) {
                    if (currentModel === model) status.text = getString(successMessage)
                }
            }
        } catch (error: IOException) {
            showError(error.message ?: getString(R.string.model_metadata_update_error))
        }
    }

    private fun importTexture(uri: Uri, model: StudioModel, textureIndex: Int) {
        if (model.textures.getOrNull(textureIndex) == null) return
        status.text = getString(R.string.image_loading)
        executor.execute {
            try {
                val image = decodeImportedBitmap(uri)
                runOnUiThread {
                    if (currentModel !== model) {
                        image.recycle()
                        return@runOnUiThread
                    }
                    showTextureOverlayEditor(model, textureIndex, image)
                }
            } catch (error: IOException) {
                showError(error.message ?: getString(R.string.image_import_error))
            } catch (error: SecurityException) {
                showError(error.message ?: getString(R.string.image_permission_error))
            }
        }
    }

    private fun decodeImportedBitmap(uri: Uri): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = contentResolver.openInputStream(uri)
            ?: throw IOException(getString(R.string.image_import_error))
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outWidth > 32768 || bounds.outHeight > 32768
        ) {
            throw IOException(getString(R.string.image_import_error))
        }
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > 2048 || bounds.outHeight / sampleSize > 2048) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: throw IOException(getString(R.string.image_import_error))
    }

    private fun showTextureOverlayEditor(model: StudioModel, textureIndex: Int, overlayBitmap: Bitmap) {
        val texture = model.textures.getOrNull(textureIndex) ?: run {
            overlayBitmap.recycle()
            return
        }
        val overlayPixels = bitmapPixels(overlayBitmap)
        val overlayWidth = overlayBitmap.width
        val overlayHeight = overlayBitmap.height
        val textureBitmap = rgbaBitmap(texture.width, texture.height, texture.rgba)
        val initialScale = min(
            1f,
            64f / max(overlayWidth, overlayHeight).toFloat()
        ).coerceAtLeast(0.01f)
        val preview = TextureOverlayPreview(
            this,
            textureBitmap,
            overlayBitmap,
            texture.width,
            texture.height,
            texture.width * 0.5f,
            texture.height * 0.5f,
            initialScale,
            0f
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(220)
            )
        }
        val previewRenderer = StudioModelRenderer().apply {
            this.model = model
            sequenceIndex = modelRenderer.sequenceIndex
            frame = modelRenderer.frame
            rotationX = modelRenderer.rotationX
            rotationY = modelRenderer.rotationY
            zoom = modelRenderer.zoom
            showWireframeOverlay = modelRenderer.showWireframeOverlay
            wireframeColor = this@MainActivity.wireframeColor
            boneLineColor = this@MainActivity.boneLineColor
            weaponOriginView = false
            fieldOfView = modelRenderer.fieldOfView
            backgroundColor = viewerBackgroundColor
        }
        val modelPreviewView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            setRenderer(previewRenderer)
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(200)
            )
        }
        attachPreviewCameraControls(modelPreviewView, previewRenderer)
        overlayModelPreviewView = modelPreviewView
        val previewRequests = AtomicInteger()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.overlay_instructions)
                setTextColor(uiColor(Color.rgb(205, 213, 226)))
            })
            addView(preview)
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.model_preview)
                setTextColor(uiColor(Color.rgb(205, 213, 226)))
                setPadding(0, dp(8), 0, dp(4))
            })
            addView(modelPreviewView)
        }
        fun refreshModelPreview() {
            val request = previewRequests.incrementAndGet()
            val centerX = preview.centerX
            val centerY = preview.centerY
            val scale = preview.overlayScale
            val rotation = preview.rotationDegrees
            executor.execute {
                if (previewRequests.get() != request) return@execute
                try {
                    val rgba = model.previewTextureOverlay(
                        textureIndex,
                        overlayPixels,
                        overlayWidth,
                        overlayHeight,
                        centerX,
                        centerY,
                        scale,
                        rotation
                    )
                    runOnUiThread {
                        if (previewRequests.get() != request ||
                            overlayModelPreviewView !== modelPreviewView
                        ) {
                            return@runOnUiThread
                        }
                        previewRenderer.texturePreviewOverride =
                            TexturePreviewOverride(textureIndex, rgba)
                        previewRenderer.texturePreviewRevision++
                        modelPreviewView.requestRender()
                    }
                } catch (error: IOException) {
                    if (previewRequests.get() == request) {
                        showError(error.message ?: getString(R.string.preview_update_error))
                    }
                }
            }
        }
        val scaleLabel = TextView(this).apply { setTextColor(uiColor(Color.rgb(205, 213, 226))) }
        val scaleSeek = SeekBar(this).apply {
            max = 800
            progress = (initialScale * 100f).roundToInt().coerceIn(1, max)
        }
        fun updateScaleLabel() {
            preview.overlayScale = scaleSeek.progress / 100f
            scaleLabel.text = getString(R.string.scale_value, scaleSeek.progress)
            preview.invalidate()
            refreshModelPreview()
        }
        scaleSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) =
                updateScaleLabel()
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        updateScaleLabel()
        panel.addView(scaleLabel)
        panel.addView(scaleSeek)

        val rotationLabel = TextView(this).apply { setTextColor(uiColor(Color.rgb(205, 213, 226))) }
        val rotationSeek = SeekBar(this).apply {
            max = 360
            progress = 180
        }
        fun updateRotationLabel() {
            preview.rotationDegrees = (rotationSeek.progress - 180).toFloat()
            rotationLabel.text = getString(R.string.rotation_value, rotationSeek.progress - 180)
            preview.invalidate()
            refreshModelPreview()
        }
        rotationSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) =
                updateRotationLabel()
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        updateRotationLabel()
        panel.addView(rotationLabel)
        panel.addView(rotationSeek)
        val positionLabel = TextView(this).apply {
            setTextColor(uiColor(Color.rgb(205, 213, 226)))
            text = getString(R.string.position_value, preview.centerX.roundToInt(), preview.centerY.roundToInt())
        }
        preview.onTransformChanged = {
            positionLabel.text = getString(
                R.string.position_value,
                preview.centerX.roundToInt(),
                preview.centerY.roundToInt()
            )
            refreshModelPreview()
        }
        panel.addView(positionLabel)
        refreshModelPreview()

        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.overlay_title, texture.name))
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton(getString(R.string.cancel), null)
            .setNeutralButton(getString(R.string.replace_texture), null)
            .setPositiveButton(getString(R.string.apply_overlay), null)
            .create()
        dialog.setOnDismissListener {
            previewRequests.incrementAndGet()
            modelPreviewView.onPause()
            if (overlayModelPreviewView === modelPreviewView) overlayModelPreviewView = null
            if (!textureBitmap.isRecycled) textureBitmap.recycle()
            if (!overlayBitmap.isRecycled) overlayBitmap.recycle()
        }
        dialog.setOnShowListener {
            modelPreviewView.onResume()
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val centerX = preview.centerX
                val centerY = preview.centerY
                val scale = preview.overlayScale
                val rotation = preview.rotationDegrees
                dialog.dismiss()
                applyTextureChange(model) {
                    applyTextureOverlay(
                        textureIndex,
                        overlayPixels,
                        overlayWidth,
                        overlayHeight,
                        centerX,
                        centerY,
                        scale,
                        rotation
                    )
                }
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val sourcePixels = bitmapPixels(overlayBitmap)
                val sourceWidth = overlayBitmap.width
                val sourceHeight = overlayBitmap.height
                dialog.dismiss()
                applyTextureChange(model) {
                    updateTexture(
                        textureIndex,
                        resizePixels(sourcePixels, sourceWidth, sourceHeight, texture.width, texture.height)
                    )
                }
            }
        }
        dialog.show()
    }

    private fun applyTextureChange(
        model: StudioModel,
        change: StudioModel.() -> Unit
    ) {
        val recoveryUri = recoveryUriFor(model)
        status.text = getString(R.string.converting_image)
        beginPendingModelEdit(model)
        executor.execute {
            try {
                val undoSnapshot: ModelEditSnapshot?
                synchronized(model) {
                    undoSnapshot = captureModelEditSnapshot(model)
                    model.change()
                }
                runOnUiThread { pushModelUndoSnapshot(model, undoSnapshot) }
                if (recoveryUri != null) modelRecoveryStore.write(model, recoveryUri)
                runOnUiThread {
                    if (currentModel !== model) {
                        finishPendingModelEdit(model)
                        return@runOnUiThread
                    }
                    modelRenderer.modelRevision++
                    updateAssetTabs()
                    showModelInfo(model)
                    status.text = getString(R.string.texture_updated)
                    modelView.requestRender()
                    finishPendingModelEdit(model)
                }
            } catch (error: IOException) {
                runOnUiThread { finishPendingModelEdit(model) }
                showError(error.message ?: getString(R.string.texture_update_error))
            }
        }
    }

    private fun updateTextureFlags(model: StudioModel, textureIndex: Int, flags: Int) {
        val texture = model.textures.getOrNull(textureIndex) ?: return
        val recoveryUri = recoveryUriFor(model)
        beginPendingModelEdit(model)
        executor.execute {
            try {
                val undoSnapshot: ModelEditSnapshot?
                synchronized(model) {
                    undoSnapshot = captureModelEditSnapshot(model)
                    model.updateTextureFlags(textureIndex, flags)
                }
                runOnUiThread { pushModelUndoSnapshot(model, undoSnapshot) }
                if (recoveryUri != null) modelRecoveryStore.write(model, recoveryUri)
                runOnUiThread {
                    if (currentModel !== model) return@runOnUiThread
                    modelRenderer.modelRevision++
                    updateAssetTabs()
                    showModelInfo(model)
                    status.text = if (texture.sourceExternal) {
                        getString(R.string.texture_companion_updated)
                    } else {
                        getString(R.string.texture_flags_updated)
                    }
                    modelView.requestRender()
                    finishPendingModelEdit(model)
                }
            } catch (error: IOException) {
                runOnUiThread { finishPendingModelEdit(model) }
                showError(error.message ?: getString(R.string.texture_flags_error))
            }
        }
    }

    private fun bitmapPixels(bitmap: Bitmap): IntArray =
        IntArray(bitmap.width * bitmap.height).also {
            bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        }

    private fun rgbaBitmap(width: Int, height: Int, rgba: ByteArray): Bitmap {
        val pixels = IntArray(width * height) { index ->
            val source = index * 4
            ((rgba[source + 3].toInt() and 0xff) shl 24) or
                ((rgba[source].toInt() and 0xff) shl 16) or
                ((rgba[source + 1].toInt() and 0xff) shl 8) or
                (rgba[source + 2].toInt() and 0xff)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun resizePixels(
        source: IntArray,
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidth: Int,
        targetHeight: Int
    ): IntArray = IntArray(targetWidth * targetHeight) { target ->
        val x = target % targetWidth
        val y = target / targetWidth
        val sourceX = ((x + 0.5f) * sourceWidth / targetWidth).toInt().coerceIn(0, sourceWidth - 1)
        val sourceY = ((y + 0.5f) * sourceHeight / targetHeight).toInt().coerceIn(0, sourceHeight - 1)
        source[sourceY * sourceWidth + sourceX]
    }

    private fun createTextureExport() {
        val texture = currentModel?.textures?.getOrNull(textureSpinner.selectedItemPosition) ?: return
        pendingTextureExport = TextureExportSnapshot(texture.width, texture.height, texture.rgba.copyOf())
        exportTextureDocument.launch("${texture.name}.png")
    }

    private fun exportTexture(uri: Uri, texture: TextureExportSnapshot) {
        executor.execute {
            var bitmap: Bitmap? = null
            try {
                val colors = IntArray(texture.width * texture.height) { index ->
                    val source = index * 4
                    ((texture.rgba[source + 3].toInt() and 0xff) shl 24) or
                        ((texture.rgba[source].toInt() and 0xff) shl 16) or
                        ((texture.rgba[source + 1].toInt() and 0xff) shl 8) or
                        (texture.rgba[source + 2].toInt() and 0xff)
                }
                val outputBitmap = Bitmap.createBitmap(colors, texture.width, texture.height, Bitmap.Config.ARGB_8888)
                bitmap = outputBitmap
                val output = contentResolver.openOutputStream(uri, "w")
                    ?: throw IOException(getString(R.string.file_save_error))
                output.use {
                    if (!outputBitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) {
                        throw IOException(getString(R.string.texture_export_error))
                    }
                }
                runOnUiThread { status.text = getString(R.string.texture_exported) }
            } catch (error: IOException) {
                showError(error.message ?: getString(R.string.texture_export_error))
            } catch (error: SecurityException) {
                showError(error.message ?: getString(R.string.image_write_permission_error))
            } finally {
                bitmap?.recycle()
            }
        }
    }

    private fun saveModel() {
        val model = currentModel ?: return
        val uri = modelUris[model]
        if (uri != null) {
            saveMainModelToUri(model, uri, model.mainBytes.copyOf(), saveAs = false)
        } else {
            saveModelAs()
        }
    }

    private fun saveModelAs() {
        val model = currentModel ?: return
        pendingMainSave = model.mainBytes.copyOf()
        pendingMainSaveModel = model
        pendingMainSaveAs = true
        saveModelDocument.launch(File(model.sourceName).name.ifBlank { "${model.name}.mdl" })
    }

    private fun saveMainModelToUri(
        model: StudioModel,
        uri: Uri,
        bytes: ByteArray,
        saveAs: Boolean
    ) {
        saveBytes(uri, bytes, getString(R.string.model_saved)) {
            if (saveAs) {
                val oldUri = modelUris[model]
                val oldViewStateKey = modelViewStatePreferenceKey(model)
                val canRememberUri = persistModelPermission(
                    uri,
                    R.string.model_save_permission_error,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                modelUris[model] = uri
                model.sourceName = displayPath(uri)
                if (oldUri != null && oldUri != uri) {
                    rememberedModelUris.remove(oldUri)
                    releaseModelPermission(oldUri)
                    executor.execute {
                        modelRecoveryStore.delete(oldUri)
                    }
                }
                if (canRememberUri) {
                    if (uri !in rememberedModelUris) rememberedModelUris += uri
                } else if (oldUri != null) {
                    rememberedModelUris.remove(oldUri)
                }
                if (currentModel === model) activeModelUri = uri
                oldViewStateKey?.let(modelViewStateStore::remove)
            }
            if (model.mainBytes.contentEquals(bytes)) model.markMainSaved()
            if (currentModel === model) persistModelViewState(model)
            val recoveryUri = recoveryUriFor(model)
            if (recoveryUri == null) {
                updateAssetTabs()
            } else {
                persistModelRecoverySnapshot(model, recoveryUri) { updateAssetTabs() }
            }
            saveOpenModelSession(commit = true)
        }
    }

    private fun saveTextureCompanion() {
        val model = currentModel ?: return
        if (model.externalTextureBytes == null) {
            showError(getString(R.string.no_companion_loaded))
            return
        }
        pendingCompanionSave = model.externalTextureBytes?.copyOf()
        pendingCompanionSaveModel = model
        val base = File(model.sourceName).nameWithoutExtension
        saveCompanionDocument.launch("${base}T.mdl")
    }

    private fun saveBytes(
        uri: Uri,
        bytes: ByteArray,
        successMessage: String,
        onSaved: () -> Unit = {}
    ) {
        executor.execute {
            try {
                val output = contentResolver.openOutputStream(uri, "w")
                    ?: throw IOException(getString(R.string.file_save_error))
                output.use { it.write(bytes) }
                runOnUiThread {
                    status.text = successMessage
                    onSaved()
                }
            } catch (error: IOException) {
                showError(error.message ?: getString(R.string.file_save_error))
            } catch (error: SecurityException) {
                showError(error.message ?: getString(R.string.file_write_permission_error))
            }
        }
    }

    private fun displayName(uri: Uri): String {
        var cursor: Cursor? = null
        return try {
            cursor = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor != null && cursor.moveToFirst()) {
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0) cursor.getString(column).orEmpty() else uri.lastPathSegment.orEmpty()
            } else {
                uri.lastPathSegment.orEmpty()
            }
        } finally {
            cursor?.close()
        }
    }

    private fun displayPath(uri: Uri): String {
        if (uri.scheme == "file") return uri.path ?: displayName(uri)
        if (uri.scheme == "content" &&
            uri.authority == "com.android.externalstorage.documents" &&
            DocumentsContract.isDocumentUri(this, uri)
        ) {
            val documentId = DocumentsContract.getDocumentId(uri)
            if (documentId.startsWith("raw:")) return documentId.removePrefix("raw:")
            val separator = documentId.indexOf(':')
            if (separator > 0) {
                val volume = documentId.substring(0, separator)
                val relativePath = documentId.substring(separator + 1).trim('/')
                val root = if (volume.equals("primary", ignoreCase = true)) {
                    "/storage/emulated/0"
                } else {
                    "/storage/$volume"
                }
                return if (relativePath.isEmpty()) root else "$root/$relativePath"
            }
        }
        return displayName(uri)
    }

    private fun localizeModelMessage(message: String): String {
        if (selectedLanguage != LANGUAGE_RUSSIAN) return message
        val stringResource = when (message) {
            "This model uses a separate T.mdl texture file. Load the companion to view or edit textures." ->
                R.string.warning_external_textures
            "Sequence selection is invalid." -> R.string.error_sequence_selection
            "Sequence names must contain 1 to 31 ASCII characters." -> R.string.error_sequence_name
            "Sequence FPS must be between 0.1 and 240." -> R.string.error_sequence_fps
            "Texture selection is invalid." -> R.string.error_texture_selection
            "Imported image dimensions do not match the selected texture." -> R.string.error_texture_dimensions_mismatch
            "The overlay image dimensions are invalid." -> R.string.error_overlay_dimensions
            "The overlay transform contains an invalid value." -> R.string.error_overlay_transform
            "Bone selection is invalid." -> R.string.error_bone_selection
            "Bone coordinates or rotations are invalid." -> R.string.error_bone_coordinates
            "External texture data has not been loaded." -> R.string.error_external_texture_missing
            "The model contains a cyclic bone hierarchy." -> R.string.error_cyclic_bone_hierarchy
            "The model contains an invalid bone parent." -> R.string.error_invalid_bone_parent
            "A vertex refers to a missing bone." -> R.string.error_vertex_missing_bone
            "The model file is too large." -> R.string.error_model_too_large
            "The companion file is too large." -> R.string.error_companion_too_large
            "The companion file is too small." -> R.string.error_companion_too_small
            "The selected file is not a GoldSrc texture or sequence companion." -> R.string.error_invalid_companion
            "The selected model does not contain embedded companion textures." -> R.string.error_no_embedded_companion_textures
            "The selected model contains no textures." -> R.string.error_no_textures
            "The main model already contains embedded textures." -> R.string.error_main_embedded_textures
            "The companion texture count does not match the main model." -> R.string.error_texture_count_mismatch
            "The companion does not match a missing sequence group in this model." -> R.string.error_companion_sequence_mismatch
            "This sequence group is not used by the model." -> R.string.error_unused_sequence_group
            "An animation contains an invalid run." -> R.string.error_animation_run
            "The model contains invalid bone values." -> R.string.error_invalid_bone_values
            "The skin table references a missing texture." -> R.string.error_skin_texture_missing
            "Skin family selection is invalid." -> R.string.skin_family_update_error
            "The model contains too many skin table entries." -> R.string.error_skin_table_too_large
            "The model contains invalid hitbox data." -> R.string.error_invalid_hitboxes
            "The model contains invalid attachment data." -> R.string.error_invalid_attachments
            "The model contains an unsupported animation blend count." -> R.string.error_blend_count
            "The model contains invalid animation blend parameters." -> R.string.error_blend_parameters
            "The animation blend value is invalid." -> R.string.blend_update_error
            "Hitbox selection is invalid." -> R.string.hitbox_values_invalid
            "Hitbox values are invalid." -> R.string.hitbox_values_invalid
            "Attachment selection is invalid." -> R.string.attachment_values_invalid
            "Attachment values are invalid." -> R.string.attachment_values_invalid
            "A mesh refers to a missing skin reference." -> R.string.error_mesh_skin_missing
            "A mesh refers to a missing texture." -> R.string.error_mesh_texture_missing
            "A mesh contains an invalid triangle command offset." -> R.string.error_triangle_offset
            "A mesh contains an invalid triangle command." -> R.string.error_triangle_command
            "The model contains too much geometry to display safely." -> R.string.error_geometry_too_large
            "A mesh refers to a missing vertex." -> R.string.error_mesh_vertex_missing
            "A texture uses a missing palette color." -> R.string.error_palette_color_missing
            "Model files larger than 128 MiB are not supported." -> R.string.error_model_size_limit
            "The selected file is too small." -> R.string.error_file_too_small
            "This is a texture companion file, not a main model." -> R.string.error_texture_companion_as_model
            "This is an animation sequence companion file, not a main model." ->
                R.string.error_sequence_companion_as_model
            "The selected file has an invalid model signature." -> R.string.error_model_signature
            "Only GoldSrc Studio model versions 9 and 10 are supported." ->
                R.string.error_unsupported_model_version
            "The file declares an invalid length." -> R.string.error_file_length
            "The model contains an invalid data offset." -> R.string.error_data_offset
            "Body part selection is invalid." -> R.string.body_group_update_error
            "Body model selection is invalid." -> R.string.body_group_update_error
            else -> null
        }
        if (stringResource != null) return getString(stringResource)
        Regex("Animation data for external sequence group (\\d+) is not loaded\\.").matchEntire(message)?.let {
            return getString(R.string.warning_external_sequence, it.groupValues[1].toInt())
        }
        Regex("Loaded external textures from (.+)\\.").matchEntire(message)?.let {
            return getString(R.string.external_textures_loaded, it.groupValues[1])
        }
        Regex("Loaded animation data from (.+)\\.").matchEntire(message)?.let {
            return getString(R.string.external_animation_loaded, it.groupValues[1])
        }
        Regex("Sequence (\\d+) refers to an invalid sequence group\\.").matchEntire(message)?.let {
            return getString(R.string.error_sequence_group_invalid, it.groupValues[1].toInt())
        }
        Regex("Texture (\\d+) has invalid dimensions\\.").matchEntire(message)?.let {
            return getString(R.string.error_texture_dimensions, it.groupValues[1].toInt())
        }
        Regex("Texture (\\d+) is too large\\.").matchEntire(message)?.let {
            return getString(R.string.error_texture_too_large, it.groupValues[1].toInt())
        }
        Regex("The model contains an invalid (.+) count\\.").matchEntire(message)?.let {
            return getString(R.string.error_model_count, localizeModelLabel(it.groupValues[1]))
        }
        Regex("The model contains an invalid (.+) offset\\.").matchEntire(message)?.let {
            return getString(R.string.error_model_offset, localizeModelLabel(it.groupValues[1]))
        }
        Regex("The model contains an invalid (.+) range\\.").matchEntire(message)?.let {
            return getString(R.string.error_model_range, localizeModelLabel(it.groupValues[1]))
        }
        Regex("The model contains truncated (.+) data\\.").matchEntire(message)?.let {
            return getString(R.string.error_truncated_model_data, localizeModelLabel(it.groupValues[1]))
        }
        return message
    }

    private fun localizeModelLabel(label: String): String = when (label) {
        "bone" -> "костей"
        "sequence" -> "последовательностей"
        "sequence group" -> "групп последовательностей"
        "texture" -> "текстур"
        "skin reference" -> "ссылок на скины"
        "skin family" -> "семейств скинов"
        "body part" -> "частей тела"
        "hitbox" -> "хитбоксов"
        "attachment" -> "точек крепления"
        "bone table" -> "таблицы костей"
        "sequence table" -> "таблицы последовательностей"
        "sequence groups" -> "групп последовательностей"
        "texture table" -> "таблицы текстур"
        "skin table" -> "таблицы скинов"
        "body part table" -> "таблицы частей тела"
        "hitbox table" -> "таблицы хитбоксов"
        "attachment table" -> "таблицы точек крепления"
        "animation records" -> "записей анимации"
        "compressed animation run" -> "сжатого блока анимации"
        "compressed animation values" -> "значений сжатой анимации"
        "texture pixels" -> "пикселей текстуры"
        "texture palette" -> "палитры текстуры"
        "triangle commands" -> "команд треугольников"
        "triangle command vertices" -> "вершин команд треугольников"
        else -> label
    }

    private fun showError(message: String) {
        runOnUiThread {
            val localizedMessage = localizeModelMessage(message)
            status.text = getString(R.string.operation_failed, localizedMessage)
            Toast.makeText(this, localizedMessage, Toast.LENGTH_LONG).show()
        }
    }

    private fun onModelTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                previousX = event.x
                previousY = event.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    val span = pointerSpan(event)
                    if (previousSpan > 0f && span > 0f) {
                        modelRenderer.zoom = (modelRenderer.zoom * span / previousSpan).coerceIn(0.2f, 5f)
                        modelView.requestRender()
                    }
                    previousSpan = span
                    return true
                }
                if (viewOrigin == ViewOrigin.WEAPON) return true
                val deltaX = event.x - previousX
                val deltaY = event.y - previousY
                if (abs(deltaX) > 0.1f || abs(deltaY) > 0.1f) {
                    modelRenderer.rotationY += deltaX * rotationSensitivity
                    modelRenderer.rotationX = (modelRenderer.rotationX + deltaY * rotationSensitivity).coerceIn(-89f, 89f)
                    previousX = event.x
                    previousY = event.y
                    modelView.requestRender()
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                previousSpan = pointerSpan(event)
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                previousSpan = 0f
                val remainingPointer = if (event.actionIndex == 0) 1 else 0
                previousX = event.getX(remainingPointer)
                previousY = event.getY(remainingPointer)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
        }
        return false
    }

    private fun attachPreviewCameraControls(
        view: GLSurfaceView,
        renderer: StudioModelRenderer,
        cameraPeers: List<ComparisonViewport> = emptyList()
    ) {
        var previousTouchX = 0f
        var previousTouchY = 0f
        var previousTouchSpan = 0f
        fun renderSynchronizedCamera() {
            cameraPeers.forEach { peer ->
                if (peer.renderer !== renderer) {
                    peer.renderer.rotationX = renderer.rotationX
                    peer.renderer.rotationY = renderer.rotationY
                    peer.renderer.zoom = renderer.zoom
                    peer.view.requestRender()
                }
            }
            view.requestRender()
        }
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                    previousTouchX = event.x
                    previousTouchY = event.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount >= 2) {
                        val span = pointerSpan(event)
                        if (previousTouchSpan > 0f && span > 0f) {
                            renderer.zoom = (renderer.zoom * span / previousTouchSpan).coerceIn(0.2f, 5f)
                            renderSynchronizedCamera()
                        }
                        previousTouchSpan = span
                    } else {
                        val deltaX = event.x - previousTouchX
                        val deltaY = event.y - previousTouchY
                        if (abs(deltaX) > 0.1f || abs(deltaY) > 0.1f) {
                            renderer.rotationY += deltaX * rotationSensitivity
                            renderer.rotationX =
                                (renderer.rotationX + deltaY * rotationSensitivity).coerceIn(-89f, 89f)
                            previousTouchX = event.x
                            previousTouchY = event.y
                            renderSynchronizedCamera()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    previousTouchSpan = pointerSpan(event)
                    true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    previousTouchSpan = 0f
                    val remainingPointer = if (event.actionIndex == 0) 1 else 0
                    previousTouchX = event.getX(remainingPointer)
                    previousTouchY = event.getY(remainingPointer)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    previousTouchSpan = 0f
                    view.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                else -> false
            }
        }
    }

    private fun pointerSpan(event: MotionEvent): Float {
        val dx = event.getX(0) - event.getX(1)
        val dy = event.getY(0) - event.getY(1)
        return sqrt(dx * dx + dy * dy)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val PREFERENCES_NAME = "hlwst-settings"
        const val PREFERENCE_PLAYBACK_SPEED = "playback-speed"
        const val PREFERENCE_AUTO_PLAY_ANIMATION = "auto-play-animation"
        const val PREFERENCE_LOOP_ANIMATION = "loop-animation"
        const val PREFERENCE_ROTATION_SENSITIVITY = "rotation-sensitivity"
        const val PREFERENCE_BACKGROUND_COLOR = "viewer-background-color"
        const val PREFERENCE_WIREFRAME_COLOR = "wireframe-color"
        const val PREFERENCE_BONE_LINE_COLOR = "bone-line-color"
        const val PREFERENCE_HITBOX_COLOR = "hitbox-color"
        const val PREFERENCE_ATTACHMENT_COLOR = "attachment-color"
        const val PREFERENCE_KEYBIND_PREFIX = "keybind:"
        const val PREFERENCE_FREE_VIEW_FOV = "free-view-field-of-view"
        const val PREFERENCE_WEAPON_FOV = "weapon-origin-field-of-view"
        const val PREFERENCE_USE_SYSTEM_THEME = "use-system-theme"
        const val PREFERENCE_THEME = "theme"
        const val PREFERENCE_LANGUAGE = "language"
        const val PREFERENCE_VIEW_ORIGIN = "view-origin"
        const val PREFERENCE_WIREFRAME_OVERLAY = "wireframe-overlay"
        const val PREFERENCE_FREE_VIEW_ROTATION_X = "free-view-rotation-x"
        const val PREFERENCE_FREE_VIEW_ROTATION_Y = "free-view-rotation-y"
        const val PREFERENCE_FREE_VIEW_ZOOM = "free-view-zoom"
        const val PREFERENCE_ACTIVE_PAGE = "active-editor-page"
        const val PREFERENCE_OPEN_MODEL_URIS = "open-model-uris"
        const val PREFERENCE_ACTIVE_MODEL_URI = "active-model-uri"
        const val PREFERENCE_MODEL_VIEW_STATE_PREFIX = "model-view-state:"
        const val MODEL_RECOVERY_DIRECTORY = "model-recovery"
        const val MAX_ANIMATION_DELTA_NANOS = 50_000_000L
        const val TURN_TABLE_DEGREES_PER_SECOND = 24f
        const val MAX_MODEL_HISTORY_SNAPSHOT_BYTES = 16 * 1024 * 1024
        const val MAX_MODEL_HISTORY_BYTES = 32 * 1024 * 1024
        const val MAX_MODEL_HISTORY_ENTRIES = 5
        const val THEME_DARK = "Dark"
        const val THEME_DEFAULT = "Default"
        const val THEME_WHITE = "White"
        const val THEME_RED = "Red"
        const val LANGUAGE_ENGLISH = "en"
        const val LANGUAGE_RUSSIAN = "ru"
    }
}
