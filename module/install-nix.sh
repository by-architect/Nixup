# Sourced by customize.sh. Each row of architectures gives Magisk's ARCH, Android's
# primary ABI and the Nix system. Some installers give the ABI itself.
install_nix() {
  local arch abi system
  while read -r arch abi system; do
    [ "$ARCH" = "$arch" ] || [ "$ARCH" = "$abi" ] || continue
    ui_print "- Installing Nix for $system"
    mv -f "$MODPATH/bin/nix-$system" "$MODPATH/bin/nix" || abort "! Missing Nix for $system."
    rm -f "$MODPATH"/bin/nix-*-linux
    set_perm "$MODPATH/bin/nix" 0 0 0755
    printf '%s\n' "$system" > "$MODPATH/nix-system" || abort "! Could not save the device's Nix system."
    return 0
  done < "$MODPATH/architectures"
  abort "! Needs 64-bit ARM or x86_64 Android (this device is $ARCH)."
}
install_nix
