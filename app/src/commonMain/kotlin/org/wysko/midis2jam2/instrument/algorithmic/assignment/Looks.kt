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

import midis2jam2.app.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.wysko.kmidi.midi.analysis.Polyphony
import org.wysko.kmidi.midi.event.MidiEvent
import org.wysko.kmidi.midi.event.NoteEvent
import org.wysko.midis2jam2.instrument.Instrument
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
 */
class Look(
    val id: String,
    /** What the look is called in menus and options, and what the instruments it builds are called. */
    val name: StringResource,
    private val builder: (PerformanceManager, List<MidiEvent>) -> Instrument?,
) {

    /** Builds the instrument for [events], or `null` if this look puts nothing on stage. */
    fun build(context: PerformanceManager, events: List<MidiEvent>): Instrument? =
        builder(context, events)?.also { it.name = name }

    override fun equals(other: Any?): Boolean = other is Look && other.id == id

    override fun hashCode(): Int = id.hashCode()

    override fun toString(): String = id
}

/**
 * Every [Look] a voice catalogue can name.
 *
 * To give a voice its own appearance, add a look here and name it in the catalogue.
 */
object Looks {

    /** The id a catalogue uses for a voice that should put nothing on stage, rather than fall back. */
    const val NONE: String = "None"

    val byId: Map<String, Look> = listOf(
        Look(NONE, Res.string.instrument_none) { _, _ -> null },

        // Piano
        Look("Keyboard.Piano", Res.string.instrument_keyboard_piano) { c, e -> Keyboard(c, e) },
        Look("Keyboard.BrightAcoustic", Res.string.instrument_keyboard_bright_acoustic) { c, e -> Keyboard(c, e, Keyboard.Variant.BrightAcoustic) },
        Look("Keyboard.ElectricGrand", Res.string.instrument_keyboard_electric_grand) { c, e -> Keyboard(c, e, Keyboard.Variant.ElectricGrand) },
        Look("Keyboard.HonkyTonk", Res.string.instrument_keyboard_honky_tonk) { c, e -> Keyboard(c, e, Keyboard.Variant.HonkyTonk) },
        Look("Keyboard.Electric1", Res.string.instrument_keyboard_electric1) { c, e -> Keyboard(c, e, Keyboard.Variant.Electric1) },
        Look("Keyboard.Electric2", Res.string.instrument_keyboard_electric2) { c, e -> Keyboard(c, e, Keyboard.Variant.Electric2) },
        Look("Keyboard.Harpsichord", Res.string.instrument_keyboard_harpsichord) { c, e -> Keyboard(c, e, Keyboard.Variant.Harpsichord) },
        Look("Keyboard.Clavichord", Res.string.instrument_keyboard_clavichord) { c, e -> Keyboard(c, e, Keyboard.Variant.Clavichord) },

        // Chromatic percussion
        Look("Keyboard.Celesta", Res.string.instrument_keyboard_celesta) { c, e -> Keyboard(c, e, Keyboard.Variant.Celesta) },
        Look("Mallets.Glockenspiel", Res.string.instrument_mallets_glockenspiel) { c, e -> Mallets(c, e, MalletType.Glockenspiel) },
        Look("MusicBox", Res.string.instrument_music_box) { c, e -> MusicBox(c, e) },
        Look("Mallets.Vibraphone", Res.string.instrument_mallets_vibraphone) { c, e -> Mallets(c, e, MalletType.Vibraphone) },
        Look("Mallets.Marimba", Res.string.instrument_mallets_marimba) { c, e -> Mallets(c, e, MalletType.Marimba) },
        Look("Mallets.Xylophone", Res.string.instrument_mallets_xylophone) { c, e -> Mallets(c, e, MalletType.Xylophone) },
        Look("TubularBells", Res.string.instrument_tubular_bells) { c, e -> TubularBells(c, e) },

        // Organ
        Look("Keyboard.Wood", Res.string.instrument_keyboard_wood) { c, e -> Keyboard(c, e, Keyboard.Variant.Wood) },
        Look("Accordion", Res.string.instrument_accordion) { c, e -> Accordion(c, e, Accordion.Type.Accordion) },
        Look("Harmonica", Res.string.instrument_harmonica) { c, e -> Harmonica(c, e) },
        Look("Accordion.Bandoneon", Res.string.instrument_accordion_bandoneon) { c, e -> Accordion(c, e, Accordion.Type.Bandoneon) },

        // Guitar
        Look("Guitar.Acoustic", Res.string.instrument_guitar_acoustic) { c, e -> Guitar(c, e, GuitarType.Acoustic) },
        Look("Guitar.Jazz", Res.string.instrument_guitar_jazz) { c, e -> Guitar(c, e, GuitarType.Jazz) },
        Look("Guitar.Clean", Res.string.instrument_guitar_clean) { c, e -> Guitar(c, e, GuitarType.Clean) },
        Look("Guitar.Muted", Res.string.instrument_guitar_muted) { c, e -> Guitar(c, e, GuitarType.Muted) },
        Look("Guitar.Overdriven", Res.string.instrument_guitar_overdriven) { c, e -> Guitar(c, e, GuitarType.Overdriven) },
        Look("Guitar.Distortion", Res.string.instrument_guitar_distortion) { c, e -> Guitar(c, e, GuitarType.Distortion) },
        Look("Guitar.Harmonics", Res.string.instrument_guitar_harmonics) { c, e -> Guitar(c, e, GuitarType.Harmonics) },

        // Bass
        Look("AcousticBass.Pizzicato", Res.string.instrument_acoustic_bass_pizzicato) { c, e -> AcousticBass(c, e, PlayingStyle.PIZZICATO) },
        Look("BassGuitar.Standard", Res.string.instrument_bass_guitar_standard) { c, e -> BassGuitar(c, e, BassGuitarType.Standard) },
        Look("BassGuitar.Fretless", Res.string.instrument_bass_guitar_fretless) { c, e -> BassGuitar(c, e, BassGuitarType.Fretless) },
        Look("BassGuitar.Synth1", Res.string.instrument_bass_guitar_synth1) { c, e -> BassGuitar(c, e, BassGuitarType.Synth1) },
        Look("BassGuitar.Synth2", Res.string.instrument_bass_guitar_synth2) { c, e -> BassGuitar(c, e, BassGuitarType.Synth2) },

        // Strings
        Look("Violin", Res.string.instrument_violin) { c, e -> Violin(c, e) },
        Look("Viola", Res.string.instrument_viola) { c, e -> Viola(c, e) },
        Look("Cello", Res.string.instrument_cello) { c, e -> Cello(c, e) },
        Look("AcousticBass.Arco", Res.string.instrument_acoustic_bass_arco) { c, e -> AcousticBass(c, e, PlayingStyle.ARCO) },
        Look("StageStrings.Tremolo", Res.string.instrument_stage_strings_tremolo) { c, e ->
            StageStrings(c, e, StageStringsType.StringEnsemble1, StageStringBehavior.Tremolo)
        },
        Look("PizzicatoStrings", Res.string.instrument_pizzicato_strings) { c, e -> PizzicatoStrings(c, e) },
        Look("Harp", Res.string.instrument_harp) { c, e -> Harp(c, e) },
        Look("Timpani", Res.string.instrument_timpani) { c, e -> Timpani(c, e) },

        // Ensemble
        Look("StageStrings.Ensemble1", Res.string.instrument_stage_strings_ensemble1) { c, e ->
            StageStrings(c, e, StageStringsType.StringEnsemble1, StageStringBehavior.Normal)
        },
        Look("StageStrings.Ensemble2", Res.string.instrument_stage_strings_ensemble2) { c, e ->
            StageStrings(c, e, StageStringsType.StringEnsemble2, StageStringBehavior.Normal)
        },
        Look("StageStrings.Synth1", Res.string.instrument_stage_strings_synth1) { c, e ->
            StageStrings(c, e, StageStringsType.SynthStrings1, StageStringBehavior.Normal)
        },
        Look("StageStrings.Synth2", Res.string.instrument_stage_strings_synth2) { c, e ->
            StageStrings(c, e, StageStringsType.SynthStrings2, StageStringBehavior.Normal)
        },
        Look("StageChoir.ChoirAahs", Res.string.instrument_stage_choir_choir_aahs) { c, e -> StageChoir(c, e, StageChoir.ChoirType.ChoirAahs) },
        Look("StageChoir.VoiceOohs", Res.string.instrument_stage_choir_voice_oohs) { c, e -> StageChoir(c, e, StageChoir.ChoirType.VoiceOohs) },
        Look("StageChoir.SynthVoice", Res.string.instrument_stage_choir_synth_voice) { c, e -> StageChoir(c, e, StageChoir.ChoirType.SynthVoice) },

        // Brass
        Look("Trumpet", Res.string.instrument_trumpet) { c, e -> Trumpet(c, e, TrumpetType.Normal) },
        Look("Trombone", Res.string.instrument_trombone) { c, e -> Trombone(c, e) },
        Look("Tuba", Res.string.instrument_tuba) { c, e -> Tuba(c, e) },
        Look("Trumpet.Muted", Res.string.instrument_trumpet_muted) { c, e -> Trumpet(c, e, TrumpetType.Muted) },
        Look("FrenchHorn", Res.string.instrument_french_horn) { c, e -> FrenchHorn(c, e) },
        Look("StageHorns.BrassSection", Res.string.instrument_stage_horns_brass_section) { c, e -> StageHorns(c, e, StageHornsType.BrassSection) },
        Look("StageHorns.SynthBrass1", Res.string.instrument_stage_horns_synth_brass1) { c, e -> StageHorns(c, e, StageHornsType.SynthBrass1) },
        Look("StageHorns.SynthBrass2", Res.string.instrument_stage_horns_synth_brass2) { c, e -> StageHorns(c, e, StageHornsType.SynthBrass2) },

        // Reed
        Look("SopranoSax", Res.string.instrument_soprano_sax) { c, e -> SopranoSax(c, e) },
        Look("AltoSax", Res.string.instrument_alto_sax) { c, e -> AltoSax(c, e) },
        Look("TenorSax", Res.string.instrument_tenor_sax) { c, e -> TenorSax(c, e) },
        Look("BaritoneSax", Res.string.instrument_baritone_sax) { c, e -> BaritoneSax(c, e) },
        Look("Oboe", Res.string.instrument_oboe) { c, e -> Oboe(c, e) },
        Look("Bassoon", Res.string.instrument_bassoon) { c, e -> Bassoon(c, e) },
        Look("Clarinet", Res.string.instrument_clarinet) { c, e -> Clarinet(c, e) },

        // Pipe
        Look("Piccolo", Res.string.instrument_piccolo) { c, e -> Piccolo(c, e) },
        Look("Flute", Res.string.instrument_flute) { c, e -> Flute(c, e) },
        Look("Recorder", Res.string.instrument_recorder) { c, e -> Recorder(c, e) },
        Look("PanFlute.Wood", Res.string.instrument_pan_flute_wood) { c, e -> PanFlute(c, e, PanFlute.PipeSkin.WOOD) },
        Look("BlownBottle", Res.string.instrument_blown_bottle) { c, e -> BlownBottle(c, e) },
        Look("Whistles", Res.string.instrument_whistles) { c, e -> Whistles(c, e) },
        Look("Ocarina", Res.string.instrument_ocarina) { c, e -> Ocarina(c, e) },

        // Synth lead
        Look("Lead.Square", Res.string.instrument_lead_square) { c, e ->
            if (Polyphony.calculateMaximumPolyphony(e.filterIsInstance<NoteEvent>()) > 4) {
                Keyboard(c, e, Keyboard.Variant.Square)
            } else {
                SpaceLaser(c, e, SpaceLaserType.Square)
            }
        },
        Look("Lead.Saw", Res.string.instrument_lead_saw) { c, e ->
            if (Polyphony.calculateMaximumPolyphony(e.filterIsInstance<NoteEvent>()) > 4) {
                Keyboard(c, e, Keyboard.Variant.Saw)
            } else {
                SpaceLaser(c, e, SpaceLaserType.Saw)
            }
        },
        Look("PanFlute.Gold", Res.string.instrument_pan_flute_gold) { c, e -> PanFlute(c, e, PanFlute.PipeSkin.GOLD) },
        Look("Keyboard.Chiff", Res.string.instrument_keyboard_chiff) { c, e -> Keyboard(c, e, Keyboard.Variant.Chiff) },
        Look("Keyboard.Charang", Res.string.instrument_keyboard_charang) { c, e -> Keyboard(c, e, Keyboard.Variant.Charang) },
        Look("StageChoir.VoiceSynth", Res.string.instrument_stage_choir_voice_synth) { c, e -> StageChoir(c, e, StageChoir.ChoirType.VoiceSynth) },
        Look("FifthsKeyboard", Res.string.instrument_fifths_keyboard) { c, e -> FifthsKeyboard(c, e, Keyboard.Variant.Synth) },
        Look("Keyboard.BassAndLead", Res.string.instrument_keyboard_bass_and_lead) { c, e -> Keyboard(c, e, Keyboard.Variant.BassAndLead) },

        // Synth pad
        Look("Keyboard.NewAge", Res.string.instrument_keyboard_new_age) { c, e -> Keyboard(c, e, Keyboard.Variant.NewAge) },
        Look("Keyboard.Warm", Res.string.instrument_keyboard_warm) { c, e -> Keyboard(c, e, Keyboard.Variant.Warm) },
        Look("Keyboard.Polysynth", Res.string.instrument_keyboard_polysynth) { c, e -> Keyboard(c, e, Keyboard.Variant.Polysynth) },
        Look("Keyboard.Choir", Res.string.instrument_keyboard_choir) { c, e -> Keyboard(c, e, Keyboard.Variant.Choir) },
        Look("StageStrings.BowedSynth", Res.string.instrument_stage_strings_bowed_synth) { c, e ->
            StageStrings(c, e, StageStringsType.BowedSynth, StageStringBehavior.Normal)
        },
        Look("Keyboard.Metallic", Res.string.instrument_keyboard_metallic) { c, e -> Keyboard(c, e, Keyboard.Variant.Metallic) },
        Look("StageChoir.HaloSynth", Res.string.instrument_stage_choir_halo_synth) { c, e -> StageChoir(c, e, StageChoir.ChoirType.HaloSynth) },
        Look("Keyboard.Sweep", Res.string.instrument_keyboard_sweep) { c, e -> Keyboard(c, e, Keyboard.Variant.Sweep) },

        // Synth effects
        Look("Keyboard.Synth", Res.string.instrument_keyboard_synth) { c, e -> Keyboard(c, e, Keyboard.Variant.Synth) },
        Look("Keyboard.Atmosphere", Res.string.instrument_keyboard_atmosphere) { c, e -> Keyboard(c, e, Keyboard.Variant.Atmosphere) },
        Look("StageChoir.GoblinSynth", Res.string.instrument_stage_choir_goblin_synth) { c, e -> StageChoir(c, e, StageChoir.ChoirType.GoblinSynth) },
        Look("Keyboard.Echoes", Res.string.instrument_keyboard_echoes) { c, e -> Keyboard(c, e, Keyboard.Variant.Echoes) },

        // Ethnic
        Look("Banjo", Res.string.instrument_banjo) { c, e -> Banjo(c, e) },
        Look("Shamisen", Res.string.instrument_shamisen) { c, e -> Shamisen(c, e) },
        Look("Kalimba", Res.string.instrument_kalimba) { c, e -> Kalimba(c, e) },
        Look("BagPipe", Res.string.instrument_bag_pipe) { c, e -> BagPipe(c, e) },
        Look("Fiddle", Res.string.instrument_fiddle) { c, e -> Fiddle(c, e) },

        // Percussive
        Look("TinkleBell", Res.string.instrument_tinkle_bell) { c, e -> TinkleBell(c, e) },
        Look("Agogos", Res.string.instrument_agogos) { c, e -> Agogos(c, e) },
        Look("SteelDrums", Res.string.instrument_steel_drums) { c, e -> SteelDrums(c, e) },
        Look("Woodblocks", Res.string.instrument_woodblocks) { c, e -> Woodblocks(c, e) },
        Look("TaikoDrum", Res.string.instrument_taiko_drum) { c, e -> TaikoDrum(c, e) },
        Look("MelodicTom", Res.string.instrument_melodic_tom) { c, e -> MelodicTom(c, e) },
        Look("SynthDrum", Res.string.instrument_synth_drum) { c, e -> SynthDrum(c, e) },
        Look("ReverseCymbal", Res.string.instrument_reverse_cymbal) { c, e -> ReverseCymbal(c, e) },

        // Sound effects
        Look("BirdTweet", Res.string.instrument_bird_tweet) { c, e -> BirdTweet(c, e) },
        Look("TelephoneRing", Res.string.instrument_telephone_ring) { c, e -> TelephoneRing(c, e) },
        Look("Helicopter", Res.string.instrument_helicopter) { c, e -> Helicopter(c, e) },
        Look("ApplauseChoir", Res.string.instrument_applause_choir) { c, e -> ApplauseChoir(c, e) },
        Look("Gunshot", Res.string.instrument_gunshot) { c, e -> Gunshot(c, e) },
    ).associateBy { it.id }

    /** The look called [id], or `null` if there isn't one. */
    operator fun get(id: String): Look? = byId[id]
}
