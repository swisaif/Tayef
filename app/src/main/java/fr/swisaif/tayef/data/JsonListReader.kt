package fr.swisaif.tayef.data

import java.io.IOException
import java.io.InputStream

/**
 * Champs lus d'un élément d'une grande liste du serveur (ticket #136) : [names] dans l'ordre, puis [build] qui reçoit leurs
 * valeurs au même index (`null` si absent ou `null` dans la réponse).
 */
class ListFields<T : Any>(val names: List<String>, val build: (Array<String?>) -> T)

/**
 * Lecteur en flux d'une grande liste JSON du serveur (ticket #136) : `[ {…}, {…}, … ]`, lue octet par octet sans jamais
 * construire d'arbre. Seuls les champs [names] sont gardés et décodés (UTF-8) ; tous les autres sont sautés sans rien créer
 * ni décoder (les longs résumés des séries, par exemple). Avant, chaque élément était décodé en arbre JSON complet (une
 * quinzaine de champs) puis converti : deux passes, et des milliers d'objets par lot pour des champs jamais utilisés.
 *
 * Même tolérance que le décodage `kotlinx.serialization` qu'il remplace (`ignoreUnknownKeys`, `isLenient`,
 * `coerceInputValues`, élément mal formé ignoré), vérifiée par `JsonListReaderTest` :
 * - un élément qui n'est pas un objet (nombre, texte, tableau, `null`) est ignoré ;
 * - un champ gardé dont la dernière valeur est un objet ou un tableau rend l'élément invalide : il est ignoré ;
 * - nombres, `true` et `false` sont rendus tels qu'écrits (« 12 », « 7.5 ») ; `null` (sans guillemets) rend `null` ;
 * - clé en double : la dernière valeur gagne ; clés et textes sans guillemets acceptés ;
 * - une réponse qui n'est pas un tableau est lue comme une suite de valeurs (une réponse objet donne un seul élément).
 *
 * Un JSON tronqué ou une séquence d'échappement invalide lèvent une [IOException] (« Réponse inattendue du serveur. »).
 * Les octets structurants (guillemets, accolades, virgules…) sont tous ASCII : en UTF-8, aucun octet d'un caractère
 * multi-octets ne peut être pris pour l'un d'eux, d'où la lecture directe des octets.
 */
internal class JsonListReader(
    private val input: InputStream,
    private val names: List<String>,
    bufferBytes: Int = BUFFER_BYTES,
) {

    private val buf = ByteArray(bufferBytes.coerceAtLeast(MIN_BUFFER_BYTES))
    private var pos = 0
    private var limit = 0

    /** Texte décodé (clé ou valeur lue par le chemin général). */
    private val text = StringBuilder(64)

    /** Octets d'un texte en cours, pas encore décodés (chemin général, à cheval sur plusieurs lectures). */
    private var raw = ByteArray(256)
    private var rawLength = 0

    private val nameBytes: List<ByteArray> = names.map { it.toByteArray(Charsets.UTF_8) }
    private val values = arrayOfNulls<String>(names.size)
    private val nested = BooleanArray(names.size)

    private var started = false
    private var inArray = false
    private var done = false

    /** Valeurs du prochain élément valide (index de [names]), valables jusqu'à l'appel suivant ; `null` à la fin. */
    fun next(): Array<String?>? {
        while (advance()) {
            if (readElement()) return values
        }
        return null
    }

    // ------------------------------------------------------------------ Structure

    /** Se place sur le prochain élément ; faux à la fin de la liste. */
    private fun advance(): Boolean {
        if (done) return false
        if (!started) {
            started = true
            skipByteOrderMark()
            return when (peekNonSpace()) {
                EOF -> finish()
                OPEN_ARRAY -> {
                    pos++
                    inArray = true
                    if (peekNonSpace() == CLOSE_ARRAY) {
                        pos++
                        finish()
                    } else {
                        true
                    }
                }
                else -> true
            }
        }
        val c = peekNonSpace()
        if (!inArray) return if (c == EOF) finish() else true
        return when (c) {
            COMMA -> {
                pos++
                if (peekNonSpace() == CLOSE_ARRAY) {
                    pos++
                    finish()
                } else {
                    true
                }
            }
            CLOSE_ARRAY -> {
                pos++
                finish()
            }
            else -> throw malformed()
        }
    }

    private fun finish(): Boolean {
        done = true
        return false
    }

    /** Lit un élément ; vrai s'il est un objet valide, ses champs gardés dans [values]. */
    private fun readElement(): Boolean {
        if (peekNonSpace() != OPEN_OBJECT) {
            skipValue()
            return false
        }
        pos++
        values.fill(null)
        nested.fill(false)
        if (peekNonSpace() == CLOSE_OBJECT) {
            pos++
            return true
        }
        while (true) {
            val index = readKey()
            if (peekNonSpace() != COLON) throw malformed()
            pos++
            if (index < 0) skipValue() else readField(index)
            when (peekNonSpace()) {
                COMMA -> {
                    pos++
                    if (peekNonSpace() == CLOSE_OBJECT) {
                        pos++
                        break
                    }
                }
                CLOSE_OBJECT -> {
                    pos++
                    break
                }
                else -> throw malformed()
            }
        }
        for (isNested in nested) if (isNested) return false
        return true
    }

    /** Index de la clé lue dans [names], ou -1 pour un champ à sauter. */
    private fun readKey(): Int {
        text.setLength(0)
        when (peekNonSpace()) {
            QUOTE -> {
                pos++
                // Cas courant : clé sans échappement, entière dans le tampon, comparée sur place.
                val end = plainStringEnd()
                if (end >= 0) {
                    val index = indexOfName(pos, end)
                    pos = end + 1
                    return index
                }
                readString()
            }
            EOF -> throw malformed()
            else -> readLiteral()
        }
        for (i in names.indices) if (text.contentEquals(names[i])) return i
        return -1
    }

    private fun readField(index: Int) {
        when (peekNonSpace()) {
            QUOTE -> {
                pos++
                val end = plainStringEnd()
                if (end >= 0) {
                    values[index] = decode(pos, end)
                    pos = end + 1
                } else {
                    text.setLength(0)
                    readString()
                    values[index] = text.toString()
                }
                nested[index] = false
            }
            OPEN_OBJECT, OPEN_ARRAY -> {
                skipValue()
                values[index] = null
                nested[index] = true
            }
            EOF -> throw malformed()
            else -> {
                // Cas courant : nombre entier dans le tampon, lu sur place.
                val end = literalEnd()
                if (end > pos) {
                    values[index] = if (isNull(pos, end)) null else decode(pos, end)
                    pos = end
                } else {
                    text.setLength(0)
                    readLiteral()
                    values[index] = if (text.contentEquals(NULL)) null else text.toString()
                }
                nested[index] = false
            }
        }
    }

    /** Octets `buf[start, end[` en texte : ASCII copié tel quel, sinon décodé en UTF-8. */
    private fun decode(start: Int, end: Int): String {
        for (i in start until end) {
            if (buf[i] < 0) return String(buf, start, end - start, Charsets.UTF_8)
        }
        return String(buf, start, end - start, Charsets.ISO_8859_1)
    }

    private fun isNull(start: Int, end: Int): Boolean =
        end - start == 4 && buf[start].toInt() == 'n'.code && buf[start + 1].toInt() == 'u'.code &&
            buf[start + 2].toInt() == 'l'.code && buf[start + 3].toInt() == 'l'.code

    /** Fin d'une valeur sans guillemets qui commence à [pos], si elle se termine dans le tampon ; sinon -1. */
    private fun literalEnd(): Int {
        var i = pos
        while (i < limit) {
            if (endsLiteral(buf[i].toInt())) return i
            i++
        }
        return -1
    }

    /** Index dans [names] des octets `buf[start, end[`, ou -1. */
    private fun indexOfName(start: Int, end: Int): Int {
        val length = end - start
        for (i in nameBytes.indices) {
            val name = nameBytes[i]
            if (name.size != length) continue
            var same = true
            for (k in 0 until length) {
                if (buf[start + k] != name[k]) {
                    same = false
                    break
                }
            }
            if (same) return i
        }
        return -1
    }

    private fun skipValue() {
        when (peekNonSpace()) {
            QUOTE -> {
                pos++
                skipString()
            }
            OPEN_OBJECT, OPEN_ARRAY -> skipNested()
            EOF -> throw malformed()
            else -> skipLiteral()
        }
    }

    /** Saute une valeur sans guillemets (au moins un octet), sans la décoder. */
    private fun skipLiteral() {
        var length = 0
        while (true) {
            if (pos == limit && !fill()) break
            var i = pos
            while (i < limit && !endsLiteral(buf[i].toInt())) i++
            length += i - pos
            val stopped = i < limit
            pos = i
            if (stopped) break
        }
        if (length == 0) throw malformed()
    }

    /** Saute un objet ou un tableau entier, chaînes comprises (les crochets d'une chaîne ne comptent pas). */
    private fun skipNested() {
        var depth = 0
        while (true) {
            when (readByte()) {
                QUOTE -> skipString()
                OPEN_OBJECT, OPEN_ARRAY -> depth++
                CLOSE_OBJECT, CLOSE_ARRAY -> if (--depth == 0) return
            }
        }
    }

    // --------------------------------------------------------------- Lexèmes

    /**
     * Position du guillemet fermant d'un texte qui commence à [pos], s'il est entier dans le tampon et sans échappement ;
     * sinon -1 (chemin général par [readString]).
     */
    private fun plainStringEnd(): Int {
        var i = pos
        while (i < limit) {
            val b = buf[i].toInt()
            if (b == QUOTE) return i
            if (b == BACKSLASH) return -1
            i++
        }
        return -1
    }

    /** Texte entre guillemets (le guillemet ouvrant déjà lu), séquences d'échappement décodées, ajouté à [text]. */
    private fun readString() {
        rawLength = 0
        while (true) {
            var i = pos
            while (i < limit) {
                val b = buf[i].toInt()
                if (b == QUOTE || b == BACKSLASH) break
                i++
            }
            appendRaw(pos, i)
            pos = i
            if (pos == limit) {
                if (!fill()) throw malformed()
                continue
            }
            val b = buf[pos++].toInt()
            // Un échappement est ASCII : il ne coupe jamais un caractère multi-octets, le texte avant lui se décode seul.
            flushRaw()
            if (b == QUOTE) return
            text.append(readEscape())
        }
    }

    private fun skipString() {
        while (true) {
            var i = pos
            while (i < limit) {
                val b = buf[i].toInt()
                if (b == QUOTE || b == BACKSLASH) break
                i++
            }
            pos = i
            if (pos == limit) {
                if (!fill()) throw malformed()
                continue
            }
            if (buf[pos++].toInt() == QUOTE) return
            readEscape()
        }
    }

    private fun readEscape(): Char = when (readByte()) {
        QUOTE -> '"'
        BACKSLASH -> '\\'
        '/'.code -> '/'
        'b'.code -> '\b'
        'f'.code -> '\u000C'
        'n'.code -> '\n'
        'r'.code -> '\r'
        't'.code -> '\t'
        'u'.code -> {
            var code = 0
            repeat(4) {
                val b = readByte()
                val digit = if (b < 0x80) Character.digit(b, 16) else -1
                if (digit < 0) throw malformed()
                code = code * 16 + digit
            }
            code.toChar()
        }
        else -> throw malformed()
    }

    /** Valeur ou clé sans guillemets (nombre, `true`, `null`, texte toléré), décodée dans [text] ; au moins un octet. */
    private fun readLiteral() {
        rawLength = 0
        while (true) {
            if (pos == limit && !fill()) break
            var i = pos
            while (i < limit && !endsLiteral(buf[i].toInt())) i++
            appendRaw(pos, i)
            val stopped = i < limit
            pos = i
            if (stopped) break
        }
        if (rawLength == 0) throw malformed()
        flushRaw()
    }

    private fun endsLiteral(b: Int): Boolean =
        b == SPACE || b == TAB || b == LF || b == CR || b == COMMA || b == COLON || b == OPEN_OBJECT || b == CLOSE_OBJECT ||
            b == OPEN_ARRAY || b == CLOSE_ARRAY || b == QUOTE

    private fun appendRaw(from: Int, to: Int) {
        val count = to - from
        if (count <= 0) return
        if (rawLength + count > raw.size) raw = raw.copyOf(maxOf(raw.size * 2, rawLength + count))
        System.arraycopy(buf, from, raw, rawLength, count)
        rawLength += count
    }

    private fun flushRaw() {
        if (rawLength > 0) text.append(String(raw, 0, rawLength, Charsets.UTF_8))
        rawLength = 0
    }

    // --------------------------------------------------------------- Lecture

    private fun skipByteOrderMark() {
        while (limit - pos < BOM.size && fill()) Unit
        if (limit - pos >= BOM.size && (BOM.indices).all { buf[pos + it] == BOM[it] }) pos += BOM.size
    }

    /** Prochain octet hors espaces (0 à 255), sans l'avancer ; [EOF] à la fin. */
    private fun peekNonSpace(): Int {
        while (true) {
            if (pos == limit && !fill()) return EOF
            val b = buf[pos].toInt() and 0xFF
            if (b == SPACE || b == TAB || b == LF || b == CR) pos++ else return b
        }
    }

    private fun readByte(): Int {
        if (pos == limit && !fill()) throw malformed()
        return buf[pos++].toInt() and 0xFF
    }

    /** Lit d'autres octets en gardant ceux pas encore lus ; faux à la fin du flux. */
    private fun fill(): Boolean {
        if (pos > 0) {
            System.arraycopy(buf, pos, buf, 0, limit - pos)
            limit -= pos
            pos = 0
        }
        if (limit == buf.size) return true
        while (true) {
            val n = input.read(buf, limit, buf.size - limit)
            if (n < 0) return false
            if (n > 0) {
                limit += n
                return true
            }
        }
    }

    private fun malformed() = IOException(MALFORMED)

    private companion object {
        const val BUFFER_BYTES = 64 * 1024

        /** Assez pour la marque d'ordre des octets ; les tests lisent avec de tout petits tampons. */
        const val MIN_BUFFER_BYTES = 4
        const val EOF = -1
        const val SPACE = 0x20
        const val TAB = 0x09
        const val LF = 0x0A
        const val CR = 0x0D
        const val QUOTE = 0x22
        const val BACKSLASH = 0x5C
        const val COMMA = 0x2C
        const val COLON = 0x3A
        const val OPEN_OBJECT = 0x7B
        const val CLOSE_OBJECT = 0x7D
        const val OPEN_ARRAY = 0x5B
        const val CLOSE_ARRAY = 0x5D
        const val NULL = "null"
        const val MALFORMED = "Réponse inattendue du serveur."
        val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    }
}
