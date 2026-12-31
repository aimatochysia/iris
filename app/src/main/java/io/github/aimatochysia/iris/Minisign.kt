package io.github.aimatochysia.iris

import java.io.InputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.util.Base64

/** Checks Ed25519 minisign signatures. Android 9 to 12 have no Ed25519 of their own, so the check is written out here. It handles only public data. */
object Minisign {
    /** True when [sig] (a whole .minisig file) is a valid signature of [data] by [key] (the base64 line of a .pub file, starting with "RW"). */
    fun verify(key: String, sig: String, data: InputStream): Boolean = runCatching {
        val pk = Base64.getDecoder().decode(key.trim()); require(pk.size == 42 && String(pk, 0, 2, Charsets.ISO_8859_1) == "Ed"); val pub = pk.copyOfRange(10, 42)
        val lines = sig.lines().map { it.trimEnd('\r') }.dropLastWhile { it.isBlank() }; require(lines.size == 4 && lines[2].startsWith(COMMENT))
        // "ED" signs the BLAKE2b hash of the file. The oldest form, "Ed", signs the file itself and isn't accepted.
        val s = Base64.getDecoder().decode(lines[1]); require(s.size == 74 && String(s, 0, 2, Charsets.ISO_8859_1) == "ED")
        require(s.copyOfRange(2, 10).contentEquals(pk.copyOfRange(2, 10))) { "signed by another key" }
        val one = s.copyOfRange(10, 74); val comment = lines[2].removePrefix(COMMENT).toByteArray()
        ed25519(pub, blake2b(data), one) && ed25519(pub, one + comment, Base64.getDecoder().decode(lines[3]))
    }.getOrDefault(false)

    private const val COMMENT = "trusted comment: "
    private val TWO = BigInteger.valueOf(2) // BigInteger.TWO is only there from Android 13
    private val P = TWO.pow(255) - BigInteger.valueOf(19)
    private val L = TWO.pow(252) + BigInteger("27742317777372353535851937790883648493")
    private val D = (BigInteger.valueOf(-121665) * BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val I = TWO.modPow((P - BigInteger.ONE) / BigInteger.valueOf(4), P)

    private class Pt(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger) {
        operator fun plus(o: Pt): Pt {
            val a = ((y - x) * (o.y - o.x)).mod(P); val b = ((y + x) * (o.y + o.x)).mod(P)
            val c = (TWO * t * o.t * D).mod(P); val d = (TWO * z * o.z).mod(P)
            val e = b - a; val f = d - c; val g = d + c; val h = b + a
            return Pt((e * f).mod(P), (g * h).mod(P), (f * g).mod(P), (e * h).mod(P))
        }
        fun times(k: BigInteger): Pt { var r = ZERO; for (i in k.bitLength() - 1 downTo 0) { r += r; if (k.testBit(i)) r += this }; return r }
        fun same(o: Pt) = (x * o.z - o.x * z).mod(P).signum() == 0 && (y * o.z - o.y * z).mod(P).signum() == 0
    }
    private val ZERO = Pt(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
    private val B = point(ByteArray(32) { if (it == 0) 0x58 else 0x66 })!!

    private fun little(b: ByteArray) = BigInteger(1, b.reversedArray())
    private fun point(b: ByteArray): Pt? {
        val c = b.copyOf(); val sign = (c[31].toInt() shr 7) and 1; c[31] = (c[31].toInt() and 0x7f).toByte()
        val y = little(c); if (y >= P) return null
        val y2 = y * y; val x2 = ((y2 - BigInteger.ONE) * (D * y2 + BigInteger.ONE).modInverse(P)).mod(P)
        var x = x2.modPow((P + BigInteger.valueOf(3)) / BigInteger.valueOf(8), P)
        if ((x * x - x2).mod(P).signum() != 0) x = (x * I).mod(P)
        if ((x * x - x2).mod(P).signum() != 0 || (x.signum() == 0 && sign == 1)) return null
        if (x.testBit(0) != (sign == 1)) x = P - x
        return Pt(x, y, BigInteger.ONE, (x * y).mod(P))
    }
    private fun ed25519(pub: ByteArray, msg: ByteArray, sig: ByteArray): Boolean {
        if (sig.size != 64) return false
        val r = sig.copyOf(32); val s = little(sig.copyOfRange(32, 64)); if (s >= L) return false
        val a = point(pub) ?: return false; val rp = point(r) ?: return false
        val k = little(MessageDigest.getInstance("SHA-512").run { update(r); update(pub); digest(msg) }).mod(L)
        return B.times(s).same(rp + a.times(k))
    }

    @OptIn(ExperimentalUnsignedTypes::class)
    private val IV = ulongArrayOf(0x6a09e667f3bcc908u, 0xbb67ae8584caa73bu, 0x3c6ef372fe94f82bu, 0xa54ff53a5f1d36f1u, 0x510e527fade682d1u, 0x9b05688c2b3e6c1fu, 0x1f83d9abfb41bd6bu, 0x5be0cd19137e2179u).toLongArray()
    private val SIGMA = arrayOf("0123456789abcdef", "ea489fd61c02b753", "b8c052fdae367194", "7931dcbe265a40f8", "905724afe1bc683d", "2c6a0b834d75fe19", "c51fed4a0763928b", "db7ec13950f4862a", "6fe9b308c2d714a5", "a2847615fb9e3cd0")

    internal fun blake2b(input: InputStream): ByteArray {
        val h = IV.copyOf(); h[0] = h[0] xor 0x01010040L
        val m = LongArray(16); val v = LongArray(16); var total = 0L
        fun g(a: Int, b: Int, c: Int, d: Int, x: Long, y: Long) {
            v[a] += v[b] + x; v[d] = (v[d] xor v[a]).rotateRight(32); v[c] += v[d]; v[b] = (v[b] xor v[c]).rotateRight(24)
            v[a] += v[b] + y; v[d] = (v[d] xor v[a]).rotateRight(16); v[c] += v[d]; v[b] = (v[b] xor v[c]).rotateRight(63)
        }
        fun block(b: ByteArray, last: Boolean) {
            for (i in 0..15) { var w = 0L; for (j in 7 downTo 0) w = (w shl 8) or (b[i * 8 + j].toLong() and 0xff); m[i] = w }
            for (i in 0..7) { v[i] = h[i]; v[i + 8] = IV[i] }
            v[12] = v[12] xor total; if (last) v[14] = v[14].inv()
            for (r in 0..11) {
                val s = SIGMA[r % 10]; fun w(i: Int) = m[Character.digit(s[i], 16)]
                g(0, 4, 8, 12, w(0), w(1)); g(1, 5, 9, 13, w(2), w(3)); g(2, 6, 10, 14, w(4), w(5)); g(3, 7, 11, 15, w(6), w(7))
                g(0, 5, 10, 15, w(8), w(9)); g(1, 6, 11, 12, w(10), w(11)); g(2, 7, 8, 13, w(12), w(13)); g(3, 4, 9, 14, w(14), w(15))
            }
            for (i in 0..7) h[i] = h[i] xor v[i] xor v[i + 8]
        }
        fun fill(b: ByteArray): Int { var n = 0; while (n < b.size) { val k = input.read(b, n, b.size - n); if (k < 0) break; n += k }; return n }
        // the final block is flagged, so always hold one back until the next read shows whether more follows
        var cur = ByteArray(128); var n = fill(cur)
        while (n == 128) { val next = ByteArray(128); val k = fill(next); if (k == 0) break; total += 128; block(cur, false); cur = next; n = k }
        total += n; block(cur, true)
        return ByteArray(64) { (h[it / 8] ushr (8 * (it % 8))).toByte() }
    }
}
