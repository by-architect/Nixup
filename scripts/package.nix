# nixup-rebuild as a package, built with the nixpkgs it is added to (Nixup's flake has no nixpkgs of
# its own): with its overlay, environment.systemPackages = [ pkgs.nixup-rebuild ];
# The scripts find Nixup's nix/ next to their own folder, so both go in share/nixup. nixup-config (a phone's
# config, made from what the phone has), nixup-play-login (a Google Play account's token, for the config) and
# nixup (all of them step by step, in a menu) come with it.
{ lib, stdenvNoCC, makeWrapper, android-tools, openssh, gnutar, gzip, curl, diffutils }:
stdenvNoCC.mkDerivation {
  pname = "nixup-rebuild";
  version = "0.1.0";

  src = lib.fileset.toSource {
    root = ../.;
    fileset = lib.fileset.unions [
      ./nixup-rebuild ./nixup-config ./nixup-config.nix ./lib-phone.sh ./nixup-play-login ./play-login-window.py
      ./nixup ./nixup.nix ../nix ../module/architectures
    ];
  };

  nativeBuildInputs = [ makeWrapper ];

  installPhase = ''
    runHook preInstall
    mkdir -p $out/share/nixup $out/bin
    cp -r scripts nix module $out/share/nixup/
    # adb and ssh reach the phone; nix is the system's own (its daemon's version).
    makeWrapper $out/share/nixup/scripts/nixup-rebuild $out/bin/nixup-rebuild \
      --prefix PATH : ${lib.makeBinPath [ android-tools openssh gnutar gzip ]}
    # curl asks F-Droid's and IzzyOnDroid's sites where the phone's apps come from.
    makeWrapper $out/share/nixup/scripts/nixup-config $out/bin/nixup-config \
      --prefix PATH : ${lib.makeBinPath [ android-tools openssh curl ]}
    # The browser it opens is the system's own (xdg-open, open).
    makeWrapper $out/share/nixup/scripts/nixup-play-login $out/bin/nixup-play-login \
      --prefix PATH : ${lib.makeBinPath [ curl ]}
    # The menu runs the three above from share/nixup (theirs, not their wrappers), so it has what they need, and
    # diff, which shows a change to the config before it is written.
    makeWrapper $out/share/nixup/scripts/nixup $out/bin/nixup \
      --prefix PATH : ${lib.makeBinPath [ android-tools openssh gnutar gzip curl diffutils ]}
    runHook postInstall
  '';

  meta = {
    description = "Builds a phone's Nixup config on this machine and applies it on the phone, as nixos-rebuild --target-host";
    homepage = "https://github.com/by-architect/Nixup";
    mainProgram = "nixup-rebuild";
    platforms = lib.platforms.unix;
  };
}
