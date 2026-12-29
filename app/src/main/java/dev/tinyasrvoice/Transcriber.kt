package dev.tinyasrvoice

import org.json.JSONArray

/** Holds the loaded models. Use from a single thread. */
class Transcriber(private val ctx: android.content.Context) {
  private var lid = 0L
  private var asr = 0L
  private var loaded: Pack? = null

  /** [candidates] are the languages that may be spoken; with more than one the
      language is detected. Returns "" if nothing was said. */
  fun run(pcm: FloatArray, candidates: List<String>): String {
    val lang = if (candidates.size == 1) candidates[0] else {
      if (lid == 0L)
        lid = Engine.loadLid(Catalog.LID.path(ctx).readBytes(), Catalog.VAD.path(ctx).readBytes())
      Engine.detect(lid, pcm, candidates.joinToString(",")) ?: return ""
    }
    // The detector may answer with the base of a variant ("zh" for "zh-Hans").
    val code = candidates.firstOrNull { it == lang }
      ?: candidates.firstOrNull { it.startsWith("$lang-") || it.startsWith("${lang}_") }
      ?: lang
    val pack = Store.pack(code) ?: error("No model for $code")
    if (pack !== loaded) {
      // Only one recognizer in memory at a time.
      freeAsr()
      asr = Engine.load(pack.path(ctx).path, Catalog.VAD.path(ctx).path)
      loaded = pack
    }
    val words = String(Engine.transcribe(asr, pcm, code), Charsets.UTF_8)
      .lineSequence().filter { it.isNotEmpty() }
      .flatMap { line ->
        val a = JSONArray(line)
        (0 until a.length()).map { a.getJSONObject(it).getString("text") }
      }
    // Chinese and Japanese are written without spaces.
    val separator = if (code.startsWith("zh") || code == "yue" || code == "ja") "" else " "
    return words.joinToString(separator)
  }

  private fun freeAsr() {
    if (asr != 0L) Engine.free(asr)
    asr = 0
    loaded = null
  }

  fun close() {
    freeAsr()
    if (lid != 0L) Engine.freeLid(lid)
    lid = 0
  }
}
