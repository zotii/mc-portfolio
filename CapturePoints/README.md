# CapturePoints

Team-based **capture point** plugin for PvP / war servers on **Paper / Purpur `1.21.4 – 26.3`** (Java 21+). Admins place points; teams capture them by standing inside the radius. Progress is shown in a **BossBar**, with sounds and chat announcements. Owning teams earn score every N seconds, and `/cp top` shows the leaderboard.

## Features
- `/cp create <name>` creates a point at the admin's location
- Built-in teams (`/cp team create|delete|join|leave|list`) with colors
- Capture state machine: capturing, neutralizing an enemy point, contested (several teams inside), optional decay when empty
- BossBar progress for nearby players, configurable titles
- Sounds for start / captured / contested / neutralized (configurable)
- Chat broadcasts on state changes
- Periodic score for owned points; leaderboard `/cp top`
- Teams and points saved to `teams.yml` and `points.yml` (auto-save + save on shutdown)
- Radius, capture time, score interval and points configurable

## Commands
| Command | Description | Permission |
|---|---|---|
| `/cp create <name>` | Create a point at your position | `capturepoints.admin` |
| `/cp delete <name>` | Delete a point | `capturepoints.admin` |
| `/cp list` | List points and owners | `capturepoints.use` |
| `/cp top` | Team leaderboard | `capturepoints.top` |
| `/cp team create <name> [color]` | Create a team | `capturepoints.admin` |
| `/cp team delete <name>` | Delete a team | `capturepoints.admin` |
| `/cp team join <team> [player]` | Join a team (admins can add other players) | `capturepoints.team.join` |
| `/cp team leave` | Leave your team | `capturepoints.team.leave` |
| `/cp team list` | List teams | `capturepoints.use` |
| `/cp reload` | Reload config and messages | `capturepoints.admin` |
| `/cp help` | Help | – |

## Permissions
| Permission | Default |
|---|---|
| `capturepoints.use` | everyone |
| `capturepoints.top` | everyone |
| `capturepoints.team.join` | everyone |
| `capturepoints.team.leave` | everyone |
| `capturepoints.admin` | op (includes all above) |

## Configuration example (`config.yml`)
```yaml
default-radius: 8.0
default-capture-time-seconds: 15
score-interval-seconds: 10
points-per-interval: 5
bossbar-radius-buffer: 6.0
decay-when-empty: true
auto-save-interval-seconds: 60
top-limit: 10
sounds:
  start: "block.note_block.pling"
  captured: "entity.player.levelup"
  contested: "block.note_block.bass"
  neutralized: "block.beacon.deactivate"
bossbar:
  title-owned: "{color}{point} &7- Controlled by {color}{team}"
  title-contested: "&e{point} &c- CONTESTED &7({progress}%)"
```

## Building
```
gradlew.bat clean build
```
Output: `build/libs/CapturePoints-1.0.0.jar`
