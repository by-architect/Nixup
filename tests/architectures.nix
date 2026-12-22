# Evaluate with nix-instantiate --eval --strict --readonly-mode, once per NIXUP_SYSTEM
# and once with it unset. No Android device or package build is needed.
let
  nixpkgs = <nixpkgs>;
  lib = import (nixpkgs + "/lib");
  device = builtins.getEnv "NIXUP_SYSTEM";
  expected = if device == "" then "aarch64-linux" else device;
  evaluate = modules: (import ../nix/eval.nix { inherit lib nixpkgs modules; }).config;
  accepts = hostPlatform:
    let config = evaluate [ { nixpkgs = { inherit hostPlatform; }; } ];
    in (builtins.tryEval (builtins.deepSeq config.system.build.profile true)).success;

  # The same package must have the target's store path in a file build, a flake and the menu.
  modules = [ ({ pkgs, ... }: { environment.systemPackages = [ pkgs.hello ]; }) ];
  flake = (import ../flake.nix).outputs {
    self = flake;
    nixpkgs = { inherit lib; outPath = nixpkgs; };
  };
  hello = (import nixpkgs { system = expected; config = { }; overlays = [ ]; }).hello.outPath;
  correct = config:
    let android = config.system.build.profile.android;
    in android.hostPlatform == expected && builtins.elem hello android.storePaths;
  lookup = import ../scripts/nixup.nix {
    inherit lib;
    nixpkgsPath = nixpkgs;
    packagesFile = ./packages.json;
    system = expected;
  };
  generated = import ../scripts/nixup-config.nix {
    inherit lib;
    nixupDir = toString ../.;
    phoneDir = toString ./empty-phone;
  };
in
assert accepts "aarch64-linux" == (device == "" || device == "aarch64-linux");
assert accepts "x86_64-linux" == (device == "" || device == "x86_64-linux");
assert !(accepts "i686-linux");
assert lib.all (file: (evaluate [ file ]).nixpkgs.hostPlatform == expected) [
  ../templates/default/configuration.nix ../config/template.nix ../config/configuration.nix ../configuration.nix
];
assert lib.hasInfix "nixpkgs.hostPlatform = \"${expected}\";" generated;
assert correct (evaluate modules);
assert correct (flake.lib.nixupSystem { inherit modules; }).config;
assert builtins.elem "package\thello\tok\t${hello}" (lib.splitString "\n" lookup);
expected
