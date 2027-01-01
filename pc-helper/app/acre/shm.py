"""Read-only access to Assetto Corsa's shared memory.

Layouts follow Content Manager's AcSharedPhysics/Graphics/StaticInfo (pack 4,
UTF-16 strings). Only the leading fields we use are declared, except where a
later field is needed. The blocks are opened with OpenFileMapping, which never
creates them: creating one before the game does would give the game a block of
the wrong size.
"""
import ctypes as C
import sys
from dataclasses import dataclass

I, F, W = C.c_int32, C.c_float, C.c_uint16


class Physics(C.LittleEndianStructure):
    _pack_ = 4
    _layout_ = "ms"
    _fields_ = [
        ("packetId", I), ("gas", F), ("brake", F), ("fuel", F), ("gear", I),
        ("rpms", I), ("steerAngle", F), ("speedKmh", F), ("velocity", F * 3),
        ("accG", F * 3), ("wheelSlip", F * 4), ("wheelLoad", F * 4),
        ("wheelsPressure", F * 4), ("wheelAngularSpeed", F * 4),
        ("tyreWear", F * 4), ("tyreDirtyLevel", F * 4),
        ("tyreCoreTemperature", F * 4), ("camberRAD", F * 4),
        ("suspensionTravel", F * 4), ("drs", F), ("tc", F), ("heading", F),
        ("pitch", F), ("roll", F), ("cgHeight", F), ("carDamage", F * 5),
        ("numberOfTyresOut", I), ("pitLimiterOn", I), ("abs", F), ("kersCharge", F),
        ("kersInput", F), ("autoShifterOn", I), ("rideHeight", F * 2), ("turboBoost", F),
        ("ballast", F), ("airDensity", F), ("airTemp", F), ("roadTemp", F),
    ]


class Graphics(C.LittleEndianStructure):
    _pack_ = 4
    _layout_ = "ms"
    _fields_ = [
        ("packetId", I), ("status", I), ("session", I),
        ("currentTime", W * 15), ("lastTime", W * 15), ("bestTime", W * 15),
        ("split", W * 15), ("completedLaps", I), ("position", I),
        ("iCurrentTime", I), ("iLastTime", I), ("iBestTime", I),
        ("sessionTimeLeft", F), ("distanceTraveled", F), ("isInPit", I),
        ("currentSectorIndex", I), ("lastSectorTime", I), ("numberOfLaps", I),
        ("tyreCompound", W * 33), ("replayTimeMultiplier", F),
        ("normalizedCarPosition", F), ("carCoordinates", F * 3),
        ("penaltyTime", F), ("flag", I), ("idealLineOn", I), ("isInPitLane", I),
    ]


class Static(C.LittleEndianStructure):
    _pack_ = 4
    _layout_ = "ms"
    _fields_ = [
        ("smVersion", W * 15), ("acVersion", W * 15), ("numberOfSessions", I),
        ("numCars", I), ("carModel", W * 33), ("track", W * 33),
        ("playerName", W * 33), ("playerSurname", W * 33), ("playerNick", W * 33),
        ("sectorCount", I), ("maxTorque", F), ("maxPower", F), ("maxRpm", I),
        ("maxFuel", F), ("suspensionMaxTravel", F * 4), ("tyreRadius", F * 4),
        ("maxTurboBoost", F), ("oldAirTemp", F), ("oldRoadTemp", F),  # moved to Physics in 1.6
        ("penaltiesEnabled", I), ("aidFuelRate", F), ("aidTireRate", F),
        ("aidMechanicalDamage", F), ("aidAllowTyreBlankets", I),
        ("aidStability", F), ("aidAutoClutch", I), ("aidAutoBlip", I),
        ("hasDRS", I), ("hasERS", I), ("hasKERS", I), ("kersMaxJ", F),
        ("engineBrakeSettingsCount", I), ("ersPowerControllerCount", I),
        ("trackSplineLength", F), ("trackConfiguration", W * 15),
    ]


OFF, REPLAY, LIVE, PAUSE = 0, 1, 2, 3
SESSION_NAMES = {0: "Practice", 1: "Qualifying", 2: "Race", 3: "Hotlap",
                 4: "Time attack", 5: "Drift", 6: "Drag"}


def text(units):
    out = []
    for u in units:
        if u == 0:
            break
        out.append(u)
    return b"".join(u.to_bytes(2, "little") for u in out).decode("utf-16-le", "replace")


@dataclass
class Frame:
    """One moment of driving, in plain units (seconds, metres, m/s, g)."""
    car: str
    track: str
    layout: str
    session: int
    status: int
    laps: int
    t_ms: int
    last_ms: int
    pos: float
    x: float
    z: float
    speed: float
    gas: float
    brake: float
    steer: float
    gear: int
    lat_g: float
    lon_g: float
    tyres_out: int
    in_pit: bool
    sector: int = 0
    fuel: float = 0.0          # litres
    tyre_c: tuple = ()         # front left, front right, rear left, rear right
    tyre_psi: tuple = ()
    air_c: float = 0.0
    road_c: float = 0.0


def to_frame(p, g, s):
    return Frame(
        car=text(s.carModel), track=text(s.track), layout=text(s.trackConfiguration),
        session=g.session, status=g.status, laps=g.completedLaps,
        t_ms=g.iCurrentTime, last_ms=g.iLastTime, pos=g.normalizedCarPosition,
        x=g.carCoordinates[0], z=g.carCoordinates[2], speed=p.speedKmh / 3.6,
        gas=p.gas, brake=p.brake, steer=p.steerAngle, gear=p.gear - 1,
        lat_g=p.accG[0], lon_g=p.accG[2], tyres_out=p.numberOfTyresOut,
        in_pit=bool(g.isInPit or g.isInPitLane), sector=g.currentSectorIndex,
        fuel=p.fuel, tyre_c=tuple(p.tyreCoreTemperature), tyre_psi=tuple(p.wheelsPressure),
        air_c=p.airTemp, road_c=p.roadTemp)


class _Block:
    def __init__(self, name, struct):
        self.struct = struct
        self.view = None
        k = C.WinDLL("kernel32", use_last_error=True)
        k.OpenFileMappingW.restype = C.c_void_p
        k.OpenFileMappingW.argtypes = [C.c_uint32, C.c_int, C.c_wchar_p]
        k.MapViewOfFile.restype = C.c_void_p
        k.MapViewOfFile.argtypes = [C.c_void_p, C.c_uint32, C.c_uint32, C.c_uint32, C.c_size_t]
        k.UnmapViewOfFile.argtypes = [C.c_void_p]
        k.CloseHandle.argtypes = [C.c_void_p]
        self.k = k
        self.handle = k.OpenFileMappingW(4, 0, name)  # FILE_MAP_READ, never creates
        if not self.handle:
            raise FileNotFoundError(name)
        self.view = k.MapViewOfFile(self.handle, 4, 0, 0, C.sizeof(struct))
        if not self.view:
            k.CloseHandle(self.handle)
            raise OSError(f"cannot map {name}")

    def read(self):
        return self.struct.from_buffer_copy(C.string_at(self.view, C.sizeof(self.struct)))

    def close(self):
        if self.view:
            self.k.UnmapViewOfFile(self.view)
            self.k.CloseHandle(self.handle)
            self.view = None


class SharedMemorySource:
    """poll() returns a new Frame, or None when nothing has changed."""
    STALE_S = 5.0

    def __init__(self, clock=None):
        import time
        self.clock = clock or time.monotonic
        self.blocks = None
        self.last_id = None
        self.changed = 0.0
        self.retry = 0.0

    @property
    def connected(self):
        return self.blocks is not None

    def _open(self):
        opened = []
        try:
            for name, st in (("Local\\acpmf_physics", Physics),
                             ("Local\\acpmf_graphics", Graphics),
                             ("Local\\acpmf_static", Static)):
                opened.append(_Block(name, st))
        except OSError:
            for b in opened:
                b.close()
            return False
        self.blocks = opened
        self.last_id = None
        self.changed = self.clock()
        return True

    def close(self):
        for b in self.blocks or ():
            b.close()
        self.blocks = None

    def poll(self):
        now = self.clock()
        if self.blocks is None:
            if sys.platform != "win32" or now < self.retry:
                return None
            self.retry = now + 1.0
            if not self._open():
                return None
        g = self.blocks[1].read()
        if g.packetId == self.last_id:
            # Let go when the game stops, so a restarted game gets a fresh block.
            if now - self.changed > self.STALE_S:
                self.close()
                self.retry = now + 1.0
            return None
        self.last_id = g.packetId
        self.changed = now
        return to_frame(self.blocks[0].read(), g, self.blocks[2].read())
