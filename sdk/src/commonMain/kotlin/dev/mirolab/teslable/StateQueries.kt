package dev.mirolab.teslable

import dev.mirolab.teslable.model.StateCategory

/** Read-only Infotainment state queries with per-call diagnostics. */
public object StateQueries {
    /**
     * Queries [category] once under the vehicle's usual retry policy and returns the result with any
     * timeout observation. External [Vehicle] implementations receive one [Vehicle.getState] call
     * and yield [StateQueryTimeoutObservation.Unavailable] on timeout. Caller cancellation propagates.
     */
    public suspend fun read(
        vehicle: Vehicle,
        category: StateCategory,
        options: StateQueryOptions,
    ): StateQueryReport =
        if (vehicle is DefaultVehicle) {
            vehicle.readState(category, options)
        } else {
            StateQueryReport(vehicle.getState(category, options.timeout), StateQueryTimeoutObservation.Unavailable)
        }
}
