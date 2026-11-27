# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow [Semantic Versioning](https://semver.org/).

## [1.0.0] - 2026-11-27

### Added

- Profiles loaded during pre-login, shared between duplicate logins and released when the connection closes.
- Economy with balances in minor units, atomic deposits, withdrawals and transfers, a maximum balance and a
  transaction log.
- Ranks with weights, permissions, multiple inheritance with cycle detection, and player membership; permissions are
  applied through Bukkit permission attachments.
- Session tracking with playtime totals and recovery of sessions left open by a crash.
- SQLite storage on a dedicated thread with versioned schema migrations.
- Public API registered in the Bukkit services manager.
- Commands: `/balance`, `/pay`, `/economy`, `/playtime`, `/rank`.
- Validation of `config.yml` that names the offending key.
