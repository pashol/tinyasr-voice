package dev.tinyasrvoice

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.Executors

/** Which languages the user added, and the files that are needed for them.
    All state is changed on the main thread. */
object Store {
  private const val ENABLED = "enabled"

  private val main = Handler(Looper.getMainLooper())
  private val worker = Executors.newSingleThreadExecutor()
  private lateinit var app: Context

  var enabled by mutableStateOf(emptySet<String>())
    private set

  /** Show text while speaking. */
  var live by mutableStateOf(false)
    private set

  fun changeLive(on: Boolean) {
    live = on
    prefs().edit().putBoolean("live", on).apply()
  }

  /** Percentage of the languages being downloaded. */
  val progress = mutableStateMapOf<String, Int>()

  var error by mutableStateOf<String?>(null)

  private fun prefs() = app.getSharedPreferences("voice", Context.MODE_PRIVATE)

  fun init(ctx: Context) {
    if (::app.isInitialized) return
    app = ctx.applicationContext
    live = prefs().getBoolean("live", false)
    enabled = prefs().getStringSet(ENABLED, null)?.toSet()
      // Version 0.1 only knew German and English.
      ?: listOf("de", "en").filter { pack(it) != null }.toSet()
  }

  /** The installed recognizer for [code]. */
  fun pack(code: String): Pack? = Catalog.packsFor(code).firstOrNull { it.installed(app) }

  private fun save(codes: Set<String>) {
    enabled = codes
    prefs().edit().putStringSet(ENABLED, codes).apply()
  }

  fun add(code: String) {
    if (code in enabled || code in progress) return
    error = null
    progress[code] = 0
    worker.execute {
      var failure: String? = null
      try {
        val pack = pack(code) ?: Catalog.packsFor(code).first()
        val files = listOf(Catalog.VAD, Catalog.LID, pack).filter { !it.installed(app) }
        val total = files.sumOf { it.size }.coerceAtLeast(1)
        var done = 0L
        for (f in files) {
          Downloader.fetch(app, f) { percent ->
            val overall = ((done + f.size * percent / 100) * 100 / total).toInt()
            main.post { if (code in progress) progress[code] = overall }
          }
          done += f.size
        }
      } catch (e: Exception) {
        failure = e.message ?: e.javaClass.simpleName
      }
      main.post {
        progress.remove(code)
        if (failure == null) save(enabled + code) else error = failure
      }
    }
  }

  /** Forgets [code] and deletes the files no other language needs. */
  fun remove(code: String) {
    save(enabled - code)
    // Queued behind the downloads so that no file in use by one is deleted.
    worker.execute {
      main.post {
        val needed = enabled.mapNotNull { pack(it) }.toSet()
        for (p in Catalog.PACKS)
          if (p !in needed && progress.isEmpty()) p.path(app).delete()
      }
    }
  }
}
