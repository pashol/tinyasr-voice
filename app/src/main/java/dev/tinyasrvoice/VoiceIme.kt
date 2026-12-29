package dev.tinyasrvoice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import java.util.concurrent.Executors
import kotlin.math.sqrt

private enum class Phase { Setup, Idle, Listening, Transcribing }

/** Starts listening when shown; tap to insert the text and return to the keyboard. */
class VoiceIme : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner {
  // Compose needs these owners, which a service does not provide.
  private val registry = LifecycleRegistry(this)
  private val savedState = SavedStateRegistryController.create(this)
  override val lifecycle: Lifecycle get() = registry
  override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

  private val main = Handler(Looper.getMainLooper())
  private val worker = Executors.newSingleThreadExecutor()
  private lateinit var transcriber: Transcriber
  private var recorder: Recorder? = null
  /** Incremented to discard the results of earlier recordings. */
  private var generation = 0

  private var phase by mutableStateOf(Phase.Idle)
  private var level by mutableFloatStateOf(0f)
  private var message by mutableStateOf<String?>(null)
  /** [null] is automatic detection. */
  private var selected by mutableStateOf<String?>(null)

  private fun prefs() = getSharedPreferences("voice", MODE_PRIVATE)

  override fun onCreate() {
    savedState.performRestore(null)
    registry.currentState = Lifecycle.State.CREATED
    super.onCreate()
    Store.init(this)
    transcriber = Transcriber(applicationContext)
  }

  override fun onDestroy() {
    cancel()
    worker.execute { transcriber.close() }
    worker.shutdown()
    registry.currentState = Lifecycle.State.DESTROYED
    super.onDestroy()
  }

  override fun onCreateInputView(): View {
    val decor = window!!.window!!.decorView
    decor.setViewTreeLifecycleOwner(this)
    decor.setViewTreeSavedStateRegistryOwner(this)
    return ComposeView(this).apply { setContent { VoiceTheme { Panel() } } }
  }

  override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
    super.onStartInputView(info, restarting)
    registry.currentState = Lifecycle.State.RESUMED
    // Some editors restart the input while we are busy, keep the recording.
    if (restarting && (phase == Phase.Listening || phase == Phase.Transcribing))
      return
    cancel()
    selected = prefs().getString("selected", null)?.takeIf { it in Store.enabled }
    start()
  }

  override fun onFinishInputView(finishing: Boolean) {
    cancel()
    registry.currentState = Lifecycle.State.CREATED
    super.onFinishInputView(finishing)
  }

  /** The languages to recognize, limited to those still installed. */
  private fun candidates() =
    (selected?.let { listOf(it) } ?: Store.enabled.sorted()).filter { Store.pack(it) != null }

  private fun ready() =
    checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
      candidates().isNotEmpty()

  private fun start() {
    message = null
    level = 0f
    if (!ready()) {
      phase = Phase.Setup
      return
    }
    val current = generation
    try {
      recorder = Recorder(
        // Speech RMS is small, the square root makes quiet voices visible.
        { rms -> main.post { if (current == generation) level = sqrt(rms * 6f).coerceAtMost(1f) } },
        { main.post { if (current == generation) finish() } })
      phase = Phase.Listening
    } catch (e: RuntimeException) {
      phase = Phase.Idle
      message = e.message
    }
  }

  private fun tap() {
    when (phase) {
      Phase.Listening -> finish()
      Phase.Idle -> start()
      Phase.Setup -> if (ready()) start() else openSettings()
      Phase.Transcribing -> {}
    }
  }

  private fun openSettings() {
    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }

  private fun finish() {
    val pcm = recorder?.stop() ?: return
    recorder = null
    phase = Phase.Transcribing
    val current = generation
    val languages = candidates()
    worker.execute {
      try {
        val text = transcriber.run(pcm, languages)
        main.post { insert(current, text) }
      } catch (e: Exception) {
        main.post {
          if (current == generation) {
            phase = Phase.Idle
            message = e.message
          }
        }
      }
    }
  }

  private fun insert(current: Int, result: String) {
    if (current != generation) return
    phase = Phase.Idle
    if (result.isEmpty()) {
      message = getString(R.string.nothing_heard)
      return
    }
    val connection = currentInputConnection ?: return
    val before = connection.getTextBeforeCursor(1, 0)
    val space = !before.isNullOrEmpty() && !before.last().isWhitespace()
    connection.commitText(if (space) " $result" else result, 1)
    goBack()
  }

  private fun cancel() {
    generation++
    phase = Phase.Idle
    recorder?.stop()
    recorder = null
  }

  private fun select(code: String?) {
    selected = code
    prefs().edit().putString("selected", code).apply()
  }

  private fun goBack() {
    if (Build.VERSION.SDK_INT >= 28)
      switchToPreviousInputMethod()
    else
      @Suppress("DEPRECATION")
      getSystemService(InputMethodManager::class.java)
        .switchToLastInputMethod(window!!.window!!.attributes.token)
  }

  @OptIn(ExperimentalMaterial3ExpressiveApi::class)
  @Composable
  private fun Panel() {
    val languages = Store.enabled.sorted()
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
      Column(
        Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        if (languages.size > 1)
          Row(Modifier.horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected == null, { select(null) }, { Text(stringResource(R.string.auto)) })
            for (code in languages)
              FilterChip(selected == code, { select(code) }, { Text(languageName(code)) })
          }
        Box(
          Modifier.fillMaxWidth().height(180.dp).clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null) { tap() },
          contentAlignment = Alignment.Center
        ) {
          if (phase == Phase.Transcribing)
            ContainedLoadingIndicator(Modifier.size(96.dp))
          else {
            val listening = phase == Phase.Listening
            if (listening) Bubble(level, Modifier.fillMaxSize())
            else Surface(
              color = MaterialTheme.colorScheme.primary,
              shape = MaterialShapes.Cookie9Sided.toShape(),
              modifier = Modifier.size(104.dp)) {}
            Icon(
              painterResource(R.drawable.ic_mic), stringResource(R.string.listening),
              tint = MaterialTheme.colorScheme.onPrimary,
              modifier = Modifier.size(40.dp))
          }
        }
        Text(
          message ?: stringResource(when (phase) {
            Phase.Setup -> R.string.open_setup
            Phase.Idle -> R.string.tap_to_speak
            Phase.Listening -> R.string.listening
            Phase.Transcribing -> R.string.transcribing
          }),
          style = MaterialTheme.typography.titleMedium,
          textAlign = TextAlign.Center)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          FilledTonalIconButton(onClick = { cancel(); goBack() }, shapes = IconButtonDefaults.shapes()) {
            Icon(painterResource(R.drawable.ic_keyboard), stringResource(R.string.back))
          }
          IconButton(onClick = { openSettings() }, shapes = IconButtonDefaults.shapes()) {
            Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings))
          }
        }
      }
    }
  }
}
