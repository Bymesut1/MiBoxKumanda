package com.bymesut1.miboxremote

object IrEncoder {

    const val FREQ = 38000

    /**
     * Xiaomi IR: 20 bit = [8 bit cihaz][8 bit fonksiyon][4 bit xor kontrol]
     * Her 2 bit bir boşluk süresiyle kodlanır. Süreler gerçek Mi Box kayıtlarından.
     * Çerçeve iki kez gönderilir.
     */
    fun xiaomi(dev: Int, func: Int): IntArray {
        val d = dev and 0xFF
        val f = func and 0xFF
        val check = ((d shr 4) xor (d and 15) xor (f shr 4) xor (f and 15)) and 15
        val value = (d shl 12) or (f shl 4) or check

        val frame = ArrayList<Int>()
        frame.add(1150)
        frame.add(560)
        for (i in 9 downTo 0) {
            val v = (value shr (i * 2)) and 3
            frame.add(700)
            frame.add(560 + v * 310)
        }
        frame.add(700)

        val p = ArrayList<Int>(frame)
        p.add(13000)
        p.addAll(frame)
        return p.toIntArray()
    }
}
