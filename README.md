# AtomIQ

**A universal database workbench.** One desktop app to connect to, query, explore, and manage PostgreSQL, MySQL, SQL Server, and Oracle — without switching tools per engine.

AtomIQ is a native desktop application (built with Tauri, not Electron), so it starts fast and stays small. It runs entirely on your machine: no cloud account, no telemetry service, no server to deploy.

---

## Download

### macOS — install with Homebrew

```shell
brew tap rohith-baggam/atomiq
brew trust rohith-baggam/atomiq
brew install --cask atomiq
```

Homebrew keeps AtomIQ updatable with `brew upgrade --cask atomiq` and verifies the download checksum for you. The `brew trust` line is a one-time step — Homebrew won't load casks from a third-party tap until you trust it.

**You will still see a macOS security prompt on first launch**, exactly as with the `.dmg` — Homebrew applies the same quarantine flag macOS puts on any download. See [below](#opening-atomiq-the-first-time) for the one-time approval.

### All downloads

**[Latest release →](https://github.com/rohith-baggam/atomiq-studio-backend/releases/latest)**

| Platform | Download | Size |
| --- | --- | --- |
| **macOS** (Apple Silicon) | [AtomIQ_aarch64.dmg](https://github.com/rohith-baggam/atomiq-studio-backend/releases/latest/download/AtomIQ_aarch64.dmg) | 62 MB |
| **Windows** 10/11 | [AtomIQ_x64-setup.exe](https://github.com/rohith-baggam/atomiq-studio-backend/releases/latest/download/AtomIQ_x64-setup.exe) | 43 MB |
| **Windows** (MSI, for IT deployment) | [AtomIQ_x64_en-US.msi](https://github.com/rohith-baggam/atomiq-studio-backend/releases/latest/download/AtomIQ_x64_en-US.msi) | 62 MB |
| **Linux** (any distro) | [AtomIQ_amd64.AppImage](https://github.com/rohith-baggam/atomiq-studio-backend/releases/latest/download/AtomIQ_amd64.AppImage) | 142 MB |
| **Debian / Ubuntu** | [AtomIQ_amd64.deb](https://github.com/rohith-baggam/atomiq-studio-backend/releases/latest/download/AtomIQ_amd64.deb) | 79 MB |
| **Fedora / RHEL** | [AtomIQ_x86_64.rpm](https://github.com/rohith-baggam/atomiq-studio-backend/releases/latest/download/AtomIQ_x86_64.rpm) | 79 MB |

Nothing else to install. Everything the app needs ships inside the installer.

**Not yet available:** Intel Macs, ARM Linux, and ARM Windows. On ARM Windows the x64 build runs under emulation.

### Opening AtomIQ the first time

AtomIQ isn't yet signed with a paid Apple or Microsoft certificate, so each OS shows a one-time warning. Nothing is wrong with the download — here's how to get past it.

**macOS** (applies to both the `.dmg` and the Homebrew install)

1. If using the `.dmg`: drag AtomIQ into **Applications**, then eject the disk image.
2. Open AtomIQ from Applications. macOS shows **"Apple could not verify AtomIQ is free of malware"**.
3. Click **Done**. ⚠️ Do **not** click *Move to Bin* — that deletes the app and you'll have to install it again.
4. Go to **System Settings → Privacy & Security**, scroll to Security, and click **Open Anyway** next to the AtomIQ message.
5. Confirm with Touch ID or your password. macOS remembers this, so it never happens again.

> Older guides tell you to right-click and choose Open. **That no longer works** — Apple removed the shortcut in macOS 15 (Sequoia). Use the System Settings route above.
>
> Prefer the terminal? `/usr/bin/xattr -dr com.apple.quarantine /Applications/AtomIQ.app` does the same thing in one step.
>
> The `-r` is required. Without it only the app bundle is cleared, the bundled backend binary stays quarantined, and the window opens showing *"Cannot reach the AtomIQ backend"*. `/usr/bin/xattr` is spelled out because a pip-installed `xattr` can shadow Apple's and reject `-r`.

**Windows** — SmartScreen shows a blue warning. Click **More info**, then **Run anyway**.

**Linux (AppImage)** — Make it executable first, then run it:

```shell
chmod +x AtomIQ_amd64.AppImage
./AtomIQ_amd64.AppImage
```

---

## What you can do with it

**Connect to anything.** Save named connection profiles for PostgreSQL, MySQL, SQL Server, and Oracle. Tag each one by environment (Local / Dev / Stage / Prod), pin your favorites, and reconnect in one click. Databases behind a bastion are reachable through a built-in **SSH tunnel** (key file such as an AWS `.pem`, or password), with the server's host key pinned on first connect. Press `⌘K` / `Ctrl+K` to jump straight to a connection.

**Write and run SQL.** A full editor with syntax highlighting, autocomplete, and formatting. Open several queries in tabs, run the whole script, just the statement under your cursor, or just what you've selected. Query history is kept locally.

**Explore the schema without writing SQL.** Browse schemas, tables, columns, foreign keys, and indexes in a side panel. Click to insert identifiers into the editor, or right-click any table for ready-made `SELECT`/`INSERT`/`UPDATE`/`DELETE`/JOIN snippets generated from its real columns — in the correct dialect for that engine.

**See how tables relate.** An interactive ER diagram you can drag to rearrange, scoped to the whole database or one table's neighborhood. Plus a dependency view showing what a table references and what references it.

**Browse data directly.** A fast paginated grid for reading table contents, with search, per-column filters, sorting, configurable page size, NULL display, date format, and timezone. Hide the columns you don't need (**Manage columns**, remembered per table), click a foreign-key value to jump to the referenced row, and export what you see — or every matching row — to **Excel, CSV, or JSON**.

**Inspect structure.** Per-table columns with types and key markers, indexes, generated DDL, and a live data sample.

**Work in a SQL notebook.** A Jupyter-style document of independently runnable cells, each with its own results. Saves as a plain `.sql` file using `-- %%` cell markers, so it opens in any text editor — no proprietary format.

**Compare environments.** Diff two tables' columns, indexes, keys, and DDL to spot drift between Stage and Prod.

**Import and export.** Export a portable SQL dump (schema-only or schema + data), or run a SQL script and get a per-statement pass/fail report.

**Generate realistic test data.** Describe what you want in plain language — *"realistic Indian e-commerce customers, unique emails, phone in +91 format, usernames like CUST-000001"* — and AtomIQ generates matching synthetic rows for one or more tables. Preview a sample before committing, choose your row count, or export it as a SQL script instead of writing to the database.

---

## Built so you don't break production

Safety is a deliberate design pillar, not a checkbox:

- **Read-only profiles** — mark a connection read-only and write statements are blocked in the editor and refused again by AtomIQ's local engine before they reach the database.
- **PROD guard** — connections tagged `PROD` get a hard block on destructive statements, with no per-query bypass.
- **Confirm before writing** — `UPDATE`, `DELETE`, and `DROP`-class statements prompt first.
- **Sensitive columns masked** — columns named like `password`, `secret`, `token`, or `api_key` render as `••••••••` and can't be copied or exported in clear.
- **Always on** — the PROD guard, write confirmation, and masking can't be switched off in Settings.
- **Locked to the app** — the local engine only answers the AtomIQ window that started it (a fresh key every launch), not other programs on your machine.
- **Typed confirmation for destructive actions** — dropping a database means typing its name, not clicking through a dialog.

---

## Who it's for

Developers and data engineers who already know what a foreign key is. AtomIQ is dense, keyboard-first, and skips the onboarding wizard — it assumes SQL fluency. It's especially aimed at people working across more than one database engine in the same job, and at anyone who has ever run the wrong statement against production.

---

## Good to know

- **This is a 1.0 release from a small team.** It's new software; expect rough edges and please [report them](https://github.com/rohith-baggam/atomiq-studio-backend/issues).
- **Your session persists locally** — closing and reopening the app restores your open tabs, notebook cells, and selected table.
- **Connection credentials are stored locally** in app storage. Hardening this to use the OS secure store is on the roadmap; treat it as you would any local developer tool's saved credentials.
- The app updates itself — new releases are delivered through the built-in updater (macOS, Windows, Linux AppImage). The Linux `.deb` / `.rpm` are updated by installing the newer package.

---

## About this repository

This repository holds the **AtomIQ backend** — the API that runs locally inside the desktop app. The desktop shell and user interface live in the separate `atomiq-frontend` repository.

Building from source is documented in [NATIVE_BUILD.md](NATIVE_BUILD.md).
