# Client effects and force-op research

Date: 10 December 2026. Scope: Minecraft Java 1.21.x, including the 1.21.11 code base used by this client.

## Short answer

A Minecraft client cannot send a packet directly to another player's client. Every packet goes to the server first. The server decides what to relay, what to validate, and what the other clients see. So "affect the other client" means one of these:

1. Send packets the server accepts, and the server then sends a result to the other player.
2. Change shared world state (blocks, entities, damage, knockback), which the server replicates.
3. Send chat or a resource pack that the other client renders.

The client can read inbound packets (positions, velocity, animations, inventory, chat), but it cannot rewrite the packets the server sends to other players.

## Force op

There is no known, currently working, client-only way to gain operator status on a correctly configured Paper, Purpur or Vanilla 1.21.x server.

`/op` is a server command with permission level 3. It writes the server's `ops.json`. The client cannot write that file, and there is no packet that means "make me op". Paper and Purpur use the same server-side permission model as Vanilla; Purpur is a Paper fork.

### Historical routes and fixes

These are server problems or old-version problems, not client features.

| Route | Era | What it relied on | Fixed or blocked by |
| --- | --- | --- | --- |
| Sign command injection | 1.8 to 1.8.5 | A crafted sign ran a command when clicked | 1.8.1 for survival, 1.8.6 for creative |
| Book with clickable `run_command` text | 2015 | An operator clicked the book text, so the command ran as the operator | Permission checks; a normal player still cannot run `/op` |
| Log4Shell (CVE-2021-44228) | 1.7 to 1.17 | A JNDI lookup in chat or logs ran code on the server | Minecraft 1.18.1; older servers need the JVM fix |
| Account session flaws | 2012 and 2020 | A stolen or forged session could log in as an operator | Fixed by Mojang at the login service |
| Offline mode (`online-mode=false`) | Always | Usernames are not authenticated, so a player can join under an operator's name | Keep `online-mode=true`, or firewall the backend |
| Exposed proxy backend | Always | The backend trusts the proxy, but players can reach it directly | Firewall, bind to localhost, use Velocity modern forwarding |
| Plugin backdoor | 2021 to now | A malicious or leaked plugin jar runs a secret command | Only install trusted plugins; scan and reinstall |
| Permission plugin misconfiguration | Always | `auto-op`, wildcard `*`, or an over-privileged group | Audit the permission config |
| Exposed RCON | Always | RCON is plain text and gives console access | Leave it off, or firewall it and use a long password |
| Triton plugin channel (CVE-2023-30859) | 2023 | A crafted custom payload ran console commands | Triton 3.8.4 or 3.7.5 and later |
| Vulcan GUI exploit | 2024 | A renamed chest opened the anticheat GUI and ran commands | Vulcan 2.8.5 and later |

### Server check list

- Keep `online-mode=true` on any server that players can reach directly.
- If you use Velocity or BungeeCord, allow only the proxy to reach the backend. Use modern forwarding and a firewall.
- Audit `ops.json` and remove stale entries. Lower `op-permission-level` where possible.
- Set `auto-op: false` and `commands-allow-op: false` in LuckPerms. Do not give a bare `*`.
- Leave RCON off. If you need it, firewall it and use a long unique password.
- Install plugins only from official sources. Remove unused plugins.
- Keep Paper, Purpur, plugins and Java up to date.

Trying to force op on a server you do not own is unauthorized access. This client does not contain a force-op feature, and none is planned.

## Effects the client can have

| Effect | What is sent or read | Versions | What happens | Limit or counter |
| --- | --- | --- | --- | --- |
| Attribute swap | A held-slot packet just before the attack packet | 1.21.x | The server uses the swapped item's attributes for that hit, for example damage or armor | Server-side order and validation; no change to the victim's client |
| Reach | Attack or interaction packet at more than the vanilla distance | All | The hit is accepted from farther away | Server reach check; Grim and other anticheats flag it |
| Hitbox expansion | Client-side entity box only | All | Your crosshair picks a target more easily | It is local aim help, not a packet to the other player |
| Velocity reduction | Inbound `SetEntityVelocity` is scaled or ignored | All | Your client moves less; the server sees movement that does not match its knockback | Grim AntiKB and Simulation |
| Jump reset | Sprint jump timed with the hit; movement and input packets | 1.19.3 to 1.21.11 | The sprint jump adds 0.2 in your facing direction and cancels much of the horizontal knockback | MC-259487 is open. Grim models a declared jump; a jump not declared in `PLAYER_INPUT` can flag |
| Fast place or crystal aura | Use-item or use-on-block packets faster than the vanilla cooldown | All | More blocks or crystals per second | The server can rate-limit or flag. The local right-click delay is not the server's limit |
| Obsidian support | Normal block placement on a clicked face, then a crystal on top | 1.21.x | The client can create its own crystal support in the open | Normal build reach and placement rules; the server may reject a bad face |
| Auto totem | Inventory click to move a totem to the offhand | 1.20.5 and later | The next hit can pop a fresh totem | The click has a tick of delay; the attacker sees the pop |
| Shield break | Axe hit, then a second hit | 1.21.x | The victim's shield is disabled for a short time | The victim's client shows the disabled shield; normal combat packets |
| Mace smash | Fall-distance state plus an attack packet | 1.21 and later | Extra mace damage | The server checks fall distance; position spoofs are risky |
| Spear dash | Right-click use with a spear in hand | 1.21.9 and later | The spear lunge moves you and hits | Normal item use; no special packet |
| Blink or fake lag | Hold outgoing movement or attack packets, then release them in a burst | All | Other clients see a short teleport and delayed hits | Server timeout and movement checks; can desync your own hits |
| NoFall | Movement packet that claims ground or changes Y | All | You take no fall damage | Grim flags ground and position mismatches |
| Inventory move | Movement keys while a container screen is open | All | You walk with the inventory open | The server sees normal movement; other clients see normal walking |
| Auto trap or surround | Block placement around a target | All | The victim cannot walk out of the cage | The server places the blocks; the victim's client renders them normally |
| Anchor aura | Respawn-anchor placement, charge and use | 1.16 and later | Explosion damage around the anchor | Normal blocks and item use; dimension rules apply |
| Criticals | Jump or position state around an attack | All | A critical hit and its particles | Server movement checks |
| ESP, tracers, nametags, freecam | No outgoing packet | All | Only your client draws the information | It cannot affect another player's client |
| Chat and custom-payload exploits | Chat text, book NBT, plugin-channel payloads | Historical, mostly patched | Server-side code execution or a forced action in old versions | Modern servers validate size, signatures and channels. Do not use these on servers you do not own |
| Resource pack or chat rendering | Server-relayed content | All | What the other client displays | The server or the pack controls it; a client cannot push a pack to another client |

## What the client can read from other players

The client receives and can react to:

- entity positions, rotations and velocity
- swing and critical-hit animations
- equipment and inventory contents that the server shares
- health, absorption and potion metadata
- chat, action bar, titles, scoreboard and tab list
- block changes and explosions

This client uses those reads for ESP, nametags, inventory HUD, aim assist, crystal damage estimates and the new swing cue in Velocity. A swing cue can start a jump before the hit arrives, which is how a player with latency anticipates a jump reset. It is a reaction to an animation, not a packet sent to the other client.

## Sources

- Minecraft Wiki, `/op`: https://minecraft.wiki/w/Commands/op
- Minecraft Wiki, permission level: https://minecraft.wiki/w/Permission_level
- Minecraft Wiki, `server.properties`: https://minecraft.wiki/w/Server.properties
- Minecraft Wiki, RCON: https://minecraft.wiki/w/RCON
- Mojang Log4Shell advisory: https://www.minecraft.net/en-us/article/important-message--security-vulnerability-java-edition
- Paper malware announcement: https://papermc.io/news/malware-announcement
- Velocity security: https://docs.papermc.io/velocity/security
- LuckPerms config: https://github.com/LuckPerms/LuckPerms/blob/master/bukkit/src/main/resources/config.yml
- Triton advisory: https://github.com/tritonmc/Triton/security/advisories/GHSA-8vj5-jccf-q25r
- MC-259487, jump reset: https://bugs.mojang.com/browse/MC/issues/MC-259487
- Grim jump prediction: https://github.com/GrimAnticheat/Grim/blob/2.0/common/src/main/java/ac/grim/grimac/predictionengine/predictions/PredictionEngineNormal.java
- Grim 1.21.9+ false-positive fix, PR 2944: https://github.com/GrimAnticheat/Grim/pull/2944
