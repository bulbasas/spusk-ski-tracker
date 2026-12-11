package app.spusk.core

import java.io.Reader
import java.time.Instant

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
}
