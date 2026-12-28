import Foundation

/// The app speaks Turkish when the phone (or the app's own language setting in iOS) is Turkish, and English otherwise.
let isTurkish = Bundle.main.preferredLocalizations.first?.hasPrefix("tr") ?? false
/// Dates, sorting and names in the language of the app.
let uiLocale = isTurkish ? Locale(identifier: "tr_TR") : Locale.current.languageCode == "en" ? Locale.current : Locale(identifier: "en_US")

/// Both wordings stand side by side in the code, so a text can never lack its translation.
func L(_ turkish: String, _ english: String) -> String { isTurkish ? turkish : english }

/// "1 book", "3 books"
func plural(_ n: Int, _ one: String, _ many: String? = nil) -> String { "\(n) \(n == 1 ? one : many ?? one + "s")" }
