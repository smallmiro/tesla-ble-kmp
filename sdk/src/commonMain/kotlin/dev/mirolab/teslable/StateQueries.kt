package dev.mirolab.teslable

import dev.mirolab.teslable.model.StateCategory
import kotlin.time.Duration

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

    /** Experimental read-only DRIVE measurement. Reuses the open session, returning scalar evidence only. */
    public suspend fun probeDrive(
        vehicle: Vehicle,
        requestCompression: Boolean,
        timeout: Duration?,
    ): DriveProbeReport =
        if (vehicle is DefaultVehicle) {
            vehicle.probeDrive(requestCompression, timeout)
        } else {
            DriveProbeReport("unavailable")
        }
}
