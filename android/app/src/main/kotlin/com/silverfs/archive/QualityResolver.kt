package com.silverfs.archive

/**
 * User quality overrides (spec §2.3 用家覆寫 / §9 Q15). Class defaults stay
 * 92 / 80 / 60 / 75; an override is clamped to a sane band so a typo can never
 * produce a near-lossless or garbage file.
 */
object QualityResolver {
    const val MIN_Q = 40
    const val MAX_Q = 100

    fun resolve(clsKey: String, overrides: Map<String, Int>, fallback: Int): Int {
        if (!overrides.containsKey(clsKey)) return fallback
        val raw = overrides[clsKey]
        if (raw == null) return fallback
        if (raw < MIN_Q) return MIN_Q
        if (raw > MAX_Q) return MAX_Q
        return raw
    }

    /** Parses "person=95, docs=65" from the settings field; junk tokens are dropped. */
    fun parseOverrides(text: String): Map<String, Int> {
        val out = mutableMapOf<String, Int>()
        for (token in text.split(",")) {
            val kv = token.split("=")
            if (kv.size != 2) continue
            val key = kv[0].trim().lowercase()
            val val_ = kv[1].trim()
            if (key.isEmpty() || val_.isEmpty()) continue
            val n = try {
                val_.toInt()
            } catch (e: Exception) {
                continue
            }
            if (n < MIN_Q || n > MAX_Q) continue
            out[key] = n
        }
        return out
    }
}
