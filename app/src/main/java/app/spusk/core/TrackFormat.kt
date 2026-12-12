package app.spusk.core

import java.io.Reader
import java.time.Instant
import java.time.OffsetDateTime

/** The track file: one CSV line per GPS fix, appended as it arrives, so a crash loses nothing. */
object TrackFormat {
    const val HEADER = "time,lat,lon,alt,baro,speed,accuracy,turns"

    fun line(s: Sample) = listOf(
        s.t, s.lat, s.lon, r(s.alt), s.baro?.let(::r) ?: "", r(s.speed), r(s.acc), s.turns,
    ).joinToString(",")

    private fun r(v: Double) = Math.round(v * 100) / 100.0

    /** Null for the header and for a line cut off by a crash. */
    fun parse(line: String): Sample? {
        val f = line.split(",")
        if (f.size != 8) return null
        return Sample(
            t = f[0].toLongOrNull() ?: return null,
            lat = f[1].toDoubleOrNull() ?: return null,
            lon = f[2].toDoubleOrNull() ?: return null,
            alt = f[3].toDoubleOrNull() ?: return null,
            baro = f[4].toDoubleOrNull(),
            speed = f[5].toDoubleOrNull() ?: return null,
            acc = f[6].toDoubleOrNull() ?: return null,
            turns = f[7].toIntOrNull() ?: return null,
        )
    }

    fun read(reader: Reader): Sequence<Sample> = reader.buffered().lineSequence().mapNotNull(::parse)

    fun writeGpx(samples: Sequence<Sample>, name: String, out: Appendable) {
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        out.append("<gpx version=\"1.1\" creator=\"Spusk\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        out.append("<trk><name>").append(name).append("</name><trkseg>\n")
        for (s in samples) {
            if (s.acc > RunDetector.MAX_ACCURACY) continue
            out.append("<trkpt lat=\"${s.lat}\" lon=\"${s.lon}\"><ele>${s.alt}</ele>")
            out.append("<time>${Instant.ofEpochMilli(s.t)}</time></trkpt>\n")
        }
        out.append("</trkseg></trk></gpx>\n")
    }

    /**
     * A track of another app. GPX has no speed: it is the distance from the previous point over the time.
     * Points without a time are skipped.
     */
    fun fromGpx(text: String): List<Sample> {
        val out = mutableListOf<Sample>()
        for (point in text.split("<trkpt").drop(1)) {
            val lat = attribute("lat", point) ?: continue
            val lon = attribute("lon", point) ?: continue
            val time = tag("time", point)?.let(::date) ?: continue
            val alt = tag("ele", point)?.toDoubleOrNull() ?: 0.0
            var s = Sample(time, lat, lon, alt, baro = null, speed = 0.0, acc = 10.0, turns = 0)
            val last = out.lastOrNull()
            if (last != null) {
                if (s.t <= last.t) continue
                s = s.copy(speed = haversine(last, s) / ((s.t - last.t) / 1000.0))
            }
            out += s
        }
        return out
    }

    private fun attribute(name: String, point: String): Double? {
        val found = point.indexOf("$name=")
        if (found < 0) return null
        return point.substring(found + name.length + 1).drop(1).takeWhile { it != '"' && it != '\'' }.toDoubleOrNull()
    }

    private fun tag(name: String, point: String): String? {
        val open = point.indexOf("<$name>")
        if (open < 0) return null
        val from = open + name.length + 2
        val close = point.indexOf("</$name>", from)
        return if (close < 0) null else point.substring(from, close).trim()
    }

    /** 2026-12-12T09:30:00Z, with or without parts of a second. Epoch ms. */
    private fun date(text: String): Long? =
        runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
}
