# LitePrinter

[Русская версия](<Readme ru.md>)

A client-side Fabric mod for Minecraft 1.21.11 that builds Litematica schematics automatically.

## Features

- Places blocks from the enabled schematic placements, with the orientation given in the schematic
- Walks to the next block on its own
- Builds layer by layer from the bottom, or in a custom order from `order.txt`
- Takes resources from shulker boxes: placed nearby or carried in the inventory
- Smooth camera, adjustable radius, delay and camera speed
- Block skip list
- Translucent "liquid glass" menu
- Rebindable keys, on-screen buttons in the pause menu and inventory
- Import and export of settings and keys (file or clipboard)

The mod uses ordinary game actions and does not hide itself from anti-cheats. Many servers forbid auto-building.

## Limitations

- Does not build scaffolding, so blocks without support or a path are left out
- Fluids, entities and container contents are not reproduced

## Requirements

Minecraft 1.21.11, Fabric Loader, Fabric API, MaLiLib, Litematica.

## Authors

Troika, Claude Sonnet 5.6
