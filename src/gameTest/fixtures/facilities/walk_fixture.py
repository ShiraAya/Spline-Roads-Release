"""Generate an independent five-storey Bedrock control with an open stairwell and thin treads."""
from pathlib import Path
import json
import shutil
import sys

output = Path(sys.argv[1]) / "Walk-5"
output.mkdir(parents=True, exist_ok=True)
cubes = []

def box(a, b):
    cubes.append({"origin":[-b[0],a[1],a[2]], "size":[hi-lo for lo,hi in zip(a,b)], "uv":[0,0]})

box([-72,0,-56],[72,3.52,56])
for x in [-72,68]:
    box([x,3.52,-56],[x+4,207,56])
box([-68,3.52,52],[68,207,56])
box([-68,3.52,-56],[-16,44,-52])
box([16,3.52,-56],[68,44,-52])
box([-16,39,-56],[16,44,-52])
for i in range(4):
    base = 4 + 40*i
    top = base + 40
    box([-68,top-2,-54],[16,top,52])
    box([64,top-2,-54],[68,top,52])
    box([16,top-2,-54],[64,top,-33])
    box([16,top-2,16],[64,top,52])
    box([16,base+18,8],[64,base+20,16])
    for j in range(5):
        height = base + 4*(j+1)
        box([16,height-1,-32+8*j],[36,height,-24+8*j])
        box([44,height+19,-8*j],[64,height+20,8-8*j])
    for x in [-68,16,62]:
        box([x,top,-54],[x+3,top+33,-51])
shutil.copyfile(Path(__file__).parent/"bedrock"/"fixture.png", output/"walk.png")
g = {"description":{"identifier":"geometry.sr_walk_control","texture_width":32,"texture_height":32},
     "bones":[{"name":"building","cubes":cubes}]}
(output/"walk.json").write_text(json.dumps({"format_version":"1.12.0","minecraft:geometry":[g]},separators=(",",":")))
print("Walk-5",len(cubes))
