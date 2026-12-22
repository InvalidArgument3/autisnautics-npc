"""Run beside console.in on the disposable flat-world lab server."""
import sys,time

def emit(commands):
    with open('console.in','w') as f:
        print(commands,file=f)

mode=sys.argv[1]
if mode=="setup":
    emit("""gamemode spectator Cam618
gamerule doDaylightCycle false
gamerule doWeatherCycle false
weather clear
time set 3000
gamerule doMobSpawning false
forceload add -24 -24 40 40
tp Cam618 8 27 21 180 24""")
    time.sleep(3)
    emit("""fill -24 -38 -24 40 -36 40 stone
fill -24 -36 -24 40 -36 40 sandstone""")
    for y in range(-35,19,6):
        emit(f"fill -24 {y} -24 40 {y+5} 40 water")
    emit("""fill 2 22 -3 14 22 5 grass_block
fill 3 21 -2 13 21 4 dirt
fill 5 20 -1 11 20 3 stone
fill 6 19 0 10 19 2 stone
fill 4 22 6 12 22 6 spruce_planks
fill 3 26 -2 7 28 2 oak_leaves[persistent=true]
fill 5 23 0 5 27 0 oak_log
fill 11 23 0 12 23 1 barrel
setblock 10 23 1 crafting_table
setblock 4 23 5 lantern
setblock 12 23 5 lantern
effect give Cam618 night_vision infinite 0 true""")
    for name,x in zip(["Ada","Iris","Finn"],[6,10,8]):
        emit(f"npc spawn Cam618 {name} {x} 23 5")
        time.sleep(1)
    sys.exit()

if mode not in ("direct","shaft","dive"):
    sys.exit("unknown trial")
for name,x in zip(["Ada","Iris","Finn"],[6,10,8]):
    emit(f"""npc stay {name}
tp {name} {x+.5} 23 6.5 0 35
npc stay {name}
clear {name}
effect give {name} instant_health 1 4 true""")
emit("""kill @e[type=item]
give Finn diamond_pickaxe
fill 7 -36 7 9 -36 9 sandstone
fill 7 -35 7 9 18 9 water
setblock 8 -37 8 diamond_ore
tp Cam618 14 27 17 149 23""")
if mode=="shaft":
    emit("give Ada gravel 486")
if mode=="dive":
    emit("""setblock 7 -36 8 magma_block
setblock 9 -36 8 soul_sand""")
if mode=="direct":
    emit("tag Finn add direct")
time.sleep(4)
emit("tag Finn add ocean")
shots = {
    "direct": [(2,"15 13 17 143 8"),(4,"15 -1 17 143 8"),(4,"14 -11 16 143 8"),
               (3,"14 -7 16 143 0"),(4,"14 12 16 143 5"),(4,"14 27 17 149 23")],
    "shaft": [(4,"14 13 13 132 -14"),(4,"14 -30 13 132 16"),(6,"14 -14 13 132 4"),
              (7,"14 2 13 132 7"),(6,"14 14 13 132 6"),(4,"8.5 19 8.5 0 89"),
              (6,"8.5 11 8.5 0 89"),(6,"8.5 -4 8.5 0 89"),(5,"8.5 -18 8.5 0 89"),
              (3,"8.5 -29 8.5 0 89"),(5,"8.5 -12 8.5 0 89"),(5,"8.5 10 8.5 0 89"),
              (5,"14 27 17 149 23")],
    "dive": [(1,"11 11 13 150 -12"),(4,"11 -6 13 150 0"),(4,"11 -23 13 150 0"),
             (3,"9 -34 12 170 20"),(5,"12 -23 13 142 -2"),(4,"12 -7 13 142 0"),
             (4,"12 10 13 142 0"),(4,"14 27 17 149 23")]
}
for delay, position in shots[mode]:
    time.sleep(delay)
    emit("tp Cam618 "+position)
emit("npc list")
