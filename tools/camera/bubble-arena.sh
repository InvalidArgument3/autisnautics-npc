#!/usr/bin/env bash
# Print pre-spawn commands for a disposable, empty flat world. Run them before joining.
# Wait for the chunks to load after forceload and for both columns to reach the surface.
set -eu
cat <<'EOF'
gamerule spawnRadius 0
gamerule doDaylightCycle false
gamerule doWeatherCycle false
gamerule doMobSpawning false
weather clear
time set 2000
forceload add -31 -31 31 31
EOF

{
echo 'fill -31 -38 -31 31 -36 31 stone'
echo 'setblock 0 -37 -5 diamond_ore'
for y in $(seq -35 6 18); do echo fill -31 $y -31 31 $((y+5)) 31 water; done
cat <<'EOF'
setblock -2 -36 -8 magma_block
setblock 2 -36 -7 soul_sand
fill 3 18 -8 3 18 -6 cobblestone
fill 4 19 -8 4 19 -6 cobblestone
fill 5 20 -8 5 20 -6 cobblestone
fill 6 21 -8 6 21 -5 cobblestone
fill -10 22 -4 10 22 11 cobblestone
fill -1 28 -13 1 28 -11 cobblestone
setworldspawn 0 29 -12
fill 3 23 4 10 30 11 gravel
fill -9 23 4 -6 23 7 iron_ore
fill -9 23 2 -6 23 3 coal_ore
fill -5 23 9 0 24 10 cobblestone
EOF
for pair in '3 0' '-5 0' '-1 5' '-7 10'; do set -- $pair; echo fill $(($1-2)) 28 $(($2-2)) $(($1+2)) 28 $(($2+2)) oak_leaves[persistent=true]; echo fill $1 23 $2 $1 27 $2 oak_log; done
}
echo 'execute if block -2 17 -8 bubble_column[drag=true] run say DOWN'
echo 'execute if block 2 17 -7 bubble_column[drag=false] run say UP'
