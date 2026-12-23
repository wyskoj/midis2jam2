# SysEx control (RFC)

> **Status: draft proposal** Nothing here is implemented yet. Values, names and payload formats may change before version `01` is frozen.

A MIDI file or live MIDI stream could control midis2jam2 itself (the stage, the camera, how instruments are displayed) through System Exclusive messages. This document proposes the message format.

## Message format

| Field | SysEx start | Manufacturer ID | Device ID | Version | Category | Message type | Payload | SysEx end |
|---|---|---|---|---|---|---|---|---|
| Value | `F0` | `7D` | `4D 32 4A` | `01` | `00`–`7F` | `00`–`7F` | … | `F7` |

- **Manufacturer ID `7D`**: Reserved by the MIDI spec for non-commercial, educational and research use.
- **Device ID `4D 32 4A`**: ASCII `M2J`. Three bytes are unlikely to clash with other hobbyist uses of `7D`, whereas a single byte such as `7F` might.
- **Version**: `01` is version 1. Increment it for any breaking change to the format. `00` is reserved for beta or developer-only messages.
- **Category**: groups message types into areas of control (stage, camera, instruments, …). Without it there would be only 128 message types in all, which could run out quickly.
- **Message type**: an enum within the category.
- **Payload**: its format and length depends on the message type (see [Payload types](#payload-types)).

Every data byte in a SysEx message has only 7 usable bits (`00`–`7F`), which shapes the payload encodings below.

## Categories

| Value | Category |
|---|---|
| `00` | Stage |
| `01` | Camera |
| `02` | Instrument |
| `03`–`7F` | _Reserved_ |

## Payload types

| Payload type | Value | Detail |
|---|---|---|
| Enum | `00`–`7F` | An enum value 0–127, defined by the message type. |
| Simple | `00`–`7F` | A plain number 0–127. |
| Percent | `00`–`7F` | value / 127, giving 0.0–1.0. |
| Float | `1.0f` = `03 7C 00 00 00` | A signed 32-bit float (IEEE-754) chunked into five 7-bit bytes (see [Encoding 32-bit floats](#encoding-32-bit-floats)). |
| Tuple | `00`–`7F`, `00`–`7F`, … | A collection of 7-bit chunks in a known format, usually nesting the above types. The format and length are known as per it's `Message type`. |

### Encoding 32-bit floats

A 32-bit IEEE-754 float doesn't fit in 7-bit bytes. Pad it on the left to 35 bits and split it into five 7-bit chunks, most significant first.

| Step | `1.0f` |
|---|---|
| IEEE-754 binary32 | `00111111100000000000000000000000` |
| Padded to 35 bits | `00000111111100000000000000000000000` |
| 7-bit chunks | `0000011 \| 1111100 \| 0000000 \| 0000000 \| 0000000` |
| Bytes | `03 7C 00 00 00` |

See <https://www.h-schmidt.net/FloatConverter/IEEE754.html> for float to binary conversion.

### Encoding 24-bit colours

Colours (`#RRGGBB`) use the same scheme: pad the 24 bits to 28 bits and split them into four 7-bit bytes.

| Step | `#A146FF` |
|---|---|
| Binary | `101000010100011011111111` |
| Padded to 28 bits | `0000101000010100011011111111` |
| 7-bit chunks | `0000101 \| 0000101 \| 0001101 \| 1111111` |
| Bytes | `05 05 0D 7F` |

There seems to be no current use for an alpha channel, but can be added in future when needed.

## Message types

### Stage (`00`)

| Value | Message type | Payload | Detail |
|---|---|---|---|
| `00` | Stage display | Enum | `00` normal/default; `01` hidden; others reserved |
| `01` | Background colour | 24-bit colour | 4 bytes (see [Encoding 24-bit colours](#encoding-24-bit-colours)) |

### Camera (`01`)

| Value | Message type | Payload |
|---|---|---|
| `00` | Camera view | Tuple(Enum, Simple, Simple?) |
| `01` | Move camera | Tuple(Enum, Float) |
| `02` | Camera pan speed | Percent |
| `03` | Camera zoom | Tuple(Enum, Percent) |

#### `00` Camera view

Selects a static or automatic camera view or mode. The first byte picks the group.

| Bytes | View |
|---|---|
| `00 00` | Device cam (free-cam on desktop, orbiting camera on android) |
| `00 01` | Auto-cam (classic) |
| `00 02` | Auto-cam (smart: normal) |
| `00 03` | Auto-cam (smart: relaxed) |
| `00 04` | Auto-cam (smart: energetic) |
| `00 05`–`00 09` | _Reserved_ |
| `00 0A` | Rotating cam |
| `00 0B`–`00 7F` | _Reserved_ |
| `01 00` | _Reserved_ |
| `01 pp vv?` | Angle preset `pp`, angle `vv` (see [Angle presets](#angle-presets)) |
| `01 07`–`01 7F` | _Reserved_ |
| `02 xx ii?` | Subject view: a melodic instrument (see [Subject views](#subject-views)) |
| `03 00` | Subject view: the drum set |
| `03 pp` | Subject view: a percussion instrument (see [Subject views](#subject-views)) |
| `04`–`7F` | _Reserved_ |

##### Angle presets

The angle presets are the fixed angles behind the camera angle keys (1–6), shown by the device cam.
`pp` picks the preset and the optional `vv` one of its angles: `00` is A, `01` B, `02` C.
Without `vv`, the preset's first angle (A) is shown; sending it again does not cycle on to the next, as the keys do.
Angles not listed below are _reserved_.

| Bytes | Angle | Shows |
|---|---|---|
| `01 01 00` | 1A | Whole stage, from the front |
| `01 01 01` | 1B | Whole stage, from the front right |
| `01 01 02` | 1C | Whole stage, from the front left |
| `01 02 00` | 2A | Keyboard, from the front right |
| `01 02 01` | 2B | Keyboard, close and from above, looking down on the keys |
| `01 03 00` | 3A | Drum kit, from the front |
| `01 03 01` | 3B | Drum kit, close and from above |
| `01 04 00` | 4A | Bass guitar, from the front left |
| `01 04 01` | 4B | Bass guitar, close and from below, looking up the neck |
| `01 05 00` | 5 | Overhead, looking straight down on the stage |
| `01 06 00` | 6 | Guitar, from the front left |

For example, `01 02 01` shows the keys from above (2B), and `01 03` the drum kit from the front (3A).

##### Subject views

A subject view has the device cam focus on a specified instrument, from the direction that shows it best.
Melodic and percussion instruments have separate groups, and percussion is named by instrument:

| Bytes | Targets |
|---|---|
| `02 xx ii?` | An instrument drawn the way General MIDI program `xx` (`00`–`7F`, programs 1–128) is drawn |
| `03 00` | The drum set on stage now |
| `03 pp` | Percussion instrument `pp` (see [Percussion instruments](#percussion-instruments)) |

`ii` picks which instance, 0-based, in the order the band places them, as for instrument messages; without it, the first.
If nothing on stage matches, the view doesn't change.

A melodic subject matches by how the instrument is drawn, so it also finds instruments that other programs, or other banks' voices, draw the same way, and `ii` counts all of them.
For example, `02 00 01` films the second instrument drawn as an Acoustic Grand Piano, `03 00` the drum set, and `03 38` the cowbell.

###### Percussion instruments

A percussion instrument's value is its note in the standard kits' drum map (General MIDI, extended by GS and XG), the lowest where it plays several, whichever kit actually plays it.
Instruments that no standard kit plays have values from `01`–`1A`, below the drum map.
Values not listed are _reserved_, including an instrument's other notes.

| `pp` | Instrument | Standard-kit notes |
|---|---|---|
| `01` | Timpani | _(orchestra kit only)_ |
| `02` | Applause choir | _(orchestra and SFX kits only)_ |
| `03` | Helicopter | _(SFX kit only)_ |
| `04` | Reverse cymbal | _(electronic kit only)_ |
| `1B` | High Q | 27 |
| `1C` | Slap | 28 |
| `1D` | Turntable | 29–30 |
| `1F` | Sticks | 31 |
| `20` | Square click | 32 |
| `21` | Metronome | 33–34 |
| `27` | Hand clap | 39 |
| `36` | Tambourine | 54 |
| `38` | Cowbell | 56 |
| `3C` | Bongos | 60–61 |
| `3E` | Congas | 62–64 |
| `41` | Timbales | 65–66 |
| `43` | Agogo | 67–68 |
| `45` | Cabasa | 69 |
| `46` | Maracas | 70 |
| `47` | Whistle | 71–72 |
| `49` | Guiro | 73–74 |
| `4B` | Claves | 75 |
| `4C` | Woodblock | 76–77 |
| `4E` | Cuica | 78–79 |
| `50` | Triangle | 80–81 |
| `52` | Shaker | 82 |
| `53` | Jingle bell | 83 |
| `55` | Castanets | 85 |
| `56` | Surdo | 86–87 |

For example, the SFX kit plays High Q on note 39, but it is still targeted as `03 1B`.

#### `01` Move camera

Sets one camera parameter directly. The first byte selects the parameter. The next five bytes are its value as a signed float (see [Encoding 32-bit floats](#encoding-32-bit-floats)).

| First byte | Parameter | Example (`= 1.0f`) |
|---|---|---|
| `00` | x | `00 03 7C 00 00 00` |
| `01` | y | `01 03 7C 00 00 00` |
| `02` | z | `02 03 7C 00 00 00` |
| `03` | Pitch | `03 03 7C 00 00 00` |
| `04` | Yaw | `04 03 7C 00 00 00` |
| `05` | Roll | `05 03 7C 00 00 00` |

#### `02` Camera pan speed

Range from slowest pan speed to fastest, as defined by the code.
`00` (0%) cuts instantly to new angles; `7F` (100%) pans as slow as possible to them.

#### `03` Camera zoom

The first byte picks a lens and the second byte sets how far to zoom.
A separate lens enum gives more precision than spreading every zoom level across 0–127, and leaves room for more lenses later.
A second byte of `00` always means no zoom, return to normal.

| Bytes | Effect |
|---|---|
| `00 00` | Reset zoom to normal/default |
| `00 01`–`00 7F` | Wide lens, by percentage |
| `01 00` | Reset zoom to normal/default |
| `01 01`–`01 7F` | Long lens, by percentage |
| `02`–`7F` | _Reserved_ |

### Instrument (`02`)

Instrument messages identify their instrument with these bytes:

| Byte | Meaning |
|---|---|
| `cc` | Port + Channel: `00`–`7F` |
| `pp` | Program: `00`–`7F` (General MIDI programs 1–128) |
| `xx` | The program whose instrument is drawn, for example: `00` is a Grand Piano, `08` a Celesta |
| `ii` | Which instance, 0-based, when several instruments of the same kind are on stage, in the order the band places them (the arranger's numbering). |

A byte marked `?` in a payload is optional: the payload's length shows whether it is there.
When `ii` is omitted, the message applies to every instance.

| Value | Message type | Payload |
|---|---|---|
| `00` | Instrument display | Tuple(Simple, Simple, Simple?, Enum) |
| `01` | Instrument visualisation | Tuple(Simple, Simple, Simple) |
| `02` | Instrument position | Tuple(Simple, Simple?, Enum, Float) |
| `03` | Instrument scale | Tuple(Simple, Simple?, Float) |

#### `00` Instrument display

`cc pp ss` shows or hides an instrument; `cc pp ii ss` shows or hides one instance of it.

| `ss` | Effect |
|---|---|
| `00` | Normal |
| `01` | Hidden |
| `02`–`7F` | _Reserved_ |

For example, `03 30 01` hides the String Ensemble 1 (program 49) on channel 4.

#### `01` Instrument visualisation

`cc pp yy` draws the instrument at `cc pp` as program `yy`'s instrument. It still sounds as before.

For example, `02 08 02` draws the Celesta (program 9) on channel 3 as an Electric Grand Piano (program 3). It still sounds like a Celesta.

#### `02` Instrument position

`xx tt …` sets one transform parameter of every instrument drawn as program `xx`; `xx ii tt …` sets it for one instance.
`tt` selects the parameter, and the five bytes after it are its value as a signed float (see [Encoding 32-bit floats](#encoding-32-bit-floats)).
Values are absolute stage coordinates; parameters that aren't set keep their current value.

| `tt` | Parameter | Example (`xx` = `00`, `= 1.0f`) |
|---|---|---|
| `00` | x | `00 00 03 7C 00 00 00` |
| `01` | y | `00 01 03 7C 00 00 00` |
| `02` | z | `00 02 03 7C 00 00 00` |
| `03` | Pitch | `00 03 03 7C 00 00 00` |
| `04` | Yaw | `00 04 03 7C 00 00 00` |
| `05` | Roll | `00 05 03 7C 00 00 00` |
| `06`–`7F` | _Reserved_ | |

For example, `00 02 00 03 7C 00 00 00` moves the third piano to x = 1.0.

#### `03` Instrument scale

`xx …` scales every instrument drawn as program `xx`; `xx ii …` scales one instance.
The final five bytes after it are its value as a float where the sign is ignored (see [Encoding 32-bit floats](#encoding-32-bit-floats)).

For example, `08 03 78 00 00 00` draws every Celesta at about half size, `00 01 03 7C 00 00 00` restores the second piano to full size, and `00 00 04 00 00 00 00` scales the first piano to twice the original size.
