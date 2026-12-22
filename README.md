# AreaCosmetics

Hats, particle trails, pets, join beams and join messages for the AreaSurvival network.
Paper 26.2 or newer, Java 25. LuckPerms is needed for ranks and to carry choices between servers.

![Animated](docs/animated.webp)
![Hats](docs/hats.png)
![Pets](docs/pets.png)

## What each rank gets

| | Premium | Elite | Ultra |
|---|---|---|---|
| Hats | Party hat, Miner's helmet, 46 block hats | Blossom crown, Headphones, Wizard hat, Fox ears | Crown, Halo, Laser visor, Mini beacon |
| Trails | Gold sparkles | Cherry petals, Flames | Stars, Galaxy, Rainbow, Music notes, Snowfall, Hearts, Soul fire |
| Pets | | Fox, Penguin, Corgi | Baby dragon, Little robot, Blossom wisp |
| Join beam | | | Six colours |
| Join message | | Four | Two more |

A higher rank also has everything below it. Ranks are the LuckPerms groups `premium`, `elite` and `ultra`; no extra
permissions are needed. Which rank has what can be changed in game.

## Coins

With [AreaCoins](areacoins/README.md) (in this repository) on the server, every item also has a price in coins. Bought
items are kept for good and work without a rank. Prices are under `coin-prices` in `config.yml`; 0 means an item isn't sold.

| | Premium items | Elite items | Ultra items |
|---|---|---|---|
| Hats, trails | 150 | 300 | 600 |
| Pets | | 450 | 900 |
| Join beam | | | 600 |
| Join message | | 150 | 300 |

The block hats cost 150 together. Without AreaCoins nothing has a price and the menus only mention the ranks.

## Setup

1. Put `release/AreaCosmetics-1.1.4.jar` into `plugins/` of every Paper server and restart.
2. In `plugins/AreaCosmetics/config.yml` set `server:` to `lobby`, `freebuild`, `festivals`, `prison`, `survival`,
   `minigames` or `pvp`. On the last three nothing is shown, but players can open the menu, choose and buy.
   Everything else can stay the same on all of them. Then `/cosmetics admin reload`.
3. All servers have to use the same LuckPerms database. For live updates between them, LuckPerms also needs a
   messaging service (`messaging-service: sql` works with MySQL or MariaDB). `/cosmetics admin status` shows both.

The resource pack is `release/AreaCosmetics-pack.zip` in this repository and is sent on join, next to other packs. After
pushing a new one, run `/cosmetics admin reload` on every server, or players get a download error. Whoever
doesn't have it (declined, Bedrock, clients before 1.21.4) sees a normal helmet or block instead of the hat, and a
vanilla baby animal instead of the pet.

## Block hats

The menu under Hats > Block hats only offers what is listed under `hats.blocks` in `config.yml`. A `config.yml` from an older
version without that list uses the built-in one.

## Commands

| Command | |
|---|---|
| `/cosmetics` | Menu |
| `/hat`, `/trail`, `/pet` | Open that list, or add a name to pick directly and `off` to stop |
| `/cosmetics admin` | Switch categories on or off on this server, change ranks, turn single items off |
| `/cosmetics admin give\|take <player> <item>` | Single items without a rank, for example `pet.fox` |
| `/cosmetics admin clear <player>` | Take everything off someone |
| `/cosmetics admin beam <colour>` | Try a join beam |
| `/cosmetics admin status`, `reload` | |

Essentials also has a `/hat`. If that one answers, add this to `commands.yml`:

```yaml
aliases:
  hat:
  - areacosmetics:hat $1-
```

Permissions: `areacosmetics.use` (everyone), `areacosmetics.admin` (op), and one per item such as
`areacosmetics.pet.fox` or `areacosmetics.hat.block`.

## Good to know

- Moving lights on the hats and the pets' blinking are an animated texture in the pack (`cosmetics_moving.png`, a 4 second
  loop). The game plays it by itself, the servers do nothing for it.
- Hats are only shown to clients and never exist as items, so they can't be dropped, traded or duplicated, and they
  give no protection. A real helmet always stays visible unless `cover-real-helmets` is on.
- Pets have no hitbox, aren't saved with the world and can't be hurt.
- Cosmetics are hidden for vanished, invisible and spectating players. Everyone can hide other players' cosmetics.
- Choices and admin changes are stored as LuckPerms meta (`areacosmetics.*`).

## Building

    mvn -f areacoins install         # coins, needs JDK 25
    mvn package                      # plugin
    python3 tools/make_pack.py       # models, textures, pets.json and dist/AreaCosmetics-pack.zip, needs Pillow
    cp target/AreaCosmetics-*.jar areacoins/target/AreaCoins-*.jar dist/AreaCosmetics-pack.zip release/
