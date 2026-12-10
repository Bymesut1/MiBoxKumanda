package com.bymesut1.miboxremote

object IrEncoder {

    /** Profil 0 = A (38 kHz, Broadlink kayıtları), profil 1 = B (36 kHz, Pronto kayıtları) */
    fun freq(profile: Int): Int = if (profile == 1) 36000 else 38000

    /**
     * Xiaomi IR: 20 bit = [8 bit cihaz][8 bit fonksiyon][4 bit xor kontrol]
     * Her 2 bit bir boşluk süresiyle kodlanır. Çerçeve iki kez gönderilir.
     */
    fun xiaomi(dev: Int, func: Int, profile: Int = 0): IntArray {
        val d = dev and 0xFF
        val f = func and 0xFF
        val check = ((d shr 4) xor (d and 15) xor (f shr 4) xor (f and 15)) and 15
        val value = (d shl 12) or (f shl 4) or check

        val b = profile == 1
        val hdrOn = if (b) 1000 else 1150
        val hdrOff = if (b) 580 else 560
        val mark = if (b) 580 else 700
        val base = if (b) 580 else 560
        val step = if (b) 290 else 310
        val gap = if (b) 12700 else 13000

        val frame = ArrayList<Int>()
        frame.add(hdrOn)
        frame.add(hdrOff)
        for (i in 9 downTo 0) {
            val v = (value shr (i * 2)) and 3
            frame.add(mark)
            frame.add(base + v * step)
        }
        frame.add(mark)

        val p = ArrayList<Int>(frame)
        p.add(gap)
        p.addAll(frame)
        return p.toIntArray()
    }
}
