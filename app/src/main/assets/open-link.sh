#!/bin/sh
# Stands in for a desktop browser: hands web links to AgentDock, which opens them on the phone.
case "$1" in
    http://*|https://*) ;;
    *) exit 1 ;;
esac
f=$(mktemp /run/agentdock/link.XXXXXX) || exit 1
printf '%s' "$1" > "$f" && mv "$f" "$f.open"
