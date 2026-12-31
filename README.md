# OmniBoot

Run another brand's Android next to your Pixel's own system: ColorOS, HyperOS, One UI, OriginOS,
Nothing OS, LineageOS and more. Nothing is flashed over the stock system, and any restart brings
you back. By TechGuru4Lyfe. English and Turkish.

**Status: 0.1.0, not yet tested on a real phone.** The engine and screens have automated tests;
no ROM has been confirmed to start on a Pixel through OmniBoot. Reports are welcome.

## How it compares with OneOS

[OneOS](https://github.com/fahadalijaved/OneOS) starts the second system as a container on a rooted
Galaxy's running kernel. Pixels support a cleaner way: Android's own
[Dynamic System Updates](https://source.android.com/docs/core/ota/dynamic-system-updates) (DSU).

| | OneOS | OmniBoot |
| --- | --- | --- |
| Phones | Galaxy | Pixel, Android 12 or newer |
| Method | container on the running system | DSU, a real boot |
| Root | required | not required |
| Unlocked bootloader | for root | required |
| Switching | without a full restart | full restart |
| Coming back | app or volume keys | any restart |
| Second system's data | folder on the phone | its own data partition image |

OmniBoot shares no code with OneOS.

## What you need

- A Pixel with an **unlocked bootloader**. Unlocking erases the phone. Some carrier models cannot be unlocked.
- 15 to 25 GB free.
- One of: [Shizuku](https://shizuku.rikka.app/) (no computer), root, or a computer with `adb`.

## Use

1. **Home**: choose the access method and check that the bootloader line says Unlocked.
2. **ROMs**: get one, or **My ROMs > Add a file** (`.img`, `.img.gz`, `.img.xz`, sparse, GSI `.zip`).
3. **My ROMs > Install**. Android asks for your screen lock and shows progress in a notification.
4. **First switch**: tap Restart in that notification. Later: **Home > Switch**.
5. Back to the Pixel system: restart. If the ROM hangs, hold Power + Volume up until the phone restarts.

One ROM can be installed at a time; the ready files of others stay in `Download/OmniBoot`.

## Which ROMs

DSU takes *generic* images (GSI): one system image that uses the Pixel's own drivers. A maker's
full firmware contains drivers for another phone and cannot start as it is. Convert it first on a
Linux PC with [MysticGSI](https://github.com/MysticGSI/mysticgsi):

    tools/rom2gsi.sh firmware.zip myrom

Expect things to be missing in other brands' systems: camera quality, fingerprint, calls, brand
AI features, and apps that check for a certified phone. An image older than the phone's Android
version may not start at all.

## Build

    ./gradlew testDebugUnitTest assembleRelease

The release build is signed with the local debug key, so an APK from another computer will not
install over yours. Use your own key for public releases.

## Safety

- OmniBoot never writes to boot, vbmeta or stock partitions; DSU keeps its images in `/data/gsi`.
- Installing a new ROM deletes the data of the previous second system.
- ROMs come from third parties and are not checked. Do not sign in to a bank or main account in one.
- Back up before you start.

## Credits

[Gl1ch5/Android-GSI](https://github.com/Gl1ch5/Android-GSI) (ROM list, loaded at run time),
MysticGSI, the GSI builders, Shizuku (RikkaApps), XZ for Java. Apache License 2.0.
Not affiliated with Google, Samsung, Xiaomi, Oppo, vivo or any other maker.
