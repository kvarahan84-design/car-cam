# Car Cam

A dashcam app for an Android 10+ phone and a USB (UVC) camera. Plug the cam in, through a hub with
a charger if wanted, and it shows the road and records it, with free turn-by-turn navigation underneath.
No account, no subscription, no paid service.

## Primary use case

A phone used as the car's dashcam and navigator at the same time.

**Setup:** a USB camera on the windshield, plugged with the car's USB-C charger into a hub, and the
hub into the phone.

1. Get in and plug the phone into the hub. Car Cam opens, shows the road and starts recording.
2. Drive. Search for a place and follow the directions under the live picture. Opening another app
   leaves the picture in a small floating window, still recording.
3. Arrive and unplug. The video is saved, and the next plug-in starts a new one.
4. Later, find the drive in the recordings list: play it, save a moment as a photo, trim and share
   a piece, or see the trip on a map.

Recording starts by itself while **Record automatically** is on (the default). Nothing old is ever
deleted to make room: when storage runs out the app says **No space** and you choose what to delete.

## Screenshots

Taken on an emulator with no cam attached, a made-up location in San Francisco and drawn sample
videos. Map data © OpenStreetMap contributors.

| Main screen | Search | Navigation |
|---|---|---|
| <img src="docs/screenshots/main.png" width="240" alt="Main screen"> | <img src="docs/screenshots/search.png" width="240" alt="Search"> | <img src="docs/screenshots/navigation.png" width="240" alt="Navigation"> |

| Recordings | A video | Player |
|---|---|---|
| <img src="docs/screenshots/recordings.png" width="240" alt="Recordings"> | <img src="docs/screenshots/video.png" width="240" alt="A video"> | <img src="docs/screenshots/player.png" width="240" alt="Player"> |

| Settings |
|---|
| <img src="docs/screenshots/settings.png" width="240" alt="Settings"> |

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

Unit tests cover the file timeline, finishing cut-off MP4 files, cam mode choice, zoom, file names and
distance figures.

On a Motorola Edge 2024 with a USB cam (version 0.38): a stopped recording is finished at once, the
floating window appears over other apps, and a recording cut off by reinstalling the app was finished
by itself a few seconds later.

Not yet tried on a real phone: finishing after a flat battery or a crash, the photo button, zooming
and saving a photo in the player, and a recording of many hours.

Cam brightness and exposure cannot be set: the cam used for testing offers no usable control.

Open: with the cam and hub plugged into the phone, GPS reception can drop badly or give no fix.
Interference from the hub or cam is suspected, not proven.
