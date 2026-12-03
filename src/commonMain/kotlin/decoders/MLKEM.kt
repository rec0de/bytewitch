package decoders

import BWAnnotatedData
import BWGenericData
import BWGenericSequence
import BWString
import ByteWitchDecoder
import ByteWitchResult
import ParseCompanion
import bitmage.BitString
import bitmage.nibbleEntropy
import bitmage.untilIndex
import kotlin.math.ceil

object MLKEM: ByteWitchDecoder, ParseCompanion() {
    override val name = "ML-KEM"

    private enum class Type {
        ENCAP_KEY, CIPHERTEXT
    }

    private data class Params(val k: Int, val q: Int)

    private val characteristicSizes = mapOf<Int, Set<Pair<String, Type>>>(
        800 to setOf(Pair("ML-KEM-512", Type.ENCAP_KEY)),
        1184 to setOf(Pair("ML-KEM-768", Type.ENCAP_KEY)),
        1568 to setOf(Pair("ML-KEM-1024", Type.ENCAP_KEY), Pair("ML-KEM-1024", Type.CIPHERTEXT)),
        768 to setOf(Pair("ML-KEM-512", Type.CIPHERTEXT)),
        1088 to setOf(Pair("ML-KEM-768", Type.CIPHERTEXT))
    )

    private val params = mapOf<String, Params>(
        "ML-KEM-512" to Params(q = 3329, k = 2),
        "ML-KEM-768" to Params(q = 3329, k = 3),
        "ML-KEM-1024" to Params(q = 3329, k = 4),
    )

    override fun decode(data: ByteArray, sourceOffset: Int, inlineDisplay: Boolean): ByteWitchResult {
        val variant = characteristicSizes[data.size]!!

        val results = mutableListOf<ByteWitchResult?>()

        for((name, type) in variant) {
            Logger.tag("ML-KEM", "testing $name $type")
            val parameters = params[name]!!
            if(type == Type.ENCAP_KEY)
                results.add(decodeEncapKey(data, sourceOffset, name, parameters))
            else
                results.add(decodeCiphertext(data, sourceOffset, name, parameters))
        }

        return results.filterNotNull().first()
    }

    private fun decodeEncapKey(data: ByteArray, sourceOffset: Int, name: String, par: Params): ByteWitchResult? {
        /*
        we'll do something with this later
        val tBits = (256 * par.k * 12)
        val tBytes = ceil(tBits.toDouble() / 8).toInt()
        val t = data.untilIndex(tBytes)

        val bits = BitString(BitString.BitFragment(t, tBits))
        val coefficients = bits.splitIntoIntegerChunks(12)
        Logger.tag("ML-KEM", coefficients.joinToString(", "))*/

        return BWGenericSequence(listOf(
            BWString("Possible $name encapsulation key", Pair(-1, -1)),
            // use BWAnnotatedData to avoid nested decoding
            BWAnnotatedData("", data, Pair(sourceOffset, sourceOffset+data.size))
        ), Pair(sourceOffset, sourceOffset+data.size))
    }

    private fun decodeCiphertext(data: ByteArray, sourceOffset: Int, name: String, par: Params): ByteWitchResult? {

        // TODO: actually do sth here lol

        return BWGenericSequence(listOf(
            BWString("Possible $name ciphertext", Pair(-1, -1)),
            // use BWAnnotatedData to avoid nested decoding
            BWAnnotatedData("", data, Pair(sourceOffset, sourceOffset+data.size))
        ), Pair(sourceOffset, sourceOffset+data.size))
    }
}