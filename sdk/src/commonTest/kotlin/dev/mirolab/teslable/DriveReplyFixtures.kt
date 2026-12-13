package dev.mirolab.teslable

import com.squareup.wire.ofEpochSecond
import com.tesla.generated.carserver.common.LatLong
import com.tesla.generated.carserver.common.Void
import com.tesla.generated.carserver.vehicle.DriveState
import com.tesla.generated.carserver.vehicle.LocationState
import com.tesla.generated.carserver.vehicle.ShiftState
import com.tesla.generated.carserver.vehicle.VehicleData

/** Synthetic values using the field sets from the #190 capture. */
internal object DriveReplyFixtures {
    private const val TIMESTAMP_SECONDS = 1_700_000_000L

    val parked =
        DriveState(
            shift_state = ShiftState(P = Void()),
            speed = 0,
            power = 0,
            timestamp = ofEpochSecond(TIMESTAMP_SECONDS, 20),
            odometer_in_hundredths_of_a_mile = 1_234_567,
            speed_float = 0f,
            fsd_user_total_miles_travelled = 2800f,
            fsd_user_total_miles = 1400f,
            fsd_total_miles_this_month = 200f,
            fsd_monthly_history =
                (1..7).map { month ->
                    DriveState.FsdMonthlyMileage("2020-0$month", 200f + month, 400f + month)
                },
            fsd_streak_days = 3,
            fsd_last_7_days_usage =
                DriveState.FsdLast7DaysUsage(
                    week_starts_on_sunday = true,
                    day_usage = listOf(true, true, true, false, false, true, false),
                ),
            rainbow_road_enabled = false,
            fsd_active = false,
        )

    val driving =
        parked.copy(
            shift_state = ShiftState(D = Void()),
            speed = 42,
            power = 17,
            speed_float = 42.25f,
            active_route_coordinates = LatLong(latitude = 0.25f, longitude = -0.25f),
            active_route_energy_at_arrival = 45f,
            active_route_traffic_minutes_delay = 2f,
            last_route_update = TIMESTAMP_SECONDS.toInt(),
        )

    val navigating =
        driving.copy(
            power = -5, // Regenerative braking uses the longer int32 varint encoding.
            active_route_destination = "Sample Station — Café!",
            active_route_miles_to_arrival = 4.5f,
            active_route_minutes_to_arrival = 12f,
            last_traffic_update = ofEpochSecond(TIMESTAMP_SECONDS, 500_000_000),
        )

    val navigatingWithLocation =
        VehicleData(
            drive_state = navigating,
            location_state =
                LocationState(
                    latitude = 0.5f,
                    longitude = -0.5f,
                    heading = 180,
                    gps_as_of = TIMESTAMP_SECONDS * 1000,
                    native_location_supported = true,
                    native_latitude = 0.5f,
                    native_longitude = -0.5f,
                    native_type = LocationState.GPSCoordinateType(WGS = Void()),
                    timestamp = ofEpochSecond(TIMESTAMP_SECONDS, 0),
                ),
        )

    // Generate the RFC 1950 vectors with Python zlib.compress on the SDK's Wire-encoded
    // Response(vehicleData = data). Wire emits day_usage as unpacked repeated booleans.
    val zlibReplies =
        listOf(
            VehicleData(drive_state = parked) to
                "789c137ac5a8f59c918b4988418983a3e1d1f9556c0222ab1885b9d88d0c8c0c740d0c4519183c9d65191a4e3823891a0145" +
                "bd80a20c2791458d81a2de20b528a22640511f90da53c8a2a640515f905a145133a0a81f48ed69645173a0a83f48ed69e75d" +
                "8c021c8c0210c800844072031bc30e3686136ced6bbdafb23100412b230383be6b2f905cefb214487a386f60643ec0c87082" +
                "9101002c412ecf",
            VehicleData(drive_state = driving) to
                "789c136a63d26a66e262d26250e2e06878747e159b804812172f0343839d2890d8b78a51988bddc8c0c840d7c01028e0e92c" +
                "cbd070c21949d40828ea05146538892c6a0c14f506a9451135018afa80d49e421635058afa82d4a2889a0145fd406a4f238b" +
                "9a0345fd416a4f3bef6214e060148040062004921bd8b476b0099e606b5feb7d958d8141d329948181c1219681c1c4a900ec" +
                "b7564606067dd75e20b9de652990f470dec0c87c8091e104230300604b360a",
            VehicleData(drive_state = navigating) to
                "789c133ac4a4b59f898b498b418983a3e1d1f9556c0222553c5056c3a9adef1893b87819181aec4481c4be558cc25cec4606" +
                "4606ba068640014f6759868613ce48a24640512fa028c349645163a0a837482d8aa80950d407a4f614b2a82950d417a41645" +
                "d40c28ea07527b1a59d41c28ea0f527bda7917a30007a3000432002190dcc0a6b583edf77f28603cc1d6bed6fb2a1b0383a6" +
                "93956470626e414eaa4270496249667e9ec2a386290ace896987572aba32303838fa32304c70086500326319184c9c0ac0a1" +
                "d1cac8c0a0efda0b24d7bb2c05921ece1b18990f30329c60640000cf0e5239",
            navigatingWithLocation to
                "789c13facea4b59f898b498b418983a3e1d1f9556c0222553c5056c3a9adef1893b87819181aec4481c4be558cc25cec4606" +
                "4606ba068640014f6759868613ce48a24640512fa028c349645163a0a837482d8aa80950d407a4f614b2a82950d417a41645" +
                "d40c28ea07527b1a59d41c28ea0f527bda7917a30007a3000432002190dcc0a6b583edf77f28603cc1d6bed6fb2a1b0383a6" +
                "93956470626e414eaa4270496249667e9ec2a386290ace896987572aba32303838fa32304c70086500326319184c9c0ac0a1" +
                "d1cac8c0a0efda0b24d7bb2c05921ece1b18990f30329c606470327662126288628304db5aa01d0cf65b41e4fe1d6c5b180f" +
                "b0355c98fa7f8fe10936c6ab60a9bb602900c78d6283",
        )
}
