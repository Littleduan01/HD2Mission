"""Verify the R3.1 armory anchors against the pinned world, never a working save.

Run: python -B mods/HD2Mission/tools/armory/check_stations.py
Java ray intersection cases are in ArmoryStationsTest.
"""
from hashlib import sha256
from io import BytesIO
import json
import math
from pathlib import Path
import sys
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[4]
sys.path.insert(0, str(ROOT / "plugins/HD2Deck/tools"))
from calibrate_starmap import (ARCHIVE, EXPECTED, chunks, geometry, obstruction,
                               read_blocks, require)


def check():
    require(sha256(ARCHIVE.read_bytes()).hexdigest() == EXPECTED, "R3.1 template changed")
    with ZipFile(ARCHIVE) as world:
        entities = [e for c in chunks(world.read("Eclipse-R3.1/entities/r.0.0.mca"))
                    for e in c["Entities"]]
        blocks = read_blocks(world.read("Eclipse-R3.1/region/r.0.0.mca"), {})
        resources = world.read("Eclipse-R3.1/resources.zip")
    with ZipFile(BytesIO(resources)) as pack:
        rack, = [e for e in entities if "armory_rigid" in e.get("Tags", [])]
        parts = geometry([rack], pack)
        require(len(parts) == 22 and all(p.model == 32175 for p in parts), "Rack changed")
        expected = {2:(35.28625,76.3125,62.25), 5:(35.28625,77.8125,62.25),
                    11:(35.28625,76.3125,56.75), 14:(35.28625,77.8125,56.75),
                    20:(35.155,76.9375,59.5)}
        for k, position in expected.items():
            require(math.dist(parts[k].centre,position) < .001, f"Rack part {k} moved")
        variants = json.loads(pack.read("assets/minecraft/blockstates/mushroom_stem.json"))["multipart"]
        model = json.loads(pack.read("assets/eclipse/models/block/eclipse.json"))
        screen, = [e for e in model["elements"] if e["name"] == "display"]
        require(screen["from"] == [0,6,3] and screen["to"] == [16,16,6]
                and screen["rotation"] == dict(axis="x", angle=-22.5, origin=[8,11,4.5]),
                "Computer display moved")
    for z in [55,57,61,63]:
        cell = (35,74,z)
        console, = [e for e in entities if tuple(e["Pos"]) == cell and "eclipse_terminal" in e["Tags"]]
        props = console["block_state"]["Properties"]
        variant, = [row["apply"] for row in variants if row["when"] == props]
        require(variant == dict(model="eclipse:block/eclipse", y=270)
                and console["Rotation"] == [0,0] and blocks.get(cell) == "barrier",
                f"Terminal {cell} no longer matches ArmoryStations")
        require(blocks.get((37,72,z)) and not any((37,y,z) in blocks for y in (73,74,75)),
                f"Blocked approach to {cell}")
        for height in (74.62,75.43):
            eye = (37.5,height,z+.5)
            target = (35.28125,74.6875,z+.5)
            require(math.dist(eye,target)<3.25 and obstruction(eye,target,blocks)==cell,
                    f"Unexpected obstruction to terminal {cell}")
    print("PASS R3.1 armory: 4 terminals, 8 approach rays, 4 mounting rails and centre panel")


if __name__ == "__main__":
    check()
