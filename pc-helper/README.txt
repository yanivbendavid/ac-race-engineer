AC RACE ENGINEER - PC HELPER

Records your Assetto Corsa laps and serves them to the phone app over
your home Wi-Fi. It only reads the game's and Content Manager's files.

SET UP
1. Unzip this folder somewhere permanent, such as Documents.
   Updating? Quit the running helper first, then unzip over the old folder.
2. Double-click helper.bat. A box shows the pairing code and what was found.
   Choose whether the helper starts by itself with Windows.
3. If Windows Firewall asks, allow Private networks only.
4. If Assetto Corsa or Content Manager isn't found, quit the helper, open a
   terminal in this folder and run one of:
     helper.bat --game "D:\SteamLibrary\steamapps\common\assettocorsa"
     helper.bat --sessions "D:\path\to\Progress\Sessions"
   It remembers the folder. Close that window and start helper.bat again.
5. Drive. The helper records every full lap.

THE ICON BY THE CLOCK
The helper runs without a window. Its red icon is by the Windows clock, or
behind the arrow there. Click it for the pairing code. Right-click it to start
the helper with Windows, let phones through the firewall, open the log or quit.

CONNECT YOUR PHONE
Open the Race Engineer app on the same Wi-Fi, choose this PC and enter the
pairing code.

If the phone can't find this PC, run allow-phone.bat once and accept the
Windows prompt. It lets devices on your own network reach the helper, and
nothing else. Keep Windows Firewall on. If you move this folder, run it again.
You can also type the address shown next to the pairing code.

CHECK THE COACHING
make-report.bat saves "AC Race Engineer report.zip" in this folder. It holds
your latest laps on one track, so the coaching can be checked against them.
It has no driver names, phone pairings or folder names. Nothing is sent.

WHAT IS RECORDED
Full laps only. Out laps, laps through the pits and restarted laps are
skipped. Laps with all four wheels off the track are marked.
Older Content Manager sessions have lap times but no driving line.
Since version 0.5.0 each lap also keeps its fuel use, average tyre temperatures
and pressures, and the air and road temperature. Earlier laps lack these.

THE IDEAL LAP
The line comes from the track's own files. Its speed is an estimate,
based on the grip, braking and acceleration of your five best laps in
that car. It gets better as you record more laps.

OTHER COMMANDS
  helper.bat run             runs in a window, showing each lap
  helper.bat check           shows what was found, then stops
  helper.bat forget-phones   disconnects every phone

Your laps are in %LOCALAPPDATA%\AC Race Engineer. To remove everything, untick
Start with Windows, quit the helper, then delete that folder and this one.

Python is included in the python folder, unchanged except for its search
path. Its licence is python\LICENSE.txt.
