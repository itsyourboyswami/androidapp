RGBMix for Android

RGBMix.apk         made by build.sh, install it on your phone (Android 7 or newer)
app/assets/ui      the screens (HTML, CSS, JavaScript)
app/src            phone side (MainActivity, ShareProvider) and logic (Worker, Engine, Library)
app/lib            the RGBMix engine, already built for each processor type
engine             source of the engine (C++)
build.sh           (first: export RGBMIX_KEY_PASS=your key password) builds and signs RGBMix.apk on Ubuntu
legacy.py          small helper for build.sh (storage mode for replacing without questions)
build_engine.sh    rebuilds the engine, only needed after changing it
test               runs the screens and logic on a computer, without a phone
The signing key (test.keystore) is not in this repository, because anyone who has it could make
fake updates of the app. Copy yours next to build.sh before building. Without it, build.sh makes a
new key, and an app signed with a new key cannot update the one that is already on your phone.
