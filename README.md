# AC Race Engineer

Lap coaching for Assetto Corsa. A Windows helper records your laps, and an
Android app shows your line against the ideal one, corner by corner.

- `pc-helper/`: runs on the gaming PC. Setup is in `pc-helper/README.txt`.
- `android-app/`: the phone app, Android 8 or newer.

Tested with simulated laps, not yet with the real game.

## Connect the phone

1. Run `helper.bat` on the PC, with the phone on the same Wi-Fi. It sits by the
   Windows clock, and can start with Windows.
2. Open the app, choose your PC and enter the pairing code the helper shows.

If the phone can't find the PC, run `allow-phone.bat` once to let it through
Windows Firewall, or type the address the helper shows.

## What it does

- Reviews a lap against the ideal line, your best lap or any other lap, corner by corner.
- Finds habits: corners that cost time on most of your last 10 clean laps.
- Shows habits and stats for any car and track you've driven.
- Shows how a goal corner changed on the laps since you set it.
- Adds up your best corners into one lap time.
- Shows the gap to your best lap while you drive.

To check the coaching against real laps, run `make-report.bat` on the PC. It
saves recent laps in one file, without names, pairings or folder names.

The phone and PC talk over plain HTTP, so use this on a home network you trust.
The app refuses addresses outside private networks, and the helper refuses
devices from outside them.

## Work on it

Helper (Python 3.13, no packages needed):

    python3 pc-helper/tests/test_helper.py
    python3 pc-helper/tests/demo_server.py --code 123456     # made-up laps, no game needed
    python3 pc-helper/build.py python-3.13.9-embed-amd64.zip out.zip

App (JDK 17 or newer, Android SDK 36):

    cd android-app
    ./gradlew test                                           # quick tests
    ./gradlew test -Dacre.server=127.0.0.1:9680              # whole app against the demo server
    ./gradlew assembleRelease

Release builds are signed when `android-app/keystore.properties` exists, with
`storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Keep that file and
the key out of git. Android only installs an update signed with the same key.

The Saira fonts are under the SIL Open Font License, in
`android-app/app/src/main/assets/SAIRA_OFL.txt`.
