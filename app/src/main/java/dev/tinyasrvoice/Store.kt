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

  /** Use Kirinki instead of the packs. */
  var kirinki by mutableStateOf(false)
    private set
  var kirinkiInstalled by mutableStateOf(false)
    private set
  /** Percentage while Kirinki is being downloaded. */
  var kirinkiProgress by mutableStateOf<Int?>(null)
    private set

  /** Switches the model, after downloading it if necessary. */
  fun changeKirinki(on: Boolean) {
    if (!on || kirinkiInstalled) {
      kirinki = on
      prefs().edit().putBoolean("kirinki", on).apply()
      return
    }
    if (kirinkiProgress != null) return
    error = null
    kirinkiProgress = 0
    download({ listOf(Catalog.VAD, Catalog.LID, Catalog.KIRINKI) }, { kirinkiProgress = it }) {
      kirinkiProgress = null
      kirinkiInstalled = Catalog.KIRINKI.installed(app)
      if (it == null) changeKirinki(true) else error = it
    }
  }

  fun removeKirinki() {
    changeKirinki(false)
    kirinkiInstalled = false
    worker.execute { Catalog.KIRINKI.path(app).delete() }
  }

  /** Percentage of the languages being downloaded. */
  val progress = mutableStateMapOf<String, Int>()

  var error by mutableStateOf<String?>(null)

  private fun prefs() = app.getSharedPreferences("voice", Context.MODE_PRIVATE)

  fun init(ctx: Context) {
    if (::app.isInitialized) return
    app = ctx.applicationContext
    live = prefs().getBoolean("live", false)
    kirinkiInstalled = Catalog.KIRINKI.installed(app)
    kirinki = kirinkiInstalled && prefs().getBoolean("kirinki", false)
    enabled = prefs().getStringSet(ENABLED, null)?.toSet()
      // Version 0.1 only knew German and English.
      ?: listOf("de", "en").filter { pack(it) != null }.toSet()
  }

  /** The languages the chosen model can recognize now. */
  val languages: List<String> get() =
    if (kirinki) Catalog.KIRINKI_CODES.keys.sorted()
    else enabled.filter { pack(it) != null }.sorted()

  /** The installed pack for [code]. */
  fun pack(code: String): Pack? = Catalog.packsFor(code).firstOrNull { it.installed(app) }

  private fun save(codes: Set<String>) {
    enabled = codes
    prefs().edit().putStringSet(ENABLED, codes).apply()
  }

  fun add(code: String) {
    if (code in enabled || code in progress) return
    error = null
    progress[code] = 0
    download(
      { listOf(Catalog.VAD, Catalog.LID, pack(code) ?: Catalog.packsFor(code).first()) },
      { if (code in progress) progress[code] = it }
    ) {
      progress.remove(code)
      if (it == null) save(enabled + code) else error = it
    }
  }

  /** Fetches the missing ones of [wanted], which is called on the worker thread.
      [report] and [done], with the error if any, are called on the main thread. */
  private fun download(wanted: () -> List<Download>, report: (Int) -> Unit, done: (String?) -> Unit) {
    worker.execute {
      var failure: String? = null
      try {
        val files = wanted().filter { !it.installed(app) }
        val total = files.sumOf { it.size }.coerceAtLeast(1)
        var fetched = 0L
        for (f in files) {
          Downloader.fetch(app, f) { percent ->
            val overall = ((fetched + f.size * percent / 100) * 100 / total).toInt()
            main.post { report(overall) }
          }
          fetched += f.size
        }
      } catch (e: Exception) {
        failure = e.message ?: e.javaClass.simpleName
      }
      main.post { done(failure) }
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
