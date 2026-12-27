package com.kooo.evcam.automation;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = android.app.Application.class)
public class SeatMassageEngineTest {

    // Mom's house & GF's house & Restaurant test coordinates (CDMX)
    private static final double MOM_LAT = 19.3682;
    private static final double MOM_LON = -99.1401;
    private static final double GF_LAT = 19.4195;
    private static final double GF_LON = -99.1620;
    private static final double DINNER_LAT = 19.4326;
    private static final double DINNER_LON = -99.1332;
    private static final long BASE_WALL = 1_798_400_000_000L;

    private static CarConfigStore.MassagePickupZone momVipZone() {
        return new CarConfigStore.MassagePickupZone(
                "Mom's House", MOM_LAT, MOM_LON, 200, CarConfigStore.MassagePickupZone.MODE_UNTIL_RETURN);
    }

    private static CarConfigStore.MassagePickupZone gfOnceZone() {
        return new CarConfigStore.MassagePickupZone(
                "GF House", GF_LAT, GF_LON, 200, CarConfigStore.MassagePickupZone.MODE_ONCE);
    }

    private static SeatMassageEngine.Input input(
            boolean drvOcc, boolean passOcc,
            boolean timedOn, int delayMin, int seatsMask,
            List<CarConfigStore.MassagePickupZone> zones,
            Double lat, Double lon,
            long elapsedMs, long wallMs,
            boolean valet
    ) {
        return new SeatMassageEngine.Input(
                true, valet, drvOcc, passOcc,
                timedOn, delayMin, seatsMask, 3,
                zones, lat, lon, elapsedMs, wallMs
        );
    }

    @Test
    public void independentPerSeatOccupancyTimers_driverAt20m_latePassengerAt50m() {
        SeatMassageEngine eng = new SeatMassageEngine();
        int both = CarConfigStore.SEAT_DRIVER | CarConfigStore.SEAT_PASSENGER;

        // t=0: Driver boards alone
        SeatMassageEngine.Action a0 = eng.step(input(true, false, true, 20, both,
                Collections.emptyList(), DINNER_LAT, DINNER_LON, 10_000L, BASE_WALL, false));
        assertFalse(a0.hasTrigger());

        // t=20m: Driver triggers ONLY driver; passenger is empty
        SeatMassageEngine.Action a20 = eng.step(input(true, false, true, 20, both,
                Collections.emptyList(), DINNER_LAT, DINNER_LON, 10_000L + 20 * 60_000L, BASE_WALL + 20 * 60_000L, false));
        assertTrue(a20.triggerDriver);
        assertFalse(a20.triggerPassenger);

        // t=30m: Passenger boards mid-trip! Driver stays already applied (never re-triggers)
        SeatMassageEngine.Action a30 = eng.step(input(true, true, true, 20, both,
                Collections.emptyList(), DINNER_LAT, DINNER_LON, 10_000L + 30 * 60_000L, BASE_WALL + 30 * 60_000L, false));
        assertFalse(a30.hasTrigger());

        // t=49m59s: Passenger not yet at 20m occupancy
        SeatMassageEngine.Action a49 = eng.step(input(true, true, true, 20, both,
                Collections.emptyList(), DINNER_LAT, DINNER_LON, 10_000L + 49 * 60_000L + 59_000L, BASE_WALL + 50 * 60_000L, false));
        assertFalse(a49.hasTrigger());

        // t=50m: Passenger hits 20m continuous occupancy -> triggers ONLY passenger!
        SeatMassageEngine.Action a50 = eng.step(input(true, true, true, 20, both,
                Collections.emptyList(), DINNER_LAT, DINNER_LON, 10_000L + 50 * 60_000L, BASE_WALL + 50 * 60_000L, false));
        assertFalse(a50.triggerDriver);
        assertTrue(a50.triggerPassenger);

        // t=70m: Neither re-triggers if user manually turned massage off
        SeatMassageEngine.Action a70 = eng.step(input(true, true, true, 20, both,
                Collections.emptyList(), DINNER_LAT, DINNER_LON, 10_000L + 70 * 60_000L, BASE_WALL + 70 * 60_000L, false));
        assertFalse(a70.hasTrigger());
    }

    @Test
    public void briefWeightShiftUnder90sDoesNotResetOrRetrigger() {
        SeatMassageEngine eng = new SeatMassageEngine();
        int drv = CarConfigStore.SEAT_DRIVER;

        eng.step(input(true, false, true, 20, drv, Collections.emptyList(), null, null, 1_000L, BASE_WALL, false));
        // Brief shift at 10m for 30s
        eng.step(input(false, false, true, 20, drv, Collections.emptyList(), null, null, 1_000L + 10 * 60_000L, BASE_WALL, false));
        eng.step(input(true, false, true, 20, drv, Collections.emptyList(), null, null, 1_000L + 10 * 60_000L + 30_000L, BASE_WALL, false));

        // Still triggers at 20m from original sit (not reset!)
        SeatMassageEngine.Action hit = eng.step(input(true, false, true, 20, drv, Collections.emptyList(), null, null, 1_000L + 20 * 60_000L, BASE_WALL, false));
        assertTrue(hit.triggerDriver);

        // Another 30s shift after triggering must NOT re-trigger
        eng.step(input(false, false, true, 20, drv, Collections.emptyList(), null, null, 1_000L + 25 * 60_000L, BASE_WALL, false));
        eng.step(input(true, false, true, 20, drv, Collections.emptyList(), null, null, 1_000L + 25 * 60_000L + 30_000L, BASE_WALL, false));
        SeatMassageEngine.Action afterShift = eng.step(input(true, false, true, 20, drv, Collections.emptyList(), null, null, 1_000L + 50 * 60_000L, BASE_WALL, false));
        assertFalse(afterShift.triggerDriver);

        // Leaving seat >= 90s resets cleanly for next occupant
        eng.step(input(false, false, true, 20, drv, Collections.emptyList(), null, null, 1_000L + 51 * 60_000L, BASE_WALL, false));
        eng.step(input(false, false, true, 20, drv, Collections.emptyList(), null, null, 1_000L + 51 * 60_000L + 95_000L, BASE_WALL, false));
        eng.step(input(true, false, true, 20, drv, Collections.emptyList(), null, null, 1_000L + 53 * 60_000L, BASE_WALL, false));
        SeatMassageEngine.Action nextOcc = eng.step(input(true, false, true, 20, drv, Collections.emptyList(), null, null, 1_000L + 73 * 60_000L, BASE_WALL, false));
        assertTrue(nextOcc.triggerDriver);
    }

    @Test
    public void pickupOnceMode_triggersOnBoarding_doesNotRepeatAtLaterStop() {
        SeatMassageEngine eng = new SeatMassageEngine();
        List<CarConfigStore.MassagePickupZone> zones = Collections.singletonList(gfOnceZone());

        // Waiting in GF zone with empty passenger seat (global timed massage OFF)
        eng.step(input(true, false, false, 20, CarConfigStore.SEAT_DRIVER, zones, GF_LAT, GF_LON, 10_000L, BASE_WALL, false));
        // GF boards at t=30s -> wait 2.5s settle
        assertFalse(eng.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, GF_LAT, GF_LON, 30_000L, BASE_WALL, false)).triggerPassenger);
        SeatMassageEngine.Action a = eng.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, GF_LAT, GF_LON, 33_000L, BASE_WALL, false));
        assertTrue(a.triggerPassenger);
        assertNull(a.vipSession);

        // Park & sleep at restaurant, come back later -> must NOT repeat since mode is "once"
        eng.onParkOrSleep(DINNER_LAT, DINNER_LON, BASE_WALL + 30 * 60_000L);
        eng.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, DINNER_LAT, DINNER_LON, 100_000L, BASE_WALL + 90 * 60_000L, false));
        SeatMassageEngine.Action afterDinner = eng.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, DINNER_LAT, DINNER_LON, 105_000L, BASE_WALL + 90 * 60_000L, false));
        assertFalse(afterDinner.triggerPassenger);
    }

    @Test
    public void vipUntilReturn_repeatsAcrossDinnerStops_suppressesDropOff_disarmsAtOrigin() {
        SeatMassageEngine eng = new SeatMassageEngine();
        List<CarConfigStore.MassagePickupZone> zones = Collections.singletonList(momVipZone());

        // 1) Arrive at Mom's house empty, wait in D/P
        eng.step(input(true, false, false, 20, CarConfigStore.SEAT_DRIVER, zones, MOM_LAT, MOM_LON, 10_000L, BASE_WALL, false));
        // 2) Mom boards -> 2.5s settle -> triggers massage & starts VIP session
        eng.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, MOM_LAT, MOM_LON, 20_000L, BASE_WALL, false));
        SeatMassageEngine.Action pickup = eng.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, MOM_LAT, MOM_LON, 23_000L, BASE_WALL, false));
        assertTrue(pickup.triggerPassenger);
        assertTrue(pickup.vipSessionChanged);
        assertNotNull(pickup.vipSession);
        assertFalse(pickup.vipSession.hasLeftOrigin);

        // 3) Drive away to dinner -> hasLeftOrigin flips true
        SeatMassageEngine.Action left = eng.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, DINNER_LAT, DINNER_LON, 300_000L, BASE_WALL + 5 * 60_000L, false));
        assertFalse(left.triggerPassenger);
        assertTrue(left.vipSessionChanged);
        assertTrue(left.vipSession.hasLeftOrigin);

        // 4) Park & lock at dinner (simulating full head-unit sleep & restart!)
        assertFalse(eng.onParkOrSleep(DINNER_LAT, DINNER_LON, BASE_WALL + 20 * 60_000L));
        SeatMassageEngine afterReboot = new SeatMassageEngine();
        afterReboot.restorePersistedVipSession(left.vipSession);

        // 5) Come back from dinner -> Mom gets in -> VIP triggers welcome massage!
        afterReboot.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, DINNER_LAT, DINNER_LON, 10_000L, BASE_WALL + 90 * 60_000L, false));
        SeatMassageEngine.Action postDinner = afterReboot.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, DINNER_LAT, DINNER_LON, 13_000L, BASE_WALL + 90 * 60_000L, false));
        assertTrue(postDinner.triggerPassenger);
        assertNotNull(afterReboot.currentVipSession());

        // 6) Drive-by past Mom's house while Mom stays seated -> NO drop-off trigger, VIP stays active!
        SeatMassageEngine.Action driveBy = afterReboot.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, MOM_LAT, MOM_LON, 600_000L, BASE_WALL + 100 * 60_000L, false));
        assertFalse(driveBy.triggerPassenger);
        assertNotNull(afterReboot.currentVipSession());
        afterReboot.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, DINNER_LAT, DINNER_LON, 700_000L, BASE_WALL + 102 * 60_000L, false));
        assertNotNull(afterReboot.currentVipSession());

        // 7) Return to Mom's house -> Mom steps out curbside for 10s -> VIP disarms cleanly!
        afterReboot.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, MOM_LAT, MOM_LON, 900_000L, BASE_WALL + 110 * 60_000L, false));
        afterReboot.step(input(true, false, false, 20, CarConfigStore.SEAT_DRIVER, zones, MOM_LAT, MOM_LON, 905_000L, BASE_WALL + 110 * 60_000L, false));
        SeatMassageEngine.Action disarmed = afterReboot.step(input(true, false, false, 20, CarConfigStore.SEAT_DRIVER, zones, MOM_LAT, MOM_LON, 916_000L, BASE_WALL + 110 * 60_000L, false));
        assertTrue(disarmed.vipSessionChanged);
        assertNull(disarmed.vipSession);
    }

    @Test
    public void dropOffSuppression_enteringPickupZoneWithPassengerAlreadySeatedDoesNotTrigger() {
        SeatMassageEngine eng = new SeatMassageEngine();
        List<CarConfigStore.MassagePickupZone> zones = Collections.singletonList(gfOnceZone());

        // Passenger already seated for 10 min outside GF zone
        eng.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, DINNER_LAT, DINNER_LON, 10_000L, BASE_WALL, false));
        // Arrive at GF's house to drop her off
        SeatMassageEngine.Action arrive = eng.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, GF_LAT, GF_LON, 610_000L, BASE_WALL + 600_000L, false));
        assertFalse(arrive.triggerPassenger);
        SeatMassageEngine.Action arriveAfter = eng.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, GF_LAT, GF_LON, 620_000L, BASE_WALL + 610_000L, false));
        assertFalse(arriveAfter.triggerPassenger);
    }

    @Test
    public void vipExpiresAfter12hAndValetSuppressesAllMassage() {
        SeatMassageEngine eng = new SeatMassageEngine();
        List<CarConfigStore.MassagePickupZone> zones = Collections.singletonList(momVipZone());
        CarConfigStore.VipMassageSession oldVip = new CarConfigStore.VipMassageSession(
                "Mom's House", MOM_LAT, MOM_LON, 200, BASE_WALL, true);
        eng.restorePersistedVipSession(oldVip);

        // 13 hours later -> expired!
        long after13h = BASE_WALL + 13L * 3_600_000L;
        SeatMassageEngine.Action exp = eng.step(input(true, true, false, 20, CarConfigStore.SEAT_DRIVER, zones, DINNER_LAT, DINNER_LON, 10_000L, after13h, false));
        assertTrue(exp.vipSessionChanged);
        assertNull(exp.vipSession);
        assertFalse(exp.triggerPassenger);

        // Valet active suppresses even inside Mom's zone
        SeatMassageEngine valetEng = new SeatMassageEngine();
        valetEng.step(input(true, true, true, 0, CarConfigStore.SEAT_DRIVER | CarConfigStore.SEAT_PASSENGER,
                zones, MOM_LAT, MOM_LON, 10_000L, BASE_WALL, true));
        SeatMassageEngine.Action vAct = valetEng.step(input(true, true, true, 0, CarConfigStore.SEAT_DRIVER | CarConfigStore.SEAT_PASSENGER,
                zones, MOM_LAT, MOM_LON, 20_000L, BASE_WALL, true));
        assertFalse(vAct.hasTrigger());
    }

    @Test
    public void carConfigStoreSyncsPickupZonesAndClearsRemovedVipSession() {
        android.content.Context ctx = RuntimeEnvironment.getApplication();
        CarConfigStore store = CarConfigStore.of(ctx);
        String syncWithMom = "{"
                + "\"cfgVersion\": 100,"
                + "\"readyToDrive\": {"
                + "  \"autoDriverMassageEnabled\": true,"
                + "  \"autoMassageDelayMin\": 20,"
                + "  \"autoMassageSeats\": 3,"
                + "  \"autoMassageLevel\": 3,"
                + "  \"massagePickupZones\": ["
                + "    {\"name\":\"Mom's House\",\"lat\":19.3682,\"lon\":-99.1401,\"radiusM\":200,\"mode\":\"until_return\"},"
                + "    {\"name\":\"GF House\",\"lat\":19.4195,\"lon\":-99.1620,\"radiusM\":180,\"mode\":\"once\"}"
                + "  ]"
                + "}"
                + "}";
        assertEquals(100L, store.applyRemoteConfig(
                ctx, com.google.gson.JsonParser.parseString(syncWithMom).getAsJsonObject(), BASE_WALL));
        List<CarConfigStore.MassagePickupZone> zones = store.massagePickupZones();
        assertEquals(2, zones.size());
        assertTrue(zones.get(0).isVip());
        assertFalse(zones.get(1).isVip());

        // Persist an active VIP session for Mom's House
        store.saveVipMassageSession(new CarConfigStore.VipMassageSession(
                "Mom's House", MOM_LAT, MOM_LON, 200, BASE_WALL, true));
        assertNotNull(store.activeVipMassageSession(BASE_WALL + 60_000L));

        // Phone removes Mom's House from VIP -> active VIP session must clear immediately!
        String syncWithoutMom = "{"
                + "\"cfgVersion\": 101,"
                + "\"readyToDrive\": {"
                + "  \"massagePickupZones\": ["
                + "    {\"name\":\"GF House\",\"lat\":19.4195,\"lon\":-99.1620,\"radiusM\":180,\"mode\":\"once\"}"
                + "  ]"
                + "}"
                + "}";
        assertEquals(101L, store.applyRemoteConfig(
                ctx, com.google.gson.JsonParser.parseString(syncWithoutMom).getAsJsonObject(), BASE_WALL + 5_000L));
        assertNull(store.activeVipMassageSession(BASE_WALL + 60_000L));
    }
}
