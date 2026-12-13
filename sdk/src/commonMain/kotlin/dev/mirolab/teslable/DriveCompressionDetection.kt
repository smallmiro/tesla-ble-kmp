package dev.mirolab.teslable

/** Outcome of automatically selecting a DRIVE response format on the current connection. */
public enum class DriveCompressionDetection {
    /** The enabled probe received a verified compressed DRIVE response. Subsequent DRIVE reads request compression. */
    ENABLED,

    /** The enabled probe received a verified uncompressed DRIVE response. Subsequent DRIVE reads use the default flags. */
    DISABLED,

    /** The enabled probe did not identify a verified CarServer DRIVE response. The current preference is preserved. */
    INCONCLUSIVE,

    /** Automatic selection needs a connected, built-in SDK vehicle. */
    UNAVAILABLE,

    /** The vehicle is connected but its Infotainment session is unavailable. The SDK did not start a session. */
    NO_SESSION,

    /** The app set a preference while this comparison was pending. That manual selection takes effect. */
    SUPERSEDED,
}
