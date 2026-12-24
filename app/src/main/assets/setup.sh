#!/bin/bash
# Runs inside the phone's Linux, in a terminal the user can watch.
# Safe to run again: finished parts are skipped.
set -e
export DEBIAN_FRONTEND=noninteractive

if ! command -v curl >/dev/null || ! command -v git >/dev/null || [ ! -d /usr/share/zoneinfo ]; then
    echo "Step 1 of 2: basic tools (curl, git)"
    dpkg --configure -a || true
    apt-get update
    apt-get install -y --no-install-recommends ca-certificates curl git less procps tzdata
    apt-get clean
fi

if [ ! -x /root/.local/bin/claude ]; then
    echo
    echo "Step 2 of 2: Claude Code from claude.ai (about 350 MB)"
    curl -fsSL -o /tmp/claude-install.sh https://claude.ai/install.sh
    bash /tmp/claude-install.sh
    rm -f /tmp/claude-install.sh
fi

/root/.local/bin/claude --version
touch /root/.agentdock-ready
echo
echo "All set."
