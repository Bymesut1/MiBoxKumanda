package com.bymesut1.miboxremote

object IrEncoder {

    /**
     * Xiaomi IR (RC-MM benzeri): 20 bit = [8 bit cihaz][8 bit fonksiyon][4 bit xor kontrol]
     * Taşıyıcı 36 kHz.
     */
    fun xiaomi(dev: Int, func: Int): IntArray {
        val d = dev and 0xFF
        val f = func and 0xFF
        val check = ((d shr 4) xor (d and 15) xor (f shr 4) xor (f and 15)) and 15
        val value = (d shl 12) or (f shl 4) or check

        val p = ArrayList<Int>()
        p.add(417)
        p.add(278)
        for (i in 9 downTo 0) {
            val v = (value shr (i * 2)) and 3
            p.add(167)
            p.add(278 + v * 167)
        }
        p.add(167)
        return p.toIntArray()
    }
}
