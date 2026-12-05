package com.carcam.app

import android.content.SharedPreferences

/** The largest picture to ask the cam for. */
enum class Resolution(val label: String, val width: Int, val height: Int) {
    HIGHEST("Highest", Int.MAX_VALUE, Int.MAX_VALUE),
    FULL_HD("1080p", 1920, 1080),
    HD("720p", 1280, 720),
    SD("480p", 640, 480),
}

enum class Quality(val label: String, val factor: Double) {
    SMALL("Small files", 0.6),
    STANDARD("Standard", 1.0),
    HIGH("High", 1.7),
}

enum class Codec(val label: String) { H265("H.265"), H264("H.264") }

enum class StampColor(val label: String, val argb: Int) {
    WHITE("White", 0xFFFFFFFF.toInt()),
    YELLOW("Yellow", 0xFFFFE14D.toInt()),
    GREEN("Green", 0xFF6BFF8E.toInt()),
    CYAN("Cyan", 0xFF5CE8FF.toInt()),
    ORANGE("Orange", 0xFFFFA23D.toInt()),
    RED("Red", 0xFFFF6B61.toInt()),
}

enum class SpeedUnit(val label: String) { AUTO("Automatic"), MPH("mph"), KMH("km/h") }

enum class VoiceVolume(val label: String, val level: Float) { QUIET("Quiet", 0.35f), MEDIUM("Medium", 0.65f), LOUD("Loud", 1f) }

enum class VoiceSpeed(val label: String, val rate: Float) { SLOW("Slow", 0.85f), NORMAL("Normal", 1f), FAST("Fast", 1.2f) }

/** What happens to music or a podcast while directions are spoken. */
enum class OtherAudio(val label: String) { LOWER("Lower it"), PAUSE("Pause it"), LEAVE("Leave it") }

/** How long the screen stays bright without being touched, while recording. */
enum class DimAfter(val label: String, val ms: Long) {
    NEVER("Never", 0), ONE("1 min", 60_000), TWO("2 min", 120_000), FIVE("5 min", 300_000),
}

data class Settings(
    val autoRecord: Boolean = true,
    val sound: Boolean = false,
    val camMic: Boolean = false,
    val resolution: Resolution = Resolution.FULL_HD,
    val quality: Quality = Quality.STANDARD,
    val codec: Codec = Codec.H265,
    val showStamp: Boolean = true,
    val stampColor: StampColor = StampColor.WHITE,
    val speedUnit: SpeedUnit = SpeedUnit.AUTO,
    val navVoice: Boolean = true,
    /** Warn well ahead of a turn as well as at it. */
    val earlyWarning: Boolean = true,
    val voiceVolume: VoiceVolume = VoiceVolume.LOUD,
    val voiceSpeed: VoiceSpeed = VoiceSpeed.NORMAL,
    val otherAudio: OtherAudio = OtherAudio.LOWER,
    val dimAfter: DimAfter = DimAfter.TWO,
) {
    fun units(country: String) = when (speedUnit) {
        SpeedUnit.AUTO -> Units.forCountry(country)
        SpeedUnit.MPH -> Units(true)
        SpeedUnit.KMH -> Units(false)
    }

    fun save(store: SharedPreferences) {
        store.edit()
            .putBoolean("autoRecord", autoRecord)
            .putBoolean("mic", sound)
            .putBoolean("camMic", camMic)
            .putString("resolution", resolution.name)
            .putString("quality", quality.name)
            .putString("codec", codec.name)
            .putBoolean("showStamp", showStamp)
            .putString("stampColor", stampColor.name)
            .putString("speedUnit", speedUnit.name)
            .putBoolean("navVoice", navVoice)
            .putBoolean("earlyWarning", earlyWarning)
            .putString("voiceVolume", voiceVolume.name)
            .putString("voiceSpeed", voiceSpeed.name)
            .putString("otherAudio", otherAudio.name)
            .putString("dimAfter", dimAfter.name)
            .apply()
    }

    companion object {
        fun load(store: SharedPreferences): Settings {
            val d = Settings()
            return Settings(
                autoRecord = store.getBoolean("autoRecord", d.autoRecord),
                sound = store.getBoolean("mic", d.sound),
                camMic = store.getBoolean("camMic", d.camMic),
                resolution = named(store.getString("resolution", null), d.resolution),
                quality = named(store.getString("quality", null), d.quality),
                codec = named(store.getString("codec", null), d.codec),
                showStamp = store.getBoolean("showStamp", d.showStamp),
                stampColor = named(store.getString("stampColor", null), d.stampColor),
                speedUnit = named(store.getString("speedUnit", null), d.speedUnit),
                navVoice = store.getBoolean("navVoice", d.navVoice),
                earlyWarning = store.getBoolean("earlyWarning", d.earlyWarning),
                voiceVolume = named(store.getString("voiceVolume", null), d.voiceVolume),
                voiceSpeed = named(store.getString("voiceSpeed", null), d.voiceSpeed),
                otherAudio = named(store.getString("otherAudio", null), d.otherAudio),
                dimAfter = named(store.getString("dimAfter", null), d.dimAfter),
            )
        }

        private inline fun <reified T : Enum<T>> named(name: String?, otherwise: T): T =
            enumValues<T>().firstOrNull { it.name == name } ?: otherwise
    }
}
