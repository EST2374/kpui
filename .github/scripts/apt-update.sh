#!/usr/bin/env bash
# Runs `apt-get update` and makes sure the Ubuntu archive is among apt's sources.
#
# Some GitHub runner images ship without it (ubuntu-26.04 20261207.23 knew only
# packages.microsoft.com), and then every Ubuntu package is "not available". When the update
# brings in no list from Ubuntu, this adds the archive for the runner's release and
# architecture and updates again; on a sound image it does nothing beyond the update.
#
# CI installs only Ubuntu packages, so the image's packages.microsoft.com source is switched
# off first: when it fails (ubuntu-26.04 20261129.15 got 403 Forbidden and "no longer signed"
# from it), `apt-get update` fails as a whole.
set -euo pipefail

for f in $(grep -lr 'packages\.microsoft\.com' /etc/apt/sources.list.d 2>/dev/null || true); do
  echo "Switching off $f: CI needs nothing from packages.microsoft.com."
  sudo mv "$f" "$f.disabled"
done

sudo apt-get update

if apt-cache policy | grep -q 'o=Ubuntu,'; then
  exit 0
fi

. /etc/os-release
arch=$(dpkg --print-architecture)
case "$arch" in
  amd64 | i386) main=http://archive.ubuntu.com/ubuntu security=http://security.ubuntu.com/ubuntu ;;
  *) main=http://ports.ubuntu.com/ubuntu-ports security=$main ;;
esac
keyring=/usr/share/keyrings/ubuntu-archive-keyring.gpg
if [ ! -f "$keyring" ]; then
  echo "::error::The runner image has no Ubuntu archive in apt's sources and no $keyring to add it with."
  exit 1
fi

echo "::warning::The runner image has no Ubuntu archive in apt's sources; adding $main for $VERSION_CODENAME ($arch)."
sudo tee /etc/apt/sources.list.d/kpui-ubuntu.sources > /dev/null <<EOF
Types: deb
URIs: $main
Suites: $VERSION_CODENAME $VERSION_CODENAME-updates $VERSION_CODENAME-backports
Components: main restricted universe multiverse
Signed-By: $keyring

Types: deb
URIs: $security
Suites: $VERSION_CODENAME-security
Components: main restricted universe multiverse
Signed-By: $keyring
EOF
sudo apt-get update
