# AgentDock

**Claude Code on your Android phone, in a friendly chat.** AgentDock runs Anthropic's own Claude Code on the phone itself.
You write what you want, see each step in plain words, and approve changes with a tap.

**[Download the newest version](https://github.com/Abhi-DBZ/Agent-Dock/releases/latest)**

<p>
  <img src="screenshots/new-chat.png" width="24%" alt="New chat" />
  <img src="screenshots/permission.png" width="24%" alt="Claude asks before running a command that deletes files" />
  <img src="screenshots/past-chat.png" width="24%" alt="A finished chat" />
  <img src="screenshots/menu.png" width="24%" alt="Menu with all chats" />
</p>

## What it does

- **Chat, not a terminal**: replies as they are written, with code blocks, tables and links.
- **Just start typing**: the app opens on a new chat. No name, folder or link needed.
- **You stay in control**: buttons that show exactly what would change, with a warning when a command deletes files or
  overwrites something online. Say no and write what to do instead. **Always allowed** in the settings lists what
  Claude may do without asking, so you can take it back. Or pick another way of working: *Accept edits*, *Plan*, *Auto*
  or *Don't ask*.
- **Projects**: keep files and chats about one thing together. Start empty or copy one from GitHub.
- **Pictures**: add photos or paste a copied image.
- **Files**: what Claude makes shows up as a card in the chat. Open it, save it to Downloads or share it. PDFs, GIFs and videos open right in the app. **Clean up** in the chat's menu deletes old ones.
- **All chats in one menu**: reopen, carry on or delete them. Several can work at the same time.
- **Scheduled tasks**: Claude starts by itself at the time you set. The list shows the last run, and any that was missed.
- **Works in the background**, and tells you when Claude is done or needs an answer.
- **Pick the model**, type `/` for commands, or open the full terminal when you want it.
- **Your look**: wallpaper colours, Claude orange, monochrome and 26 more, with light, dark and pure black themes. Or a whole other style: Terminal, Pixel game and Matrix.
- **Optional fingerprint lock.**
- **Updates itself** from this page: Settings > About and updates.

## Your chats stay on the phone

Chats and projects are saved only in the app's private storage. Claude Code's Remote Control and Artifacts features are
switched off, because they put content in the online account. AgentDock itself has no analytics and no cloud backup.

What you write is still sent to Anthropic so Claude can answer.
**Uninstalling the app deletes your chats and projects.**

## Install

1. Download the `.apk` from the [newest release](https://github.com/Abhi-DBZ/Agent-Dock/releases/latest) and open it.
   Android asks once to allow installs from your browser.
2. Tap **Set up**, then **Install Claude Code**. This downloads about 500 MB, so use Wi-Fi.
3. Type a message, and sign in when asked.

You need a 64-bit phone with Android 10 or newer, at least 2 GB of free storage (6 GB of memory or more is best), and
your own Claude account.

If Claude stops in the background, set **Settings > Battery and screen > Battery use** to Unrestricted.

## How it works

AgentDock unpacks the official Ubuntu base image into its own storage and starts programs in it through
[proot](https://github.com/termux/proot), without root. Claude Code is downloaded from claude.ai by Anthropic's installer.
The chat talks to it through its streaming JSON mode.

Because Android only lets apps built for an older version run downloaded programs, AgentDock can't be on the Play Store.

## Build

```
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

Needs JDK 17, Android SDK 37 and NDK 28.2. Without a key in `keystore/`, the build is signed with your debug key.

Every push to `main` is tested and built on GitHub. When `versionName` in `app/build.gradle.kts` is new, it is also
released, with the notes from [CHANGELOG.md](CHANGELOG.md), and the app offers it as an update.

## Notes

AgentDock is an independent project. It is not made, approved or supported by Anthropic. Claude and Claude Code are
Anthropic's, and your use of them is under Anthropic's terms.

The app includes open-source parts, listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
