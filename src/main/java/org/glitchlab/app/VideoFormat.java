package org.glitchlab.app;

/** Optional presentation container; the PNG sequence remains the authoritative rendered media. */
public enum VideoFormat {
    /** Do not encode a native video. */
    NONE,
    /** Matroska with lossless FFV1 video and PCM audio, retaining alpha. */
    MKV,
    /** MP4 with H.264 video and AAC audio; alpha is not retained. */
    MP4
}
