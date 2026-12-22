# AreaCoins

One coin balance per player for the whole network. Players get coins for voting and spend them on cosmetics
(AreaCosmetics) or on whatever your other plugins sell. Paper 1.21.11 or newer, Java 21 or newer.

## Setup

1. Put `release/AreaCoins-1.1.2.jar` into `plugins/` of every server and restart.
2. `/coins status` should say "stored in LuckPerms' database" everywhere. AreaCoins reads the login from
   `plugins/LuckPerms/config.yml` if LuckPerms uses MySQL or MariaDB there, and makes its own tables (`areacoins_...`).
   If it says "a file on this server", coins only count on that one server; see `storage` in `config.yml`.

## Commands

| Command | |
|---|---|
| `/coins`, `/vote` | Your coins, link to the vote page |
| `/coins give <player> <coins> [reason] [#ref]` | Also for players who are offline or have never joined. The same `#ref` is only paid once |
| `/coins take <player> <coins> [reason]`, `/coins set <player> <coins>` | |
| `/coins balance <player>`, `/coins history <player>` | |
| `/coins buy <player> <price> <command>` | Takes the coins and runs the command from the console, or does nothing if there aren't enough |
| `/coins link <address> <key>`, `/coins unlink` | Connects the website, console only. Once is enough for all servers |
| `/coins status`, `/coins reload` | |

Everything except `/coins` and `/vote` needs `areacoins.admin` (op).

## Website

The website prints a line `coins link https://... <key>`. Paste it into the console of one server; it's kept in the shared
database, so the others connect by themselves. Each server then asks the website every 5 seconds whether someone bought a
rank or voted, and tells it who is online (without vanished players). Servers only call out, so nothing has to be opened.

Once a bought rank arrives, the player sees a title and a chat message, on whichever server they are, or the next time they
join. The texts are under `rank-message` in `config.yml`; a `config.yml` from an older version uses the built-in ones.
`/coins rankmessage [player] [rank]` shows it without giving a rank. For Bedrock players, the servers also tell the website
their Xbox ID and skin, so it can show them.

The website can't run commands. It can give and take the LuckPerms groups under `website.ranks` in `config.yml` and give
up to `website.max-coins` coins at once, nothing else.

## Selling something from another plugin

**Menu, NPC and sign plugins:** let them run this from the console:

    coins buy %player_name% 50 give {player} diamond 5

**Your own plugins:** add `softdepend: [AreaCoins]` to `plugin.yml`, then

```java
Coins.get().take(player.getUniqueId(), 50, "Speed boost").thenAccept(paid -> {
    if (paid) giveBoost(player);
    else player.sendMessage("You need 50 coins.");
});
```

`Coins` also has `give`, `balance` and `cached` (instant, for menus), and `CoinsChangeEvent` fires when someone's coins
change. Everything runs on the main thread. To compile against it, install the jar once

    mvn install:install-file -Dfile=release/AreaCoins-1.1.2.jar -DgroupId=dev.areasurvival -DartifactId=AreaCoins -Dversion=1.1.2 -Dpackaging=jar

and add it with scope `provided`:

```xml
<dependency>
  <groupId>dev.areasurvival</groupId>
  <artifactId>AreaCoins</artifactId>
  <version>1.1.2</version>
  <scope>provided</scope>
</dependency>
```

**Plugins that use Vault:** set `vault: true` in `config.yml`. Vault only has room for one currency per server, so leave it
off where money already runs through Vault.

**Scoreboards, TAB, holograms:** with PlaceholderAPI, `%areacoins_balance%` is `1250` and `%areacoins_text%` is `1'250 coins`.
