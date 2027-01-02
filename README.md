<div align="center">

<img src="docs/pictures/icon.png" width="112" alt="">

# Gallery

**A fast photo gallery for Android, in Material You.**<br>
Albums you arrange yourself, locks, people, places and a backup of your own. No ads, no accounts, no tracking.

<a href="https://github.com/dilshan21jan2k/Gallery/releases/latest/download/Gallery.apk"><img src="docs/pictures/get-android.png" width="292" alt="Download for Android"></a>

Android 12 and newer (64-bit)

[What it does](#what-it-does) · [Install](#install) · [All versions](https://github.com/dilshan21jan2k/Gallery/releases) · [What's new](CHANGELOG.md) · [Privacy](PRIVACY.md)

<!-- The pictures are put together by tools/page_pictures.py -->
<img src="docs/pictures/screens.png" width="100%" alt="Gallery: the start page, photos, albums, an open photo and the page with the map">

</div>

## In motion

<p>
<picture>
  <source media="(max-width: 700px) and (prefers-color-scheme: dark)" srcset="docs/pictures/moving-phone-dark.gif">
  <source media="(max-width: 700px)" srcset="docs/pictures/moving-phone.gif">
  <source media="(prefers-color-scheme: dark)" srcset="docs/pictures/moving-dark.gif">
  <img src="docs/pictures/moving.gif" width="100%" alt="Four recordings of Gallery: an album is dragged onto another one and becomes a group, two fingers make the photos smaller and larger, a photo is taken off with two fingers, turned, and flies back, and the start page in blue, green, orange and purple, light and dark">
</picture>
</p>

## What it does

<p>
<picture>
  <source media="(max-width: 700px)" srcset="docs/pictures/features-phone.png">
  <img src="docs/pictures/features.png" width="100%" alt="Gallery: names on the faces in a photo, the page of a person with call, message and birthday, the details of a photo with the place on a map, album covers in the colors of the theme, albums in Private, and backups of an older phone that can be restored">
</picture>
</p>

**Albums as you like them**
- Drag an album onto another one to make a group, and sort them by hand.
- Move and copy photos between albums right in the app.
- Pinch for larger or smaller photos and albums.
- Choose a cover for each album, or one of the drawn ones.

**Locks**
- Lock single albums or the whole app with your fingerprint, face or a PIN.
- Put photos into Private, where they are encrypted.

**People and places**
- Finds the same people in your photos, on the phone itself. Connect them with your contacts to call, write, or see their birthday.
- Shows your photos on a map and by town.

**Backup**
- Choose your Google account, and that's the whole setup. Chosen albums go to your own Google Drive, as the original files, and nothing is ever deleted there unless you ask for it.
- Names and faces go along, encrypted with a password of your own.
- A new phone? Choose the same account, and Gallery shows what can be restored.

**And**
- Motion photos, panoramas, portraits, selfies and screenshots in places of their own.
- Finds similar shots and keeps the sharpest one.
- Colors from your wallpaper, light and dark.

## Install

1. On your phone, download **[Gallery.apk](https://github.com/dilshan21jan2k/Gallery/releases/latest/download/Gallery.apk)** and open it.
2. Android asks whether your browser may install apps, because Gallery doesn't come from a store. Allow it, go back, and choose **Install**. Play Protect may add that it doesn't know the app.

After that, Gallery gets new versions by itself: Settings › Updates.

<details>
<summary>Is it the real file?</summary>
<br>

Every [release](https://github.com/dilshan21jan2k/Gallery/releases/latest) lists the SHA-256 of its file. `Gallery.apk` is also always signed with the same key, and Android refuses an update that isn't. The SHA-256 of its certificate:

```
a36dae1c4911397d85d63c40bc60453a9ecab9c64030fc17d9fc0e4de278cf84
```

</details>

## Found a problem? Have an idea?

- **[Report a problem](https://github.com/dilshan21jan2k/Gallery/issues/new?template=problem.yml)**
- **[Suggest an idea](https://github.com/dilshan21jan2k/Gallery/issues/new?template=idea.yml)**

Both are also in the app: Settings › About, then tap the creator.

## Build it yourself

Gallery is written in Kotlin with Compose. You need Gradle 9.6 and the Android platform 37.1.

```sh
cd android
gradle :app:assembleDebug        # the app
gradle :app:testDebugUnitTest    # the tests
```

How things work inside, and why, is in [`android/README.md`](android/README.md).

The work of others that Gallery is built on is listed in the app, with the licenses: Settings › About › Licenses, or [`licenses.txt`](android/app/src/main/assets/licenses.txt).

### Publishing a version

1. Say what is new in `CHANGELOG.md`, under the number of the version.
2. Build and sign the app, then `tools/ready.sh 1.0.22 Gallery-1.0.22.apk` puts it ready.
3. On GitHub: **Actions › Publish a version › Run workflow**.

---

## License

Gallery is free software under the [GNU General Public License 3](LICENSE): you may use, study, change and share it, and what you make out of it has to stay just as free. The portrait of its creator is not part of that and may not be reused. The work of others in it keeps its own licenses.

You may also publish your own version together with Google's library for signing in to Google Drive, which isn't open source:

> **Additional permission under GNU GPL version 3 section 7**
>
> If you modify this Program, or any covered work, by linking or combining it with the Google Play services client libraries (or a modified version of those libraries), containing parts covered by the terms of the Android Software Development Kit License, the licensors of this Program grant you additional permission to convey the resulting work.

---

<sub>The Android robot is reproduced from work created and shared by Google and used according to terms described in the [Creative Commons 3.0 Attribution License](https://creativecommons.org/licenses/by/3.0/). The people and places in the pictures are drawn.</sub>
