# Architecture

```
app (Android)                                             core (pure Kotlin, fast tests)
├─ camera/  Lens             what each lens can do        ├─ Stops         shutter, ISO, angles, how they read
│           Model            settings, setup, status      ├─ Metering      patterns, priority, program, brackets
│           CameraEngine     everything said to Camera2   ├─ WhiteBalance  kelvin and tint to sensor gains, grey card
│           PreviewRenderer  GPU preview and measuring    ├─ Curves        tone curves
│           FilmRecorder     encoder, files               ├─ Stack         many frames to one
│           Microphone       sound and its level          ├─ Optics        depth of field, crops
│           Scanner          QR codes and barcodes        ├─ Attitude      level, orientation, touch to sensor
├─ data/    Roll             DCIM/Camera, cropping, EXIF  └─ Sequence      brackets, file names
│           Settings         kept settings and presets
│           Whereabouts      location, if asked for
└─ ui/      CameraModel      the shutter button and what follows
            Viewfinder, Trays, Overlays, ReviewScreen, SettingsScreen
```

The camera layer grew out of [A Photo Per Day](https://github.com/carnationcrab/A-photo-per-day), and the
conventions are the same: manual dependency injection, only AndroidX and kotlinx libraries (and ZXing), icons and
dials drawn by hand, CI for releases only.

## Camera

**Lenses.** A Pixel's back lenses are one combined camera. Asked for 5x, it may answer with a crop of the main
sensor. So wide and long lenses are addressed by their physical id (`OutputConfiguration.setPhysicalCameraId`). The
main lens goes through the combined camera instead: at its natural zoom that *is* the main lens, and only there
does the phone apply its own many-frame processing to JPGs.

**Routes.** `CameraEngine.routes` lists session setups, best first, and `attempt` takes the first the phone accepts.
`Status.Live` says which it was, and the Format label shows it.

**Exposure.** Fully automatic is the phone's own. The moment shutter or ISO is held, a limit is set, or highlights are
metered, Android's metering is off, so `Meter` reads the preview's brightness ten times a second and
`Metering.step` moves whatever is not held. Longer than 1/12 s, a photo's preview runs short with ISO raised, and the
shader lifts what is still missing. Film is previewed exactly as it is recorded.

**Pictures.** `take` returns when the shutter has closed; `Exposed.shot` waits for the image, so the next picture
does not wait for the last one to be processed. Images find their exposure by timestamp. `Tray` never takes more
images out of a reader than it holds and closes it only when all are given back, so a RAW can be written while
the lens is already changed. `settled` holds back any change of session until pictures on their way have arrived.
Series are taken in runs short enough for their RAWs to fit.

**Long exposures.** One repeating request feeds full-size YUV and RAW frames to `Stack` on its own thread. *Lighten*
takes each pixel's colour from its brightest moment, because the maximum of each colour channel would be a
colour that was never there. The averaged sensor data goes into an ordinary DNG. Frames still under way at the end are
let run out before anything else is asked of the camera (`runOut`): Android gives up on a camera that is busy for more
than five seconds when its session changes.

**Colour.** White balance by hand follows the DNG recipe: colour and forward matrices for two reference lights,
blended by 1/K. Saturation and monochrome are part of the same matrix, which automatic white balance keeps to
itself; so kept pictures are taken with the balance the phone last found, and the shader colours the preview.

**Film.** The encoder runs as long as the session, so filming starts on the next frame. `Take` writes one press of the
button to the next, across as many files as it needs. Sound is stamped from the microphone's own clock on the
same time base as the frames. A time lapse is single exposures given even timestamps; slow motion is high-speed
frames given stretched ones.

**Moskva.** The engine knows nothing of it. `CameraModel.moskva` asks for a picture and a sweep of other focus distances,
`core/Relief.kt` turns the sweep into distances, `core/Moskva.kt` works out the figures and `Darkroom` develops it in one
pass on the GPU (`DarkroomShader`). See [docs/MOSKVA-5.md](docs/MOSKVA-5.md).

**The phone's own modes** run in a `CameraExtensionSession`. On GrapheneOS they come from Pixel Camera Services.

**Threads.** The engine lives on one handler thread. Taking and saving run on the app's own scope, so neither leaving
the screen nor a busy interface can lose a picture. Values that change with every frame are read where they are
drawn (`Finder`'s functions), not passed down.

## Look

Black, white-grey figures, and one amber (`Body` in `ui/Theme.kt`). Amber means *set by you* and is used for
nothing else but its near relations: the needle off the middle, light that clips, the level when level. Red is film. The
screen stays upright and the figures turn, so every control stays where the thumb knows it.

## What has been tested where

Unit tests cover `core`, saving, cropping and EXIF, code reading, settings, and every screen of the viewfinder.

`EngineTest` drives a real camera. It has run on Android's emulator (Android 14, Google's camera HAL with an
emulated sensor): RAW and JPG, exposure by hand, shutter priority, brackets in RAW, cropping and monochrome, both long
exposures, film with sound and a pause, stills while filming, time lapse, scanning, and changing lens
while a picture is on its way, and a Moskva frame from exposure to file. `DarkroomTest` develops a scene of known
distances on the device's own graphics. The app itself was also used there by touch.

It has **not** run on a Pixel 9 Pro. The emulated camera has one back lens and no flash worth the name, autofocus motor,
stabilisation, slow motion, HEIC or modes of its own, and it ignores the colour matrix. So these are written from
Android's documentation and can only be checked on the phone: flash, autofocus, white balance and colour, choosing
between the back lenses, stabilisation, 4K and 60 frames, HDR film, slow motion, HEIC, Ultra HDR, full resolution,
Night, face marks, and the grey card. Nor does the emulated lens blur anything, so how well the Moskva mode measures
real distances, and how long that takes, is still to be seen.
