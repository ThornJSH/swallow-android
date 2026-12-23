#!/bin/sh
# Makes a copy of the app talk to tests/fake-gemini.mjs on the computer that runs the emulator.
# Only the emulator check uses it, in a throwaway folder. The app people install has no such switch.
cd "$1" || exit 1
K=kernel/service/src/inc/fun/joyride/skydive/GeminiSocket.kt
sed -i 's#"wss://generativelanguage.googleapis.com/ws/" +#"ws://10.0.2.2:8099/" +#' $K
sed -i 's#fun read(): String {#fun read(): String { if (true) return "not-a-real-key"#' app/src/main/java/inc/fun/joyride/GeminiKey.kt
sed -i 's#usesCleartextTraffic="false"#usesCleartextTraffic="true"#' app/src/main/AndroidManifest.xml
# The 30 minute limit in 4 minutes.
sed -i 's#THIRTY(30)#THIRTY(4)#' app/src/main/java/inc/fun/joyride/GeminiKey.kt
grep -q 10.0.2.2 $K && grep -q not-a-real-key app/src/main/java/inc/fun/joyride/GeminiKey.kt && grep -q 'usesCleartextTraffic="true"' app/src/main/AndroidManifest.xml || { echo "Could not prepare $1"; exit 1; }
