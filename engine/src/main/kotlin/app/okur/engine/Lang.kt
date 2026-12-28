package app.okur.engine

import java.util.Locale

/** The app speaks Turkish when the phone (or Android's per-app language setting) is Turkish, and English otherwise. */
val turkish: Boolean get() = Locale.getDefault().language == "tr"

/** Both wordings stand side by side in the code, so a text can never lack its translation. */
fun tr(turkishText: String, englishText: String): String = if (turkish) turkishText else englishText

/** "1 book", "3 books" */
fun plural(n: Int, one: String, many: String = one + "s"): String = "$n ${if (n == 1) one else many}"

/** "%42" in Turkish, "42%" in English */
fun percent(n: Int): String = tr("%$n", "$n%")

/** Dates and language names follow the language of the app, also on a phone set to a third language. */
val uiLocale: Locale get() = Locale.getDefault().let { if (it.language == "tr" || it.language == "en") it else Locale.ENGLISH }
