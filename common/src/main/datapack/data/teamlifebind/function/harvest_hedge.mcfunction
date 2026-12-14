# Sample half a block above the player's feet so paths and bottom slabs reach the crop row.
execute positioned ~1 ~0.5 ~ if block ~ ~ ~ minecraft:sweet_berry_bush[age=3] run setblock ~ ~ ~ minecraft:sweet_berry_bush[age=1] destroy
execute positioned ~-1 ~0.5 ~ if block ~ ~ ~ minecraft:sweet_berry_bush[age=3] run setblock ~ ~ ~ minecraft:sweet_berry_bush[age=1] destroy
execute positioned ~ ~0.5 ~1 if block ~ ~ ~ minecraft:sweet_berry_bush[age=3] run setblock ~ ~ ~ minecraft:sweet_berry_bush[age=1] destroy
execute positioned ~ ~0.5 ~-1 if block ~ ~ ~ minecraft:sweet_berry_bush[age=3] run setblock ~ ~ ~ minecraft:sweet_berry_bush[age=1] destroy
