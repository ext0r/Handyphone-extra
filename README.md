# HPhone-EX

**HPhone-EX** is an enhanced fork of [Migzu's HandyPhone](https://www.curseforge.com/minecraft/mc-mods/handyphone), built to take the Minecraft smartphone experience further.

HPhone-EX expands the original phone with improved communication, better camera performance, browser support, social features, and performance optimizations.

From video calls to browsing the web, HPhone-EX aims to make your in-game phone feel like an actual smartphone — without requiring a high-end computer.

## What's New in HPhone-EX?

- **Video Calls:** Go beyond traditional voice calls and communicate face-to-face with other players.
- **Improved Camera Performance:** Better camera performance for a smoother photography and video experience.
- **Social Media Platforms:** Bring social media functionality directly into your Minecraft phone.
- **Chromium Browser Support:** Browse the web through Chromium-powered browser integration using MCEF.
- **Optimized Performance:** Smoother gameplay and phone functionality, with a focus on budget and lower-end computers.

## Features

HPhone-EX also builds upon the original HandyPhone functionality:

- **Messages and Groups:** Every player gets a phone number. Text other players, create group chats, save contacts, receive notifications, and receive messages sent while offline.
- **Camera and Gallery:** Take photos without your hand or HUD appearing, save them to your gallery, and share them in chats. Drag images from your computer or paste them using Ctrl+V.
- **Video Clips:** Record clips with in-game audio and nearby voices through Simple Voice Chat. Share clips in chats or post them on scroll.in.
- **scroll.in:** A shared photo and video feed for the entire server, with likes, comments, and moderation.
- **Maps and Directions:** View your location, send locations or dropped pins, share live locations, save places, and navigate using directional indicators. With squaremap installed on the server, maps can display real terrain.
- **Voice and Video Communication:** Communicate with other players through voice and video calling.
- **Custom Themes:** Choose between Classic (2009), Aero (2012), Minimal (2016), and Modern styles, each with its own sounds.
- **Multiple Languages:** English, Portuguese, Spanish, French, German, and Russian.
- **Server Administration:** Server-side data storage, moderation commands (`/handyphone mute`, `unmute`, `info`, `wipe`), anti-spam limits, blocking, and configurable features.

## Requirements

The appropriate HPhone-EX build must be installed on every player's client.

**Supported Minecraft versions and loaders:**

- Minecraft **26.3** — Fabric (Fabric API required)
- Minecraft **1.21.11** — Fabric (Fabric API required)
- Both Versions require the server to be on **Paper/Purpur**
- Both Versions Require Fabric Loader **0.19.5+**

**Server requirements:**

- The same mod installed on the server using the matching Minecraft version and loader.
- Alternatively, on Minecraft 26.3, a Paper server can use the HandyPhone plugin included in `paper/`.

**Optional integrations:**

- Simple Voice Chat for voice communication.
- squaremap for real map terrain.
- Sodium and Iris are supported.

## Source Layout

- `common/` – Shared code used across Minecraft versions, including server functionality, networking, and phone screens.
- `paper/` – Paper 26.3 server plugin.
- `versions/` – Version-specific implementations and loader configurations.

Each Minecraft version has its own `mc/` directory and loader-specific folders.

## Translations

HPhone-EX currently includes:

- English
- Portuguese
- Spanish
- French
- German
- Russian

Some translations were originally AI-assisted and may need improvements from native speakers. If you find a mistake, contributions and reports are welcome.

## Credits and Original Project

HPhone-EX is an unofficial fork of **Migzu's HandyPhone**.

The original project was created by **Migzu**, whose work provides the foundation for HPhone-EX. HPhone-EX builds upon that foundation with additional features, modifications, and performance improvements.

- **Original Project:** [Migzu's HandyPhone on CurseForge](https://www.curseforge.com/minecraft/mc-mods/handyphone)
- **Original Modrinth Page:** [HandyPhone](https://modrinth.com/mod/handyphone)

Please distinguish HPhone-EX modifications from the original HandyPhone project.

## License and Disclaimer

HPhone-EX is an unofficial project and is not affiliated with, endorsed by, or officially supported by Migzu.

The original HandyPhone README states that its code, assets, and name are All Rights Reserved and that forks and redistributions are not permitted. Please review the original [LICENSE](LICENSE) and obtain any required permissions before distributing this fork or its modifications.

HPhone-EX is not an official Minecraft product and is not approved by or associated with Mojang or Microsoft.
