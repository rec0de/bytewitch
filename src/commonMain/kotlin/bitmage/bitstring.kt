package bitmage

import kotlin.math.ceil
import kotlin.math.min

class BitString(private val backing: ByteArray, private val bitLength: Int) {

    constructor(bytes: ByteArray) : this(bytes, bytes.size * 8)

    fun chunks(length: Int): List<UInt> {
        val n = bitLength / length

        return (0 until n).map { i -> readBitsLE(i * length, length) }
    }

    fun readBitsLE(offset: Int, length: Int): UInt {
        check(length <= 32) { "BitString: can't read more than 32 bits at a time" }
        check(offset + length <= bitLength) { "BitString: not enough bits (want $length at offset $offset, have $bitLength)" }
        if(length == 0)
            return 0u

        var res = 0u
        var gotBits = 0
        var eOffset = offset
        var eLength = length

        //Logger.tag("BitString", "read start")

        while(gotBits < length) {
            val byte = backing[eOffset / 8].toUInt()
            val intraByteOffset = eOffset % 8
            val reading = min(8 - intraByteOffset, eLength)

            val maskTopBits = 8 - intraByteOffset - reading
            val mask = (((1u shl maskTopBits) - 1u) shl (8 - maskTopBits)) xor 0xffu
            val bits = (byte and mask) shr intraByteOffset

            //Logger.tag("BitString", "reading $reading from byte with offset $intraByteOffset, masking $maskTopBits, mask ${mask.toString(16)}")
            //Logger.tag("BitString", bits.toString(2))

            res = res or (bits shl gotBits)

            eOffset += reading
            gotBits += reading
            eLength -= reading
        }

        return res
    }


}