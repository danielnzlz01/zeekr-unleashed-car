package com.kooo.evcam.automation;

import java.util.Collections;
import java.util.List;

/**
 * Pure, deterministic state machine for Auto Seat Massage (zero Android dependencies, 100% unit-tested):
 *
 * <ol>
 *   <li><b>Independent Per-Seat Continuous Occupancy Timers:</b> Tracks Driver and Passenger
 *       occupancy separately with a {@link #UNOCCUPIED_RESET_MS 90 s} unoccupancy grace window so
 *       brief weight shifts never reset the timer or re-trigger after a manual OFF.</li>
 *   <li><b>Per-Location Passenger Welcome ({@code once} &amp; {@code until_return} VIP):</b>
 *       <ul>
 *         <li>{@code once} ("Pickup"): fires Passenger massage {@link #PICKUP_SETTLE_MS ~2.5 s}
 *             after fresh Passenger boarding inside a marked zone (works waiting in D/P or waking
 *             from park/lock, including covered garages via cached GPS).</li>
 *         <li>{@code until_return} ("VIP"): fires on pickup and starts a persistent
 *             {@link CarConfigStore.VipMassageSession} that repeats welcome massage on every stop
 *             anywhere until dropped back off at the origin zone (curbside {@code >= 10 s} exit or
 *             park/sleep inside origin, or 12h TTL safety expiry).</li>
 *         <li><b>Drop-off suppression:</b> entering a Pickup/VIP zone while Passenger was already
 *             seated ({@code >= 15 s}) never triggers a drop-off massage.</li>
 *       </ul>
 *   </li>
 *   <li><b>Valet Guard:</b> suppresses all auto seat massage while Valet Mode is active.</li>
 * </ol>
 */
public final class SeatMassageEngine {

    /** Unoccupancy grace before resetting a seat's continuous occupancy session (90 s). */
    public static final long UNOCCUPIED_RESET_MS = 90_000L;
    /** Settle delay after fresh boarding before firing welcome/on-start massage (2.5 s). */
    public static final long PICKUP_SETTLE_MS = 2_500L;
    /** Passenger must have been seated this long before zone entry to count as an arrival drop-off. */
    public static final long ALREADY_SEATED_DROP_OFF_MS = 15_000L;
    /** Curbside exit duration inside origin zone that disarms an active VIP session (10 s). */
    public static final long CURBSIDE_DROP_OFF_MS = 10_000L;
    /** Exit hysteresis beyond zone radius before marking VIP hasLeftOrigin = true (50 m). */
    public static final double VIP_EXIT_HYSTERESIS_M = 50.0;
    /** Short GPS-drift grace after leaving a pickup zone before disarming instant pickup (2 min). */
    public static final long PICKUP_EXIT_GRACE_MS = 120_000L;

    public static final class Input {
        public final boolean awakeInCar;
        public final boolean valetActive;
        public final boolean driverOccupied;
        public final boolean passengerOccupied;
        public final boolean timedEnabled;
        public final int timedDelayMin;
        public final int timedSeatsMask;
        public final int level;
        public final List<CarConfigStore.MassagePickupZone> pickupZones;
        public final Double gpsLat;
        public final Double gpsLon;
        public final long nowElapsedMs;
        public final long nowWallMs;

        public Input(
                boolean awakeInCar,
                boolean valetActive,
                boolean driverOccupied,
                boolean passengerOccupied,
                boolean timedEnabled,
                int timedDelayMin,
                int timedSeatsMask,
                int level,
                List<CarConfigStore.MassagePickupZone> pickupZones,
                Double gpsLat,
                Double gpsLon,
                long nowElapsedMs,
                long nowWallMs
        ) {
            this.awakeInCar = awakeInCar;
            this.valetActive = valetActive;
            this.driverOccupied = driverOccupied;
            this.passengerOccupied = passengerOccupied;
            this.timedEnabled = timedEnabled;
            this.timedDelayMin = Math.max(0, timedDelayMin);
            this.timedSeatsMask = timedSeatsMask;
            this.level = Math.max(1, Math.min(3, level));
            this.pickupZones = pickupZones == null ? Collections.emptyList() : pickupZones;
            this.gpsLat = gpsLat;
            this.gpsLon = gpsLon;
            this.nowElapsedMs = nowElapsedMs;
            this.nowWallMs = nowWallMs;
        }
    }

    public static final class Action {
        public final boolean triggerDriver;
        public final boolean triggerPassenger;
        public final int level;
        public final String reason;
        public final boolean vipSessionChanged;
        public final CarConfigStore.VipMassageSession vipSession;
        /** Recommended delay (ms) until next evaluation, or {@code 0} if no timer is pending. */
        public final long nextCheckDelayMs;

        public Action(
                boolean triggerDriver,
                boolean triggerPassenger,
                int level,
                String reason,
                boolean vipSessionChanged,
                CarConfigStore.VipMassageSession vipSession,
                long nextCheckDelayMs
        ) {
            this.triggerDriver = triggerDriver;
            this.triggerPassenger = triggerPassenger;
            this.level = level;
            this.reason = reason == null ? "" : reason;
            this.vipSessionChanged = vipSessionChanged;
            this.vipSession = vipSession;
            this.nextCheckDelayMs = Math.max(0L, nextCheckDelayMs);
        }

        public boolean hasTrigger() {
            return triggerDriver || triggerPassenger;
        }
    }

    private static final class SeatTracker {
        long occupiedSinceMs;
        long unoccupiedSinceMs;
        boolean appliedForOccupancy;

        void update(boolean occupied, long nowElapsedMs) {
            if (occupied) {
                unoccupiedSinceMs = 0L;
                if (occupiedSinceMs == 0L) {
                    occupiedSinceMs = nowElapsedMs;
                    appliedForOccupancy = false;
                }
            } else if (occupiedSinceMs > 0L) {
                if (unoccupiedSinceMs == 0L) {
                    unoccupiedSinceMs = nowElapsedMs;
                } else if ((nowElapsedMs - unoccupiedSinceMs) >= UNOCCUPIED_RESET_MS) {
                    reset();
                }
            }
        }

        void reset() {
            occupiedSinceMs = 0L;
            unoccupiedSinceMs = 0L;
            appliedForOccupancy = false;
        }

        long remainingResetMs(long nowElapsedMs) {
            if (occupiedSinceMs > 0L && unoccupiedSinceMs > 0L) {
                long rem = UNOCCUPIED_RESET_MS - (nowElapsedMs - unoccupiedSinceMs);
                return Math.max(500L, rem);
            }
            return 0L;
        }
    }

    private final SeatTracker driver = new SeatTracker();
    private final SeatTracker passenger = new SeatTracker();

    private CarConfigStore.VipMassageSession vipSession;
    private boolean returnedToOrigin;
    private long passengerEmptyInOriginSinceMs;

    private CarConfigStore.MassagePickupZone lastMatchedZone;
    private String lastMatchedZoneKey;
    private long lastZoneSeenMs;
    private boolean passengerWasOccupiedBeforeZone;

    public void restorePersistedVipSession(CarConfigStore.VipMassageSession session) {
        this.vipSession = session;
        this.returnedToOrigin = false;
        this.passengerEmptyInOriginSinceMs = 0L;
    }

    public CarConfigStore.VipMassageSession currentVipSession() {
        return vipSession;
    }

    /**
     * Resets ephemeral per-sitting occupancy trackers on park/screen-off.
     * If an active VIP session has already left origin and the car parks back inside the origin
     * zone, disarms the VIP session and returns {@code true} so the caller persists the clear.
     */
    public boolean onParkOrSleep(Double gpsLat, Double gpsLon, long nowWallMs) {
        driver.reset();
        passenger.reset();
        lastMatchedZone = null;
        lastMatchedZoneKey = null;
        lastZoneSeenMs = 0L;
        passengerWasOccupiedBeforeZone = false;
        passengerEmptyInOriginSinceMs = 0L;

        boolean vipCleared = false;
        if (vipSession != null) {
            boolean expired = vipSession.isExpired(nowWallMs);
            boolean parkedAtOrigin = vipSession.hasLeftOrigin
                    && isValidCoord(gpsLat, gpsLon)
                    && CarConfigStore.distanceMeters(gpsLat, gpsLon, vipSession.lat, vipSession.lon)
                    <= vipSession.radiusM;
            if (expired || parkedAtOrigin || returnedToOrigin) {
                vipSession = null;
                vipCleared = true;
            }
        }
        returnedToOrigin = false;
        return vipCleared;
    }

    public Action step(Input in) {
        boolean vipChanged = false;

        // 1) Validate / expire persisted VIP session even if Valet or screen state changed.
        if (vipSession != null) {
            if (vipSession.isExpired(in.nowWallMs)
                    || !CarConfigStore.isVipSessionStillConfigured(vipSession, in.pickupZones)) {
                vipSession = null;
                returnedToOrigin = false;
                passengerEmptyInOriginSinceMs = 0L;
                vipChanged = true;
            }
        }

        if (!in.awakeInCar || in.valetActive) {
            return new Action(false, false, in.level, "", vipChanged, vipSession, 0L);
        }

        // Snapshot passenger seated state BEFORE updating trackers/zones for drop-off detection.
        boolean passWasSeatedBeforeTick = passenger.occupiedSinceMs > 0L
                && passenger.unoccupiedSinceMs == 0L;
        long passPriorElapsedMs = passWasSeatedBeforeTick
                ? Math.max(0L, in.nowElapsedMs - passenger.occupiedSinceMs)
                : 0L;

        // 2) Update independent per-seat continuous occupancy trackers.
        driver.update(in.driverOccupied, in.nowElapsedMs);
        passenger.update(in.passengerOccupied, in.nowElapsedMs);

        if (passenger.occupiedSinceMs == 0L) {
            // Passenger left for >= 90s; clear any prior arrival drop-off flag.
            passengerWasOccupiedBeforeZone = false;
        }

        long nextDelayMs = 0L;
        nextDelayMs = minPositive(nextDelayMs, driver.remainingResetMs(in.nowElapsedMs));
        nextDelayMs = minPositive(nextDelayMs, passenger.remainingResetMs(in.nowElapsedMs));

        // 3) Update GPS-based VIP return/disarm & Pickup zone matching.
        boolean hasGps = isValidCoord(in.gpsLat, in.gpsLon);
        if (hasGps) {
            double lat = in.gpsLat;
            double lon = in.gpsLon;

            if (vipSession != null) {
                double distFromOrigin = CarConfigStore.distanceMeters(lat, lon, vipSession.lat, vipSession.lon);
                if (!vipSession.hasLeftOrigin && distFromOrigin > (vipSession.radiusM + VIP_EXIT_HYSTERESIS_M)) {
                    vipSession = vipSession.withHasLeftOrigin(true);
                    vipChanged = true;
                } else if (vipSession.hasLeftOrigin) {
                    if (distFromOrigin <= vipSession.radiusM) {
                        returnedToOrigin = true;
                        if (!in.passengerOccupied) {
                            if (passengerEmptyInOriginSinceMs == 0L) {
                                passengerEmptyInOriginSinceMs = in.nowElapsedMs;
                            }
                            long emptyMs = in.nowElapsedMs - passengerEmptyInOriginSinceMs;
                            if (emptyMs >= CURBSIDE_DROP_OFF_MS) {
                                vipSession = null;
                                returnedToOrigin = false;
                                passengerEmptyInOriginSinceMs = 0L;
                                vipChanged = true;
                            } else {
                                nextDelayMs = minPositive(nextDelayMs, CURBSIDE_DROP_OFF_MS - emptyMs);
                            }
                        } else {
                            passengerEmptyInOriginSinceMs = 0L;
                        }
                    } else if (distFromOrigin > (vipSession.radiusM + VIP_EXIT_HYSTERESIS_M)) {
                        if (returnedToOrigin && !in.passengerOccupied) {
                            // Curbside drop-off followed by immediate departure.
                            vipSession = null;
                            vipChanged = true;
                        }
                        returnedToOrigin = false;
                        passengerEmptyInOriginSinceMs = 0L;
                    }
                }
            }

            CarConfigStore.MassagePickupZone matched =
                    CarConfigStore.matchMassagePickupZone(lat, lon, in.pickupZones);
            if (matched != null) {
                String zoneKey = matched.name + "|" + matched.mode + "|"
                        + Math.round(matched.lat * 10_000.0) + "," + Math.round(matched.lon * 10_000.0);
                if (!zoneKey.equals(lastMatchedZoneKey)) {
                    // Fresh zone entry (or first GPS fix after wake inside zone):
                    // Suppress trigger ONLY if Passenger was ALREADY continuously seated before entering.
                    passengerWasOccupiedBeforeZone = passWasSeatedBeforeTick
                            && passPriorElapsedMs >= ALREADY_SEATED_DROP_OFF_MS;
                    lastMatchedZoneKey = zoneKey;
                }
                lastMatchedZone = matched;
                lastZoneSeenMs = in.nowElapsedMs;
            } else if (lastMatchedZone != null
                    && (in.nowElapsedMs - lastZoneSeenMs) > PICKUP_EXIT_GRACE_MS) {
                lastMatchedZone = null;
                lastMatchedZoneKey = null;
                passengerWasOccupiedBeforeZone = false;
            }
        }

        // 4) Evaluate Driver timed occupancy trigger.
        boolean triggerDriver = false;
        StringBuilder reason = new StringBuilder();
        if (in.timedEnabled
                && (in.timedSeatsMask & CarConfigStore.SEAT_DRIVER) != 0
                && in.driverOccupied
                && !driver.appliedForOccupancy
                && driver.occupiedSinceMs > 0L) {
            long reqMs = in.timedDelayMin <= 0 ? PICKUP_SETTLE_MS : in.timedDelayMin * 60_000L;
            long elapsed = in.nowElapsedMs - driver.occupiedSinceMs;
            if (elapsed >= reqMs) {
                triggerDriver = true;
                driver.appliedForOccupancy = true;
                reason.append("driver_occ(").append(in.timedDelayMin).append("m)");
            } else {
                nextDelayMs = minPositive(nextDelayMs, reqMs - elapsed);
            }
        }

        // 5) Evaluate Passenger triggers (Priority: Active VIP -> Pickup/VIP Zone -> Timed Occupancy).
        boolean triggerPassenger = false;
        if (in.passengerOccupied && !passenger.appliedForOccupancy && passenger.occupiedSinceMs > 0L) {
            long passElapsed = in.nowElapsedMs - passenger.occupiedSinceMs;

            // 5a) Active VIP session across stops (suppressed when already returned to origin).
            if (vipSession != null && !returnedToOrigin) {
                if (passElapsed >= PICKUP_SETTLE_MS) {
                    triggerPassenger = true;
                    passenger.appliedForOccupancy = true;
                    appendReason(reason, "vip_welcome(" + vipSession.zoneName + ")");
                } else {
                    nextDelayMs = minPositive(nextDelayMs, PICKUP_SETTLE_MS - passElapsed);
                }
            }

            // 5b) Pickup / VIP zone boarding trigger (suppressed on arrival drop-off).
            if (!triggerPassenger && lastMatchedZone != null && !passengerWasOccupiedBeforeZone) {
                if (passElapsed >= PICKUP_SETTLE_MS) {
                    triggerPassenger = true;
                    passenger.appliedForOccupancy = true;
                    if (lastMatchedZone.isVip()) {
                        vipSession = new CarConfigStore.VipMassageSession(
                                lastMatchedZone.name,
                                lastMatchedZone.lat,
                                lastMatchedZone.lon,
                                lastMatchedZone.radiusM,
                                in.nowWallMs,
                                false);
                        returnedToOrigin = false;
                        passengerEmptyInOriginSinceMs = 0L;
                        vipChanged = true;
                        appendReason(reason, "vip_pickup(" + lastMatchedZone.name + ")");
                    } else {
                        appendReason(reason, "pickup_once(" + lastMatchedZone.name + ")");
                    }
                } else {
                    nextDelayMs = minPositive(nextDelayMs, PICKUP_SETTLE_MS - passElapsed);
                }
            }

            // 5c) Standard timed Passenger occupancy trigger.
            if (!triggerPassenger && in.timedEnabled && (in.timedSeatsMask & CarConfigStore.SEAT_PASSENGER) != 0) {
                long reqMs = in.timedDelayMin <= 0 ? PICKUP_SETTLE_MS : in.timedDelayMin * 60_000L;
                if (passElapsed >= reqMs) {
                    triggerPassenger = true;
                    passenger.appliedForOccupancy = true;
                    appendReason(reason, "pass_occ(" + in.timedDelayMin + "m)");
                } else {
                    nextDelayMs = minPositive(nextDelayMs, reqMs - elapsedSafe(in.nowElapsedMs, passenger.occupiedSinceMs));
                }
            }
        }

        return new Action(
                triggerDriver,
                triggerPassenger,
                in.level,
                reason.toString(),
                vipChanged,
                vipSession,
                nextDelayMs);
    }

    private static long elapsedSafe(long nowMs, long sinceMs) {
        return Math.max(0L, nowMs - sinceMs);
    }

    private static void appendReason(StringBuilder sb, String part) {
        if (sb.length() > 0) sb.append("+");
        sb.append(part);
    }

    private static long minPositive(long current, long candidate) {
        if (candidate <= 0L) return current;
        if (current <= 0L) return candidate;
        return Math.min(current, candidate);
    }

    private static boolean isValidCoord(Double lat, Double lon) {
        return lat != null && lon != null && SolarTimes.isValidCoordinate(lat, lon);
    }
}
