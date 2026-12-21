package app.klipino

import app.klipino.core.QrCode
import java.util.Base64
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class QrCodeTest {
    // Text bytes that fit into versions 1 to 40 at level M, and into versions 36 to 40 at level L.
    private val capacityM = intArrayOf(14, 26, 42, 62, 84, 106, 122, 152, 180, 213, 251, 287, 331, 362, 412, 450, 504, 560, 624, 666,
        711, 779, 857, 911, 997, 1059, 1125, 1190, 1264, 1370, 1452, 1538, 1628, 1722, 1809, 1911, 1989, 2099, 2213, 2331)
    private val capacityL36 = intArrayOf(2431, 2563, 2699, 2809, 2953)
    private val alphabet = "abcdefghijklmnopqrstuvwxyz ABCDEFGHIJKLMNOPQRSTUVWXYZ 0123456789"

    /** A fixed text of [bytes] one-byte characters. */
    private fun sample(bytes: Int) = String(CharArray(bytes) { alphabet[(it * 7 + it / 13) % alphabet.length] })
    private fun encode(text: String) = QrCode.encode(text) ?: throw AssertionError("no code for a text of ${text.length} characters")

    /** The modules row by row, eight per byte with the first one in the highest bit, as Base64. */
    private fun packed(m: QrCode.Matrix): String {
        val bytes = ByteArray((m.size * m.size + 7) / 8)
        for (y in 0 until m.size) for (x in 0 until m.size) {
            val i = y * m.size + x
            if (m[x, y]) bytes[i / 8] = (bytes[i / 8].toInt() or (0x80 shr i % 8)).toByte()
        }
        return Base64.getEncoder().encodeToString(bytes)
    }

    /** What is left when a check word is divided by its polynomial; 0 for a valid word. */
    private fun remainder(word: Int, bits: Int, polynomial: Int, degree: Int): Int {
        var rest = word
        for (i in bits - 1 downTo degree) if (rest shr i and 1 != 0) rest = rest xor (polynomial shl (i - degree))
        return rest
    }

    /** Checks everything that does not depend on the text, for a code of the given version and level (0 = M, 1 = L). */
    private fun assertStructure(m: QrCode.Matrix, version: Int, level: Int) {
        val n = m.size
        assertEquals(17 + 4 * version, n)
        // Finder patterns with their light separators in three corners.
        for ((left, top) in listOf(0 to 0, n - 7 to 0, 0 to n - 7)) for (dy in -1..7) for (dx in -1..7) {
            val x = left + dx
            val y = top + dy
            if (x !in 0 until n || y !in 0 until n) continue
            val ring = maxOf(abs(dx - 3), abs(dy - 3))
            assertEquals("finder module $x,$y in version $version", ring != 2 && ring != 4, m[x, y])
        }
        // Timing lines alternate, starting dark.
        for (i in 8 until n - 8) {
            assertEquals("timing row at $i in version $version", i % 2 == 0, m[i, 6])
            assertEquals("timing column at $i in version $version", i % 2 == 0, m[6, i])
        }
        assertTrue("dark module in version $version", m[8, n - 8])
        // Every version above 1 has an alignment pattern near the bottom-right corner.
        if (version > 1) for (dy in -2..2) for (dx in -2..2)
            assertEquals("alignment module in version $version", maxOf(abs(dx), abs(dy)) != 1, m[n - 7 + dx, n - 7 + dy])
        // Format information: two equal copies, a valid check word, and the expected level.
        var format = 0
        var formatCopy = 0
        for (i in 0 until 15) {
            val first = if (i < 8) m[8, if (i < 6) i else i + 1] else m[if (i < 9) 15 - i else 14 - i, 8]
            val second = if (i < 8) m[n - 1 - i, 8] else m[8, n - 15 + i]
            if (first) format = format or (1 shl i)
            if (second) formatCopy = formatCopy or (1 shl i)
        }
        assertEquals("format copies in version $version", format, formatCopy)
        assertEquals("format check bits in version $version", 0, remainder(format xor 0x5412, 15, 0x537, 10))
        assertEquals("level in version $version", level, (format xor 0x5412) shr 13)
        // Version information from version 7 on: two equal copies, a valid check word, the version itself.
        if (version >= 7) {
            var info = 0
            var infoCopy = 0
            for (i in 0 until 18) {
                if (m[i / 3, n - 11 + i % 3]) info = info or (1 shl i)
                if (m[n - 11 + i % 3, i / 3]) infoCopy = infoCopy or (1 shl i)
            }
            assertEquals("version copies in version $version", info, infoCopy)
            assertEquals("version check bits in version $version", 0, remainder(info, 18, 0x1F25, 12))
            assertEquals(version, info shr 12)
        }
    }

    @Test fun emptyAndTooLongTextsGiveNoCode() {
        assertNull(QrCode.encode(""))
        assertEquals(2953, QrCode.MAX_BYTES)
        assertNotNull(QrCode.encode(sample(QrCode.MAX_BYTES)))
        assertNull(QrCode.encode(sample(QrCode.MAX_BYTES + 1)))
        assertNull(QrCode.encode(sample(10_000)))
    }

    @Test fun lengthIsCountedInUtf8Bytes() {
        assertEquals(21, encode("é".repeat(7)).size)    // 14 bytes: still version 1
        assertEquals(25, encode("é".repeat(8)).size)    // 16 bytes: version 2
        assertEquals(177, encode("中".repeat(984)).size) // 2952 bytes
        assertNull(QrCode.encode("中".repeat(985)))      // 2955 bytes
        assertEquals(177, encode("🙂".repeat(738)).size) // 2952 bytes
        assertNull(QrCode.encode("🙂".repeat(739)))      // 2956 bytes
    }

    @Test fun smallestVersionAtLevelMIsUsedWhileTheTextFits() {
        assertStructure(encode("A"), 1, 0)
        for (version in 1..40) {
            assertStructure(encode(sample(capacityM[version - 1])), version, 0)
            if (version < 40) assertStructure(encode(sample(capacityM[version - 1] + 1)), version + 1, 0)
        }
    }

    @Test fun levelSwitchesToLAt2332Bytes() {
        assertStructure(encode(sample(2331)), 40, 0)
        assertStructure(encode(sample(2332)), 36, 1)
        for (i in capacityL36.indices) {
            assertStructure(encode(sample(capacityL36[i])), 36 + i, 1)
            if (i < 4) assertStructure(encode(sample(capacityL36[i] + 1)), 37 + i, 1)
        }
    }

    @Test fun sameTextGivesSameCode() {
        val text = sample(500)
        assertEquals(packed(encode(text)), packed(encode(text)))
        assertNotEquals(packed(encode(text)), packed(encode(text.replaceFirst('a', 'b'))))
    }

    @Test fun largestTextIsEncodedQuickly() {
        val text = sample(QrCode.MAX_BYTES)
        val start = System.nanoTime()
        repeat(20) { encode(text) }
        val millis = (System.nanoTime() - start) / 1_000_000
        assertTrue("20 codes of the largest size took $millis ms", millis < 5_000)
    }

    // Complete codes that were compared module by module with independent encoders and read back
    // with an independent decoder when this test was written: text, version, level, packed modules.
    @Test fun codesMatchTheVerifiedMatrices() {
        for ((text, version, level, modules) in golden) {
            val code = encode(text)
            assertStructure(code, version, level)
            assertEquals("modules of the version $version code", modules, packed(code))
        }
    }

    private data class Golden(val text: String, val version: Int, val level: Int, val modules: String)

    private val golden = listOf(
        Golden("Hello, world!", 1, 0,
            "/gv8EpBurrt1BdusrsF5B/qv4BQAvnPgzGdEu5zKes3osIBD4/m80FWuut6d1Q4uvskEWc/tKQA="),
        Golden("WIFI:T:WPA;S:Home;P:pass;;", 2, 0,
            "/qY/wUdQbpWLt15l26Aa7BPhB/qq/gH1ALdZpcTbWGa9spqnquIq40Oojdnssr1y8qom7f4AWkS/uGvwWDG7oa/t19+O6nplBG40/qdL" +
            "gA=="),
        Golden("Crème brûlée, سلام دنیا, 中文, 🙂", 4, 0,
            "/upRv8Eo5JBulWKLt15N9dut5/LsFAWNB/qqqv4BKwoAi8T+/OrmXimkqhYfr7pMO0fu8piyyiSechwC1GxIbHtrDg8FqYCrqoFgxy/y" +
            "9I/yBcB3uR2GQUPtbAy1NnQaM01Yy9a0+YBRVMT/qjSrMEI88Tuvop+V0RSIUujD3DEEkPaU/vFiWIA="),
        Golden(sample(150), 8, 0,
            "/s6dvty/wQAYVHXQbpvaaF5rt1qOiSyl26xlvuwC7BZwcRLxB/qqqqqq/gGfjGDeAIvIf/TLfMKzFJvBsZftDcsB6xw0tfw0T0soK+ot" +
            "35Po6BVa28LITrH/YAApEPZ7kyRPCse12IzcabWToZHnptuDv0+GMURghZBmrJEdbpy0qBVt+FOpP2Tf1E/p8XskZYkV6t2CsZ6o5HK9" +
            "H+NGE/W8+lL/Er3IiJKsezWX4inLGEYuzFIUUPxggSxEEeEoLH50bzodobDcJ7qQBfMrX0mobgSdpBsDyRbPwkYuc2sqw/7LTF44U0ka" +
            "m3UyGQjhEuoDYVbjyYPmvvkAW10Racc/sKuu8CsQSgLFHtFrr7m/D6/F0fd69tPu6fMImhJXBAdfCjkW/qY1FpqLgA=="),
        Golden(sample(2331), 40, 0,
            "/ktFUpwYNK83duwrMqNOiMmq9+f+P8F2zoIWJ7wzEqlppW2Mv9Fvlousi1BuoiXUltFDpRWoWxp0aKGzIk4RhD2Lt1zvYH7/TBkfdeXT" +
            "M/txzO/1W/a8NduhMcf9vqi/5QN0/oQhX5gl5fo6KsLsESkQRCQmvHfmNkWVrkxZsylEutuVB/qqqqqqqqqqqqqqqqqqqqqqqqqqqv4B" +
            "DbiR8mOPHCPm8TUfSRdYURGli+MAgrBCL7nHmfkgK8+nxAz9Sgz/jA6T52TyFZdsKqDumexNP/M1Anb9x1cJODaZ/o8K5bMfUd9XxI18" +
            "H5k1gJPh2ojIyZKovEeU7NsEeuI+Bm2WTdgKwtGHt/42cS+Wi+m++2/hjtrur767cgjJ7J+/yd3xGNLK9d07gfmm9u6fifqtXOomt54v" +
            "wJizW/cixThQJ0qt7qMW6Zhp0A0KJ+mTvJAsyzET3tReAPtPe9P8xe9fO8oYCeprdX2oZpbxwxw5V5R19HblgMaoDjM5EgTPB2iePoWm" +
            "t9m1lgm2fuaNlnI/XEmkQUiu6rMlfCn10UfiMuovJLbyZyfRcIlSPiWTjVagLRt+GeiNN+x+xI3An85bZyI0BxgW3xTo11kqoKBDY1DR" +
            "Bczt6Txhb8M7s/dW/9/fW4KLd5saZ42lGP/HpTpxM4QBzosgaYzxEtXRUr8zCLuCnWsq89++m2k+PiQsmssc26c8C0Kgg2MTK8Gs/IiK" +
            "smN8k/8cj0AQVbB6DSRYa0VVfqPCxsg+ruVQwu1iqOYQzhK+p4wDxkwm7h+JvG74300c2KRoNb6zcmXnMX3e0ZLvAXgdbEbdcnT/eCP7" +
            "NfpPt9W1/BhVn9SxRvpS2v/RRx2wRzv/xFveckdgNsx+C1jG+ZnkTWuYCWtwy7awau+rsisWuqLoa/rrtq/RQJvRDhxRFG9u0UG9axld" +
            "GBE9mHkdr9Xuv445VvxvOi/V4Sj4Bh1/oard/UqUid5egfirvLwU//czNO/d4nVfQSVm8fqNYbREHOoyoljqCqCV5mgJ3gW0SR09obVZ" +
            "h/dSvqwtR1dde+wWO+oeuNsrMMv4Nf3WZ2K7vq2+7KumMi+OUL77acreODx03xoe+gMmsiF9i+nc1n2DjR5NNHHfCfaysX4WIFUK2NYj" +
            "MIXhSzwruNPqrmImyRtxZyRxLfLYF1jvT/8nW+RfEQ+WYxejSukl4X3QzoDg2iy/9oZDTu31eI3wOnCNdGMiRMqfPs6qdpjZnb6hZOT5" +
            "j+7K/5Qu7+hdEvbmO6Zt7TNaWIs5NxQ60q7MQFjcO2cfSPukrMVw+q4LT7L5aAioQyoXzwT50vNmtWSDryEIkogwYpZOJgE3WbH/Vc4/" +
            "VCsc5T4zDtZFBAsiIz4UTpT12OsEoo19yQx7e3BlW7Cl5yOmdrm7u1mGavKFmuoPCv6X65r/nNpEtvqurYqOrrovUWlZ0JAnvlT+WViE" +
            "akFMuqeqC9qvhc1KihjItLgEi5CZfQ8X4b9lPJHWNlA5Q5wk07CZe7DWmYlls9S82BF/1A8uzc/8y8VrtWK1eDLkM2ssRzoXnQjgTncQ" +
            "ikK7pgyTuEU+M0ZAd29OuqPdqcLmXcEKBoyjGBHw5mkn6L7xYroh5j7jaL+7NLI5Ny6FMLMMSuVqgKq7hckJjCeskOvML7JxX/aNV/tV" +
            "0c/Xszj4X4RvhO9p/3xnSAReOlJGzxbMe/N7xv3f1F1Ukcfyv2wSqPQQa4Yl4rON8mvTjgaxzp3qQR77RRvpC7HaNqcTQjQxsrcZGsie" +
            "EUr84LT60tb/87Iz/sq7/6LzY/pohJ+CaPnYJ/Y3MbXdnadulk2FqnssPwfkvC+KwctLc9PfdXpsl9B+O7ggVp1oGpUL3qvONLqdF5t3" +
            "a0YT00is+VZ2zO/ef4nP054854mpkag2xx6o1422ZIk3kE593DVNNKTkUZkSXutOKvgdo2fO+OBZtQlO7xdDviLJqkKrRi0tGdar42NK" +
            "LrofG9tbZ+hOeKhyE7giPuMtuuodo+t9KGNMhb+JEvhhwRx37tXwxwMG+r9LYlQgWYY5ZrcCyL91v3Dt3uy5/n93vNi6Pk+Hdfsl5V4l" +
            "GdGCei+G1pXw0hV6rx7vMQULf61iRUrRagIBu7uemWieRhKfnvkOiw/KrGyK6rkqc6O8HxxW37poCD3vh9qV0zAm/idsGXOsqyHhPNQq" +
            "tcBtG9Gz7qJzpw1Yyets15LgzxxhyLRbMUSTxcW3c3j8jD35k8A1/979/9t/D2T7YCGF5ugm5XhXth18XyHlkZhprMk/ToCajQeLZY3q" +
            "/ie/i+uYRYxA9an1ClM6J8neLoqgb+mzxerUv7trqfLyo66vJpPbHuPOiPtgZuBHtHmdG8GWY+YNKBdGp3T4W0Zhg11pWpB0QSSL1UyY" +
            "VIxS6soEKzN7P5E/R9zGxdnEO8+a9jNlCyJupHFVkoWdFFl1Vjd0RxhgGR87ujhj5hSy8i1QKDIu1ddDE9u8itv6KtH566IvlTc5+ujv" +
            "z7Yru/iA30/OxlCCRrzC/HqZtEeqeCxfO9pGAK+EQCuc42sjBvqqIToqioCyqRg/qxXkRqQR1WORXI1dGjP3kUBINRPNSLHv1e0cD+Vm" +
            "f+uM3v+PhB+R03351g3vt1Mq/HZ8FlFwz/gfUlyjsmMi99iPl41rkBPNyQYTDkR6CaSciIzaJXrSGZ1qN6JfP4fNiNE2T0Cg3sDHPTKb" +
            "6qMke+OenuciRxuFeXafFATvPlpj3QzpWweCzt0uQSsOVWPS8yXATRcXtz8d796hr/eWyB4H5NW9RucMhxlUKwkn2Acadd1g0KiDtCXa" +
            "54N3zeNi8sVSjUe0iN+PiensElj/AIwhxk3axyXozMvvInK6+dXCp6oDkbLWxkWZE6U2lkMKW+E+oLMbduMXgzx6q1AY89gz4USZj3WO" +
            "wO4YV5THwxP3LvaqYonTd7Dax9/e3X8RPc/f22fsgSdEQl/y2AmUT1pR2hwhF92s+PXRRnFJryWYYp9FNFum3q89qXl2BB/BvY+UTpF6" +
            "ZgyFmMjYm2cVONPcyDKv8ksDTiEGPH+WyGesP9rPUFUQuhm1imhtWrq8IXeDVJ0ZEt3ypRiwjp25pR2LSajxbr4KFsJD67Mk8fP79c7s" +
            "bBiPfGAyp6MWKTjbB8oSgWD4F9Q4l9vploSRwoNY9FFLPg96dKlKkBBmUJxsucgsltS4VnKGRXCPN9JGQM6M7PMjsikUDjKej2+u3Qfy" +
            "G7yGqRPiuqd+kPgJUG0Afx3xa523RMWARR43OhQkxTq0cpzoXLhRqGrjL4RPYrF7KCKCBpd4gFPNz8w8z/lkH7f2cf5wfo+3wgn5QhX/" +
            "wzrv+qRPpmRDYL9EXiXcduukxVqslE/x30aatSfmtIF+6vSuzr/N8itg2X62u2KrNRmEmRTachHoOmMVJilxD6BtEXidsdf4kcj6o/q/" +
            "wAQa+2x1/418B/5I8b/9hsgrE5cb8E3LFH2x/fwezu92+f819C+JQVT6Eaj2oyw5Qdm7t3xKAwjoW8ThocGE4bLZCWNquSEM4evnOOau" +
            "qele3mVDcn6EyQ0O+65KrKjqNyO6ld9eraK0U8DgJU4R50zRMiEq2siXiiO13eXOy5nG33ci/8xX4BHvREujtCnJXhH50q6QSa/BUbP7" +
            "+zP16Oz5Zdc57f38R+LyQQyp3SLHCoodlRx14hHw1omqlKpb6oKvN7h34aoEQu/itg6XG8qh3ieeRzuO8H4gaQDG7IyLuDdk+3nKHroq" +
            "uYrBAJJHfiEIkacG0Nxx6y1hWms8o+uPvnDFx+4GDVmREmdTsypZ15D7/l4/Rgzd3jsBTwi8AlIPG7M3Lu/e9wAL1d2Ds3sbRjRTgSpB" +
            "wpAgytjkrx0A2xwZjgq5oFdpMG+eXuu/PHdaFAQVq9G8iUDtS1hgifaP0LxvW+6+rzsyM+zJQ/adxKO6dXrdHRWHcl+KdiOsiliA2VHu" +
            "ablzdmuUImzL91lUSVlH818JW0RwRM3ZulfasSV+PBOzvRYjV3sDRzzs/Gc80xZ/+Ejk4L9LHidzh1pRD039hb5bBernCOwfDCUEmrdi" +
            "uotCBfC8KqgKZG8Y1e6s28czOoboyT9lZuxL/e86MqpfpAmITT65kXTasm21B0YOWY8rcem9sND+cH79IMsfvZxG+V1Xz4VhV/v1FH+m" +
            "RvR8xNCutEdejEd3f3Rs7P3FW7P0SWpScut7O3674H4rqNSqoJ6Mq5S9zq3xfKmx42R/FGfsEXPLCx+m4VGuOPkUH5Tm34HMWvhwqx+8" +
            "ror6IzP/1R73+fKDy7r/OxnCZ1CA9m/qBEm9qO5eDMtDwXvON9TgksZzwUM5kiWA9GJZ1h13TL8Yyg0Je7KdsT69ks6WHt28LfxUzNdu" +
            "oI6Or4xehmI2W3w23Fz5zojWNAmSjAnjGWBm9rQGVIFmfGW+MPovdaRmjNrw/GdMbDtc7q/ZLZJrNVqT6DY7oJZxesOn7bpMdiMq4rBb" +
            "ucmCjROMuPpsc0gTc7UjhBOFkfh14B2QwlXgWyuWagIybIKD7JvT8Qv6fXc7Zs7v0PhAnfXCsO3Skniz/A8V4v7xXON31HpcVk31UBVl" +
            "Q5Hz+PiW+uRtKsUfec3jGEisrfMxpCSYEYW3JFfhOtiK+KIzJ3UW152j6vAyHTYfmzLeNjusPiVMidK0geMVkzx6x3GzDJHspSoiH6k6" +
            "5Qg5gp3wzURyeNgoo2NzJ7k7gakmYMGQg+/sz29+LzWUQGouRMwlWf1Dg3k0X5xk/RAQKGqz1KngHwX1y+6sOi1u78oPj9Hm1Lva0r2D" +
            "UqIfRpLsjqR2T66Z3raysyNOuQ4WOR2Jycq6MoBiITQOPpFXWuCvi+Snshi7fQMRFxZukx5hpwRgzgWriGqhbY8rQWyJPgmHXqd/91xP" +
            "393tsxutY5yhF/WWihp+NTwU8fH//Souopz8BgQgkI2JfCcBTo+Gmk5kqHE2x9QliejOVwXi/4TyvvvaNS+rjPr6ujc/gNvp+oBu9aRo" +
            "9J/G2iV8UisOxNuftHfcosf/mZW2qYuUqopQkrAUuusO0sawn5WqEE2BLxlSK7HXE7seFetx1eP9H/7P0fukn5j8jNvPvWhm/34Rr4yp" +
            "Rv+Svl+F0rYMdoDV6eZkxO9CHmqtq3gqum9Zkumj9bUKt5q5ruj3A0DjlK0/vyIiMq8EoFLzqRX4jqPiV1Ldk8ME96OOmsGs/v4xTZSc" +
            "DdKsojxxp1/oHwz2EssLPQA="),
        Golden(sample(2953), 40, 1,
            "/k9stPHRW901auRoCoQn4Vpww9HqP8FVvIHRm3gq9KcCMLJ9+wchpUEXOVBunLyr+lwl3oT410l2+Hxr2WNAwxuLt1q4ifbNzAGecmtu" +
            "OsPGOfGcdp1wtdukJrf7hHpfhCK2+hUpX74l9/w5WMLsFEI0RvKtHG9CfEZBK1RehJ1HI1OVB/qqqqqqqqqqqqqqqqqqqqqqqqqqqv4A" +
            "28yxW9ANFCfmsUGO6RmWM/E9O8MA+9fwL+P3dP0MSx+Vo2v4zwR/6WJKVTj3Yzc/ksNPC+I1umPG7cGkONO55KqX5IRbUwXwMzwR4gWM" +
            "CpzI+tjJww1O3KWVqXCtI/tqcGm4EOJec1vmI/C+s+/l5o7SdiakpRJvozhQ1o3hUn+H9XJrYc/oR7smNdtETNtu8ORcGuCAqsbCIy3C" +
            "3+pBxh1zgV55D6Eckg3/kRT9CJWLmncu+lGeHqsGGc1GLqwIVKwcKtPdAzKRvq3MOw+3ia4Xp0kJX5Ux5G9El0Lq37qjgmr+1Atvdi+C" +
            "ecGOIKiMUC0i2jtZ+Y15Hz4XpIqmd8gHqGFh3sWcSbvULieHuuTqsuOMlufKLg6CiuGsOdb20e/eRTvw28FC73o3+4XpS3o+nVthjhIr" +
            "xoVksfLPFc3idKUsGOJGi7cuklkclkQInwgRoToxSQI8m0FSl4xlwEwKmHUEmEiOMKsOCRGs86N9wuCNOOOV8nqlDU1SoRT3RVch5Vog" +
            "XoCpsqwwNJSU/FSKXGutiV6+UKvmosONKM0SDmkSrs6MpoRxZRpXoVXoS5sJQ18wRo0H2yfloCc2C+kGEOK3wheSGGDmy/I/sfH76Jr6" +
            "bGMfkAsJ+0wRz5TsD/tz8q+Qx/pUxJf1hGuF8MWGMOxmufDGciF0RavDOKux1gKx9WtrHtLConPpqlVwwrHRCtnRodKPGEWKUXiptRno" +
            "tZGMCeMcT6AeD5efvPgt5n+Xx1z5TsD/sTqm/WQGwxrszh6oeSJslKPC+mufDuAqH4vXkyqvmg25vhxTtrevSGAkhmhYSxGRybd0Glov" +
            "GNHG2iYvJnkPRh18ueKsCOK91TOp+P/av4GU3wgjyBDoHuNDiiIiAt5Twg3LUq0suk/O+Cgnu/DdINO9Pu/KJbE4Btr1xz9iPpLhnlxS" +
            "Ip3wQnzi2mNkiNO89G+oYh9WG+/+eJOOONPtN+cC7JIW/PLiEsS15XgRy4X7fNGgY9jFnURi+4MpI3owMCfK1No9L3k0ifDph4Ewrp1w" +
            "r1xz8mOdclCYMthwxx033RdskWS8OlgGeobl3c28GEMOG+K9Pf1mNtE0MfcAETUgUToR+Rw5X1fUh5AMaCdvaV06shDJwEOGuG8PIVHE" +
            "XmqdNGmTBBlQzhL1xj4wS80gNWthoRRgySQpcTSoqtA9IOPk5NYQl8rllvCtGfL894csZtPCIlxMomR3xxuRw43tdElo0OykFJewzQiC" +
            "hqFouOOGyMItFmfGouBA6rVArYX4P1hg4oC60Vsy/TEAV5W1zYOcpmiPKcEOPI6ByXHPZS2KcPGsA+pz4hGVIjg7otm031gV3RjoXmq8" +
            "FoMT6+wWOqTjVA+QqyfI9OrPAFNOTFkAFjwVyjOtxwf1ghgZVulz5tmsA5zoQRTIWeHX++GNsOPC8JC7IvyisMyMOukNb8NzT/Nry/v4" +
            "Do+z4zn8nxS/m93y+ERniWRBVCdHE/SMcGfCRfC9pG37s8d+oLzKoVR5qykR4rVh82uGUJKoXwUqWRewnxyvM/GCdC0bh/5RMMzjG+CF" +
            "scH6liP7d0+/7nUG/HoXr8nwTvgoxC+O6BRRmvVyyFo9fKeOkIqfC/q49IQghk2tixWF1ogSkRo3AhZclAp+vh1h1ByCTpc9CkKc+qdC" +
            "Tng/ZHnLB/OdqFu+PpiIgA/Vo4GEIyYFo3l8zxTzU3VLlUzc9NNzXiyOhO4qtqOGqdi3pBxocorVughNY8F5QWlV43LkJM03+n5o35WY" +
            "kZFiRSOOGv+qVAYvi9pJVBGFIPG/G9XnuBzy5Fp/Uwnjphxx1oxhw0+nSXnHjcEApwPq6kOjASPG9O69CfAJxKRGrV80pYBJioRA51ww" +
            "3gQdwsDz0hVsmJH4/4ItK9ON1K9CWhp5CCydkpC+M8GdT9i7SF8slu2oWNwkhVho1hh0pueXhK500GFeDJ2XwZs88OfgG9KdHh6RH90N" +
            "lMJXlQmxpF41h80lHrtnSUGwXwR0MKdTCaO/C+XC9KdmpZMMPmbjmfMeGvsySZpHC0RrvcnAgy8T5pVhxj9r7HxJhkx8i5F7+x3O1M+C" +
            "uum9KcENUwnjcs0JZ9YQgg5D41h+kVqjH3MIhl1hyh3zdPQRCcKUXK/KgmLl0JV4xTCuANCOvzQpsHGx0MFhjRBWp33pVgxmFk4/0u4r" +
            "iO9EmTeNjsKsdC9oedKcG1fAjLTDhF34ExU9Rn5Xh491z6QKJHt8z5W4xgh+Os+uGlfG8qo/8dmOKNN/KFm/K9z9yQL8mh1P3xsq+Rox" +
            "j5Xg1v2CJu+5Rb/rxOuUTGBVA8fKXmRvmsFHdyR0V+r5rGsgTsa3pTgq40COpce6KtXpwq1xbEoxONOFFG+KERefKRiGuHG0usMcv9hg" +
            "79g53PquRv/1xF/4To1/xLqK+3j0aK/qyqXIm4tluEEOXvEuF8Bo1WVM4uyOn4X0E3pDk1w/HNCgl0MoQxVjRZezzsi/I1tOdGdJdzAt" +
            "winJ+Vi+FPHt9ESBhoZHh7GYSzgDxAT4lw1SsSSiLmeV5s4BMF8BexMMmKfPOvN+HK9S/ZwyvmgRxhy3oDoRxfOuHm1xIxkgSWAqjDib" +
            "uMsdNCfE1rsXqwvcSgMkGuFOMzklRyRq8N2UimLHkAlkS43h9OuDk1KanAqwUoA+Fj+mNA1CffKtN1PKxvyhy2tJEkyg/XoX5xwfWtCS" +
            "wWugi52IRr258fweEvJCfG1SEOKMFz9hsOGPGPmqPAfo528NqN1wKRp09IX5Tp6WJTjshLp30REMDgqd0xHotGfcAtvwOpZLoSuP6JTx" +
            "Rp3ToX43L8Gsks3BuhQtxBw5SHSkqNMPBqcGvw0CJii9Esc9O8EMf5jFczLm7NtIJ2W14yoR3xQx+H9Uhr6pwLZ1sWFHg2L0OmPGecGP" +
            "KcmPXz0q9tlFHoTxBz4R5CDqef0Bq6LJ10lE1ihguYyWK/DosGBAnGr5SHnk8/C+DOEqOGfF9LvF4mkLH1wQ2A3hQ4Ye/ER3RY7vrSw1" +
            "l58ChDOu8OOcGOIWqMXp0/6HXPQ1xgMzgVp1K+b9wxjgtQzlFTVzdHhealGeLqsOEEmusH0qZ1OcKdFN/+alj4BVovnt3d/X5xn5XhU/" +
            "tfZN/ixI+TRHX0pGE8OsdO+CRsGOJFu9/kc2oFLqrI1o6w5VorWAM6vyUQqgXsDqTxkhQReHOvHCkOEXGg8xHCyxGuGvEWr6btv91Epv" +
            "3oSl+Xoz/4X4CvsrA1/KY/HR7tXGukoHGX/CdKvsOPKIsdAeQ69OcqGBXwXhpToQnkRd1NZLjJxx3LzSu01b0MOFdGkOGH4gOe9N8cKt" +
            "OMN1mu0vU96GNBiGow0xxRtgTsDluyUoRXRAsZXOf1iPRlY+0KvmnuufCmooH+PVkqWz+oRxSRpXt5G1DGwY2kHRR50pUxHIs4G+CPwG" +
            "mOcXqotSOkMVKPC9s/Y1FlLluf/Y88/+ZTwT1xTsDjpiS6YFpTa31qzrqNSxiDOGsOJmufCNwANOjYzqzv15zgWx5SsgevGAnG9g0B1o" +
            "3o1LlRZFOdKMGEGqePJlEKs6lyykscGcfnrnTAIO5cp1hk+Xx1oITsX/pGe2MEifsTrU1LWc9umntOOiymudCBYItOH86V37nRX5wl1z" +
            "9YPZHkmrkXt8S5TMSArzHA+vG+TGegex7fGKdCdMi8CvNeLoYcL/YW9I2cX1/wgjwpm4X/5MOmVcAm2m+U94c9HE8UfG0C8Po9CLE8ju" +
            "392Q92/QRt31xj4IScEijsRKcp3oA+UCUe90YMO9tG9g+lfe1a2MmnCuGOMdJkZj8kkTcxSGSpdV5Xhpw5X/7UhzcqZyZOgxyaA/rbF+" +
            "8CdClNI1CMvmqmZWvhRQTB1w0Vxn4QTakFkIqgkQ3x142Y7UZj5fOf1Ofo+9UQlyJl3zy2C9E/3+UF/7RaEv1RMe+ToX75w5X/8Flp/z" +
            "xY39xk4RFFhBCEeKsKxPIVLGfFksV2vjAiqpzgq1ghpqC6typWv26xRgyrxxGakx4uCNEOvE0RiUDxgahBGdK/EcH/0Sj4JTm/sogE/2" +
            "wQr8hxX/k9nw+QgaIEGGcgkKyiuYNGOGv9ClENTxkNt2+duU/lXhD1khwPTmtzQj4LQAU5XU0TfyWw9NK8qO/O2JJ/4tTwenOPGcsO/4" +
            "VRvHEympZp3wxxgV2E1wziGtxy4Ha6nJkBfBcIMcY4PC9O0cCvvs1786Nq9LpcEcRoFykxwjEA8x3kldhATsQRVzESNOK8OumKdC6nAz" +
            "6t+88jGMOmivK1iRXg+8UteOSu2lhziUjxSrAoxCQRaVOJltVyxrl3/IMOfA/fCPqU9YQvBHmXiEVExhryk14REFpOkRx5g4XwUGRxOY" +
            "uhzeA9uKdCcHQ1avE373G+CGjc+6oRJXplp+C8F6TH5X+E3wTtExVKxUjjRkJqzg4hWy3MuCMIOdC/g3xqUmL46QKRycBozysVoxJnof" +
            "QVvH5xxhyXg4qmR3+kKdCIdCXPy1iuj5FNCtIFB+I+IPC3ZEt50hx0UBp3wQzhRpXgLWVGh9/diPDK5CSAKstq2Gj9iXGG5ifBHF2sPe" +
            "Ywkhfi5VoIyhQOJGaWUY143Sk6NljLzOGP7q1CVCJ1CseyGlcMk/ANk1fc9yEMv8r22dRywRpQRgRv5qeGtJBNUAJPDL0AMngefG9uK1" +
            "KUEuZh/uH54V0ukJioPh5144m0DvkzEqsVRpx1AjD4E3c9O/vC9IaG7Zw/MesXW+McANVxA2b+a0Z/gNpQ/0k1z5Vhxvt34G/QB5QBRV" +
            "G7/EX1+8cOsiR9KcHGXwLMe/qW+CpB2xql41wqmVK+pw0EqsDxVqUE7wxxB/C3HC/KseLdgxHEQZGtM+MfuutYL9Wh1PmZe++y8Vj5Vg" +
            "xvti9e+l1KTKTsucRxtOFK+Cumq9KcFMcCjEguu0w4zwxkoTozg292yEvuwB31xhzxkFKXo1DcKm9K/Ksu8ftMpJ/zKkKtGM/oHHUygg" +
            "1QSmq1hXtnrpTg13fVuvkwA="),
    )
}
