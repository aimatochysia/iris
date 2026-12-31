#!/usr/bin/env bash
# Puts the official minisign tool in the folder given as $1. The checksum was taken from a download that minisign's own signature confirmed.
set -euo pipefail
v=2.0.1
curl -fsSL --retry 3 -o "$1/minisign.tar.gz" "https://github.com/jedisct1/minisign/releases/download/$v/minisign-$v-linux.tar.gz"
echo "a6e6f0eb5affcd13b730fcd04acc0537c9260ef03eee0b510af2c35255c4273d  $1/minisign.tar.gz" | sha256sum --check --quiet
tar -xzf "$1/minisign.tar.gz" -C "$1" --strip-components=2 minisign-linux/x86_64/minisign 2>/dev/null
test -x "$1/minisign"
