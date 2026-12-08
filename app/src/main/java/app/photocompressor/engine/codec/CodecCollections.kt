package app.photocompressor.engine.codec

/**
 * Minimal growable byte buffer (unsynchronised alternative to ByteArrayOutputStream).
 */
internal class ByteSink(initialCapacity: Int = 8192) {
    private var buf = ByteArray(initialCapacity.coerceAtLeast(16))
    var size: Int = 0
        private set

    private fun ensure(extra: Int) {
        val needed = size + extra
        if (needed < 0) throw OutOfMemoryError("ByteSink overflow")
        if (needed > buf.size) {
            val doubled = if (buf.size > (Int.MAX_VALUE - 8) / 2) Int.MAX_VALUE - 8 else buf.size * 2
            buf = buf.copyOf(maxOf(doubled, needed))
        }
    }

    fun write(b: Int) {
        ensure(1)
        buf[size++] = b.toByte()
    }

    fun write(src: ByteArray, off: Int = 0, len: Int = src.size) {
        ensure(len)
        System.arraycopy(src, off, buf, size, len)
        size += len
    }

    fun writeInt(v: Int) {
        ensure(4)
        buf[size] = (v ushr 24).toByte()
        buf[size + 1] = (v ushr 16).toByte()
        buf[size + 2] = (v ushr 8).toByte()
        buf[size + 3] = v.toByte()
        size += 4
    }

    /** Direct access to the backing array; valid bytes are `[0, size)`. */
    fun backingArray(): ByteArray = buf

    fun toByteArray(): ByteArray = buf.copyOf(size)
}

/**
 * Open-addressing Int -> non-negative Int hash map without boxing. Absent keys yield -1.
 * Capacity grows automatically (load factor 0.5).
 */
internal class IntIntMap(expected: Int = 64) {
    private var keys: IntArray
    private var values: IntArray
    private var mask: Int
    var size: Int = 0
        private set

    init {
        var cap = 16
        while (cap < expected * 2) cap = cap shl 1
        keys = IntArray(cap)
        values = IntArray(cap) { -1 }
        mask = cap - 1
    }

    private fun slot(key: Int): Int {
        val h = key * -0x61c88647 // golden-ratio multiplicative hash
        return (h xor (h ushr 16)) and mask
    }

    /** Returns the value for [key] or -1. */
    operator fun get(key: Int): Int {
        var i = slot(key)
        while (true) {
            val v = values[i]
            if (v < 0) return -1
            if (keys[i] == key) return v
            i = (i + 1) and mask
        }
    }

    /** Stores [value] (must be >= 0) for [key], replacing any previous value. */
    fun put(key: Int, value: Int) {
        require(value >= 0)
        if ((size + 1) * 2 > keys.size) grow()
        var i = slot(key)
        while (true) {
            val v = values[i]
            if (v < 0) {
                keys[i] = key
                values[i] = value
                size++
                return
            }
            if (keys[i] == key) {
                values[i] = value
                return
            }
            i = (i + 1) and mask
        }
    }

    private fun grow() {
        val oldKeys = keys
        val oldValues = values
        val cap = oldKeys.size shl 1
        keys = IntArray(cap)
        values = IntArray(cap) { -1 }
        mask = cap - 1
        size = 0
        for (i in oldKeys.indices) if (oldValues[i] >= 0) put(oldKeys[i], oldValues[i])
    }

    /** Calls [action] for every entry (iteration order unspecified). */
    inline fun forEach(action: (key: Int, value: Int) -> Unit) {
        val k = keysArray()
        val v = valuesArray()
        for (i in k.indices) if (v[i] >= 0) action(k[i], v[i])
    }

    @PublishedApi internal fun keysArray(): IntArray = keys
    @PublishedApi internal fun valuesArray(): IntArray = values
}
