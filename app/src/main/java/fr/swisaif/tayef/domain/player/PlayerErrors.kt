package fr.swisaif.tayef.domain.player

import androidx.media3.common.PlaybackException

/** Cause d'une erreur de lecture, pour un message clair et distinct (maître 3.8). */
enum class PlayerErrorKind { NETWORK, AUTH, UNAVAILABLE, FORMAT, UNKNOWN }

object PlayerErrorClassifier {

    /** [httpStatus] : code HTTP lu dans la cause de l'erreur, s'il existe. */
    fun classify(errorCode: Int, httpStatus: Int?): PlayerErrorKind = when (errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        -> PlayerErrorKind.NETWORK

        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> when (httpStatus) {
            401, 403 -> PlayerErrorKind.AUTH
            else -> PlayerErrorKind.UNAVAILABLE
        }

        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> PlayerErrorKind.AUTH

        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
        PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
        -> PlayerErrorKind.UNAVAILABLE

        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        -> PlayerErrorKind.FORMAT

        else -> PlayerErrorKind.UNKNOWN
    }
}
