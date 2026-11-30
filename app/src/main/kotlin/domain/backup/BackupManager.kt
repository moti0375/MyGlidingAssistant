package com.dunihuliapps.myglidingassistant.domain.backup

import android.content.Context
import android.net.Uri
import com.dunihuliapps.myglidingassistant.BuildConfig
import com.dunihuliapps.myglidingassistant.data.repositories.airfields.AirfieldsRepository
import com.dunihuliapps.myglidingassistant.data.repositories.flights.FlightsRepository
import com.dunihuliapps.myglidingassistant.data.repositories.gliders.GlidersRepository
import com.dunihuliapps.myglidingassistant.domain.files.path_provider.PathProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import data.model.Flight
import data.model.flightTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject

interface BackupManager {
    /** Builds a backup zip of all flights, gliders and airfields and returns it (in the cache dir). */
    suspend fun createBackup(): File

    /**
     * Restores a backup zip into the app. Existing data is kept: flights, gliders and airfields
     * that already exist are skipped.
     * @throws InvalidBackupException if the file is not a readable backup.
     */
    suspend fun restoreBackup(uri: Uri): RestoreResult
}

class BackupManagerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val flightsRepository: FlightsRepository,
    private val glidersRepository: GlidersRepository,
    private val airfieldsRepository: AirfieldsRepository,
    private val pathProvider: PathProvider,
) : BackupManager {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val gliderImagesDir: File
        get() = File(context.filesDir, GLIDER_IMAGES_DIR)

    override suspend fun createBackup(): File = withContext(Dispatchers.IO) {
        val flights = flightsRepository.getAllFlights().first()
        val gliders = glidersRepository.getAllGliders().first()
        val airfields = airfieldsRepository.getAllAirfields().first()

        val backupDir = File(context.cacheDir, BACKUP_CACHE_DIR).apply {
            deleteRecursively()
            mkdirs()
        }
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
        val zipFile = File(backupDir, "gliding_backup_$stamp.zip")

        ZipOutputStream(FileOutputStream(zipFile).buffered()).use { zip ->
            val addedEntries = mutableSetOf<String>()

            // Adds the file under [folder] and returns its zip-relative path, or null if missing.
            fun addFile(path: String?, folder: String): String? {
                val file = path?.let(::File)?.takeIf { it.isFile } ?: return null
                val entryName = "$folder/${file.name}"
                if (addedEntries.add(entryName)) {
                    zip.putNextEntry(ZipEntry(entryName))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                return entryName
            }

            fun addText(entryName: String, content: String) {
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }

            val flightBackups = flights.map { f ->
                FlightBackup(
                    date = f.date,
                    takeOffTime = f.takeOffTime,
                    landingTime = f.landingTime,
                    overallDistance = f.overallDistance,
                    maxDistance = f.maxDistance,
                    kml = addFile(f.kml, KML_DIR),
                    duration = f.duration,
                    maxAlt = f.maxAlt,
                    name = f.name,
                    imageFileName = addFile(f.imageFileName, MAP_IMAGES_DIR),
                    firstPilot = f.firstPilot,
                    secondPilot = f.secondPilot,
                    glider = f.glider,
                    airfield = f.airfield,
                )
            }
            val gliderBackups = gliders.map { g ->
                GliderBackup(
                    type = g.type,
                    callsign = g.callsign,
                    seats = g.seats,
                    ratio = g.ratio,
                    gliderImage = addFile(g.gliderImage, GLIDER_IMAGES_DIR),
                )
            }
            val airfieldBackups = airfields.map { a ->
                AirfieldBackup(
                    name = a.name,
                    latitude = a.latitude,
                    longitude = a.longitude,
                    isHome = a.isHome,
                )
            }

            addText(
                MANIFEST_JSON,
                json.encodeToString(
                    BackupManifest(
                        formatVersion = FORMAT_VERSION,
                        appVersion = BuildConfig.VERSION_NAME,
                        exportedAt = System.currentTimeMillis(),
                        flightsCount = flightBackups.size,
                    )
                )
            )
            addText(FLIGHTS_JSON, json.encodeToString(flightBackups))
            addText(GLIDERS_JSON, json.encodeToString(gliderBackups))
            addText(AIRFIELDS_JSON, json.encodeToString(airfieldBackups))
        }
        zipFile
    }

    override suspend fun restoreBackup(uri: Uri): RestoreResult = withContext(Dispatchers.IO) {
        val workDir = File(context.cacheDir, RESTORE_CACHE_DIR).apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            unzip(uri, workDir)

            val manifestFile = File(workDir, MANIFEST_JSON)
            if (!manifestFile.isFile) throw InvalidBackupException("Missing $MANIFEST_JSON")
            val manifest = json.decodeFromString<BackupManifest>(manifestFile.readText())
            if (manifest.formatVersion > FORMAT_VERSION) {
                throw InvalidBackupException("Backup format ${manifest.formatVersion} is newer than supported $FORMAT_VERSION")
            }

            val flights = readJson<List<FlightBackup>>(workDir, FLIGHTS_JSON)
            val gliders = readJson<List<GliderBackup>>(workDir, GLIDERS_JSON)
            val airfields = readJson<List<AirfieldBackup>>(workDir, AIRFIELDS_JSON)

            val glidersRestored = restoreGliders(workDir, gliders)
            val airfieldsRestored = restoreAirfields(airfields)

            val existingFlightKeys = flightsRepository.getAllFlights().first()
                .map { flightKey(it.date, it.takeOffTime, it.duration) }
                .toMutableSet()
            var flightsRestored = 0
            var flightsSkipped = 0
            // Insert oldest first so database ids follow flight chronology.
            flights.sortedBy { flightTime(it.landingTime, it.takeOffTime, it.date) }.forEach { f ->
                if (!existingFlightKeys.add(flightKey(f.date, f.takeOffTime, f.duration))) {
                    flightsSkipped++
                    return@forEach
                }
                flightsRepository.insertFlight(
                    Flight(
                        date = f.date,
                        takeOffTime = f.takeOffTime,
                        landingTime = f.landingTime,
                        overallDistance = f.overallDistance,
                        maxDistance = f.maxDistance,
                        kml = restoreFile(workDir, f.kml, pathProvider.provideTripKmlFilesPath()),
                        duration = f.duration,
                        maxAlt = f.maxAlt,
                        name = f.name,
                        imageFileName = restoreFile(workDir, f.imageFileName, pathProvider.providerImagesFilesPath()),
                        firstPilot = f.firstPilot,
                        secondPilot = f.secondPilot,
                        glider = f.glider,
                        airfield = f.airfield,
                    )
                )
                flightsRestored++
            }

            RestoreResult(
                flightsRestored = flightsRestored,
                flightsSkipped = flightsSkipped,
                glidersRestored = glidersRestored,
                airfieldsRestored = airfieldsRestored,
            )
        } catch (e: InvalidBackupException) {
            throw e
        } catch (e: IllegalArgumentException) {
            // kotlinx SerializationException is an IllegalArgumentException
            throw InvalidBackupException("Corrupted backup data", e)
        } catch (e: IOException) {
            throw InvalidBackupException("Failed to read backup", e)
        } finally {
            workDir.deleteRecursively()
        }
    }

    private suspend fun restoreGliders(workDir: File, gliders: List<GliderBackup>): Int {
        val existingCallsigns = glidersRepository.getAllGliders().first()
            .map { it.callsign.lowercase() }
            .toMutableSet()
        var restored = 0
        // Exported newest first (id DESC); insert in reverse to keep the original order.
        gliders.asReversed().forEach { g ->
            if (existingCallsigns.add(g.callsign.lowercase())) {
                glidersRepository.insertGlider(
                    callsign = g.callsign,
                    type = g.type,
                    ratio = g.ratio,
                    seats = g.seats,
                    gliderImage = restoreFile(workDir, g.gliderImage, gliderImagesDir),
                )
                restored++
            }
        }
        return restored
    }

    private suspend fun restoreAirfields(airfields: List<AirfieldBackup>): Int {
        val existing = airfieldsRepository.getAllAirfields().first()
        val existingNames = existing.map { it.name.lowercase() }.toMutableSet()
        var hasHome = existing.any { it.isHome }
        var restored = 0
        // Exported newest first (id DESC); insert in reverse to keep the original order.
        airfields.asReversed().forEach { a ->
            if (existingNames.add(a.name.lowercase())) {
                // Keep a single home airfield: the current one wins over the backup's.
                val isHome = a.isHome && !hasHome
                airfieldsRepository.insertAirfield(a.name, a.latitude, a.longitude, isHome)
                if (isHome) hasHome = true
                restored++
            }
        }
        return restored
    }

    private fun unzip(uri: Uri, targetDir: File) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw InvalidBackupException("Cannot open $uri")
        val targetRoot = targetDir.canonicalPath + File.separator
        var entriesCount = 0
        ZipInputStream(input.buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val outFile = File(targetDir, entry.name)
                // Reject entries that would escape the target dir ("zip slip").
                if (!outFile.canonicalPath.startsWith(targetRoot)) {
                    throw InvalidBackupException("Illegal zip entry ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { zip.copyTo(it) }
                }
                entriesCount++
                entry = zip.nextEntry
            }
        }
        if (entriesCount == 0) throw InvalidBackupException("Empty or not a zip file")
    }

    private inline fun <reified T> readJson(workDir: File, name: String): T {
        val file = File(workDir, name)
        if (!file.isFile) throw InvalidBackupException("Missing $name")
        return json.decodeFromString(file.readText())
    }

    /** Copies a backed-up file into [targetDir] and returns its new absolute path. */
    private fun restoreFile(workDir: File, relativePath: String?, targetDir: File): String? {
        val source = relativePath?.let { File(workDir, it) }
            ?.takeIf { it.isFile && it.canonicalPath.startsWith(workDir.canonicalPath + File.separator) }
            ?: return null
        targetDir.mkdirs()
        var target = File(targetDir, source.name)
        if (target.exists()) {
            target = File(targetDir, "restored_${System.currentTimeMillis()}_${source.name}")
        }
        source.copyTo(target)
        return target.absolutePath
    }

    // date is written once when the flight is saved, so date + duration identifies a flight
    // across installs; takeOffTime is the fallback for flights without a date.
    private fun flightKey(date: String?, takeOffTime: Long?, duration: Long) =
        "${date ?: takeOffTime}|$duration"

    companion object {
        private const val FORMAT_VERSION = 1

        private const val MANIFEST_JSON = "manifest.json"
        private const val FLIGHTS_JSON = "flights.json"
        private const val GLIDERS_JSON = "gliders.json"
        private const val AIRFIELDS_JSON = "airfields.json"

        private const val KML_DIR = "trips"
        private const val MAP_IMAGES_DIR = "map_images"
        private const val GLIDER_IMAGES_DIR = "glider_images"

        // Must match the cache-path entry in res/xml/provider_paths.xml
        private const val BACKUP_CACHE_DIR = "backups"
        private const val RESTORE_CACHE_DIR = "restore_tmp"
    }
}
