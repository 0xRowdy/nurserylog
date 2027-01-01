#!/bin/sh
# Runs a native app's end-to-end tests against a disposable family server.
#   sh scripts/native/e2e.sh ios [extra xcodebuild arguments]
#   sh scripts/native/e2e.sh android [extra Gradle arguments]
#
# IOS_DESTINATION  xcodebuild destination. Defaults to an iPhone 18 Pro simulator. Use id= when simulators share a name.
# ANDROID_SERIAL   Emulator to use when more than one is connected.
# NL_E2E_PORT      App port of the server, the control port is one higher. Defaults to 9190. Lets both platforms run at once.
# GITHUB_ACTIONS   When true, iPhone tests that fail get one more try, reported as warnings. Local runs never retry.
# NL_E2E_OUTPUT    Folder for logs and the .xcresult bundle. Defaults to test-results/native-<platform>.
set -eu
unset CDPATH

ROOT=$(cd -- "$(dirname "$0")/../.." && pwd)
cd "$ROOT"
platform=${1:-}
case "$platform" in
  ios|android) shift ;;
  *) printf 'Usage: sh scripts/native/e2e.sh <ios|android> [arguments]\n' >&2; exit 2 ;;
esac

APP_PORT=${NL_E2E_PORT:-9190}
CONTROL_PORT=$((APP_PORT + 1))
output=${NL_E2E_OUTPUT:-$ROOT/test-results/native-$platform}
mkdir -p "$output"
# Only what earlier runs left here: the folder may be the caller's own.
rm -rf "$output/result.xcresult" "$output/retry.xcresult" "$output/server.log" "$output/simulator.log" "$output/logcat.txt"

if curl -s -o /dev/null -m 1 "http://127.0.0.1:$CONTROL_PORT/health"; then
  printf 'Port %s is in use. Stop the other test server first, so two runs never share a journal.\n' "$CONTROL_PORT" >&2
  exit 1
fi

node scripts/native/test-server.ts --port "$APP_PORT" --control "$CONTROL_PORT" >"$output/server.log" 2>&1 &
server=$!
logcat=
cleanup() {
  [ -z "$logcat" ] || kill "$logcat" 2>/dev/null || true
  kill "$server" 2>/dev/null || true
  wait "$server" 2>/dev/null || true
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

tries=0
until curl -sf -o /dev/null -m 1 "http://127.0.0.1:$CONTROL_PORT/health"; do
  tries=$((tries + 1))
  if [ "$tries" -ge 40 ] || ! kill -0 "$server" 2>/dev/null; then
    printf 'The test server did not start:\n' >&2
    cat "$output/server.log" >&2
    exit 1
  fi
  sleep 0.25
done

if [ "$platform" = ios ]; then
  destination=${IOS_DESTINATION:-platform=iOS Simulator,name=iPhone 18 Pro}
  # A cold simulator can take longer to start than the first test waits.
  device=$(printf '%s' "$destination" | sed -nE 's/.*(id|name)=([^,]+).*/\2/p')
  start_simulator() {
    [ -n "$device" ] || return 0
    started=@$(date +%s)
    if xcrun simctl bootstatus "$device" -b >"$output/simulator.log" 2>&1 && ! grep -q 'already booted' "$output/simulator.log"; then
      # The notification service starts later still, and logs this for each app it knows. Until the next restart, iOS
      # refuses the reminders of an app that was installed before that.
      deadline=$(($(date +%s) + 300))
      until xcrun simctl spawn "$device" log show --start "$started" --predicate \
        'process == "SpringBoard" AND eventMessage ENDSWITH "Application installed using default data provider"' \
        2>/dev/null | grep -q '] Application installed using default data provider'; do
        if [ "$(date +%s)" -ge "$deadline" ]; then
          printf 'The simulator did not report that its notification service started. Reminder tests may fail.\n' >&2
          break
        fi
        sleep 2
      done
    fi
  }
  start_simulator
  # Leave signing on: Xcode signs simulator builds locally without a team, and the Keychain refuses unsigned apps.
  run_tests() {
    action=$1 bundle=$2
    shift 2
    TEST_RUNNER_NL_E2E_PORT=$APP_PORT xcodebuild "$action" -project apps/ios/NurseryLog.xcodeproj -scheme NurseryLog \
      -destination "$destination" \
      -derivedDataPath "$ROOT/apps/ios/build" -resultBundlePath "$output/$bundle" "$@"
  }
  status=0
  run_tests test result.xcresult "$@" || status=$?
  # GitHub's machines are slow enough to fail a sound test. Xcode's own -retry-tests-on-failure repeats the whole suite
  # when it also restarts the test runner, which doesn't fit in the job's time limit.
  if [ "$status" -ne 0 ] && [ "${GITHUB_ACTIONS:-}" = true ] &&
    passed=$(node scripts/native/ios-retry.ts plan "$output/result.xcresult"); then
    status=0
    # What ails a simulator, such as a notification service that refuses every reminder, lasts until it restarts.
    if [ -n "$device" ]; then xcrun simctl shutdown "$device" || true; fi
    start_simulator
    # shellcheck disable=SC2086 # One argument per word: test names have no spaces.
    run_tests test-without-building retry.xcresult "$@" $passed || status=$?
    node scripts/native/ios-retry.ts report "$output/result.xcresult" "$output/retry.xcresult" || [ "$status" -ne 0 ] || status=1
  fi
  exit "$status"
else
  adb wait-for-device
  # The tests always use the default ports on their side.
  adb reverse tcp:9190 "tcp:$APP_PORT"
  adb reverse tcp:9191 "tcp:$CONTROL_PORT"
  # Recorded from here on, because the emulator only keeps the last part.
  adb logcat -T 1 >"$output/logcat.txt" 2>&1 &
  logcat=$!
  (cd apps/android && ./gradlew :app:connectedDebugAndroidTest "$@")
  # Gradle also succeeds when the app could not be installed and nothing ran.
  if ! grep -qE '<testsuite .*tests="[1-9]' apps/android/app/build/outputs/androidTest-results/connected/debug/TEST-*.xml; then
    printf 'No test ran. Uninstall NurseryLog from the emulator and try again.\n' >&2
    exit 1
  fi
fi
