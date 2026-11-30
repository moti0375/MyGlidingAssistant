package presentation.screens.flights_screen
import com.dunihuliapps.myglidingassistant.domain.backup.RestoreResult
import data.model.Flight
import java.io.File

sealed class FlightsListState {
    data object Initiated : FlightsListState()
    data object Loading : FlightsListState()
    data class FlightsLoaded( val flights: List<Flight>) : FlightsListState()
}

/** One-shot backup/restore outcomes for the flights screen. */
sealed class BackupEffect {
    data class ShareBackup(val file: File) : BackupEffect()
    data object BackupFailed : BackupEffect()
    data class RestoreCompleted(val result: RestoreResult) : BackupEffect()
    data object RestoreFailed : BackupEffect()
}
