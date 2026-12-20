# BiliTerminal 1.2.8 source archive

Build 2026122002 uses BETA=false.

Set sdk.dir in local.properties and install Android SDK platform 33. Run the following command.

    ./gradlew :app:assembleRelease -PversionName=1.2.8 -PversionCode=2026122002 -Pbeta=false

Build inputs, tests and licenses are included. Configure your own signing for local builds.
Local SDK paths, signing credentials and build outputs are not included.
SOURCE_MANIFEST.json records SHA-256 for every archive file except itself.
