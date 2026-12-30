package dev.tinyasrvoice

import org.json.JSONArray

/** Holds the loaded models. Use from a single thread. */
class Transcriber(private val ctx: android.content.Context) {
  private var lid = 0L
  private var asr = 0L
  private var loaded: Pack? = null

  private var kirinki = 0L

  private var live = 0L
  private var liveCode = ""
  private val committed = mutableListOf<String>()

  /** The language spoken in [pcm] among [candidates], null without speech. */
  fun detect(pcm: FloatArray, candidates: List<String>): String? {
    if (candidates.size == 1) return candidates[0]
    return identify(pcm, candidates)
  }

  /** Like [detect], but also notices silence if there is only one candidate. */
  private fun identify(pcm: FloatArray, candidates: List<String>): String? {
    if (lid == 0L)
      lid = Engine.loadLid(Catalog.LID.path(ctx).readBytes(), Catalog.VAD.path(ctx).readBytes())
    val lang = Engine.detect(lid, pcm, candidates.joinToString(",")) ?: return null
    // The detector may answer with the base of a variant ("zh" for "zh-Hans").
    return candidates.firstOrNull { it == lang }
      ?: candidates.firstOrNull { it.startsWith("$lang-") || it.startsWith("${lang}_") }
      ?: lang
  }

  private fun load(code: String) {
    val pack = Store.pack(code) ?: error("No model for $code")
    if (pack === loaded) return
    // Only one recognizer in memory at a time.
    freeAsr()
    asr = Engine.load(pack.path(ctx).path, Catalog.VAD.path(ctx).path)
    loaded = pack
  }

  /** Accurate recognition of a whole recording. Returns "" if nothing was said. */
  fun run(pcm: FloatArray, candidates: List<String>): String {
    // Kirinki makes up words when there is no speech.
    val checked = Store.kirinki && candidates.any { it in Catalog.KIRINKI_CODES }
    val code = (if (checked) identify(pcm, candidates) else detect(pcm, candidates)) ?: return ""
    val known = if (Store.kirinki) Catalog.KIRINKI_CODES[code] else null
    if (known != null) {
      // The live text still comes from TinyASR.
      if (!Store.live) freeAsr()
      if (kirinki == 0L) kirinki = Kirinki.load(Catalog.KIRINKI.path(ctx).path)
      return String(Kirinki.transcribe(kirinki, pcm, known), Charsets.UTF_8).trim()
    }
    freeKirinki()
    load(code)
    val words = String(Engine.transcribe(asr, pcm, code), Charsets.UTF_8)
      .lineSequence().filter { it.isNotEmpty() }
      .flatMap { texts(JSONArray(it)) }
    return join(code, words.toList())
  }

  fun startLive(code: String) {
    endLive()
    load(code)
    liveCode = code
    live = Engine.sessionNew(asr, code)
  }

  /** Returns the preliminary text of the live session, null if unchanged. */
  fun pushLive(pcm: FloatArray): String? {
    val json = String(Engine.sessionPush(live, pcm), Charsets.UTF_8)
    if (json.isEmpty()) return null
    val events = JSONArray(json)
    var open: List<String>? = null
    var changed = false
    for (i in 0 until events.length()) {
      val e = events.getJSONObject(i)
      when (e.getString("type")) {
        "commit" -> { committed += texts(e.getJSONArray("words")); open = emptyList(); changed = true }
        "partial" -> { open = texts(e.getJSONArray("open")) + texts(e.getJSONArray("tail")); changed = true }
      }
    }
    return if (changed) join(liveCode, committed + open.orEmpty()) else null
  }

  fun endLive() {
    if (live != 0L) Engine.sessionFree(live)
    live = 0
    committed.clear()
  }

  private fun texts(words: JSONArray) =
    (0 until words.length()).map { words.getJSONObject(it).getString("text") }

  // Chinese and Japanese are written without spaces.
  private fun join(code: String, words: List<String>) = words.joinToString(
    if (code.startsWith("zh") || code == "yue" || code == "ja") "" else " ")

  private fun freeAsr() {
    endLive()
    if (asr != 0L) Engine.free(asr)
    asr = 0
    loaded = null
  }

  private fun freeKirinki() {
    if (kirinki != 0L) Kirinki.free(kirinki)
    kirinki = 0
  }

  fun close() {
    freeAsr()
    freeKirinki()
    if (lid != 0L) Engine.freeLid(lid)
    lid = 0
  }
}
