AC RACE ENGINEER - PC HELPER

Records your Assetto Corsa laps and serves them to the phone app over
your home Wi-Fi. It only reads the game's and Content Manager's files.

SET UP
1. Unzip this folder somewhere permanent, such as Documents.
2. Double-click helper.bat.
3. If Windows Firewall asks, allow Private networks only.
4. Check that the window found Assetto Corsa and Content Manager.
   If not, open a terminal in this folder and run one of:
     helper.bat --game "D:\SteamLibrary\steamapps\common\assettocorsa"
     helper.bat --sessions "D:\path\to\Progress\Sessions"
   It remembers the folder.
5. Leave the window open and drive. Each full lap appears in the window.

CONNECT YOUR PHONE
Open the Race Engineer app on the same Wi-Fi, choose this PC and enter the
pairing code shown in the helper's window.

If the phone can't find this PC, run allow-phone.bat once and accept the
Windows prompt. It lets devices on your own network reach the helper, and
nothing else. Keep Windows Firewall on. If you move this folder, run it again.
You can also type the address shown in the helper's window.

CHECK THE COACHING
make-report.bat saves "AC Race Engineer report.zip" in this folder. It holds
your latest laps on one track, so the coaching can be checked against them.
It has no driver names, phone pairings or folder names. Nothing is sent.

WHAT IS RECORDED
Full laps only. Out laps, laps through the pits and restarted laps are
skipped. Laps with all four wheels off the track are marked.
Older Content Manager sessions have lap times but no driving line.

THE IDEAL LAP
The line comes from the track's own files. Its speed is an estimate,
based on the grip, braking and acceleration of your five best laps in
that car. It gets better as you record more laps.

OTHER COMMANDS
  helper.bat check           shows what was found, then stops
  helper.bat forget-phones   disconnects every phone

Your laps are in %LOCALAPPDATA%\AC Race Engineer. Delete that folder and
this one to remove everything.

Python is included in the python folder, unchanged except for its search
path. Its licence is python\LICENSE.txt.
