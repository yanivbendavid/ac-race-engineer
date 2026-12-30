"""Windows only: publishes shared memory as the game does, several times faster than real time."""
import mmap
import sys
import time

import sim_game as G

drv = G.Driver(G.circuit())
ms = round(drv.lap_s * 1000)
maps = [mmap.mmap(-1, 2048, tagname="Local\\acpmf_" + n) for n in ("physics", "graphics", "static")]
packet = 0
for lap in range(int(sys.argv[1])):
    for d in drv.frames(lap, ms if lap else 0, hz=10, seed=lap):
        packet += 1
        for m, b in reversed(list(zip(maps, G.to_blocks(d, packet)))):
            m[:len(b)] = b
        time.sleep(.012)
print("lap", ms, flush=True)
