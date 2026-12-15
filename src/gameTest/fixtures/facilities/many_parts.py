"""Generate deterministic Blockbench 5 Generic projects from the checked-in 5.0.7 export."""
from copy import deepcopy
import json
from pathlib import Path
import sys
from uuid import NAMESPACE_URL, uuid5

fixture = Path(__file__).with_name("灯架.bbmodel")
dest = Path(sys.argv[1])
dest.mkdir(parents=True, exist_ok=True)
for count in (257, 1000):
    project = json.loads(fixture.read_text(encoding="utf8"))
    parent = project["outliner"][0]
    lamp = next(node for node in parent["children"] if isinstance(node, dict))
    for group in project["groups"]:
        group["origin"] = [0, 0, 0]
        group["rotation"] = [0, 0, 0]
    template = project["elements"][0]
    project["name"] = f"Parts{count}"
    project["elements"] = []
    parent["children"], lamp["children"] = [], []
    for i in range(count):
        element = deepcopy(template)
        element["uuid"] = str(uuid5(NAMESPACE_URL, f"sr:many-parts/{count}/{i + 1}"))
        element["name"] = f"piece-{i + 1}"
        # Give the two post-256 parts isolated, visible positions outside the board.
        if i == 256 or i == 999:
            x, y, z = (41 if i == 256 else -49), 12, -2
            width, height, depth = 8, 8, 6
            lamp["children"].append(element["uuid"])
        else:
            x, y, z = (i % 32 - 16) * 2, i // 32 * 2, 0
            width, height, depth = 1.75, 1.75, 5
            parent["children"].append(element["uuid"])
        element["from"] = [x, y, z]
        element["to"] = [x + width, y + height, z + depth]
        element["origin"] = [x, y, z]
        project["elements"].append(element)
    parent["children"].append(lamp)
    with (dest / (project["name"] + ".bbmodel")).open("w", encoding="utf8") as out:
        json.dump(project, out, ensure_ascii=False, separators=(",", ":"))
