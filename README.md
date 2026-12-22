# Nixup

Configure a rooted Android phone with Nix, as NixOS does: apps, app settings, system settings, services and
backups, all from one `configuration.nix`.

> **Warning:** this project is still in development. Back up everything first. I am not responsible for any
> data loss.

**[Read the documentation →](https://by-architect.github.io/Nixup/docs.html)**

**ALL OPTIONS: https://github.com/by-architect/Nixup/blob/main/templates/default/configuration.nix**

## Aim Of The Project

This project aims to close the gap between Android and Nix. You can install NixOS on a phone, but it does
not support every phone. Nix-on-Droid, on the other hand, does not have the permissions needed to manage
Android itself. What I found missing: a native app backup system driven by the config, installing apps from
F-Droid-like repositories from a config, stable background services and scripts, app settings, and more. Nixup
is built to cover all of these.

## FEATURES
- Smart Backup: if new version of apk exist, it backups apk. Checks data changes of apps, if data changes, auto backups.
- Smart app install: Installs from play store, fdroid, obtanium and other fdroid stores. With option, it installs apks from backup with data in build, if only new version of that app exist, it installs from store.
- Backup Options: You can backup to remote device and restore from there. Imagine that, you don't have any data in your phone, just building nix system from github, and all your data comes from your server and being built. 
- Background services those run stable in background and start automaticly on boot: Tailscale, ssh, adb, caldav, ntfy, snapcast, snapclient and custom services like nixos does. Best way is that, option syntax is same with nixos. So one service file will run in both device. But careful about arm based packages. 
- Packages of nixos: Run nix-shell commands, install packages via config, use the terminal with your way just like nix-on-droid.
- App Settings: Change any app settings via config. No need to setup everything from stratch.
- Generations: Roll back, built on the phone or in pc. 

## What It Manages

- [Apps](https://by-architect.github.io/Nixup/docs.html#apps) from F-Droid-style repositories, developers'
  releases (GitHub, GitLab, Codeberg) and [Google Play](https://by-architect.github.io/Nixup/docs.html#google-play)
- [Apps from Nix](https://by-architect.github.io/Nixup/docs.html#nix-apks): an APK that is a Nix package (a
  `fetchurl` of a release, a build of the app, or a file next to the config), pinned like the rest of the config
- [App settings](https://by-architect.github.io/Nixup/docs.html#app-settings) and
  [system settings](https://by-architect.github.io/Nixup/docs.html#system-settings)
- [Packages and a terminal](https://by-architect.github.io/Nixup/docs.html#packages), users and
  [Home Manager](https://by-architect.github.io/Nixup/docs.html#home-manager)
- [Services](https://by-architect.github.io/Nixup/docs.html#services) and
  [NixOS's own service modules](https://by-architect.github.io/Nixup/docs.html#nixos-modules)
- Encrypted [backups](https://by-architect.github.io/Nixup/docs.html#backups) of apps and folders
- Calendars, contacts and tasks from CalDAV/CardDAV servers, synced by Nixup's app itself with DAVx⁵'s sync
- Notifications from [ntfy](https://ntfy.sh) topics, on ntfy.sh or a server of your own, with no ntfy app; and
  UnifiedPush for apps like Element, with Nixup as their push distributor
- [Generations](https://by-architect.github.io/Nixup/docs.html#building) you can roll back to, built on the
  phone or [from a PC](https://by-architect.github.io/Nixup/docs.html#from-a-pc)

## Apps and Terminal

In **Apps**, use **Freeze** to disable an installed app and keep its data. **Unfreeze** enables it again.
With `android.strict.enable = true`, the next build disables unlisted apps again. To keep an app available,
add it to `android.packages` or `android.strict.keep`.

Once you have a backup repository, tap **Back up** beside any installed user app, including a frozen one.
You can choose what to save without adding the app to `android.backup.apps` or changing the automatic schedule.

**Terminal** opens the login shell and home of the user with `androidApp = "dev.nixup.manager"`, just like
SSH. For example, that user's `shell = pkgs.zsh` loads their Zsh settings. Hold **+** to open a root
session. Terminal defaults to root when there is no matching login.

## Screenshots

<table>
  <tr>
    <td align="center"><img src="screenshots/build.png" width="180" alt="Build tab"><br>Build</td>
    <td align="center"><img src="screenshots/updates.png" width="180" alt="Updates tab"><br>Updates</td>
    <td align="center"><img src="screenshots/services.png" width="180" alt="Services tab"><br>Services</td>
    <td align="center"><img src="screenshots/logs.png" width="180" alt="Logs tab"><br>Logs</td>
    <td align="center"><img src="screenshots/terminal.png" width="180" alt="Terminal"><br>Terminal</td>
  </tr>
</table>

## Examples

Adding something is one name in a list. An app's package name is in its store page's address
(`f-droid.org/packages/com.termux`, `play.google.com/store/apps/details?id=com.whatsapp`):

```nix
{ pkgs, ... }: {
  # F-Droid: package names as they are, after "with pkgs.fdroid;"
  android.packages.fdroid = with pkgs.fdroid; [
    com.termux                    # Termux
    org.schabi.newpipe            # NewPipe
    de.danoeh.antennapod          # AntennaPod
    org.videolan.vlc              # VLC
    org.mozilla.fennec_fdroid     # Fennec (Firefox)
    com.aurora.store              # Aurora Store
  ];

  # Google Play: package names in quotes
  android.packages.playstore = [
    "com.whatsapp"                # WhatsApp
    "org.telegram.messenger"      # Telegram
    "com.spotify.music"           # Spotify
    "com.instagram.android"       # Instagram
    "com.discord"                 # Discord
    "com.duolingo"                # Duolingo
  ];

  # Linux programs from nixpkgs, for the terminal and services
  environment.systemPackages = with pkgs; [ htop git vim rsync python3 ffmpeg ];
}
```

Apps from F-Droid and other F-Droid-style repositories:

```nix
{ pkgs, ... }: {
  # f-droid.org is always there, as "fdroid"
  android.packages.fdroid = with pkgs.fdroid; [ com.termux ];

  # Another repository: a name you choose, and its address with its key
  android.repos.izzyondroid.url =
    "https://apt.izzysoft.de/fdroid/repo?fingerprint=3BF0D6ABFEAE2F401707B6D966BE743BF0EEE49C2561B9BA39073711F628937A";
  android.packages.izzyondroid = with pkgs.izzyondroid; [ at.bitfire.davdroid ];

  # Updates installed by themselves (every 6 hours, on Wi-Fi); false only notifies
  android.settings.repo.fdroid.autoupdatePackages = true;

  # The update check on mobile data too (Wi-Fi only by default); joining a network checks at once
  android.updates.onlyOnUnmetered = false;
}
```

Apps from Google Play, downloaded by the phone itself (no Play Store or GApps needed; sign in once in the app:
⋮ → Google Play account):

```nix
{
  android.packages.playstore = [ "com.whatsapp" "org.telegram.messenger" ];

  android.playstore.account = "you@gmail.com";        # optional: builds stop if another account is signed in
  android.playstore.tokenFile = ./google-play.token;  # optional: no sign-in on the phone needed
  android.settings.repo.playstore.autoupdatePackages = true;
}
```

Services, with NixOS's own options:

```nix
{
  # Tailscale, run by root in userspace mode (no VPN slot; the Tailscale app can stay)
  services.tailscale = {
    enable = true;
    authKeyFile = ./tailscale.key;                    # logs in by itself
  };

  # Syncthing, set up from the config
  services.syncthing = {
    enable = true;
    settings.devices.laptop.id = "7CFNTQM-IMTJBHJ-3UWRDIU-ZGQJFR6-VCXZ3NB-XUH3KZO-N52ITXR-LAIYUAU";
    settings.folders.documents = {
      path = "/storage/emulated/0/Documents";
      devices = [ "laptop" ];
    };
  };

  # Calendars and contacts from a CalDAV/CardDAV server, synced by Nixup's app itself (DAVx⁵'s sync)
  services.caldav = {
    enable = true;
    accounts.home = {
      url = "https://dav.example.org/";
      userName = "neo";
      passwordFile = ./dav-password;
    };
  };

  # Notifications from ntfy topics: send one from anywhere with curl -d "Backup done" ntfy.sh/phone-alerts-x7q2
  services.ntfy = {
    enable = true;
    topics = [ "phone-alerts-x7q2" "ntfy.example.org/backups" ];
  };

  # SSH: logins get root's shell with your Nix packages; 127.0.0.1 keeps it to the tailnet
  services.openssh = {
    enable = true;
    listenAddresses = [ { addr = "127.0.0.1"; port = 22; } ];
  };
  users.users.root.openssh.authorizedKeys.keys = [ "ssh-ed25519 AAAA… you@laptop" ];
}
```

App and system settings:

```nix
{
  android.apps."org.thoughtcrime.securesms" = {
    permissions.camera = true;
    battery = "unrestricted";
  };
  networking.hostName = "phone";
  time.timeZone = "Europe/Istanbul";
  android.settings.display.darkMode = true;
}
```

More, with every option: [the documentation](https://by-architect.github.io/Nixup/docs.html).

## Requirements

- A rooted phone: Magisk (tested), KernelSU or APatch.
- Android 11 or newer, 64-bit ARM (arm64).
- To set it up from a computer, as below: Linux or macOS with [Nix](https://nixos.org/download) (flakes on) and
  adb (`nix shell nixpkgs#android-tools` has it).

## Installation And Setup

1. Download `nixup-v<version>.zip` from the [releases](https://github.com/by-architect/Nixup/releases).
2. Magisk → Modules → Install from storage → pick the zip, then restart the phone.
3. Open **Nixup**, and allow root and notifications.
4. Turn on USB debugging (Settings → Developer options), plug the phone into your computer, and allow the computer
   on the phone's screen.
5. On the computer, start `nixup`, which takes you through the rest step by step:

   ```sh
   nix run github:by-architect/Nixup#nixup
   ```

   ![nixup's menu: the phone, the config, and what to do](screenshots/nixup.png)

6. **Make a config from a phone**: pick the phone (allow Shell when Magisk asks on its screen). nixup reads its apps
   and settings into a config that keeps the phone as it is, then asks about the rest: updates, adb and SSH,
   Tailscale, backups, Nix packages and more (Enter skips a question). Nothing is written before you have seen it.
7. Build it, which nixup offers next: **Dry run on the phone** shows what a build would change, changing nothing,
   and **Build it** makes the phone follow the config (after a dry run: **Build a config on a phone**, in the menu).

Later, **Change a config** in the same menu answers the questions again, and **Build a config on a phone** applies
the change. What each step does: [From A Computer: nixup](#from-a-computer-nixup).

Without a computer: press **New** in the app for a starter config, and follow
[Your first build](https://by-architect.github.io/Nixup/docs.html#first-build).

## From A Computer: nixup

`nixup` takes you through it all from a computer, step by step, in a menu (arrow keys and Enter; each question says
what its option does, and Enter skips it):

```sh
nix run github:by-architect/Nixup#nixup
```

- **Make a config from a phone**: pick a phone adb sees (over USB, or the network); nixup reads its apps and
  settings, then asks about what a phone cannot tell: app updates (enable, disable or skip, for each source too),
  updates on mobile data, a daily rebuild, adb over the network, this computer's adb and SSH keys, SSH, Tailscale,
  ntfy, CalDAV, Syncthing, backups, Nix packages (each looked up first: built for 64-bit ARM, and in cache.nixos.org),
  a Google Play sign-in for the account's token (it says whether the phone has an account signed in, which its Google
  Play apps need otherwise), and a flake.nix too. A phone that runs a config of Nixup's already is told about: one
  made from the phone has its apps and settings, not that config's services and secrets.
- **Change a config**: the same questions about a config you have: its file, of any name (configuration.nix, or a
  host's default.nix in a flake with other machines and shared modules), or its folder. Each shows what the config
  has now and where that is set, as a build reads it, through its flake. An answer changes that option where the file
  writes it, and nothing else; an option another module sets, a value the file works out (from secrets, say), or one
  the Nixup its flake.lock pins has not got, is pointed out and left as it is. You see the change, checked in the
  flake's configuration with Nixup's options, before anything is written.
- **Build a config on a phone**: the config is looked over first (its flake and which of its phones it makes,
  flake.lock, the files it names, git and its submodules), then built on the computer and applied on the phone
  (`nixup-rebuild --flake '<flake>?submodules=1#<phone>'`), or copied to the phone and built there when its folder
  has all it needs (the files the phone's folder has besides are named before they are replaced); or the phone
  builds its own config, the one its app's Config picked. A dry run shows what would change.
- **Generations**: the phone's builds so far, each with the config it was built from (and the computer, for one
  built on a computer), and going back to one.
- **Google Play sign-in**: a token for the config, so the phone needs no sign-in.

The phone's panel says which config its generation was built from, and which one the phone's own builds read (the
app's Build, and a daily rebuild): after a build on a computer they are not the same, and the question about the daily
rebuild says what it would build.

The same steps without questions, for scripts: `nixup-config create`, `nixup-rebuild switch` and `nixup-play-login`
(`nix run github:by-architect/Nixup#<name> -- --help`).

## Roadmap

What is done and what comes next is on the [Nixup Roadmap](https://github.com/users/by-architect/projects/2)
board. It has a column for each version (the releases so far, then the next one) and one each for feature
requests and bug reports that are not planned for a version yet. Every card has a tag that says where it is:

| Tag          | Means                                   |
|--------------|-----------------------------------------|
| `Waiting`    | Not started yet                         |
| `Working on` | Being made now                          |
| `Done`       | Finished, in its version's release      |

When a request is planned, its card moves to the version it will come in.

## Issues

Open an [issue](https://github.com/by-architect/Nixup/issues/new/choose) with one of the two forms, which start the
title with its kind:

| Title starts with   | For                                              |
|---------------------|--------------------------------------------------|
| `[BUG]`             | Something is broken or does not work as expected |
| `[FEATURE REQUEST]` | An idea or an improvement                        |

New issues show up on the roadmap board by themselves, tagged `Waiting`: bug reports in the Bugs column, feature
requests in the Features column. Please search the existing issues first; if yours is already there, add a thumbs
up reaction to it instead of opening a new one. Security problems should be reported privately, as a
[security advisory](https://github.com/by-architect/Nixup/security/advisories/new).

## License

[GPL-3.0](LICENSE). Nixup includes Termux's terminal code (Apache 2.0) and Nix-on-Droid's terminal options
(MIT), DAVx⁵'s synctools (GPL-3.0) and dav4jvm (MPL 2.0) for the calendar and contacts sync, ships Nix
(LGPL 2.1) and uses Aurora OSS's gplayapi (GPL-3.0) for Google Play; see [NOTICE](NOTICE).
