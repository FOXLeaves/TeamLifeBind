# Replace Block can fail on an unsuitable floor. Charge the offhand only after a torch appears.
execute if block ~ ~ ~ minecraft:torch unless entity @s[gamemode=creative] if items entity @s weapon.offhand minecraft:torch run item modify entity @s weapon.offhand teamlifebind:consume_one
