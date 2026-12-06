package com.techgorb.iptv.nativeapp.data

/** Converts provider duration hints to the player's single millisecond timeline. */
object PlaybackTimelinePolicy {
    fun durationMillis(values: Iterable<String?>): Long? {
        values.forEach { rawValue ->
            val raw = rawValue?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", true) } ?: return@forEach
            val parsed = parseDuration(raw)
            if (parsed != null) return parsed
        }
        return null
    }

    fun parseDuration(rawValue: String): Long? {
        val raw = rawValue.trim()
        if (raw.isEmpty()) return null
        val tmdbStyle = Regex("(?i)^(?:(\\d+)\\s*h)?\\s*(?:(\\d+)\\s*m)?$").matchEntire(raw)
        if (tmdbStyle != null && (tmdbStyle.groupValues[1].isNotBlank() || tmdbStyle.groupValues[2].isNotBlank())) {
            val hours = tmdbStyle.groupValues[1].toLongOrNull() ?: 0L
            val minutes = tmdbStyle.groupValues[2].toLongOrNull() ?: 0L
            if (hours < 0L || minutes < 0L || (hours > 0L && minutes > 59L)) return null
            val result = (hours * 3600L + minutes * 60L) * 1000L
            return result.takeIf { it in 1_000L..(24L * 60L * 60L * 1000L) }
        }
        val parts = raw.split(':')
        val millis = when (parts.size) {
            3 -> {
                val hours = parts[0].toLongOrNull() ?: return null
                val minutes = parts[1].toLongOrNull() ?: return null
                val seconds = parts[2].toDoubleOrNull() ?: return null
                if (hours < 0L || minutes !in 0..59 || seconds < 0.0 || seconds >= 60.0) return null
                ((hours * 3600L + minutes * 60L) * 1000L) + (seconds * 1000.0).toLong()
            }
            2 -> {
                val minutes = parts[0].toLongOrNull() ?: return null
                val seconds = parts[1].toDoubleOrNull() ?: return null
                if (minutes < 0L || seconds < 0.0 || seconds >= 60.0) return null
                (minutes * 60L * 1000L) + (seconds * 1000.0).toLong()
            }
            1 -> {
                val numeric = raw.toDoubleOrNull() ?: return null
                when {
                    numeric <= 0.0 -> return null
                    numeric > 86_400.0 -> numeric.toLong() // already milliseconds
                    else -> (numeric * 1000.0).toLong() // provider duration is seconds
                }
            }
            else -> return null
        }
        return millis.takeIf { it in 1_000L..(24L * 60L * 60L * 1000L) }
    }

    fun progressPermille(positionMs: Long, durationMs: Long): Int? {
        if (durationMs <= 0L) return null
        return ((positionMs.coerceAtLeast(0L).coerceAtMost(durationMs) * 1000L) / durationMs)
            .toInt().coerceIn(0, 1000)
    }
}
