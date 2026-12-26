# The Moskva-5, and how Aperture imitates it

The Moskva-5 (Москва-5) is a folding rangefinder camera for 120 film, made by KMZ in Krasnogorsk from 1956 to 1960,
about 216 000 of them. It descends from the Zeiss Super Ikonta.

The source pages were read through a search engine's extracts, not in full: the network this was written on did not
reach them. Where a figure matters it was checked against another, as noted.

## What is known

| | | Source |
|---|---|---|
| Lens | Industar-24, 105 mm f/3.5, four lenses in three groups, single coated | [Wikipedia], [Soviet Cameras], [FotoUSSR] |
| Iris | f/3.5, 4, 5.6, 8, 11, 16, 22, 32, without clicks | [manual], [FotoUSSR] |
| Shutter | Moment-24S leaf shutter: B, 1, 1/2, 1/5, 1/10, 1/25, 1/50, 1/100, 1/250 (one page says 1/500; the manual does not) | [manual], [ForanGanda] |
| Distances | ∞, 15, 8, 5, 4, 3, 2.5, 2, 1.7, 1.5 m, by turning the front lens | [Ivan] |
| Red dots | One between f/11 and f/16, one between 8 and 15 m: sharp from 4.5 m to infinity | [Ivan] |
| Depth of field | At 8 m, f/16 from 3.9 m to infinity; at f/4 about 6 to 11 m | [manual] |
| Resolving power | 23 lines/mm in the middle, 13 at the edge, as the factory required | [FotoUSSR lens] |
| Light let through | 0.80 | [FotoUSSR lens] |
| Field | 52° | [FotoUSSR lens] |
| Negatives | 6×9, eight to a roll, or 6×6 with a mask, twelve to a roll | [Wikipedia] |
| Rangefinder | Coupled through rotating wedges, base 65 mm, an eyepiece of its own with a yellow patch | [Rangefinder.ru], [Camera-wiki] |
| Viewfinder | Separate; the frame for 6×6 is "quite unsharp" | [Kuzin] |
| Working it | Wind, cock, release, each by itself. The button is locked until the film is wound on. No light meter | [Camera-wiki], [ForanGanda] |
| In use | Good contrast and quiet blur; soft towards the corners when wide open, very sharp from f/8 to f/11 | [BKS], [Soviet Cameras] |

Two checks. A 105 mm lens sees 52° across a frame with a diagonal of 102 mm, which is 56 × 84 mm, the usual true size
of "6×9". And the manual's depths of field come out right with 0.1 mm of blur allowed on the negative.

## What Aperture does with it

- **View.** The phone's main lens is zoomed to what 105 mm sees on 56 × 84 mm: 45 mm on full frame.
- **Focus.** A phone's opening is about 4 mm wide, the Moskva's 30 mm, so the phone blurs a seventh as much. For each
  picture the phone's lens runs quickly through seven distances. Everything is sharpest in the one nearest to it, which
  tells how far away it is (`core/Relief.kt`). The picture is then blurred by exactly what 105 mm at the chosen stop
  would add, less what the phone has already done. From about f/25 nothing needs adding and the sweep is left out.
- **Sharpness and corners.** The factory's 23 and 13 lines wide open, rising as the lens is stopped down; diffraction
  from f/16; light falling off by the cosine law, and more in the corners when wide open.
- **Exposure.** The phone meters the scene and exposes its own picture well. Left to the meter, the print comes out right:
  about 1/100 s where the light allows, and whatever stop that needs. With stop and time both set by hand, however far that
  is off for the film chosen is applied to the film.
- **Film.** Light becomes density in a negative with a toe and a shoulder, grain is added there, and the negative is
  printed on paper of ordinary grade.
- **Handling** is the app's own: autofocus, automatic exposure, compensation, self-timer. The aim is the photographs, not
  the ritual, so there is nothing to wind or cock and no roll to finish. The finder shows the film's tones and the dark
  corners. Blur comes only in the finished picture.

## What is estimated

No data were found for these, so they follow from what is usual for lenses and films of the kind:

- how much the edge gains at each stop, and the extra darkness of the corners wide open;
- stray light (about 5 % of the picture's light, from one thin coat);
- the films' curves, colour response and grain. Only the speeds are documented. The names are probably
  later than the camera; a Moskva in 1957 would have had their forerunners. The colour film is a guess throughout.

## Where it falls short

- **Movement.** The phone's opening cannot be made smaller. In bright light it must open more briefly than the
  Moskva would, so 1/5 to 1/100 s freeze more than they should. From half a second on, many frames are
  put together and movement blurs as it should.
- **Distance** cannot be measured on bare walls or clear sky; those take after what is around them. Things that move
  during the sweep, which should take about a second, may be placed wrongly.
- **Detail.** Zoomed this far, the phone's main lens has about as much detail as the factory asked for at the *edge* of
  the frame.
- **Kinder than the original**, on purpose: autofocus may go closer than its 1.5 m, times run to 30 s where it had only B, and
  in poor light the phone's own sensitivity makes up for what the film lacks.
- Not imitated: flash, double exposure and light leaks.
- The picture's data name the phone that took it, with the lens given as "Industar-24 105 mm f/3.5 (emulated)".

[Wikipedia]: https://ru.wikipedia.org/wiki/Москва-5
[manual]: http://www.zenitcamera.com/mans/moskva-5/moskva-5.html
[Soviet Cameras]: https://sovietcameras.org/industar-24-105mm-f-3-5/
[FotoUSSR]: https://fotoussr.ru/cameras/moskva-5/
[FotoUSSR lens]: https://fotoussr.ru/lenses/industar-24m-m39/
[ForanGanda]: https://foranganda.ru/фотокамера-москва-5-механическая-леге/
[Ivan]: http://ivan-ar.blogspot.com/2017/06/Moskva-5.html
[Rangefinder.ru]: https://rangefinder.ru/oboz/showproduct.php/product/102
[Camera-wiki]: https://camera-wiki.org/wiki/Moskva-5
[Kuzin]: http://blog.kuzin.kiev.ua/2013/02/11-5.html
[BKS]: http://blog.bkspicture.com/review_Moskva-5.html
