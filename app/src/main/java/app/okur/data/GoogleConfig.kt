package app.okur.data

/**
 * OAuth client of type "TVs and Limited Input devices" (device flow); the same one the Mac app uses
 * (desktop/src/main/google-config.js). The secret is not in the repository: it is injected at build time (Gradle property or environment variable OKUR_GOOGLE_CLIENT_SECRET). Access is limited to the app's own
 * files it created itself (drive.file: the device flow allows nothing broader; they live in the Drive folder "Papyrio Sync") and the e-mail address, to show which account is connected.
 */
internal object GoogleConfig {
    const val CLIENT_ID = "956499779387-l4rr2p6us5g75rrs1l92n466c4tjubp9.apps.googleusercontent.com"
    val CLIENT_SECRET: String get() = app.okur.BuildConfig.GOOGLE_CLIENT_SECRET
    const val SCOPE = "https://www.googleapis.com/auth/drive.file email"
    val ready get() = !CLIENT_ID.startsWith("BURAYA") && CLIENT_SECRET.isNotBlank()
}
