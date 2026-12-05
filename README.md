# Car Cam

Records a USB (UVC) camera on an Android 10+ phone with USB host support.
This first version tests the part everything else depends on: preview, recording and unplugging.

## What it does

- Opens when a USB video camera is plugged in, and starts recording.
- Records H.265 (H.264 if the phone has no H.265 encoder), up to 1080p by default.
- Settings: record automatically (on by default), sound and which microphone, resolution (cam's
  highest, 1080p, 720p, 480p), quality, H.265 or H.264, the on-video details and their colour,
  mph or km/h, and reset to defaults.
- Writes the date and time, speed, street, coordinates and battery (with a bolt while charging)
  into the top left of the video itself.
- Writes continuously to `Movies/CarCam/yyyy-MM-dd_HH-mm-ss.mp4` as fragmented MP4.
- A recording is made into an ordinary MP4, with its length and skipping, the moment it ends: an
  index is added in place, without copying, so even a long drive takes a moment and needs next to no room.
- A video cut off by anything else is finished the same way: when the app next starts, right after an
  app update or a restart of the phone, or about a minute or two after the app dies while recording.
  What was recorded is written to storage every two seconds, so a flat battery loses only the last
  moments. After a force stop from Android's settings, nothing runs until the app is opened again.
- While navigating, the bar at the bottom names the destination.
- Home and Work show only once set. Any result or recent place can be saved as either from its menu, without starting a route; their own menu changes or removes them. Recent places can be removed from the list.
- A star on any result or recent place adds it to the favourites, shown as badges under the search that swipe sideways: tap to go, hold to remove.
- On the main screen, leaving takes two presses of back; the app then waits behind the others and carries on recording.
- Until GPS has a reading, the map shows where the car last was, labelled as such.
- A camera button on the live picture saves a photo at the cam's own size, with the same details written on it.
- In the player the picture can be pinched larger, and any moment saved as a photo (the whole picture, not just the zoomed part). Photos go to `Pictures/CarCam`.
- Recordings are listed by day, latest saved on top (a trimmed piece counts from when it was saved).
- The list can be sorted by date or size (tap again to reverse). Select, or hold a video, to tick several and delete them together. Protected videos and the one being recorded are left alone.
- Each video can be played inside the app (drag bar, 10 s and 1 min steps, 0.5× to 4× speed), shared, protected, deleted (after asking), trimmed
  into a new smaller video, and shown on a map with the road it covers (kept in the app's own storage).
- The screen dims after a while untouched during recording (setting; never while navigating).
- Tapping **REC** asks before stopping, and tapping **Record** asks before starting. Once stopped it stays off until started, or until the cam is plugged in again. Otherwise unplugging ends a recording (or full storage, or a fault). Nothing is ever
  deleted to make room: a No space message shows, and recording carries on once videos are deleted.
  A recording that breaks off is always started again (after 3 seconds; once a minute if the fault keeps
  coming back). Recording never pauses because the car is still. A severely hot phone
  gets a warning and a dimmed screen. Swiping the
  app away from recent apps also saves it and gives the camera back to other apps.
- If the cam opens but sends no picture for 5 seconds, it is reopened, first with a USB bandwidth
  workaround, then at 720p and 480p. Videos with no picture are deleted.
- Cam events are logged to `Android/data/com.carcam.app/files/journal.txt`.
- Unplugging saves the file at once. Each plug-in starts a new video. (Only a cam that stalls while
  still plugged in gets 10 seconds to carry on in the same file.)
- Audio on/off at any moment, off by default. Choose **Phone mic** or **Cam mic** in the settings;
  if the cam offers no microphone, the phone's is used and the screen says so.
- Keeps recording in split screen and in the background.
- Opening another app while recording leaves the live picture in a small floating window, with a
  blinking dot and the speed; tap it to come back. Closing that window does not stop the recording.
- Without a GPS lock, a **Refresh** button restarts the position search.
- Navigation sound settings: spoken directions on/off, ahead and at the turn or at the turn only,
  voice volume and speed, what happens to music, and a test button.
- The map can be pinched, dragged and zoomed; Re-centre goes back to following the car (it also does so
  by itself after 15 seconds of driving), and Whole route shows the way to the end.
- Settings shows the name of the USB cam that is plugged in.
- A copied address can be pasted into the search with one tap.
- Address suggestions appear while typing (public Photon server, photon.komoot.io, a demo service
  with no guarantee; it gets the typed text and the position to about 1 km).
- Navigation: search an address (or Home, Work, recent), turn-by-turn with a heading-up map,
  spoken directions and rerouting, while the cam keeps recording. Free: routes come from the public
  OpenStreetMap servers (routing.openstreetmap.de, then router.project-osrm.org; at most one request
  a second, no uptime promise) and addresses from the phone's own lookup. No live traffic, lane
  guidance or speed limits. Your position and destination are sent to those services.
- Shows battery and charging, temperature, distance, storage left and the time. Stops below 500 MB free.

- GPS speed, heading, street name, live map, distance (location permission).
- Battery level, whether it is really charging, time to full and battery temperature.
- Portrait screen with full, half split and small split layouts, a saved summary and a recordings list.
- The map (OpenStreetMap), street names and navigation need internet. Recordings never leave the phone.

Left out on purpose: deleting old files by itself, and pausing while parked.

## Build

    .\gradlew.bat testDebugUnitTest assembleDebug

APK: `app\build\outputs\apk\debug\app-debug.apk`

## Test on a phone

Install the APK, open the app once and allow the camera (and notifications).
Plug in the hub with the cam; tick "always open" if Android offers it.

| # | Do this | Expected |
|---|---------|----------|
| 1 | Plug in with the app closed | App opens, shows the picture, timer runs |
| 2 | Record 1 minute, pull the cable | "Saved ..." within a few seconds; file plays to the moment of unplugging |
| 3 | Pull the cable and replug at once | Two files |
| 4 | Record 1 minute, swipe the app away or force stop it | File plays, missing a few seconds at most |
| 4b | After swiping it away, open another camera app | That app gets the cam |
| 5 | Audio off, on, off during one recording | One file; sound only in the middle |
| 6 | Split screen with maps for 5 minutes | Preview and recording carry on |
| 7 | Switch to maps full screen, then come back | No hole in the recording |
| 8 | Add and remove charger power on the hub | Recording survives |
| 9 | Record 30 minutes in the car | Note phone temperature, battery change and file size |

Note the "Cam ... fps" line and H.265/H.264 shown on screen, and any orange message.

## Checked so far

Unit tests for the file timeline, cam mode choice and distance figures. The MP4 writer was also checked once on
the PC with generated H.264 and AAC: a file with a 6 s cam gap and a copy taken mid-recording
both decoded without errors. On a Motorola ThinkPhone (Android 16) the cam feed and H.265 recording work, version 0.2 recorded
at 1920x1080, and version 0.3's finishing step turned two earlier clips into MP4s with a length.
Version 0.4 got a GPS lock (32 of 47 satellites) with the phone on the PC.

Open: on a Motorola Edge 2024, version 0.6 made two recordings holding only 2 black frames each,
so the cam delivered no picture. The cause is not known; version 0.7 retries and logs it.

Open: with the cam and hub plugged in, version 0.2 got no GPS fix for over a minute. Interference
from the hub or cam is suspected, not proven. Version 0.4 shows satellite counts and logs them
(tag `CarCam`), and falls back to an approximate Wi-Fi/cell position.
