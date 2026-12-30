# Pacer Beep for Android

Run/walk interval chimes that carry on with the screen off, built for 6-hour runs. No internet permission.

- Install on the phone over USB: `bash tools/install.sh`
- `Schedule.java` when each chime happens; `Chimes.java` the sounds; `RunService.java` the running session; `MainActivity.java` the controls.
- See chime timing: `adb shell setprop log.tag.PacerBeep DEBUG`, then `adb logcat -s PacerBeep`.

Battery rules: one timer between chimes, audio released after each chime, nothing drawn while the screen is off, wake lock released on pause and stop, sessions end by themselves after 12 hours.

Japanese walking mode alternates 3 minutes fast and 3 minutes slow, and stops itself after 5 rounds.
