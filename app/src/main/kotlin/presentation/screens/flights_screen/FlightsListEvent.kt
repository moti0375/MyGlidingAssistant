package presentation.screens.flights_screen
import android.net.Uri
import data.model.Flight

sealed class FlightsListEvent {
    object GetAllFlights : FlightsListEvent()
    data class DeleteFlight(val flight: Flight) : FlightsListEvent()
    object DeleteSelectedFlights : FlightsListEvent()

    data class OnFlightSelected(val flight: Flight) : FlightsListEvent()
    data class UpdateSelectedFlights(val flights: List<Flight>) : FlightsListEvent()
    object ClearSelectedFlight : FlightsListEvent()
    object EditFlightClicked : FlightsListEvent()

    data class UpdateFlightName(val flight: Flight, val name: String) : FlightsListEvent()
    data class ToggleFlightSelection(val flightId: Long) : FlightsListEvent()
    object DismissEditFlight : FlightsListEvent()
    data class UpdateFlightDetails(val flight: Flight) : FlightsListEvent()

    object EnterBackupMode : FlightsListEvent()
    object ExitBackupMode : FlightsListEvent()
    object CreateBackup : FlightsListEvent()
    data class RestoreBackup(val uri: Uri) : FlightsListEvent()
}