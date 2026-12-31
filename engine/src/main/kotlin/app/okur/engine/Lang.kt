package app.okur.engine

import java.util.Locale

/** The app speaks Turkish or Spanish when the phone (or Android's per-app language setting) does, and English otherwise. */
val turkish: Boolean get() = Locale.getDefault().language == "tr"
val spanish: Boolean get() = Locale.getDefault().language == "es"

/** All three wordings stand side by side in the code, so a text can never lack its translation. */
fun tr(turkishText: String, englishText: String, spanishText: String): String = if (turkish) turkishText else if (spanish) spanishText else englishText

/** "1 book", "3 books" */
fun plural(n: Int, one: String, many: String = one + "s"): String = "$n ${if (n == 1) one else many}"

/** "%42" in Turkish, "42%" in English, "42 %" in Spanish */
fun percent(n: Int): String = tr("%$n", "$n%", "$n\u00a0%")

/** Dates and language names follow the language of the app, also on a phone set to a third language. */
val uiLocale: Locale get() = Locale.getDefault().let { if (it.language == "tr" || it.language == "en" || it.language == "es") it else Locale.ENGLISH }
