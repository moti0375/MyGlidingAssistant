package presentation.screens.flights_screen
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunihuliapps.myglidingassistant.data.model.Airfield
import com.dunihuliapps.myglidingassistant.data.model.Glider
import com.dunihuliapps.myglidingassistant.data.repositories.airfields.AirfieldsRepository
import com.dunihuliapps.myglidingassistant.data.repositories.flights.FlightsRepository
import com.dunihuliapps.myglidingassistant.data.repositories.gliders.GlidersRepository
import com.dunihuliapps.myglidingassistant.domain.backup.BackupManager
import dagger.hilt.android.lifecycle.HiltViewModel
import data.model.Flight
import data.model.flightTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class FlightsListViewModel @Inject constructor(
    private val flightsRepository: FlightsRepository,
    private val glidersRepository: GlidersRepository,
    private val airfieldsRepository: AirfieldsRepository,
    private val backupManager: BackupManager,
) : ViewModel() {

    private val _state = MutableStateFlow<FlightsListState>(FlightsListState.Initiated)
    val state = _state.asStateFlow()

    private val _editSelectedFlight = MutableStateFlow<Flight?>(null)
    val editSelectedFlight = _editSelectedFlight.asStateFlow()

    private val _selectedFlightIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedFlightIds = _selectedFlightIds.asStateFlow()

    private val _backupMode = MutableStateFlow(false)
    val backupMode = _backupMode.asStateFlow()

    private val _backupInProgress = MutableStateFlow(false)
    val backupInProgress = _backupInProgress.asStateFlow()

    private val _backupEffects = Channel<BackupEffect>(Channel.BUFFERED)
    val backupEffects = _backupEffects.receiveAsFlow()

    val gliders: StateFlow<List<Glider>> = glidersRepository.getAllGliders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val airfields: StateFlow<List<Airfield>> = airfieldsRepository.getAllAirfields()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Kept for legacy delete/edit path
    private val selectedFlights = mutableListOf<Flight>()
    private var selectedFlight: Flight? = null

    fun mapEventToState(event: FlightsListEvent) {
        viewModelScope.launch {
            when (event) {
                is FlightsListEvent.GetAllFlights -> getAllFlights()
                is FlightsListEvent.DeleteFlight -> deleteFlight(event.flight)
                is FlightsListEvent.DeleteSelectedFlights -> deleteSelected()
                is FlightsListEvent.UpdateSelectedFlights -> toggleSelectedFlight(event.flights)
                is FlightsListEvent.ClearSelectedFlight -> clearSelectedFlights()
                is FlightsListEvent.UpdateFlightName -> updateFlightName(event.flight, event.name)
                is FlightsListEvent.UpdateFlightDetails -> updateFlightDetails(event.flight)
                is FlightsListEvent.OnFlightSelected -> onFlightSelected(event.flight)
                is FlightsListEvent.EditFlightClicked -> onEditFlightClicked()
                is FlightsListEvent.ToggleFlightSelection -> toggleFlightId(event.flightId)
                is FlightsListEvent.DismissEditFlight -> _editSelectedFlight.value = null
                is FlightsListEvent.EnterBackupMode -> {
                    clearSelectedFlights()
                    _backupMode.value = true
                }
                is FlightsListEvent.ExitBackupMode -> _backupMode.value = false
                is FlightsListEvent.CreateBackup -> createBackup()
                is FlightsListEvent.RestoreBackup -> restoreBackup(event.uri)
            }
        }
    }

    private fun toggleFlightId(flightId: Long) {
        _backupMode.value = false
        _selectedFlightIds.update { current ->
            if (flightId in current) current - flightId else current + flightId
        }
        val ids = _selectedFlightIds.value
        val currentFlights = (state.value as? FlightsListState.FlightsLoaded)?.flights ?: emptyList()
        selectedFlights.apply {
            clear()
            addAll(currentFlights.filter { it.id in ids })
        }
        selectedFlight = if (ids.size == 1) selectedFlights.firstOrNull() else null
    }

    private fun onEditFlightClicked() {
        selectedFlight?.let { _editSelectedFlight.value = it }
    }

    private fun clearSelectedFlights() {
        selectedFlights.clear()
        selectedFlight = null
        _selectedFlightIds.value = emptySet()
    }

    private suspend fun getAllFlights() {
        _state.value = FlightsListState.Loading
        flightsRepository.getAllFlights().collect { flights ->
            // Newest flight first, by flight time rather than insertion order, so flights
            // added by a restore are listed where they belong.
            val sorted = flights.sortedWith(
                compareByDescending<Flight> { it.flightTime }.thenByDescending { it.id }
            )
            _state.value = FlightsListState.FlightsLoaded(sorted)
        }
    }

    private suspend fun deleteFlight(flight: Flight) {
        flightsRepository.deleteFlight(flight)
        getAllFlights()
    }

    private suspend fun deleteSelected() {
        flightsRepository.deleteFlights(selectedFlights.map { it.id })
        clearSelectedFlights()
        getAllFlights()
    }

    private suspend fun updateFlightName(flight: Flight, name: String) {
        flightsRepository.updateFlightName(flight.id, name)
        getAllFlights()
    }

    private suspend fun updateFlightDetails(flight: Flight) {
        flightsRepository.update(flight)
        getAllFlights()
    }

    private suspend fun onFlightSelected(flight: Flight) {
        selectedFlight = flight
    }

    private suspend fun toggleSelectedFlight(flights: List<Flight>) {
        selectedFlight = if (flights.size == 1) flights.first() else null
        selectedFlights.apply {
            clear()
            addAll(flights)
        }
    }

    private suspend fun createBackup() {
        _backupMode.value = false
        _backupInProgress.value = true
        val effect = try {
            BackupEffect.ShareBackup(backupManager.createBackup())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Backup failed", e)
            BackupEffect.BackupFailed
        } finally {
            _backupInProgress.value = false
        }
        _backupEffects.send(effect)
    }

    private suspend fun restoreBackup(uri: Uri) {
        _backupMode.value = false
        _backupInProgress.value = true
        val effect = try {
            BackupEffect.RestoreCompleted(backupManager.restoreBackup(uri))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Restore failed", e)
            BackupEffect.RestoreFailed
        } finally {
            _backupInProgress.value = false
        }
        _backupEffects.send(effect)
    }

    companion object {
        private const val TAG = "FlightsListViewModel"
    }
}
