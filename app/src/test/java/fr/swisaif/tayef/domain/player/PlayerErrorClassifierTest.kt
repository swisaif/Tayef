package fr.swisaif.tayef.domain.player

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Classement des erreurs de lecture (maître 3.8) avec les VRAIES constantes `PlaybackException.ERROR_CODE_*` :
 * réseau, authentification (HTTP 401/403), contenu indisponible (404, 500…), format/décodeur, inconnu.
 */
class PlayerErrorClassifierTest {

    private fun kind(code: Int, httpStatus: Int? = null) = PlayerErrorClassifier.classify(code, httpStatus)

    // ---------------------------------------------------------------- Réseau

    @Test
    fun `connection failure and timeouts are network errors`() {
        assertEquals(PlayerErrorKind.NETWORK, kind(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertEquals(PlayerErrorKind.NETWORK, kind(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertEquals(PlayerErrorKind.NETWORK, kind(PlaybackException.ERROR_CODE_TIMEOUT))
        assertEquals(PlayerErrorKind.NETWORK, kind(PlaybackException.ERROR_CODE_IO_UNSPECIFIED))
    }

    @Test
    fun `network errors ignore any http status`() {
        assertEquals(PlayerErrorKind.NETWORK, kind(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, 401))
        assertEquals(PlayerErrorKind.NETWORK, kind(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, 500))
    }

    // ---------------------------------------------------------------- HTTP

    @Test
    fun `http 401 and 403 are authentication errors`() {
        assertEquals(PlayerErrorKind.AUTH, kind(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 401))
        assertEquals(PlayerErrorKind.AUTH, kind(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 403))
    }

    @Test
    fun `http 404 and 500 mean the content is unavailable`() {
        assertEquals(PlayerErrorKind.UNAVAILABLE, kind(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 404))
        assertEquals(PlayerErrorKind.UNAVAILABLE, kind(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 500))
        assertEquals(PlayerErrorKind.UNAVAILABLE, kind(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 503))
        assertEquals(PlayerErrorKind.UNAVAILABLE, kind(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 410))
    }

    @Test
    fun `bad http status without a readable status means unavailable`() {
        assertEquals(PlayerErrorKind.UNAVAILABLE, kind(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, null))
    }

    @Test
    fun `no permission is an authentication error`() {
        assertEquals(PlayerErrorKind.AUTH, kind(PlaybackException.ERROR_CODE_IO_NO_PERMISSION))
    }

    @Test
    fun `http status only matters for the bad http status code`() {
        // 401 attaché à une erreur de décodeur : la cause reste le format.
        assertEquals(PlayerErrorKind.FORMAT, kind(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, 401))
        assertEquals(PlayerErrorKind.UNKNOWN, kind(PlaybackException.ERROR_CODE_UNSPECIFIED, 403))
    }

    // ---------------------------------------------------------------- Indisponible

    @Test
    fun `missing file, wrong content type and cleartext refusal mean unavailable`() {
        assertEquals(PlayerErrorKind.UNAVAILABLE, kind(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        assertEquals(PlayerErrorKind.UNAVAILABLE, kind(PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE))
        assertEquals(PlayerErrorKind.UNAVAILABLE, kind(PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED))
    }

    // ---------------------------------------------------------------- Format

    @Test
    fun `parsing errors are format errors`() {
        assertEquals(PlayerErrorKind.FORMAT, kind(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED))
        assertEquals(PlayerErrorKind.FORMAT, kind(PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED))
        assertEquals(PlayerErrorKind.FORMAT, kind(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
        assertEquals(PlayerErrorKind.FORMAT, kind(PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED))
    }

    @Test
    fun `decoder errors are format errors`() {
        assertEquals(PlayerErrorKind.FORMAT, kind(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
        assertEquals(PlayerErrorKind.FORMAT, kind(PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED))
        assertEquals(PlayerErrorKind.FORMAT, kind(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertEquals(PlayerErrorKind.FORMAT, kind(PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES))
        assertEquals(PlayerErrorKind.FORMAT, kind(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
    }

    @Test
    fun `audio track errors are format errors`() {
        assertEquals(PlayerErrorKind.FORMAT, kind(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
        assertEquals(PlayerErrorKind.FORMAT, kind(PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED))
    }

    // ---------------------------------------------------------------- Inconnu

    @Test
    fun `unclassified player codes are unknown`() {
        assertEquals(PlayerErrorKind.UNKNOWN, kind(PlaybackException.ERROR_CODE_UNSPECIFIED))
        assertEquals(PlayerErrorKind.UNKNOWN, kind(PlaybackException.ERROR_CODE_REMOTE_ERROR))
        assertEquals(PlayerErrorKind.UNKNOWN, kind(PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW))
        assertEquals(PlayerErrorKind.UNKNOWN, kind(PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK))
        assertEquals(PlayerErrorKind.UNKNOWN, kind(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE))
        assertEquals(PlayerErrorKind.UNKNOWN, kind(PlaybackException.ERROR_CODE_DRM_UNSPECIFIED))
    }

    @Test
    fun `arbitrary integers are unknown`() {
        assertEquals(PlayerErrorKind.UNKNOWN, kind(0))
        assertEquals(PlayerErrorKind.UNKNOWN, kind(-1))
        assertEquals(PlayerErrorKind.UNKNOWN, kind(123_456))
        assertEquals(PlayerErrorKind.UNKNOWN, kind(Int.MAX_VALUE))
    }
}
