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
import androidx.compose.ui.platform.LocalView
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
  @Volatile private var generation = 0

  /** Text recognized so far. Only used on the worker thread. */
  private class Dictation {
    val text = StringBuilder()
    var error: String? = null
  }
  private var dictation = Dictation()

  /** The part of the current segment already heard, for the live text. Only
      used on the worker thread. */
  private class Live {
    val waiting = mutableListOf<FloatArray>()
    var samples = 0
    var started = false
    var failed = false
    fun reset() { waiting.clear(); samples = 0; started = false }
  }
  /** A preliminary text is in the editor. */
  private var composing = false
  /** Separates the dictation from the text before it. */
  private var prefix = ""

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
    // Finishes the input view, which still changes the lifecycle state.
    super.onDestroy()
    registry.currentState = Lifecycle.State.DESTROYED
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
    val target = Dictation()
    dictation = target
    val languages = candidates()
    val live = if (Store.live) Live() else null
    val before = currentInputConnection?.getTextBeforeCursor(1, 0)
    prefix = if (!before.isNullOrEmpty() && !before.last().isWhitespace()) " " else ""
    try {
      recorder = Recorder(
        // Speech RMS is small, the square root makes quiet voices visible.
        { chunk, rms ->
          main.post { if (current == generation) level = sqrt(rms * 6f).coerceAtMost(1f) }
          if (live != null) listen(current, chunk, languages, target, live)
        },
        { segment ->
          // Ends the live session first, the accurate pass may change models.
          if (live != null) worker.execute { transcriber.endLive(); live.reset() }
          recognize(current, segment, languages, target)
          if (live != null) worker.execute { preview(current, target.text.toString()) }
        })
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

  /** Feeds the live session, which needs to know the language first. */
  private fun listen(current: Int, chunk: FloatArray, languages: List<String>, target: Dictation,
                     live: Live) {
    worker.execute {
      if (current != generation || live.failed) return@execute
      try {
        var pcm = chunk
        if (!live.started) {
          live.waiting += chunk
          live.samples += chunk.size
          // Detecting the language takes a few seconds of speech.
          if (languages.size > 1 &&
              (live.samples < Recorder.RATE * 2 || live.samples % Recorder.RATE >= chunk.size))
            return@execute
          pcm = FloatArray(live.samples)
          var at = 0
          for (c in live.waiting) { c.copyInto(pcm, at); at += c.size }
          val code = transcriber.detect(pcm, languages) ?: return@execute
          transcriber.startLive(code)
          live.started = true
          live.waiting.clear()
        }
        val heard = transcriber.pushLive(pcm) ?: return@execute
        preview(current, join(target.text.toString(), heard))
      } catch (e: Exception) {
        // The accurate pass still runs, only the preview is lost.
        live.failed = true
      }
    }
  }

  private fun preview(current: Int, text: String) {
    main.post {
      if (current != generation || text.isEmpty()) return@post
      composing = true
      currentInputConnection?.setComposingText(prefix + text, 1)
    }
  }

  // No space between Chinese or Japanese characters.
  private fun join(first: String, second: String) = when {
    first.isEmpty() -> second
    second.isEmpty() -> first
    isCjk(first.last()) && isCjk(second.first()) -> first + second
    else -> "$first $second"
  }

  /** Queues a piece of audio, segments are recognized in order. */
  private fun recognize(current: Int, pcm: FloatArray, languages: List<String>, target: Dictation) {
    worker.execute {
      if (current != generation || pcm.isEmpty()) return@execute
      try {
        val part = transcriber.run(pcm, languages)
        if (part.isEmpty()) return@execute
        val text = join(target.text.toString(), part)
        target.text.clear()
        target.text.append(text)
      } catch (e: Exception) {
        target.error = e.message
      }
    }
  }

  private fun isCjk(c: Char) = c in '\u3000'..'\u9fff' || c in '\uff00'..'\uffef'

  private fun finish() {
    val pcm = recorder?.stop() ?: return
    recorder = null
    phase = Phase.Transcribing
    val current = generation
    val target = dictation
    worker.execute { transcriber.endLive() }
    recognize(current, pcm, candidates(), target)
    worker.execute {
      val text = target.text.toString()
      val error = target.error
      main.post {
        if (current != generation) return@post
        // Keep what was recognized even if a segment failed.
        if (text.isEmpty() && error != null) {
          phase = Phase.Idle
          message = error
        } else
          insert(current, text)
      }
    }
  }

  private fun insert(current: Int, result: String) {
    if (current != generation) return
    phase = Phase.Idle
    if (result.isEmpty()) {
      discardPreview()
      message = getString(R.string.nothing_heard)
      return
    }
    val connection = currentInputConnection ?: return
    // Replaces the preliminary text.
    connection.commitText(prefix + result, 1)
    composing = false
    goBack()
  }

  private fun discardPreview() {
    if (composing) currentInputConnection?.commitText("", 1)
    composing = false
  }

  private fun cancel() {
    // Text already shown stays in the editor unless discarded.
    composing = false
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
    // The screen timing out would end a long dictation.
    val view = LocalView.current
    SideEffect { view.keepScreenOn = phase == Phase.Listening || phase == Phase.Transcribing }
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
          FilledTonalIconButton(onClick = { discardPreview(); cancel(); goBack() }, shapes = IconButtonDefaults.shapes()) {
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
