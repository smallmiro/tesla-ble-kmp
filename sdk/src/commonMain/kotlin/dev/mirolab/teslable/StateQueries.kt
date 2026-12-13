package dev.mirolab.teslable

import dev.mirolab.teslable.model.StateCategory
import dev.mirolab.teslable.model.VehicleError
import dev.mirolab.teslable.model.VehicleResult
import kotlin.time.Duration

/** Read-only Infotainment state queries with per-call diagnostics. */
public object StateQueries {
    /**
     * Sets the default for subsequent DRIVE reads on this vehicle. A new connection starts with compression off.
     * Returns true for the built-in [Vehicle]. This reports SDK support for the setting, independent of firmware.
     */
    public fun setDriveCompression(
        vehicle: Vehicle,
        enabled: Boolean,
    ): Boolean {
        if (vehicle !is DefaultVehicle) return false
        vehicle.driveCompression.select(enabled)
        return true
    }

    /**
     * Selects the DRIVE preference using one compression-off probe followed by one compression-on probe on the
     * same connection. Each probe receives [timeout] (null uses the configured command timeout). A decisive result
     * is reused for subsequent detection calls on this connection. Call after the Infotainment session is ready.
     * Cancellation before the result is applied preserves both the previous setting and the cached decision.
     */
    public suspend fun detectDriveCompression(
        vehicle: Vehicle,
        timeout: Duration?,
    ): DriveCompressionDetection =
        if (vehicle is DefaultVehicle) vehicle.detectDriveCompression(timeout) else DriveCompressionDetection.UNAVAILABLE

    /**
     * Queries [category] once under the vehicle's usual retry policy and returns the result with any
     * timeout observation. External [Vehicle] implementations receive one [Vehicle.getState] call and
     * yield [StateQueryTimeoutObservation.Unavailable] on timeout. Explicitly enabling DRIVE compression
     * on an external vehicle returns [StateQueryCompressionFailure.UNSUPPORTED_VEHICLE] before sending.
     * Caller cancellation propagates.
     */
    public suspend fun read(
        vehicle: Vehicle,
        category: StateCategory,
        options: StateQueryOptions,
    ): StateQueryReport {
        if (vehicle is DefaultVehicle) return vehicle.readState(category, options)
        if (category == StateCategory.DRIVE && options.driveCompressionOverride == true) {
            return StateQueryReport(
                VehicleResult.Failure(VehicleError.InvalidArgument("DRIVE response compression requires a built-in SDK vehicle")),
                StateQueryTimeoutObservation.Unavailable,
                StateQueryCompressionFailure.UNSUPPORTED_VEHICLE,
            )
        }
        return StateQueryReport(vehicle.getState(category, options.timeout), StateQueryTimeoutObservation.Unavailable)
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
