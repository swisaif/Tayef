package fr.swisaif.tayef.data

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.decodeToSequence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.Random

/**
 * Ticket #136 : [JsonListReader] rend exactement les éléments du décodage qu'il remplace (`kotlinx.serialization`, arbre
 * JSON par élément puis conversion, éléments mal formés ignorés), recopié ici comme référence. Réponses fictives tirées au
 * hasard (graine fixe) : champs gardés et inconnus, nombres, textes avec échappements et Unicode, `true`, `null`, objets
 * et tableaux imbriqués, clés en double, éléments qui ne sont pas des objets, valeurs et clés sans guillemets, espaces.
 */
@OptIn(ExperimentalSerializationApi::class)
class JsonListReaderTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    /** Le décodage d'avant #136 (`XtreamApi.Lenient`), tel quel. */
    private class Lenient<T : Any>(private val delegate: KSerializer<T>) : KSerializer<T?> {
        override val descriptor: SerialDescriptor = delegate.descriptor

        override fun deserialize(decoder: Decoder): T? {
            val input = decoder as? JsonDecoder ?: return null
            val element = input.decodeJsonElement()
            return try {
                input.json.decodeFromJsonElement(delegate, element)
            } catch (e: Exception) {
                null
            }
        }

        override fun serialize(encoder: Encoder, value: T?) = throw UnsupportedOperationException()
    }

    private fun <T : Any> reference(body: String, serializer: KSerializer<T>): List<T> =
        json.decodeToSequence(ByteArrayInputStream(body.toByteArray()), Lenient(serializer)).filterNotNull().toList()

    private fun <T : Any> read(body: String, fields: ListFields<T>, bufferBytes: Int = 64 * 1024): List<T> {
        val reader = JsonListReader(ByteArrayInputStream(body.toByteArray()), fields.names, bufferBytes)
        return buildList { while (true) add(fields.build(reader.next() ?: break)) }
    }

    /** Tampons minuscules : chaque texte, clé, nombre et caractère multi-octets finit coupé entre deux lectures. */
    private val tinyBuffers = listOf(4, 5, 7, 13, 64)

    // ------------------------------------------------------------ Générateur

    private val knownKeys = listOf(
        "num", "name", "stream_id", "stream_icon", "category_id", "rating", "container_extension", "added", "series_id", "cover",
        "last_modified", "tv_archive", "tv_archive_duration", "epg_channel_id",
    )
    private val otherKeys = listOf("stream_type", "rating_5based", "is_adult", "category_ids", "tmdb", "trailer", "plot", "cast", "x")

    private fun space(rnd: Random): String = when (rnd.nextInt(8)) {
        0 -> " "
        1 -> "\n  "
        2 -> "\t"
        3 -> "\r\n"
        else -> ""
    }

    private fun stringBody(rnd: Random): String = buildString {
        repeat(rnd.nextInt(12)) {
            when (rnd.nextInt(14)) {
                0 -> append("\\\"")
                1 -> append("\\\\")
                2 -> append("\\/")
                3 -> append("\\n")
                4 -> append("\\t")
                5 -> append("\\u00e9")
                6 -> append("\\ud83c\\udfac")
                7 -> append("é")
                8 -> append("الرحلة")
                9 -> append("[{}],:")
                10 -> append(' ')
                else -> append(('a' + rnd.nextInt(26)))
            }
        }
    }

    private fun quoted(rnd: Random) = "\"" + stringBody(rnd) + "\""

    private fun scalar(rnd: Random): String = when (rnd.nextInt(12)) {
        0 -> "${rnd.nextInt(100_000)}"
        1 -> "-${rnd.nextInt(100)}.${rnd.nextInt(100)}"
        2 -> "1.5e3"
        3 -> "true"
        4 -> "false"
        5 -> "null"
        6 -> "\"null\""
        7 -> "abc${rnd.nextInt(9)}"
        8 -> "\"\""
        else -> quoted(rnd)
    }

    private fun value(rnd: Random, depth: Int = 0): String = when {
        depth < 2 && rnd.nextInt(8) == 0 -> "[" + (0 until rnd.nextInt(3)).joinToString(",") { space(rnd) + value(rnd, depth + 1) } + "]"
        depth < 2 && rnd.nextInt(8) == 0 -> "{" + (0 until rnd.nextInt(3)).joinToString(",") { "\"k$it\":" + value(rnd, depth + 1) } + "}"
        else -> scalar(rnd)
    }

    private fun key(rnd: Random): String {
        val name = if (rnd.nextInt(3) == 0) otherKeys[rnd.nextInt(otherKeys.size)] else knownKeys[rnd.nextInt(knownKeys.size)]
        return when (rnd.nextInt(10)) {
            0 -> name // sans guillemets (toléré)
            1 -> "\"" + name.replace("_", "\\u005f") + "\"" // échappement dans la clé
            else -> "\"$name\""
        }
    }

    private fun element(rnd: Random): String = when (rnd.nextInt(14)) {
        0 -> "42"
        1 -> "\"texte\""
        2 -> "[1,2]"
        3 -> "null"
        4 -> "{}"
        else -> "{" + (0 until 1 + rnd.nextInt(8)).joinToString(",") { space(rnd) + key(rnd) + space(rnd) + ":" + space(rnd) + value(rnd) } + space(rnd) + "}"
    }

    private fun list(rnd: Random): String =
        "[" + space(rnd) + (0 until rnd.nextInt(30)).joinToString(",") { space(rnd) + element(rnd) + space(rnd) } + "]"

    // ----------------------------------------------------------------- Tests

    @Test
    fun `random server lists give the elements of the previous decoding`() {
        val rnd = Random(136)
        var elements = 0
        var named = 0
        repeat(3_000) {
            val body = list(rnd)
            val live = reference(body, LiveStream.serializer())
            assertEquals(body, live, read(body, StreamFields.LIVE))
            assertEquals(body, reference(body, VodStream.serializer()), read(body, StreamFields.VOD))
            assertEquals(body, reference(body, SeriesStream.serializer()), read(body, StreamFields.SERIES))
            elements += live.size
            named += live.count { it.name.isNotEmpty() }
        }
        assertTrue("corpus assez riche : $elements éléments, $named nommés", elements > 20_000 && named > 2_000)
    }

    @Test
    fun `values cut between two reads give the same elements`() {
        val rnd = Random(1360)
        repeat(600) {
            val body = list(rnd)
            val expected = reference(body, SeriesStream.serializer())
            for (size in tinyBuffers) assertEquals("$size octets : $body", expected, read(body, StreamFields.SERIES, size))
        }
    }

    @Test
    fun `typical lists keep every expected field, numbers as written`() {
        val body = """[
            {"num":1,"name":"FR - Le Grand Voyage","stream_type":"movie","stream_id":123,"stream_icon":"https://example.invalid/a.jpg",
             "rating":7.5,"rating_5based":3.75,"added":"1700000000","is_adult":"0","category_id":"45","category_ids":[45],
             "container_extension":"mkv","custom_sid":null,"direct_source":"","trailer":"{\"x\":[1]}"},
            {"stream_id":"124","name":null,"rating":null}
        ]"""
        val expected = listOf(
            VodStream("123", "FR - Le Grand Voyage", "https://example.invalid/a.jpg", "7.5", "mkv", "45", "1700000000"),
            VodStream("124", "", null, null, null, null, null),
        )
        assertEquals(expected, read(body, StreamFields.VOD))
        assertEquals(reference(body, VodStream.serializer()), read(body, StreamFields.VOD))
    }

    @Test
    fun `malformed elements and nested values for kept fields are skipped, the last duplicate wins`() {
        val body = """[{"stream_id":"1","name":"Valide 1"}, 42, "texte", [1,2], null, true,
            {"stream_id":"2","name":{"a":1}}, {"stream_id":"3","name":["x"]}, {"stream_id":"4","name":{"a":1},"name":"Valide 4"},
            {"stream_id":"5","name":"avant","name":[1]}, {"stream_id":"6","name":"Valide 6"}]"""
        assertEquals(listOf("1", "4", "6"), read(body, StreamFields.LIVE).map { it.streamId })
        assertEquals(reference(body, LiveStream.serializer()), read(body, StreamFields.LIVE))
    }

    @Test
    fun `empty, object and byte order mark answers`() {
        assertEquals(emptyList<LiveStream>(), read("", StreamFields.LIVE))
        assertEquals(emptyList<LiveStream>(), read(" [ ] ", StreamFields.LIVE))
        val single = """{"stream_id":"9","name":"Seul"}"""
        assertEquals(reference(single, LiveStream.serializer()), read(single, StreamFields.LIVE))
        assertEquals(listOf("1"), read("﻿[{\"stream_id\":\"1\"}]", StreamFields.LIVE).map { it.streamId })
    }

    @Test
    fun `a truncated answer or an invalid escape is an unexpected answer, like before`() {
        for (body in listOf("""[{"stream_id":"1","name":"coupé""", """[{"stream_id":"1"},""", """[{"stream_id":"1"}""", """[{"name":"\q"}]""")) {
            assertThrows(body, SerializationException::class.java) { reference(body, LiveStream.serializer()) }
            val error = assertThrows(body, IOException::class.java) { read(body, StreamFields.LIVE) }
            assertEquals("Réponse inattendue du serveur.", error.message)
        }
    }

    @Test
    fun `a large list spanning many buffers reads every element`() {
        val body = (1..20_000).joinToString(",", "[", "]") { """{"stream_id":"$it","name":"Chaîne $it é\"x\"","plot":"${"long ".repeat(20)}"}""" }
        val items = read(body, StreamFields.LIVE)
        assertEquals(20_000, items.size)
        assertEquals("20000", items.last().streamId)
        assertEquals("Chaîne 7 é\"x\"", items[6].name)
    }
}
