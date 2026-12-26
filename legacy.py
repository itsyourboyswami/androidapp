# Turns the placeholder attribute fullBackupContent (0x010104eb) into requestLegacyExternalStorage (0x01010603) inside the built manifest.
import sys, struct, zipfile
p = sys.argv[1]; z = zipfile.ZipFile(p); f = [(i, z.read(i)) for i in z.infolist()]; z.close()
w = zipfile.ZipFile(p, 'w')
for i, d in f:
    if i.filename == 'AndroidManifest.xml':
        d = bytearray(d); at = 8 + struct.unpack_from('<I', d, 12)[0]                       # the list of attribute numbers follows the texts
        kind, _, size = struct.unpack_from('<HHI', d, at); assert kind == 0x0180
        hit = [o for o in range(at + 8, at + size, 4) if struct.unpack_from('<I', d, o)[0] == 0x010104eb]; assert len(hit) == 1
        struct.pack_into('<I', d, hit[0], 0x01010603); d = bytes(d)
    w.writestr(i, d)
w.close()
