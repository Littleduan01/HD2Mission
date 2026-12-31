"""Check the R3.1 display split, hinge fit and both Phase3 lid exports offline."""
from io import BytesIO
import json
from math import cos, dist, radians, sin
from pathlib import Path
from struct import unpack
import sys
from zipfile import ZipFile
from zlib import decompress

MOD = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(MOD.parents[1] / "plugins/HD2Deck/tools"))
import calibrate_starmap as deck


def disc(name):
    geo = MOD / "src/main/resources/assets/hd2mission/geo" / (name + ".geo.json")
    bones = json.loads(geo.read_bytes())["minecraft:geometry"][0]["bones"]
    lid, = [b for b in bones if b["name"] == "top_hatch_disc"]
    for cube in lid["cubes"]:
        cube["origin"][1] -= lid["pivot"][1]
    return lid["cubes"]


def flight(cubes):
    """Check the baked exterior ship, including all seven exposed faces of the lid."""
    path = MOD / "src/main/resources/assets/hd2mission/launch/liberty.bin"
    stream = BytesIO(decompress(path.read_bytes()))
    assert stream.read(4) == b"LIB1"
    for _ in range(int.from_bytes(stream.read(4), "big")):
        name = stream.read(int.from_bytes(stream.read(2), "big"))
        _, x, y, z, faces = unpack(">i3fi", stream.read(20))
        if name == b"hellpod_flight":
            top = []
            for _ in range(faces):
                face = unpack(">I20f", stream.read(84))
                if all(abs(v - (y + 55.65 * .066)) < 1e-5 for v in face[2::5]):
                    # The Phase3 atlas is packed at x=512 in the cutscene texture.
                    top.append((round(max(face[4::5])*768-512, 2), round(max(face[5::5])*512, 2)))
            assert sorted(top) == sorted(tuple(c["uv"]["up"]["uv"]) for i, c in enumerate(cubes) if i != 3)
            print("SS Liberty launch shell: exactly one complete gold-emblem cover")
            return
        stream.seek(84 * faces, 1)
        for _ in range(12):
            stream.seek(16 * int.from_bytes(stream.read(4), "big"), 1)
    raise AssertionError("Missing Liberty flight shell")


def reserve(pack, displays, cubes):
    for n in range(1, 5):
        parts = [e for e in displays if f"reserve{n}" in e["Tags"]]
        assert len(parts) == 69
        origin = parts[0]["Pos"]
        assert all(e["Pos"] == origin for e in parts)
        assembly = deck.geometry(parts, pack)
        removed = []
        for model, first, last, expected in ((32195, 94, 98, (462, 24, 84)), (32216, 0, 4, (0, 24, 6))):
            obj = json.loads(pack.read(f"assets/eclipse/models/item/deck_{model}.json"))
            assert obj["textures"]["skin"] == "eclipse:item/reserve"
            elems = obj["elements"]
            batches = (elems[:first], elems[first:last], elems[last:])
            assert tuple(sum(len(e["faces"]) for e in batch) for batch in batches) == expected
            removed.extend(b for b in assembly if b.model == model and first <= b.index < last)
        assert len(removed) == len(cubes) == 8
        for box, cube in zip(removed, cubes):
            centre = deck.add(cube["origin"], deck.scale(cube["size"], .5))
            target = (-centre[0], centre[1]+55, centre[2])
            assert dist(deck.scale(deck.sub(box.centre, origin), 10), target) < 1e-4
            assert dist(deck.scale(box.half, 20), cube["size"]) < 1e-4
        print(f"reserve{n} @ {origin}: 8 lid cubes omitted, {len(assembly)-8} shell cubes retained")


def check():
    cubes = disc("hellpod_lid")
    assert len(cubes) == 8 and disc("hellpod") == cubes
    assert cubes[0]["uv"]["up"]["uv"] == [193.45, 73.8]
    assert all(cube["uv"]["down"]["uv"][1] > 145 for cube in cubes)
    print("8/8 identical local cubes, plain inner surface and outer gold emblem")
    flight(cubes)

    with ZipFile(deck.ARCHIVE) as world:
        region = world.read("Eclipse-R3.1/entities/r.0.0.mca")
        resources = world.read("Eclipse-R3.1/resources.zip")
    displays = [e for c in deck.chunks(region) for e in c["Entities"] if e["id"] == "minecraft:item_display"]
    mounts = [e for e in displays if e["item"]["components"]["minecraft:custom_model_data"] == 32126]
    assert len(mounts) == 4
    with ZipFile(BytesIO(resources)) as pack:
        reserve(pack, displays, cubes)
        panel = json.loads(pack.read("assets/eclipse/models/item/deck_32126.json"))["elements"]
        groups = ((0, 6), (6, 11), (11, 12))
        assert [sum(len(e["faces"]) for e in panel[a:b]) for a, b in groups] == [33, 22, 6]
        for e in mounts:
            frame = deck.geometry([e], pack)
            mount = e["transformation"]
            scale = mount["scale"][0]
            assert all(abs(v - 16/9) < 1e-6 for v in mount["scale"])
            centre = deck.add(e["Pos"], deck.add(mount["translation"],
                              deck.rotate(mount["left_rotation"], (0, .0615234375 * scale, 0))))
            error = dist(centre, frame[8].centre)
            assert error < 1e-6
            # The plate rotates with the carrier. Verify that closing through 145 degrees
            # puts its axis back over the shaft on both port and starboard mounts.
            yaw = radians(35 if e["Pos"][0] < 42.5 else -35)
            front = (sin(yaw), 0, cos(yaw))
            pivot = deck.add(e["Pos"], deck.add((0, 22/16, 0), deck.scale(front, -34/16)))
            q = (*deck.scale(deck.cross(deck.UP, front), sin(radians(72.5))), cos(radians(72.5)))
            closed = deck.add(pivot, deck.rotate(q, deck.sub(centre, pivot)))
            axis_error = dist(closed, deck.add(e["Pos"], (0, 1.5625, 0)))
            assert axis_error < 1e-5
            radius = cubes[0]["size"][0] / 32 * scale * 1.725
            assert 1.34375 < radius < 1.41  # fits under the surrounding clamp shoes
            print(f"bay x={e['Pos'][0]:.3f} open delta={error:.8f} closed delta={axis_error:.8f} radius={radius:.5f}")


if __name__ == "__main__":
    check()
