gamemode creative @s
execute in tellus:earth_cube_net run tp @s 10215.5 100 5120.5 270 0
tellraw @s {"text":"RETURN seam: walk forward east over green stripe. Expected: after entering the apron to rebase depth, arrive near X=15360.5, Z=-24, facing north (yaw +/-180).", "color":"green"}
