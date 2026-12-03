package decoders

import BWAnnotatedData
import BWGenericSequence
import BWString
import ByteWitchDecoder
import ByteWitchResult
import ParseCompanion
import bitmage.nibbleEntropy
import bitmage.untilIndex

object MLDSA: ByteWitchDecoder, ParseCompanion() {
    override val name = "ML-DSA"

    private enum class Type {
        SIGNATURE, PUBKEY
    }

    private data class Params(val lambda: Int, val omega: Int, val gamma1: Int, val k: Int, val l: Int)

    private val characteristicSizes = mapOf<Int, Pair<String, Type>>(
        1312 to Pair("ML-DSA-44", Type.PUBKEY),
        1952 to Pair("ML-DSA-65", Type.PUBKEY),
        2592 to Pair("ML-DSA-87", Type.PUBKEY),
        2420 to Pair("ML-DSA-44", Type.SIGNATURE),
        3309 to Pair("ML-DSA-65", Type.SIGNATURE),
        4627 to Pair("ML-DSA-87", Type.SIGNATURE),
    )

    private val params = mapOf<String, Params>(
        "ML-DSA-44" to Params(lambda = 128, omega = 80, gamma1 = 17, k = 4, l = 4),
        "ML-DSA-65" to Params(lambda = 192, omega = 55, gamma1 = 19, k = 6, l = 5),
        "ML-DSA-87" to Params(lambda = 256, omega = 75, gamma1 = 19, k = 8, l = 7),
    )

    override fun decode(data: ByteArray, sourceOffset: Int, inlineDisplay: Boolean): ByteWitchResult {
        val variant = characteristicSizes[data.size]!!

        return if(variant.second == Type.PUBKEY)
            decodePubkey(data, sourceOffset)
        else
            decodeSignature(data, sourceOffset)
    }

    // detecting these by size is the best we can do for single payloads
    // (technically, 10bit coefficients are biased against 0/1023, but that's hard to detect on a single key)
    private fun decodePubkey(data: ByteArray, sourceOffset: Int): ByteWitchResult {

        val variant = characteristicSizes[data.size]!!
        val hash = data.untilIndex(32)
        val hashEntropy = hash.nibbleEntropy()

        // hash is uniformly random and should have high entropy
        check(hashEntropy >= 3.7){ "ML-DSA: pubkey hash has low entropy $hashEntropy" }

        return BWAnnotatedData("Possible ${variant.first} ${variant.second}", data, Pair(sourceOffset, sourceOffset+data.size))
    }

    private fun decodeSignature(data: ByteArray, sourceOffset: Int): ByteWitchResult {
        parseOffset = 0
        val variant = characteristicSizes[data.size]!!
        Logger.tag("ML-DSA", "${variant.first} / ${variant.second}")
        val params = params[variant.first]!!

        // commitment hash c
        val hash = readBytes(data, params.lambda/4)
        val hashEntropy = hash.nibbleEntropy()
        // hash is uniformly random and should have high entropy
        check(hashEntropy >= 3.7){ "ML-DSA: signature hash has low entropy $hashEntropy" }

        val metadata = BWString("${variant.first} Signature", Pair(-1, -1))

        val hashRes = BWAnnotatedData("Hash c̃", hash, Pair(sourceOffset, sourceOffset+parseOffset))

        var start = sourceOffset + parseOffset
        val coefficients = readBytes(data, 32 * params.l * (params.gamma1 + 1))
        val coefRes = BWAnnotatedData("Coefficients", coefficients, Pair(start, parseOffset+sourceOffset))

        start = sourceOffset + parseOffset
        val hint = readBytes(data, params.omega + params.k)
        check(validateHint(hint, params)){ "ML-DSA: signature hint is malformed" }
        val hintRes = BWAnnotatedData("Hint", hint, Pair(start, parseOffset+sourceOffset))


        return BWGenericSequence(listOf(metadata, hashRes, coefRes, hintRes), Pair(sourceOffset, sourceOffset+parseOffset))
    }

    private fun validateHint(hint: ByteArray, params: Params): Boolean {
        var index = 0

        // hints encoded for k different polynomials
        (0 until params.k).forEach { i ->

            // hint[omega + i] gives the end position of the hints for polynomial i
            // --> can't point at anything we already parsed, and can't point past omega
            val hintEndPos = hint[params.omega + i]
            if(hintEndPos < index || hintEndPos > params.omega) {
                //Logger.tag("ML-DSA", "hint end position $hintEndPos out of range $index-${params.omega}")
                return false
            }


            val hintStartPos = index
            while(index < hintEndPos) {
                if(index > hintStartPos && hint[index - 1].toUByte() >= hint[index].toUByte()) {
                    //Logger.tag("ML-DSA", "hint non-increasing at $index")
                    return false
                }
                index += 1
            }
        }

        // rest of omega bytes has to be zero
        if((index until params.omega).any { hint[it].toInt() != 0 }) {
            //Logger.tag("ML-DSA", "hint tail non-zero")
            return false
        }

        return true
    }


}