<div align="center">

# AXION

**Show your mobile activity on your Discord profile.**

![Minimum SDK 26](https://img.shields.io/badge/Minimum%20SDK-26-8B5CF6?style=flat-square)
[![Latest release](https://img.shields.io/github/v/release/shadowbenx/Axion?style=flat-square&color=8B5CF6)](https://github.com/shadowbenx/Axion/releases/latest)

</div>

AXION lets you share what you are doing on your phone as a Discord Rich Presence: the app you are using,
the media you are playing, console presets, or a fully custom presence.

## Website

Visit the AXION website: https://axion.site.je

## Download

The APK download link will be published here after the production release is uploaded to the selected host.

## Features

- App detection, media, console, custom and experimental RPC
- Discord profile preview
- Daily and weekly usage recap with sharing
- Home-screen widgets
- Dark purple and black interface
- Logs and crash reporter
- Rewarded-ad support and ad-free purchase flow

## Build and release

The authoritative Android version name and version code are stored in gradle/libs.versions.toml.

- AXION Production APK Test runs for pull requests and clean-builds a signed release APK. Its artifact name includes the version and source commit.
- AXION Production Build runs on pushes to master and publishes a production-signed APK and AAB. It verifies the package ID, version, SDK levels and signing certificate.
- AXION Release is the manual publication workflow. It uses the version in the checked-out source and refuses to overwrite an existing release tag.

All release workflows use Java 17, the Gradle wrapper, a clean build, and production signing secrets:
AXION_KEYSTORE_BASE64 and AXION_KEYSTORE_PASSWORD.

## Credits

AXION is based on Kizzy by dead8309, used under its original licence (see License).
AXION is not affiliated with Discord.
