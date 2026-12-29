package dev.tinyasrvoice

import java.util.Locale

private val SPECIAL = mapOf(
  "ar-Levantine" to ("ar" to "Levantine"),
  "ar-Gulf" to ("ar" to "Gulf"),
  "ku-Kurmanji" to ("ku" to "Kurmanji"),
  "ku-Sorani" to ("ku" to "Sorani"),
  "no-Bokmål" to ("no" to "Bokmål"),
  "no-Nynorsk" to ("no" to "Nynorsk"),
  "sr" to ("sr" to "Ћирилица"),
  "sr_latn" to ("sr" to "Latinica"),
  "uz-Latn" to ("uz" to "Lotin"),
  "uz-Cyrl" to ("uz" to "Кирилл"),
  "zh-Hans" to ("zh" to "简体"),
  "zh-Hant" to ("zh" to "繁體"),
)

private fun title(code: String, inLocale: Locale?): String {
  val special = SPECIAL[code]
  val locale = Locale.forLanguageTag(special?.first ?: code)
  val display = inLocale ?: locale
  val variant = special?.second ?: locale.getDisplayCountry(display)
  val name = locale.getDisplayLanguage(display).replaceFirstChar { it.titlecase(display) }
  return if (variant.isEmpty()) name else "$name ($variant)"
}

/** Name in the language of the phone. */
fun languageName(code: String) = title(code, Locale.getDefault())

/** Name in the language itself. */
fun nativeName(code: String) = title(code, null)
