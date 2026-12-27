"""Build the isolated 1.21.11 inventory pack. No vanilla blockstate overrides."""
from pathlib import Path
from zipfile import ZipFile, ZipInfo
import json
import struct
import zlib

root = Path(__file__).resolve().parents[1]
output = root / 'build/libs/Shepherd-P02-items.zip'
output.parent.mkdir(parents=True, exist_ok=True)
gem = [
    '................',
    '.........11.....',
    '.....1111651....',
    '....156665421...',
    '...1543223451...',
    '..16524554231...',
    '..15435665321...',
    '.1542364453211..',
    '.14532522345651.',
    '.12454334565431.',
    '..123455543221..',
    '...1123332211...',
    '.....111111.....',
    '................',
    '................',
    '................',
]
coal = [
    '................',
    '................',
    '......11111.....',
    '.....1554461....',
    '...1166445321...',
    '..15443343221...',
    '..143344322311..',
    '.15322232354421.',
    '.13444212343221.',
    '.1223432123211..',
    '..1122221111....',
    '....1111........',
    '................',
    '................',
    '................',
    '................',
]
green = '093830 106451 198259 35b577 60db9e b3ffda'
brown = '21191b 35262a 4f3933 735043 946651 bc9270'
stone = '515057 69686c 757578 828280 8e8d8c a7a59e'
veins = [
    '................',
    '....34..........',
    '...452....243...',
    '...32....3562...',
    '.........42.....',
    '.23.............',
    '.453...35.....3.',
    '..2...4562...42.',
    '......321.......',
    '...........23...',
    '...342....3654..',
    '..2563.....42...',
    '..321...........',
    '.......32.......',
    '......243.......',
    '................',
]

# Hand-drawn fissures expand from the centre as mining advances.
cracks = [
    [(7,7),(8,8),(8,9)], [(7,6),(6,5),(9,9),(10,10)],
    [(5,5),(4,4),(9,7),(10,6),(11,6)], [(6,8),(5,9),(4,9),(8,10),(7,11)],
    [(4,3),(3,2),(10,11),(11,12),(12,13)], [(11,5),(12,4),(13,4),(3,10),(3,11),(2,12)],
    [(8,6),(8,5),(9,4),(9,3),(8,2),(6,12),(6,13),(5,14)],
    [(2,2),(1,1),(0,1),(12,14),(13,15),(14,3),(15,3),(1,12),(0,13)],
    [(11,9),(12,9),(13,8),(14,8),(15,7),(5,8),(4,7),(3,7),(2,6),(1,6),(0,6)],
    [(8,1),(7,0),(5,15),(10,4),(11,3),(11,2),(12,1),(12,0),(4,11),(5,12)]
]

def png(rows, colors, solid=False, stage=0):
    broken = {point for line in cracks[:stage] for point in line}
    def chunk(tag, data):
        return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data))
    def pixel(code, x, y):
        if (x,y) in broken:
            return bytes.fromhex('181c20ff')
        if code != '.':
            return bytes.fromhex(colors.split()[int(code)-1]+'ff')
        if solid:
            shade = ((x//2*19 + y*17 + x*y*7) % 5) + 1
            return bytes.fromhex(stone.split()[shade]+'ff')
        return bytes(4)
    assert len(rows) == 16 and all(len(row)==16 for row in rows)
    data = b''.join(b'\0'+b''.join(pixel(c,x,y) for x,c in enumerate(row)) for y,row in enumerate(rows))
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>2I5B',16,16,8,6,0,0,0))
            + chunk(b'IDAT', zlib.compress(data)) + chunk(b'IEND', b''))

with ZipFile(output, 'w') as archive:
    def write(path, value):
        archive.writestr(ZipInfo(path), value if isinstance(value,bytes) else json.dumps(value))
    write('pack.mcmeta', {'pack': {'description':'Shepherd P02 / items','min_format':[75,0],'max_format':[75,0]}})
    for name, art, palette in [('malachite', gem, green), ('lignite', coal, brown), ('malachite_ore', veins, green)]:
        block = name.endswith('_ore')
        key = 'll:item/'+name
        model={'type':'minecraft:model','model':key}
        if block:
            entries=[]
            for stage in range(1,11):
                step=f'{name}_crack_{stage}'
                entries.append({'threshold':stage,'model':{'type':'minecraft:model','model':'ll:item/'+step}})
                write(f'assets/ll/models/item/{step}.json',{'parent':'minecraft:block/cube_all',
                    'textures':{'all':'ll:item/'+step}})
                write(f'assets/ll/textures/item/{step}.png', png(art,palette,True,stage))
            model={'type':'minecraft:range_dispatch','property':'minecraft:custom_model_data',
                   'index':0,'entries':entries,'fallback':model}
        write(f'assets/ll/items/{name}.json', {'model':model})
        write(f'assets/ll/models/item/{name}.json', {
            'parent':'minecraft:block/cube_all' if block else 'minecraft:item/generated',
            'textures':{'all' if block else 'layer0':key}})
        write(f'assets/ll/textures/item/{name}.png', png(art,palette,block))
with ZipFile(output) as archive:
    assert archive.testzip() is None and len(archive.namelist())==30
print(output)
