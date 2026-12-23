#!/bin/bash
# Tries to take pictures of the real CarPlay screen: connects the simulator's CarPlay display (a menu in
# the Simulator app), then runs testCarPlayScreen. Only for looking at: nothing here fails the build.
# Usage: carplay-pictures.sh <simulator id> <folder for the pictures>
UDID=$1
OUT=$2
mkdir -p "$OUT"
exec > >(tee "$OUT/carplay-log.txt") 2>&1
open -a "$(xcode-select -p)/Applications/Simulator.app" --args -CurrentDeviceUDID "$UDID"
sleep 25
osascript <<'APPLE' || echo "::warning title=CarPlay pictures::the menu could not be clicked"
tell application "Simulator" to activate
delay 2
tell application "System Events" to tell process "Simulator"
  tell menu bar 1 to tell menu bar item "I/O" to tell menu 1 to tell menu item "External Displays" to tell menu 1
    log (name of every menu item as text)
    click menu item "CarPlay"
  end tell
  delay 5
  log (name of every window as text)
end tell
APPLE
sleep 10
xcrun simctl io "$UDID" enumerate | grep -E "Port|Display class|Default (width|height)|UUID" | head -40
screencapture -x "$OUT/zy-mac-desktop.png" || true
xcrun simctl io "$UDID" screenshot --display=external "$OUT/zy-carplay-home.png" || true

cd ios || exit 0
xcodebuild test-without-building \
  -project Karte.xcodeproj -scheme Karte -destination "id=$UDID" -derivedDataPath ../DerivedData \
  -resultBundlePath ../CarPlay.xcresult \
  -only-testing:KarteUITests/ScreenshotTests/testCarPlayScreen > ../carplay-test.log 2>&1 &
TEST=$!
# The test's own pictures may only show the phone, so the car's screen is also taken from outside.
for i in $(seq 1 9); do
  sleep 15
  kill -0 $TEST 2>/dev/null || break
  xcrun simctl io "$UDID" screenshot --display=external "$OUT/zy-carplay-$i.png" 2>/dev/null || true
done
wait $TEST
screencapture -x "$OUT/zy-mac-desktop-after.png" || true
grep -E "CARPLAY|error:|failed" ../carplay-test.log | cut -c1-400 | head -80
exit 0
