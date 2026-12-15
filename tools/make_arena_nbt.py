"""Writes an empty gametest structure (air only) of the given size. Usage: make_arena_nbt.py out.nbt X Y Z"""
import gzip, struct, sys

def tag_string(s):
    b = s.encode("utf-8")
    return struct.pack(">H", len(b)) + b

def named(tag_id, name, payload):
    return bytes([tag_id]) + tag_string(name) + payload

def int_tag(name, v):
    return named(3, name, struct.pack(">i", v))

def list_of_ints(name, vals):
    return named(9, name, bytes([3]) + struct.pack(">i", len(vals)) + b"".join(struct.pack(">i", v) for v in vals))

def empty_list(name):
    return named(9, name, bytes([0]) + struct.pack(">i", 0))

def compound_list(name, compounds):
    return named(9, name, bytes([10]) + struct.pack(">i", len(compounds)) + b"".join(c + b"\x00" for c in compounds))

out, x, y, z = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
air = named(8, "Name", tag_string("minecraft:air"))
root = (int_tag("DataVersion", 3955) + list_of_ints("size", [x, y, z]) + compound_list("palette", [air])
        + empty_list("blocks") + empty_list("entities"))
with gzip.open(out, "wb") as f:
    f.write(named(10, "", root) + b"\x00")
