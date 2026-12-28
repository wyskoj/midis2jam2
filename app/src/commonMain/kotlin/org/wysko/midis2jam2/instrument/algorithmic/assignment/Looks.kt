/*
 * Copyright (C) 2026 Jacob Wysko
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see https://www.gnu.org/licenses/.
 */

package org.wysko.midis2jam2.instrument.algorithmic.assignment

import org.wysko.kmidi.midi.analysis.Polyphony
import org.wysko.kmidi.midi.event.MidiEvent
import org.wysko.kmidi.midi.event.NoteEvent
import org.wysko.midis2jam2.instrument.Instrument
import org.wysko.midis2jam2.instrument.algorithmic.assignment.LookGroup.Brass
import org.wysko.midis2jam2.instrument.algorithmic.assignment.LookGroup.Choirs
import org.wysko.midis2jam2.instrument.algorithmic.assignment.LookGroup.GuitarsAndBasses
import org.wysko.midis2jam2.instrument.algorithmic.assignment.LookGroup.Keyboards
import org.wysko.midis2jam2.instrument.algorithmic.assignment.LookGroup.MalletsAndBells
import org.wysko.midis2jam2.instrument.algorithmic.assignment.LookGroup.Percussion
import org.wysko.midis2jam2.instrument.algorithmic.assignment.LookGroup.SoundEffects
import org.wysko.midis2jam2.instrument.algorithmic.assignment.LookGroup.Strings
import org.wysko.midis2jam2.instrument.algorithmic.assignment.LookGroup.Synths
import org.wysko.midis2jam2.instrument.algorithmic.assignment.LookGroup.Winds
import org.wysko.midis2jam2.instrument.family.animusic.SpaceLaser
import org.wysko.midis2jam2.instrument.family.animusic.SpaceLaserType
import org.wysko.midis2jam2.instrument.family.brass.FrenchHorn
import org.wysko.midis2jam2.instrument.family.brass.StageHorns
import org.wysko.midis2jam2.instrument.family.brass.StageHornsType
import org.wysko.midis2jam2.instrument.family.brass.Trombone
import org.wysko.midis2jam2.instrument.family.brass.Trumpet
import org.wysko.midis2jam2.instrument.family.brass.TrumpetType
import org.wysko.midis2jam2.instrument.family.brass.Tuba
import org.wysko.midis2jam2.instrument.family.chromaticpercussion.Kalimba
import org.wysko.midis2jam2.instrument.family.chromaticpercussion.Mallets
import org.wysko.midis2jam2.instrument.family.chromaticpercussion.Mallets.MalletType
import org.wysko.midis2jam2.instrument.family.chromaticpercussion.MusicBox
import org.wysko.midis2jam2.instrument.family.chromaticpercussion.TinkleBell
import org.wysko.midis2jam2.instrument.family.chromaticpercussion.TubularBells
import org.wysko.midis2jam2.instrument.family.ensemble.ApplauseChoir
import org.wysko.midis2jam2.instrument.family.ensemble.PizzicatoStrings
import org.wysko.midis2jam2.instrument.family.ensemble.StageChoir
import org.wysko.midis2jam2.instrument.family.ensemble.StageStrings
import org.wysko.midis2jam2.instrument.family.ensemble.StageStrings.StageStringBehavior
import org.wysko.midis2jam2.instrument.family.ensemble.StageStrings.StageStringsType
import org.wysko.midis2jam2.instrument.family.ensemble.Timpani
import org.wysko.midis2jam2.instrument.family.ethnic.BagPipe
import org.wysko.midis2jam2.instrument.family.guitar.Banjo
import org.wysko.midis2jam2.instrument.family.guitar.BassGuitar
import org.wysko.midis2jam2.instrument.family.guitar.BassGuitar.BassGuitarType
import org.wysko.midis2jam2.instrument.family.guitar.Guitar
import org.wysko.midis2jam2.instrument.family.guitar.Guitar.GuitarType
import org.wysko.midis2jam2.instrument.family.guitar.Shamisen
import org.wysko.midis2jam2.instrument.family.organ.Accordion
import org.wysko.midis2jam2.instrument.family.organ.Harmonica
import org.wysko.midis2jam2.instrument.family.percussive.Agogos
import org.wysko.midis2jam2.instrument.family.percussive.MelodicTom
import org.wysko.midis2jam2.instrument.family.percussive.SteelDrums
import org.wysko.midis2jam2.instrument.family.percussive.SynthDrum
import org.wysko.midis2jam2.instrument.family.percussive.TaikoDrum
import org.wysko.midis2jam2.instrument.family.percussive.Woodblocks
import org.wysko.midis2jam2.instrument.family.piano.FifthsKeyboard
import org.wysko.midis2jam2.instrument.family.piano.Keyboard
import org.wysko.midis2jam2.instrument.family.pipe.BlownBottle
import org.wysko.midis2jam2.instrument.family.pipe.Flute
import org.wysko.midis2jam2.instrument.family.pipe.Ocarina
import org.wysko.midis2jam2.instrument.family.pipe.PanFlute
import org.wysko.midis2jam2.instrument.family.pipe.Piccolo
import org.wysko.midis2jam2.instrument.family.pipe.Recorder
import org.wysko.midis2jam2.instrument.family.pipe.Whistles
import org.wysko.midis2jam2.instrument.family.reed.Bassoon
import org.wysko.midis2jam2.instrument.family.reed.Clarinet
import org.wysko.midis2jam2.instrument.family.reed.Oboe
import org.wysko.midis2jam2.instrument.family.reed.sax.AltoSax
import org.wysko.midis2jam2.instrument.family.reed.sax.BaritoneSax
import org.wysko.midis2jam2.instrument.family.reed.sax.SopranoSax
import org.wysko.midis2jam2.instrument.family.reed.sax.TenorSax
import org.wysko.midis2jam2.instrument.family.soundeffects.BirdTweet
import org.wysko.midis2jam2.instrument.family.soundeffects.Gunshot
import org.wysko.midis2jam2.instrument.family.soundeffects.Helicopter
import org.wysko.midis2jam2.instrument.family.soundeffects.ReverseCymbal
import org.wysko.midis2jam2.instrument.family.soundeffects.TelephoneRing
import org.wysko.midis2jam2.instrument.family.strings.AcousticBass
import org.wysko.midis2jam2.instrument.family.strings.AcousticBass.PlayingStyle
import org.wysko.midis2jam2.instrument.family.strings.Cello
import org.wysko.midis2jam2.instrument.family.strings.Fiddle
import org.wysko.midis2jam2.instrument.family.strings.Harp
import org.wysko.midis2jam2.instrument.family.strings.Viola
import org.wysko.midis2jam2.instrument.family.strings.Violin
import org.wysko.midis2jam2.manager.PerformanceManager

/**
 * How a voice appears on stage: a named way of building an instrument from a channel's events.
 *
 * The voice catalogues (`sharedAssets/voices`) refer to looks by [id]. Looks are equal when their ids are, so voices
 * that share a look share an instrument.
 *
 * @property name What the instrument picker calls it.
 * @property group Where the instrument picker lists it, or `null` for [Looks.NONE], which isn't an instrument.
 */
class Look(
    val id: String,
    val name: String,
    val group: LookGroup?,
    private val builder: (PerformanceManager, List<MidiEvent>) -> Instrument?,
) {

    /** Builds the instrument for [events], or `null` if this look puts nothing on stage. */
    fun build(context: PerformanceManager, events: List<MidiEvent>): Instrument? = builder(context, events)

    override fun equals(other: Any?): Boolean = other is Look && other.id == id

    override fun hashCode(): Int = id.hashCode()

    override fun toString(): String = id
}

/** The groups the instrument picker sorts looks into, in the order it lists them. */
enum class LookGroup(val title: String) {
    Keyboards("Keyboards"),
    Synths("Synths"),
    MalletsAndBells("Mallets and bells"),
    GuitarsAndBasses("Guitars and basses"),
    Strings("Strings"),
    Choirs("Choirs"),
    Brass("Brass"),
    Winds("Winds"),
    Percussion("Percussion"),
    SoundEffects("Sound effects"),
}

/**
 * Every [Look] a voice catalogue can name, or a user can choose for a voice.
 *
 * To give a voice its own appearance, add a look here and name it in the catalogue. Users' settings refer to looks by
 * their ids too, so renaming one loses the choices made with it.
 */
object Looks {

    /** The id a catalogue uses for a voice that should put nothing on stage, rather than fall back. */
    const val NONE: String = "None"

    /** The most notes a space laser plays at once. A part with more is played on a keyboard instead. */
    const val MOST_LASER_NOTES: Int = 4

    /** The looks that are a space laser, unless the part plays more than [MOST_LASER_NOTES] at once. */
    val LASERS: Set<String> = setOf("Lead.Square", "Lead.Saw")

    val byId: Map<String, Look> = listOf(
        Look(NONE, "Nothing", null) { _, _ -> null },

        // Keyboards
        Look("Keyboard.Piano", "Grand piano", Keyboards) { c, e -> Keyboard(c, e) },
        Look("Keyboard.BrightAcoustic", "Bright piano", Keyboards) { c, e ->
            Keyboard(c, e, Keyboard.Variant.BrightAcoustic)
        },
        Look("Keyboard.ElectricGrand", "Electric grand", Keyboards) { c, e ->
            Keyboard(c, e, Keyboard.Variant.ElectricGrand)
        },
        Look("Keyboard.HonkyTonk", "Honky-tonk piano", Keyboards) { c, e ->
            Keyboard(c, e, Keyboard.Variant.HonkyTonk)
        },
        Look("Keyboard.Electric1", "Electric piano 1", Keyboards) { c, e ->
            Keyboard(c, e, Keyboard.Variant.Electric1)
        },
        Look("Keyboard.Electric2", "Electric piano 2", Keyboards) { c, e ->
            Keyboard(c, e, Keyboard.Variant.Electric2)
        },
        Look("Keyboard.Harpsichord", "Harpsichord", Keyboards) { c, e -> Keyboard(c, e, Keyboard.Variant.Harpsichord) },
        Look("Keyboard.Clavichord", "Clavichord", Keyboards) { c, e -> Keyboard(c, e, Keyboard.Variant.Clavichord) },
        Look("Keyboard.Celesta", "Celesta", Keyboards) { c, e -> Keyboard(c, e, Keyboard.Variant.Celesta) },
        Look("Keyboard.Wood", "Organ", Keyboards) { c, e -> Keyboard(c, e, Keyboard.Variant.Wood) },
        Look("Accordion", "Accordion", Keyboards) { c, e -> Accordion(c, e, Accordion.Type.Accordion) },
        Look("Accordion.Bandoneon", "Bandoneon", Keyboards) { c, e -> Accordion(c, e, Accordion.Type.Bandoneon) },

        // Synths
        Look("Keyboard.Square", "Square keyboard", Synths) { c, e -> Keyboard(c, e, Keyboard.Variant.Square) },
        Look("Keyboard.Saw", "Saw keyboard", Synths) { c, e -> Keyboard(c, e, Keyboard.Variant.Saw) },
        Look("Lead.Square", "Space laser (square)", Synths) { c, e ->
            if (Polyphony.calculateMaximumPolyphony(e.filterIsInstance<NoteEvent>()) > MOST_LASER_NOTES) {
                Keyboard(c, e, Keyboard.Variant.Square)
            } else {
                SpaceLaser(c, e, SpaceLaserType.Square)
            }
        },
        Look("Lead.Saw", "Space laser (saw)", Synths) { c, e ->
            if (Polyphony.calculateMaximumPolyphony(e.filterIsInstance<NoteEvent>()) > MOST_LASER_NOTES) {
                Keyboard(c, e, Keyboard.Variant.Saw)
            } else {
                SpaceLaser(c, e, SpaceLaserType.Saw)
            }
        },
        Look("Keyboard.Synth", "Synth keyboard", Synths) { c, e -> Keyboard(c, e, Keyboard.Variant.Synth) },
        Look("FifthsKeyboard", "Fifths keyboard", Synths) { c, e -> FifthsKeyboard(c, e, Keyboard.Variant.Synth) },
        Look("Keyboard.Chiff", "Chiff keyboard", Synths) { c, e -> Keyboard(c, e, Keyboard.Variant.Chiff) },
        Look("Keyboard.Charang", "Charang keyboard", Synths) { c, e -> Keyboard(c, e, Keyboard.Variant.Charang) },
        Look("Keyboard.BassAndLead", "Bass and lead keyboard", Synths) { c, e ->
            Keyboard(c, e, Keyboard.Variant.BassAndLead)
        },
        Look("Keyboard.NewAge", "New age keyboard", Synths) { c, e -> Keyboard(c, e, Keyboard.Variant.NewAge) },
        Look("Keyboard.Warm", "Warm keyboard", Synths) { c, e -> Keyboard(c, e, Keyboard.Variant.Warm) },
        Look("Keyboard.Polysynth", "Polysynth keyboard", Synths) { c, e -> Keyboard(c, e, Keyboard.Variant.Polysynth) },
        Look("Keyboard.Choir", "Choir keyboard", Synths) { c, e -> Keyboard(c, e, Keyboard.Variant.Choir) },
        Look("Keyboard.Metallic", "Metallic keyboard", Synths) { c, e -> Keyboard(c, e, Keyboard.Variant.Metallic) },
        Look("Keyboard.Sweep", "Sweep keyboard", Synths) { c, e -> Keyboard(c, e, Keyboard.Variant.Sweep) },
        Look("Keyboard.Atmosphere", "Atmosphere keyboard", Synths) { c, e ->
            Keyboard(c, e, Keyboard.Variant.Atmosphere)
        },
        Look("Keyboard.Echoes", "Echoes keyboard", Synths) { c, e -> Keyboard(c, e, Keyboard.Variant.Echoes) },

        // Mallets and bells
        Look("Mallets.Glockenspiel", "Glockenspiel", MalletsAndBells) { c, e ->
            Mallets(c, e, MalletType.Glockenspiel)
        },
        Look("MusicBox", "Music box", MalletsAndBells) { c, e -> MusicBox(c, e) },
        Look("Mallets.Vibraphone", "Vibraphone", MalletsAndBells) { c, e -> Mallets(c, e, MalletType.Vibraphone) },
        Look("Mallets.Marimba", "Marimba", MalletsAndBells) { c, e -> Mallets(c, e, MalletType.Marimba) },
        Look("Mallets.Xylophone", "Xylophone", MalletsAndBells) { c, e -> Mallets(c, e, MalletType.Xylophone) },
        Look("TubularBells", "Tubular bells", MalletsAndBells) { c, e -> TubularBells(c, e) },
        Look("Kalimba", "Kalimba", MalletsAndBells) { c, e -> Kalimba(c, e) },
        Look("TinkleBell", "Tinkle bell", MalletsAndBells) { c, e -> TinkleBell(c, e) },

        // Guitars and basses
        Look("Guitar.Acoustic", "Acoustic guitar", GuitarsAndBasses) { c, e -> Guitar(c, e, GuitarType.Acoustic) },
        Look("Guitar.Jazz", "Jazz guitar", GuitarsAndBasses) { c, e -> Guitar(c, e, GuitarType.Jazz) },
        Look("Guitar.Clean", "Clean guitar", GuitarsAndBasses) { c, e -> Guitar(c, e, GuitarType.Clean) },
        Look("Guitar.Muted", "Muted guitar", GuitarsAndBasses) { c, e -> Guitar(c, e, GuitarType.Muted) },
        Look("Guitar.Overdriven", "Overdriven guitar", GuitarsAndBasses) { c, e ->
            Guitar(c, e, GuitarType.Overdriven)
        },
        Look("Guitar.Distortion", "Distortion guitar", GuitarsAndBasses) { c, e ->
            Guitar(c, e, GuitarType.Distortion)
        },
        Look("Guitar.Harmonics", "Harmonics guitar", GuitarsAndBasses) { c, e -> Guitar(c, e, GuitarType.Harmonics) },
        Look("BassGuitar.Standard", "Bass guitar", GuitarsAndBasses) { c, e ->
            BassGuitar(c, e, BassGuitarType.Standard)
        },
        Look("BassGuitar.Fretless", "Fretless bass", GuitarsAndBasses) { c, e ->
            BassGuitar(c, e, BassGuitarType.Fretless)
        },
        Look("BassGuitar.Synth1", "Synth bass 1", GuitarsAndBasses) { c, e -> BassGuitar(c, e, BassGuitarType.Synth1) },
        Look("BassGuitar.Synth2", "Synth bass 2", GuitarsAndBasses) { c, e -> BassGuitar(c, e, BassGuitarType.Synth2) },
        Look("Banjo", "Banjo", GuitarsAndBasses) { c, e -> Banjo(c, e) },
        Look("Shamisen", "Shamisen", GuitarsAndBasses) { c, e -> Shamisen(c, e) },

        // Strings
        Look("Violin", "Violin", Strings) { c, e -> Violin(c, e) },
        Look("Viola", "Viola", Strings) { c, e -> Viola(c, e) },
        Look("Cello", "Cello", Strings) { c, e -> Cello(c, e) },
        Look("AcousticBass.Arco", "Double bass (bowed)", Strings) { c, e -> AcousticBass(c, e, PlayingStyle.ARCO) },
        Look("AcousticBass.Pizzicato", "Double bass (plucked)", Strings) { c, e ->
            AcousticBass(c, e, PlayingStyle.PIZZICATO)
        },
        Look("Fiddle", "Fiddle", Strings) { c, e -> Fiddle(c, e) },
        Look("Harp", "Harp", Strings) { c, e -> Harp(c, e) },
        Look("PizzicatoStrings", "Pizzicato strings", Strings) { c, e -> PizzicatoStrings(c, e) },
        Look("StageStrings.Ensemble1", "String ensemble 1", Strings) { c, e ->
            StageStrings(c, e, StageStringsType.StringEnsemble1, StageStringBehavior.Normal)
        },
        Look("StageStrings.Ensemble2", "String ensemble 2", Strings) { c, e ->
            StageStrings(c, e, StageStringsType.StringEnsemble2, StageStringBehavior.Normal)
        },
        Look("StageStrings.Synth1", "Synth strings 1", Strings) { c, e ->
            StageStrings(c, e, StageStringsType.SynthStrings1, StageStringBehavior.Normal)
        },
        Look("StageStrings.Synth2", "Synth strings 2", Strings) { c, e ->
            StageStrings(c, e, StageStringsType.SynthStrings2, StageStringBehavior.Normal)
        },
        Look("StageStrings.Tremolo", "Tremolo strings", Strings) { c, e ->
            StageStrings(c, e, StageStringsType.StringEnsemble1, StageStringBehavior.Tremolo)
        },
        Look("StageStrings.BowedSynth", "Bowed synth strings", Strings) { c, e ->
            StageStrings(c, e, StageStringsType.BowedSynth, StageStringBehavior.Normal)
        },

        // Choirs
        Look("StageChoir.ChoirAahs", "Choir aahs", Choirs) { c, e -> StageChoir(c, e, StageChoir.ChoirType.ChoirAahs) },
        Look("StageChoir.VoiceOohs", "Voice oohs", Choirs) { c, e -> StageChoir(c, e, StageChoir.ChoirType.VoiceOohs) },
        Look("StageChoir.SynthVoice", "Synth voice", Choirs) { c, e ->
            StageChoir(c, e, StageChoir.ChoirType.SynthVoice)
        },
        Look("StageChoir.VoiceSynth", "Voice synth", Choirs) { c, e ->
            StageChoir(c, e, StageChoir.ChoirType.VoiceSynth)
        },
        Look("StageChoir.HaloSynth", "Halo choir", Choirs) { c, e -> StageChoir(c, e, StageChoir.ChoirType.HaloSynth) },
        Look("StageChoir.GoblinSynth", "Goblin choir", Choirs) { c, e ->
            StageChoir(c, e, StageChoir.ChoirType.GoblinSynth)
        },
        Look("ApplauseChoir", "Applause", Choirs) { c, e -> ApplauseChoir(c, e) },

        // Brass
        Look("Trumpet", "Trumpet", Brass) { c, e -> Trumpet(c, e, TrumpetType.Normal) },
        Look("Trumpet.Muted", "Muted trumpet", Brass) { c, e -> Trumpet(c, e, TrumpetType.Muted) },
        Look("Trombone", "Trombone", Brass) { c, e -> Trombone(c, e) },
        Look("Tuba", "Tuba", Brass) { c, e -> Tuba(c, e) },
        Look("FrenchHorn", "French horn", Brass) { c, e -> FrenchHorn(c, e) },
        Look("StageHorns.BrassSection", "Brass section", Brass) { c, e ->
            StageHorns(c, e, StageHornsType.BrassSection)
        },
        Look("StageHorns.SynthBrass1", "Synth brass 1", Brass) { c, e -> StageHorns(c, e, StageHornsType.SynthBrass1) },
        Look("StageHorns.SynthBrass2", "Synth brass 2", Brass) { c, e -> StageHorns(c, e, StageHornsType.SynthBrass2) },

        // Winds
        Look("SopranoSax", "Soprano sax", Winds) { c, e -> SopranoSax(c, e) },
        Look("AltoSax", "Alto sax", Winds) { c, e -> AltoSax(c, e) },
        Look("TenorSax", "Tenor sax", Winds) { c, e -> TenorSax(c, e) },
        Look("BaritoneSax", "Baritone sax", Winds) { c, e -> BaritoneSax(c, e) },
        Look("Oboe", "Oboe", Winds) { c, e -> Oboe(c, e) },
        Look("Clarinet", "Clarinet", Winds) { c, e -> Clarinet(c, e) },
        Look("Bassoon", "Bassoon", Winds) { c, e -> Bassoon(c, e) },
        Look("Flute", "Flute", Winds) { c, e -> Flute(c, e) },
        Look("Piccolo", "Piccolo", Winds) { c, e -> Piccolo(c, e) },
        Look("Recorder", "Recorder", Winds) { c, e -> Recorder(c, e) },
        Look("PanFlute.Wood", "Pan flute", Winds) { c, e -> PanFlute(c, e, PanFlute.PipeSkin.WOOD) },
        Look("PanFlute.Gold", "Gold pan flute", Winds) { c, e -> PanFlute(c, e, PanFlute.PipeSkin.GOLD) },
        Look("Ocarina", "Ocarina", Winds) { c, e -> Ocarina(c, e) },
        Look("Whistles", "Whistles", Winds) { c, e -> Whistles(c, e) },
        Look("BlownBottle", "Blown bottles", Winds) { c, e -> BlownBottle(c, e) },
        Look("Harmonica", "Harmonica", Winds) { c, e -> Harmonica(c, e) },
        Look("BagPipe", "Bagpipes", Winds) { c, e -> BagPipe(c, e) },

        // Percussion
        Look("Timpani", "Timpani", Percussion) { c, e -> Timpani(c, e) },
        Look("MelodicTom", "Melodic toms", Percussion) { c, e -> MelodicTom(c, e) },
        Look("SynthDrum", "Synth drums", Percussion) { c, e -> SynthDrum(c, e) },
        Look("TaikoDrum", "Taiko drum", Percussion) { c, e -> TaikoDrum(c, e) },
        Look("SteelDrums", "Steel drums", Percussion) { c, e -> SteelDrums(c, e) },
        Look("Agogos", "Agogos", Percussion) { c, e -> Agogos(c, e) },
        Look("Woodblocks", "Woodblocks", Percussion) { c, e -> Woodblocks(c, e) },
        Look("ReverseCymbal", "Reverse cymbal", Percussion) { c, e -> ReverseCymbal(c, e) },

        // Sound effects
        Look("BirdTweet", "Bird", SoundEffects) { c, e -> BirdTweet(c, e) },
        Look("TelephoneRing", "Telephone", SoundEffects) { c, e -> TelephoneRing(c, e) },
        Look("Helicopter", "Helicopter", SoundEffects) { c, e -> Helicopter(c, e) },
        Look("Gunshot", "Pistol", SoundEffects) { c, e -> Gunshot(c, e) },
    ).associateBy { it.id }

    /** The look called [id], or `null` if there isn't one. */
    operator fun get(id: String): Look? = byId[id]
}
