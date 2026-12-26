# Aperture

**A camera that does what you set.**

A replacement for the stock camera on a **Pixel 9 Pro running GrapheneOS**, laid out for someone who knows
their way round a camera: shutter, ISO, focus and white balance under the thumb, a light meter, a real choice of
lens, RAW, brackets, long exposures and film. Native Kotlin, Jetpack Compose and Camera2. No network
permission, no Google Play services, no accounts, no analytics.

<table>
<tr>
<td><img src="docs/screenshots/photo.png" width="200" alt="Automatic"><br><sub>Automatic</sub></td>
<td><img src="docs/screenshots/manual.png" width="200" alt="Exposure by hand"><br><sub>By hand: amber is yours</sub></td>
<td><img src="docs/screenshots/focus.png" width="200" alt="Focus"><br><sub>Focus, with depth of field</sub></td>
<td><img src="docs/screenshots/bracket.png" width="200" alt="Drive modes"><br><sub>Drive</sub></td>
</tr>
<tr>
<td><img src="docs/screenshots/filming.png" width="200" alt="Filming"><br><sub>Filming</sub></td>
<td><img src="docs/screenshots/tools.png" width="200" alt="Tools"><br><sub>Tools and presets</sub></td>
<td><img src="docs/screenshots/look.png" width="200" alt="Look"><br><sub>Your own look for JPGs</sub></td>
<td><img src="docs/screenshots/landscape.png" width="200" alt="Held on its side"><br><sub>On its side, figures turn</sub></td>
</tr>
</table>

<sub>The pictures show a made-up scene and are produced by the tests (see *Build*).</sub>

## How it works

A white figure is the camera's choice; an **amber** one is yours. Touch a figure to open its dial, touch it
again to close it. **Auto** beside a dial gives that one back. The letter at the top left is the mode dial: touch
**P** to take over shutter and ISO where the camera has them (**M**), touch again to return. Hold only one and it
reads **S** or **ISO**, and the other follows the light. The curved arrow makes everything automatic.

The lens has one fixed aperture, so there is no A mode and no f-number to set.

### Exposure and focus

| | |
|---|---|
| **Shutter, ISO** | Third stops across the sensor's full range. In video, no longer than a frame, as a time or a shutter angle. |
| **EV and the scale** | ±4 stops. With shutter or ISO by hand the scale is a light meter, −3 to +3. |
| **Meter** | Scene, centre, spot, or highlight, which keeps the brightest part from burning out. |
| **Limits** | *Settings*: the slowest shutter and highest ISO that automatic exposure may use. |
| **Focus** | AF-C, AF-S or by hand from infinity to the closest, with a magnified view, peaking in four colours, what is sharp from where to where, and one touch to the hyperfocal distance. |
| **Touch, hold, drag** | Touch to focus and meter there, touch the mark again to lift it. Hold to lock both. Drag from the mark to meter somewhere else. |
| **White balance** | 2000–10000 K and tint, calculated from the sensor's own calibration; named lights; lock; or measured from a grey card. |
| **Flash** | Off, auto, on, torch. |

### Pictures

| | |
|---|---|
| **Lens** | Each by its full-frame focal length, plus a 2x crop of the main sensor. Pinch to zoom within one. The lens you choose is addressed directly, so the phone cannot quietly crop another. |
| **Format** | RAW + JPG, RAW, JPG, HEIC, Ultra HDR, and the sensor's full resolution, each if the phone offers it to apps. The label shows what is really being written. |
| **Shape** | 4:3, 3:2, 16:9, 65:24, 5:4, 1:1. The JPG is cropped; RAW stays whole. |
| **Drive** | Single, burst (hold), exposure bracket (3–9 frames, ⅓–3 EV), focus bracket, interval timer, and *Long*. Self-timer with all. |
| **Long** | Up to 15 minutes from many frames: *Blur* averages them, like a dark filter on a tripod; *Lighten* keeps each pixel's brightest moment, for light trails. Saved as RAW too. |
| **Look** | Tone curve (phone, standard, flat, log), contrast, shadows, colour, monochrome, sharpening, noise reduction. RAW never carries any of it. |
| **Night** | The phone's own processing, through Pixel Camera Services, where it is offered. |

### Film

4K, 1080 or 720 at 24 to 60 frames; HEVC, H.264 or HEVC HDR (HLG); data rate; stabilisation; microphone gain,
an unprocessed microphone, and a level meter that runs before you film. Every control above works while
filming. Pause, and take photos meanwhile. **Slow** films at 120 or 240 frames a second; **Lapse** takes a frame at
an interval, with exposures as long as you like. Films are split at 3.8 GB, because larger files trouble some
players and cards.

### Moskva

Photographs as a Moskva-5 of 1956 takes them, with none of the work: the Industar-24's shallow focus, softness and dark
corners, on black-and-white or colour film with its grain. Focus and exposure are automatic, and the finder shows the
film as it will print.

- **Film** is chosen under the picture and can change with every frame; 6×9 or 6×6 under *Film* at the top.
- **Aperture** decides how much is sharp, and the line under the films says from where to where. The blur itself is added
  after the picture is taken: hold still for a second, while the phone measures distances.
- Set **Shutter** or **Aperture** by hand and the other follows. Set both and you can go wrong as with the real one, but a
  better exposure is suggested, and a touch takes it.

What is known about the camera, what is estimated, and where the imitation falls short: [docs/MOSKVA-5.md](docs/MOSKVA-5.md).

<img src="docs/screenshots/moskva.png" width="200" alt="Moskva mode"> <img src="docs/screenshots/moskva-hand.png" width="200" alt="A suggested exposure"> <img src="docs/screenshots/moskva-film.png" width="200" alt="Colour film">

### Seeing

Histogram or waveform, zebra, false colour, five grids, a level with tilt, face marks. **C1, C2, C3**: hold to save
the whole way of working, touch to recall it. Touch the last picture to review: pinch down to single pixels,
exposure data, histogram.

**Scan** reads QR codes and barcodes, and opens nothing until you say so.

## Making it your camera

1. Install Aperture and open it once to allow the camera.
2. Press the power button twice. Android asks which camera to use: choose Aperture, *Always*.
   If it does not ask, clear the old choice first (Settings → Apps → Camera → *Open by default*), or disable
   the built-in Camera app.

Over a locked phone it shows only what was taken since it was opened, and closes when the screen goes dark.

Since Android 11, an app that asks for "a camera" to take one photo for it always gets the one that came with
the phone. No installed app can change that.

## Privacy

- **Camera** is the only permission it needs. **Microphone** is asked for when you first choose Video, and
  **location** only if you turn on *Location in photos*. There is no network and no storage permission.
- Pictures are ordinary files in `DCIM/Camera`. They stay if the app is removed.

## Install

1. Get an APK from the [Releases page](https://github.com/carnationcrab/Aperture/releases), or build one
   (below). Android 14 or later.
2. Open it, allow the app you opened it from to install apps, and install.

A `-dev` APK is signed with a throwaway key, and a later one cannot update it in place. Set up *Release signing*
to avoid that.

**This version has been tested on an emulator, not yet on a Pixel 9 Pro.** What that leaves open is listed in
[ARCHITECTURE.md](ARCHITECTURE.md#what-has-been-tested-where).

If a control is missing, open **Settings → Camera report**. It lists what this phone lets apps do with each lens.

## Build

JDK 21 and the Android SDK (platform 36).

```sh
./gradlew :app:assembleDev                                      # app/build/outputs/apk/dev/
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug      # tests and lint
APERTURE_SHOTS=$PWD/shots ./gradlew :app:testDebugUnitTest --tests '*ScreensTest'   # pictures of every screen
```

### Trying it on the phone

With USB debugging on, this drives the real camera through every kind of picture and film, reads each file back,
and deletes it. It is the quickest way to find out what a particular phone does differently:

```sh
./gradlew :app:connectedDevAndroidTest -Paperture.testBuildType=dev
```

### Release signing

Updates install only over an app signed with the same key. Make one, keep it safe, never commit it:

```sh
keytool -genkeypair -v -keystore aperture-release.jks -alias aperture -keyalg RSA -keysize 4096 -validity 10000
```

Then add four repository secrets (Settings → Secrets and variables → Actions):

| Secret | Value |
|---|---|
| `APERTURE_KEYSTORE_BASE64` | `base64 -w0 aperture-release.jks` |
| `APERTURE_KEYSTORE_PASSWORD` | keystore password |
| `APERTURE_KEY_ALIAS` | `aperture` |
| `APERTURE_KEY_PASSWORD` | key password |

`.github/workflows/build.yml` runs for a pushed `v*` tag, or by hand (Actions → Build → Run workflow, with a
`release_tag` to publish).

How it is put together, and what has been tested where: [ARCHITECTURE.md](ARCHITECTURE.md). Typeface: Barlow Semi
Condensed, under the SIL Open Font License ([licenses](licenses)). Codes are read by ZXing (Apache 2.0).
