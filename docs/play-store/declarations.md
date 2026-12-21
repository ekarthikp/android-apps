# What to answer in the Play Console

Copy these into the forms under **App content**. They describe what the app does today.

## All files access (MANAGE_EXTERNAL_STORAGE)

- Is it core to the app? **Yes.** Pick **File management**.
- Describe the feature: *Unicorn is a file manager. Its home page, file list, search, copy, move, rename, bin, archive, duplicate finder and storage map work on every folder of the phone's shared storage, SD cards and USB drives. Nothing in the app works without this access.*
- Why not the Storage Access Framework or MediaStore? *The system picker grants one folder at a time and refuses the top of the storage and the Download folder, so a file manager could not list, search or tidy the storage. MediaStore does not show most file types, folders or USB drives.*

## All installed apps (QUERY_ALL_PACKAGES)

- Pick **File management / device management**.
- *The Apps screen lists every installed app with the storage it takes, and can uninstall it or back up its APK. Unicorn also names the app that saved a file, and shows whether an APK in the storage is already installed.*

## Installing apps (REQUEST_INSTALL_PACKAGES)

- *A file manager opens the files people have. When someone taps an APK, APKS or XAPK file in their own storage, Unicorn hands it to Android's installer, which asks for confirmation. The app downloads nothing and does not update itself.*

## Foreground services

| Type | Use case to pick | What to write | What the clip must show |
|---|---|---|---|
| dataSync | Data processing on the device: file transfer (copy, move, zip) | *Keeps a copy, move, zip or delete that the person started running while they use another app, with a progress notification that can pause and stop it.* | Start a big copy, leave the app, show the notification moving, stop it |
| mediaPlayback | Media playback | *Plays music from the phone's own storage in the background, with controls on the lock screen.* | Tap a song, leave the app, show the player in the notification |

Google asks for a link to a short clip for each type. Record both on your own phone (Android's screen recorder is enough) and upload them to YouTube as unlisted.

## Data safety

- Does the app collect or share any user data? **No.**
- Is data encrypted in transit? The question goes away after "No".
- Privacy policy: the address where you publish `privacy-policy.html`.

## The short ones

| Question | Answer |
|---|---|
| Ads | No |
| App access | Everything works without an account |
| Content rating | Utility. No violence, no sexual content, no chat, no sharing of location, no purchases inside the app |
| Target age | 18 and over (this keeps the children's rules out of the way) |
| News, health, finance, government | No to all |
| Generative AI | It runs on the phone, with a file the person fetches. Answer yes if the form asks whether the app has AI features |
