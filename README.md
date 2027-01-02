# Papyrio Dil

A reader for Android that lets Spanish (or English) words seep into Turkish and English books as you read. It began as a branch of Papyrio and goes its own way: this branch is never merged into `main`.

- `engine/` the book formats and `weave/`, which mixes the languages on the device with the word list in `lexicon.txt`
- `app/` the Android app (`app.papyrio.dil`); it has no internet permission
- The signing key is not in the repository (`DIL_KEYSTORE_FILE`, `DIL_KEYSTORE_PASSWORD`)
