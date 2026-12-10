package decoders

import BWAnnotatedData
import BWGenericSequence
import BWString
import ByteWitchDecoder
import ByteWitchResult
import ParseCompanion
import bitmage.BitString
import bitmage.fromIndex
import bitmage.untilIndex
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

object MLKEM: ByteWitchDecoder, ParseCompanion() {
    override val name = "ML-KEM"

    private enum class Type {
        ENCAP_KEY, CIPHERTEXT
    }

    private data class Params(val k: Int, val q: Int, val du: Int)

    private val characteristicSizes = mapOf<Int, Set<Pair<String, Type>>>(
        800 to setOf(Pair("ML-KEM-512", Type.ENCAP_KEY)),
        1184 to setOf(Pair("ML-KEM-768", Type.ENCAP_KEY)),
        1568 to setOf(Pair("ML-KEM-1024", Type.ENCAP_KEY), Pair("ML-KEM-1024", Type.CIPHERTEXT)),
        768 to setOf(Pair("ML-KEM-512", Type.CIPHERTEXT)),
        1088 to setOf(Pair("ML-KEM-768", Type.CIPHERTEXT))
    )

    private val params = mapOf<String, Params>(
        "ML-KEM-512" to Params(q = 3329, k = 2, du = 10),
        "ML-KEM-768" to Params(q = 3329, k = 3, du = 10),
        "ML-KEM-1024" to Params(q = 3329, k = 4, du = 11),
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
        val tBits = (256 * par.k * 12)
        val tBytes = tBits / 8
        val t = data.untilIndex(tBytes)

        // ...annoying bit packing
        // 0xabcdef -> 0xdab, 0xefc
        (0 until tBytes / 3).forEach { i ->
            val firstCoefficient = t[i*3].toInt() or ((t[i*3+1].toInt() and 0x0f) shl 8)
            val secondCoefficient =  (t[i*3+2].toInt() shl 4) or (t[i*3+1].toInt() shr 4)
            if(firstCoefficient < par.q && secondCoefficient < par.q)
                return null
        }

        return BWGenericSequence(listOf(
            BWString("$name encapsulation key", Pair(-1, -1)),
            // use BWAnnotatedData to avoid nested decoding
            BWAnnotatedData("", data, Pair(sourceOffset, sourceOffset+data.size))
        ), Pair(sourceOffset, sourceOffset+data.size))
    }

    private fun decodeCiphertext(data: ByteArray, sourceOffset: Int, name: String, par: Params): ByteWitchResult? {
        // get k polynomials u
        val u = data.untilIndex((256 * par.k * par.du) / 8)
        val coefficients = BitString(u).chunks(par.du)

        val scale = binSizeScalingFactor(par)
        val threshold = (par.q shr par.du)
        val biasedCoefficients = coefficients.count { isBiasedBin(it.toInt(), scale, threshold) }
        val numBiasedBins = par.q % (1 shl par.du)
        val baseBinSize = par.q / (1 shl par.du)

        // number of biased coefficients follows a binomial distribution
        val pBiasedIfKem = ((numBiasedBins.toDouble() * (baseBinSize + 1)) / par.q)
        val mean = pBiasedIfKem * par.k * 256
        val standardDeviation = sqrt(par.k * 256 * pBiasedIfKem * (1-pBiasedIfKem))

        Logger.tag("ML-KEM", "$numBiasedBins biased bins, expecting $mean if ML-KEM")
        Logger.tag("ML-KEM", "biased coefficients: $biasedCoefficients")

        // we'll approximate using the normal approximation (ok since we expect at least 150 hits per class >>5)
        // estimate probability of <= x biased coefficients given proper ciphertext
        val z = ((biasedCoefficients+0.5) - mean) / standardDeviation

        // if the observed number of biased coefficients is observed in less than 2.5% of cases (much less for ML-KEM-1024, which is more distinctive), we abort parsing here (probably not ML-KEM)
        if((name != "ML-KEM-1024" && z <= -1.96) || (z <= -4.0))
            throw Exception("ML-KEM: too few coefficients in biased bins ($biasedCoefficients, expected $mean, z = $z)")

        val c2Start = (256 * par.k * par.du) / 8

        val c1fragments = mutableListOf<ByteWitchResult>(BWString("c1", Pair(-1, -1)))
        val bytesPerPolynomial = (par.du * 256) / 8

        (0 until par.k).forEach { i ->
            c1fragments.add(BWAnnotatedData("", data.sliceArray(i * bytesPerPolynomial until (i+1)*bytesPerPolynomial), Pair(sourceOffset+i*bytesPerPolynomial, sourceOffset+(i+1)*bytesPerPolynomial)))
        }

        val c1 = BWGenericSequence(c1fragments, Pair(sourceOffset, sourceOffset+c2Start))


        val c2 = BWGenericSequence(listOf(
            BWString("c2", Pair(-1, -1)),
            BWAnnotatedData("", data.fromIndex(c2Start), Pair(sourceOffset + c2Start, sourceOffset+data.size))
        ), Pair(sourceOffset+c2Start, sourceOffset+data.size))


        return BWGenericSequence(listOf(
            BWString("$name ciphertext", Pair(-1, -1)),
            c1,
            c2
        ), Pair(sourceOffset, sourceOffset+data.size))
    }

    private fun binSizeScalingFactor(par: Params): Double {
        // the standard says not to use floating point but that can't stop me bc i can't read
        return par.q / (1 shl (par.du + 1)).toDouble()
    }

    private fun isBiasedBin(y: Int, scale: Double, threshold: Int): Boolean {
        // ok, so:
        // the compression in ML-KEM maps coefficients in Zq (~12bit) to 10 or 11 bits
        // coefficients are uniform in Zq, and multiple of them (necessarily) get mapped to the same 10 bit bin
        // due to integer rounding this that, some bins receive more coefficients (those bins that are larger after rounding)
        // we want to check which coefficients we encounter belong to such larger bins
        val upperEnd = floor((2 * y + 1) * scale)
        val lowerEnd = floor((2 * y - 1) * scale)

        val binSize = (upperEnd - lowerEnd)
        return binSize > threshold
    }
}