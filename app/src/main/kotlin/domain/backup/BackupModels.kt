package com.dunihuliapps.myglidingassistant.domain.backup

import kotlinx.serialization.Serializable

/**
 * Backup zip layout:
 *   manifest.json, flights.json, gliders.json, airfields.json
 *   trips/        flight KML tracks
 *   map_images/   flight map images
 *   glider_images/
 *
 * File references in the JSON are paths relative to the zip root, so a backup can be restored
 * into any install regardless of where that install keeps its files.
 */
@Serializable
data class BackupManifest(
    val formatVersion: Int,
    val appVersion: String,
    val exportedAt: Long,
    val flightsCount: Int,
)

@Serializable
data class FlightBackup(
    val date: String? = null,
    val takeOffTime: Long? = null,
    val landingTime: Long? = null,
    val overallDistance: Float,
    val maxDistance: Float,
    val kml: String? = null,
    val duration: Long,
    val maxAlt: Double,
    val name: String? = null,
    val imageFileName: String? = null,
    val firstPilot: String? = null,
    val secondPilot: String? = null,
    val glider: String? = null,
    val airfield: String? = null,
)

@Serializable
data class GliderBackup(
    val type: String,
    val callsign: String,
    val seats: Int,
    val ratio: Int,
    val gliderImage: String? = null,
)

@Serializable
data class AirfieldBackup(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val isHome: Boolean = false,
)

data class RestoreResult(
    val flightsRestored: Int,
    val flightsSkipped: Int,
    val glidersRestored: Int,
    val airfieldsRestored: Int,
)

class InvalidBackupException(message: String, cause: Throwable? = null) : Exception(message, cause)
