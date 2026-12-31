import Foundation

/// The app speaks Turkish or Spanish when the phone (or the app's own language setting in iOS) does, and English otherwise.
let isTurkish = Bundle.main.preferredLocalizations.first?.hasPrefix("tr") ?? false
let isSpanish = Bundle.main.preferredLocalizations.first?.hasPrefix("es") ?? false
/// Dates, sorting and names in the language of the app.
let uiLocale = isTurkish ? Locale(identifier: "tr_TR") : isSpanish ? (Locale.current.languageCode == "es" ? Locale.current : Locale(identifier: "es_ES")) : Locale.current.languageCode == "en" ? Locale.current : Locale(identifier: "en_US")

/// All three wordings stand side by side in the code, so a text can never lack its translation.
func L(_ turkish: String, _ english: String, _ spanish: String) -> String { isTurkish ? turkish : isSpanish ? spanish : english }

/// "1 book", "3 books"
func plural(_ n: Int, _ one: String, _ many: String? = nil) -> String { "\(n) \(n == 1 ? one : many ?? one + "s")" }
