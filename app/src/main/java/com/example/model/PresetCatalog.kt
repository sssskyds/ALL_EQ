package com.example.model

object PresetCatalog {
    const val FLAT_ID = "flat_reference"
    const val CUSTOM_UNSAVED_ID = "custom_unsaved"
    const val DEFAULT_DDC_ID = "ddc_generic_harman"
    const val DEFAULT_CONVOLVER_ID = "irs_studer_tape"

    val flatBands10 = listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
    val defaultBands10 = listOf(5.5f, 4.8f, 2.5f, 0.5f, -0.5f, 0.0f, 1.5f, 2.8f, 3.5f, 2.5f)

    // 32 Curated Built-In Equalizer Presets
    val builtInPresets: List<SoundPreset> = listOf(
        SoundPreset(FLAT_ID, "Flat Reference", "No processing at all: the recording as it is", PresetCategory.STUDIO, listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
        SoundPreset("viper_bass", "ViPER Bass Signature", "Deep sub-bass slam with silky upper-air sparkle", PresetCategory.BASS, defaultBands10, bassEnabled = true, bassMode = BassMode.PURE_BASS_PLUS, bassStrength = 60, virtualizerEnabled = true, stereoWidth = 40, clarityBoost = 35, outputGainDb = 1.5f),
        SoundPreset("vocal_clarity", "Vocal Clarity", "Forward studio vocals, podcasts & acoustic presence", PresetCategory.VOCAL, listOf(-2f, -1.5f, -0.5f, 1f, 2.5f, 4f, 4.5f, 3f, 1.5f, 0.5f), virtualizerEnabled = true, stereoWidth = 25, clarityBoost = 65),
        SoundPreset("acoustic_studio", "Acoustic Studio", "Warm wood resonance with natural string shimmer", PresetCategory.STUDIO, listOf(1.5f, 2f, 1.5f, 0.5f, 0f, 1f, 2.5f, 3.5f, 4f, 2.5f), bassEnabled = true, bassStrength = 25, virtualizerEnabled = true, stereoWidth = 45, clarityBoost = 40, reverbEnabled = true, reverbSpace = ReverbSpace.SMALL_ROOM),
        SoundPreset("edm_club", "EDM & Club", "V-curve sub energy with crisp synth transients", PresetCategory.GENRE, listOf(6.5f, 5.5f, 3f, 0f, -1.5f, -1f, 1.5f, 3.5f, 5f, 4f), bassEnabled = true, bassMode = BassMode.SUBWOOFER, bassStrength = 75, virtualizerEnabled = true, stereoWidth = 65, clarityBoost = 45, loudnessEnabled = true, outputGainDb = 2f),
        SoundPreset("rock_classic", "Rock Classic", "Punchy drums, driving electric guitars & presence", PresetCategory.GENRE, listOf(3.5f, 3f, 1.5f, -0.5f, -1f, 1f, 3f, 4f, 3.5f, 2f), bassEnabled = true, bassMode = BassMode.PURE_BASS_PLUS, bassStrength = 45, virtualizerEnabled = true, stereoWidth = 35, clarityBoost = 40),
        SoundPreset("heavy_metal", "Heavy Metal", "Tight double-kick slam & aggressive scooped mids", PresetCategory.GENRE, listOf(4.5f, 4f, 2f, -1.5f, -2.5f, 0.5f, 3.5f, 5f, 4.5f, 3f), bassEnabled = true, bassMode = BassMode.PURE_BASS_PLUS, bassStrength = 55, clarityBoost = 55),
        SoundPreset("hiphop_808", "Hip-Hop 808 Sub", "Massive 31-62Hz sub weight with sharp hi-hats", PresetCategory.BASS, listOf(7.5f, 6f, 3.5f, 1f, -1f, -0.5f, 1f, 2.5f, 4.5f, 3f), bassEnabled = true, bassMode = BassMode.SUBWOOFER, bassStrength = 85, virtualizerEnabled = true, stereoWidth = 30, loudnessEnabled = true, outputGainDb = 2f, clarityBoost = 20),
        SoundPreset("classical_hall", "Classical Hall", "Expansive orchestral soundstage and airy strings", PresetCategory.STUDIO, listOf(2f, 1.5f, 0.5f, 0f, 0.5f, 1f, 1.5f, 2.5f, 3.5f, 4f), virtualizerEnabled = true, stereoWidth = 70, clarityBoost = 35, reverbEnabled = true, reverbSpace = ReverbSpace.LARGE_HALL),
        SoundPreset("jazz_club", "Jazz Club", "Silky upright bass, warm brass & brushed cymbals", PresetCategory.GENRE, listOf(2.5f, 2f, 1f, 1.5f, 0.5f, 1f, 2f, 2.5f, 3f, 2f), virtualizerEnabled = true, stereoWidth = 50, reverbEnabled = true, reverbSpace = ReverbSpace.MEDIUM_ROOM, clarityBoost = 20),
        SoundPreset("pop_bright", "Pop Bright", "Modern radio punch with glossy vocal sheen", PresetCategory.GENRE, listOf(2.5f, 3f, 1.5f, 0f, -0.5f, 1.5f, 3f, 3.5f, 3f, 2.5f), bassEnabled = true, bassStrength = 40, virtualizerEnabled = true, stereoWidth = 40, clarityBoost = 45),
        SoundPreset("rnb_soul", "R&B & Neo-Soul", "Velvety warm sub bass and intimate lead vocals", PresetCategory.VOCAL, listOf(4.5f, 4f, 2.5f, 1f, 0f, 1.5f, 2.5f, 2f, 2.5f, 2f), bassEnabled = true, bassMode = BassMode.NATURAL, bassStrength = 50, virtualizerEnabled = true, stereoWidth = 35, clarityBoost = 20),
        SoundPreset("deep_house", "Deep House", "Rolling club low-end with wide atmospheric pads", PresetCategory.BASS, listOf(6f, 5.5f, 3.5f, 1f, -1f, -0.5f, 1f, 3f, 4f, 3.5f), bassEnabled = true, bassMode = BassMode.SUBWOOFER, bassStrength = 70, virtualizerEnabled = true, stereoWidth = 60, clarityBoost = 20),
        SoundPreset("dance_floor", "Dance Floor", "High-energy kick impact & sparkling synths", PresetCategory.GENRE, listOf(5f, 4.5f, 2.5f, 0.5f, -1f, 0.5f, 2.5f, 4f, 4.5f, 3.5f), bassEnabled = true, bassStrength = 65, loudnessEnabled = true, outputGainDb = 2f, clarityBoost = 20),
        SoundPreset("electronic_pulse", "Electronic Pulse", "Precision sub bass and hyper-clean stereo separation", PresetCategory.GENRE, listOf(5.5f, 4.5f, 2f, -0.5f, -1f, 0.5f, 2f, 3.5f, 5f, 4.5f), bassEnabled = true, bassStrength = 60, virtualizerEnabled = true, stereoWidth = 70, clarityBoost = 20),
        SoundPreset("lofi_chill", "Lo-Fi Chill", "Warm rolled-off highs with cozy vinyl mid-bass", PresetCategory.STUDIO, listOf(3f, 3.5f, 2.5f, 1.5f, 1f, 0.5f, -0.5f, -2f, -3.5f, -4.5f), bassEnabled = true, bassMode = BassMode.NATURAL, bassStrength = 35),
        SoundPreset("blues_warm", "Blues Warmth", "Rich tube-like guitar midrange and organic lows", PresetCategory.GENRE, listOf(2f, 2.5f, 2f, 1.5f, 1f, 2f, 2.5f, 2f, 1f, 0.5f), bassEnabled = true, bassStrength = 30),
        SoundPreset("folk_indie", "Folk & Indie", "Intimate acoustic fingerpicking and breathy vocals", PresetCategory.VOCAL, listOf(1f, 1.5f, 1f, 0.5f, 1.5f, 2.5f, 3f, 2.5f, 2f, 1.5f), clarityBoost = 35),
        SoundPreset("country_roads", "Country Acoustic", "Twangy upper-mid clarity and warm acoustic body", PresetCategory.GENRE, listOf(2f, 2f, 1.5f, 0.5f, 1f, 2f, 3f, 3.5f, 2.5f, 1.5f), clarityBoost = 20),
        SoundPreset("reggae_dub", "Reggae & Dub", "Heavy warm bassline groove with crisp snare", PresetCategory.BASS, listOf(6.5f, 5.5f, 4f, 1.5f, -1f, 0f, 1.5f, 2.5f, 2f, 1.5f), bassEnabled = true, bassMode = BassMode.SUBWOOFER, bassStrength = 75, clarityBoost = 20),
        SoundPreset("latin_rhythm", "Latin Percussion", "Snappy bongos, lively brass & rhythmic bass", PresetCategory.GENRE, listOf(3.5f, 3f, 1.5f, 0f, 0.5f, 1.5f, 3f, 4f, 3.5f, 2.5f), virtualizerEnabled = true, stereoWidth = 45, clarityBoost = 20),
        SoundPreset("podcast_speech", "Podcast & Speech", "Ultra-clear voice intelligibility, zero rumble", PresetCategory.VOCAL, listOf(-5f, -4f, -2f, 0.5f, 2.5f, 4.5f, 5f, 3.5f, 1f, -1f), clarityBoost = 70),
        SoundPreset("cinema_surround", "Cinema Surround", "Theatrical LFE sub rumble & wide dialogue stage", PresetCategory.STUDIO, listOf(5.5f, 4f, 2f, 0.5f, 1.5f, 2.5f, 2.5f, 2f, 3f, 2.5f), bassEnabled = true, bassMode = BassMode.SUBWOOFER, bassStrength = 65, virtualizerEnabled = true, stereoWidth = 80, reverbEnabled = true, reverbSpace = ReverbSpace.MEDIUM_HALL, clarityBoost = 20),
        SoundPreset("gaming_spatial", "Spatial Footsteps", "Sub-cut clarity boosting positional 2k-8kHz cues", PresetCategory.GENRE, listOf(-3.5f, -2.5f, -1f, 0.5f, 1.5f, 2.5f, 4.5f, 5.5f, 4f, 2f), virtualizerEnabled = true, stereoWidth = 85, clarityBoost = 75, loudnessEnabled = true, outputGainDb = 1.5f),
        SoundPreset("late_night", "Late Night Warm", "Low-volume loudness contour with gentle highs", PresetCategory.VOCAL, listOf(3f, 2.5f, 1.5f, 1f, 0.5f, 0.5f, 0f, -1f, -1.5f, -2.5f), bassEnabled = true, bassStrength = 35, loudnessEnabled = true, outputGainDb = 2.5f),
        SoundPreset("bass_reducer", "Bass Reducer", "Tames boomy headphones for tight balanced lows", PresetCategory.STUDIO, listOf(-6f, -4.5f, -2.5f, -1f, 0f, 0.5f, 1f, 1f, 0.5f, 0f)),
        SoundPreset("treble_booster", "Treble Air Boost", "Opens up dark headphones with crisp micro-detail", PresetCategory.STUDIO, listOf(0f, 0f, 0f, 0f, 0f, 1f, 2.5f, 4f, 5.5f, 6f), clarityBoost = 60),
        SoundPreset("loudness_contour", "Fletcher Loudness", "Classic smile curve compensating low-volume listening", PresetCategory.BASS, listOf(5f, 4f, 2f, 0f, -1f, -1f, 0.5f, 2.5f, 4f, 4.5f), bassEnabled = true, bassStrength = 50, clarityBoost = 20),
        SoundPreset("piano_solo", "Grand Piano", "Natural resonant harmonics and delicate key attack", PresetCategory.STUDIO, listOf(1.5f, 1f, 0.5f, 1f, 1.5f, 2f, 2.5f, 3f, 2.5f, 2f), reverbEnabled = true, reverbSpace = ReverbSpace.SMALL_ROOM, clarityBoost = 20),
        SoundPreset("techno_warehouse", "Techno Warehouse", "Pounding 50-100Hz kick drum & crisp industrial hats", PresetCategory.BASS, listOf(6f, 6.5f, 4f, 0.5f, -1.5f, -0.5f, 1.5f, 3.5f, 4.5f, 4f), bassEnabled = true, bassMode = BassMode.PURE_BASS_PLUS, bassStrength = 80, clarityBoost = 20),
        SoundPreset("synthwave_retro", "Synthwave 80s", "Analog neon bassline, lush mids & shimmering leads", PresetCategory.GENRE, listOf(4.5f, 4f, 2f, 0.5f, 0.5f, 1.5f, 2.5f, 3.5f, 4.5f, 3.5f), virtualizerEnabled = true, stereoWidth = 65, clarityBoost = 20),
        SoundPreset("iqoo_speaker_boost", "Stereo Speaker Max", "Tuned specifically for dual stereo phone speakers", PresetCategory.STUDIO, listOf(-1f, 2f, 3.5f, 1.5f, 0.5f, 1.5f, 2.5f, 3f, 2.5f, 2f), bassEnabled = true, bassMode = BassMode.NATURAL, bassStrength = 40, virtualizerEnabled = true, stereoWidth = 55, clarityBoost = 45, loudnessEnabled = true, outputGainDb = 2.5f)
    )

    /**
     * Hand-tuned starting points for common headphones. They are not based on measurements; the UI says so and
     * points to AutoEq import for measured corrections.
     */
    val builtInDdcProfiles: List<DdcProfile> = listOf(
        DdcProfile("ddc_iqoo_tws", "iQOO TWS 1e / Neo", "iQOO", "Balances elevated mid-bass and opens 4k-12k vocal air", listOf(1.5f, 0.5f, -2.0f, -1.5f, 0.5f, 1.5f, 2.0f, 1.8f, 2.2f, 1.5f)),
        DdcProfile("ddc_sony_xm5", "WH-1000XM5", "Sony", "Cleans 125-250Hz bloat and restores studio treble sparkle", listOf(-1.0f, -2.5f, -3.5f, -2.0f, 0.5f, 1.0f, 2.2f, 2.5f, 3.0f, 2.0f)),
        DdcProfile("ddc_airpods_pro2", "AirPods Pro 2", "Apple", "Subtle Harman target alignment with tighter sub-bass", listOf(1.2f, 0.5f, -0.8f, -0.5f, 0.0f, 0.8f, 1.2f, 0.5f, 1.5f, 1.8f)),
        DdcProfile("ddc_moondrop_chu2", "Moondrop Chu II", "Moondrop", "Smooths 8kHz IEM peak and enriches lower midrange warmth", listOf(1.0f, 0.8f, 0.5f, 1.0f, 0.8f, 0.0f, -0.5f, -1.5f, -2.2f, 1.0f)),
        DdcProfile("ddc_moondrop_aria", "Moondrop Aria 2", "Moondrop", "Refines sub-bass extension and airy 12-16kHz brilliance", listOf(1.8f, 1.0f, -0.5f, 0.0f, 0.5f, 0.5f, 0.0f, -0.8f, 1.0f, 2.0f)),
        DdcProfile("ddc_senn_hd600", "Sennheiser HD 600", "Sennheiser", "Adds missing 31-62Hz sub-bass while preserving iconic mids", listOf(4.8f, 3.2f, 1.2f, 0.0f, -0.5f, -0.8f, -1.0f, 0.5f, 1.0f, 1.2f)),
        DdcProfile("ddc_ath_m50x", "ATH-M50x Studio", "Audio-Technica", "Tames V-shape bass boom & 10kHz sibilance for flat mixing", listOf(0.5f, -1.5f, -2.5f, -1.0f, 1.5f, 1.8f, 1.2f, -1.0f, -2.0f, 0.5f)),
        DdcProfile("ddc_galaxy_buds2pro", "Galaxy Buds2 Pro", "Samsung", "Softens sharp 6-8kHz peak for fatigue-free long sessions", listOf(0.5f, 0.0f, -0.5f, 0.5f, 0.8f, 0.5f, -0.5f, -1.8f, -2.5f, 0.5f)),
        DdcProfile("ddc_kz_zsnprox", "KZ ZSN Pro X", "KZ", "Controls aggressive hybrid BA treble & tightens mid-bass", listOf(0.5f, -1.0f, -2.0f, 0.5f, 1.5f, 1.0f, -1.5f, -3.5f, -3.0f, -1.0f)),
        DdcProfile("ddc_bose_qc_ultra", "QuietComfort Ultra", "Bose", "Balances boosted low-end and adds crisp acoustic micro-detail", listOf(-1.5f, -2.0f, -2.5f, -1.0f, 1.0f, 1.5f, 1.8f, 2.0f, 2.5f, 1.5f)),
        DdcProfile("ddc_oneplus_buds3", "OnePlus Buds Pro 3", "OnePlus", "Tightens dual-driver sub-bass and polishes vocal clarity", listOf(-0.5f, -1.2f, -1.5f, 0.0f, 1.0f, 1.5f, 1.2f, 0.5f, 1.0f, 1.5f)),
        DdcProfile("ddc_dt770", "DT 770 Pro (80Ω)", "Beyerdynamic", "Smooths famous 8kHz Beyer peak & fills 250Hz dip", listOf(1.5f, 0.5f, -0.5f, 1.8f, 1.0f, 0.5f, 1.2f, -1.0f, -4.0f, 0.5f)),
        DdcProfile("ddc_shure_se215", "Shure SE215", "Shure", "Lifts rolled-off treble air & de-muds warm stage tuning", listOf(-0.5f, -1.5f, -2.0f, -1.0f, 0.5f, 1.0f, 2.0f, 3.2f, 4.0f, 3.5f)),
        DdcProfile("ddc_truthear_zero", "Truthear x Crinacle ZERO", "Truthear", "Harman bass tuck refinement with smoother upper mids", listOf(0.5f, -0.5f, 0.8f, 1.2f, 0.5f, 0.0f, -1.2f, -0.8f, 1.0f, 1.5f)),
        DdcProfile("ddc_generic_harman", "Harman Target Reference", "Reference", "Gentle Harman-style tilt that suits most headphones", listOf(2.5f, 2.0f, 0.8f, -0.5f, 0.0f, 0.5f, 1.8f, 1.2f, 0.5f, 0.0f))
    )

    /**
     * Impulse responses the app generates itself (see SyntheticImpulses). They are inspired by the sound of the
     * equipment or room described, not recorded from it. Ids are stored on disk and stay unchanged.
     */
    val builtInConvolvers: List<ConvolverPreset> = listOf(
        ConvolverPreset("irs_studer_tape", "Tape Warmth", "Low-end bump and softened highs, like tape", channels = 2, eqSignature10Band = listOf(1.8f, 2.2f, 1.2f, 0.5f, 0.2f, 0.0f, -0.3f, -0.5f, -1.0f, -1.8f)),
        ConvolverPreset("irs_neve_1073", "Console Sheen", "Fuller lows, forward mids and an airy top", channels = 2, eqSignature10Band = listOf(1.5f, 2.0f, 1.0f, 0.2f, 0.8f, 1.2f, 1.5f, 1.8f, 2.2f, 2.5f)),
        ConvolverPreset("irs_dolby_hall", "Cinema Space", "Short, wide room reflections with extra low-end weight", channels = 4, eqSignature10Band = listOf(3.5f, 2.5f, 1.0f, 0.0f, 0.8f, 1.5f, 2.0f, 1.5f, 2.0f, 1.5f)),
        ConvolverPreset("irs_tube_warmth", "Triode Tone", "Warm lower mids and relaxed highs", channels = 2, eqSignature10Band = listOf(1.2f, 1.8f, 1.5f, 1.2f, 1.0f, 0.8f, 0.2f, -0.5f, -0.8f, -1.2f)),
        ConvolverPreset("irs_nearfield", "Nearfield Presence", "Slightly dry mids with clear presence", channels = 2, eqSignature10Band = listOf(0.5f, 0.5f, 0.0f, -0.5f, 0.0f, 0.5f, 1.0f, 1.2f, 1.0f, 0.8f)),
        ConvolverPreset("irs_quad_surround", "Concert Hall", "Long hall with reflections crossing between the ears", channels = 4, eqSignature10Band = listOf(1.5f, 1.2f, 0.5f, 0.2f, 0.5f, 1.0f, 1.8f, 2.2f, 2.5f, 2.0f))
    )

    val spatialConvolverIds: Set<String> = setOf("irs_dolby_hall", "irs_quad_surround")
}
