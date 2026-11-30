package data.model

import java.text.SimpleDateFormat
import java.util.Locale

/** Format of [Flight.date], written when a flight is saved (i.e. when it ended). */
private const val FLIGHT_DATE_PATTERN = "dd-MM-yyyy 'at' HH:mm"

/** Parses a [Flight.date] string to epoch millis, or null if it can't be read. */
fun parseFlightDate(date: String?): Long? = date?.let {
    runCatching { SimpleDateFormat(FLIGHT_DATE_PATTERN, Locale.getDefault()).parse(it)?.time }.getOrNull()
}

/**
 * Best known time of a flight, for chronological ordering: landing time, then take-off time,
 * then the save time in [Flight.date] for flights recorded before those were stored.
 */
fun flightTime(landingTime: Long?, takeOffTime: Long?, date: String?): Long =
    landingTime ?: takeOffTime ?: parseFlightDate(date) ?: 0L

val Flight.flightTime: Long
    get() = flightTime(landingTime, takeOffTime, date)
